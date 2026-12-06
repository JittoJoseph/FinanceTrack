#!/usr/bin/env node
// FinanceTrack desktop MCP server (stdio). Talks to the app on a USB-connected
// phone through adb: the app's tools over the USB bridge (app/.../localbridge/UsbBridge),
// and the SMS inbox through `adb shell content query`. No dependencies.
//
// adb is found from ADB (a path), else the Android SDK — ANDROID_HOME / ANDROID_SDK_ROOT,
// or `sdk.dir` in the project's local.properties — else `adb` on PATH.
// Also: FT_PACKAGE (app id; auto-detected when unset), ANDROID_SERIAL (pick a phone when
// several are attached).
import { execFile } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { createInterface } from "node:readline";
import net from "node:net";
import { PHONE_TOOLS } from "./phone-tools.mjs";

function findAdb() {
	if (process.env.ADB) return process.env.ADB;
	const exe = process.platform === "win32" ? "adb.exe" : "adb";
	const sdks = [process.env.ANDROID_HOME, process.env.ANDROID_SDK_ROOT];
	try {
		const props = readFileSync(join(dirname(fileURLToPath(import.meta.url)), "..", "..", "local.properties"), "utf8");
		const line = props.split(String.fromCharCode(10)).map((l) => l.trim()).find((l) => l.startsWith("sdk.dir="));
		// local.properties escapes ':' and the path separator with a backslash.
		const bs = String.fromCharCode(92);
		if (line) sdks.push(line.slice("sdk.dir=".length).replaceAll(bs + ":", ":").replaceAll(bs + bs, bs));
	} catch { /* no local.properties */ }
	for (const sdk of sdks) {
		if (!sdk) continue;
		const candidate = join(sdk, "platform-tools", exe);
		if (existsSync(candidate)) return candidate;
	}
	return "adb";
}

const ADB = findAdb();
const SOCKET = "financetrack_bridge";
const CANDIDATE_PACKAGES = ["dev.jitto.financetrack", "dev.jitto.financetrack.debug"];
const readOnly = { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false };
const write = { readOnlyHint: false, destructiveHint: true, idempotentHint: false, openWorldHint: false };
const none = { type: "object", properties: {} };
const bankLast4 = { bank: { type: "string", description: "Bank name exactly as list_accounts shows it" }, last4: { type: "string" } };

const BRIDGE_TOOLS = [
	{ name: "sql_query", title: "Query the app database", annotations: readOnly,
		description: "Run a read-only SQL query on the app's Room database (SQLite). Tables include transactions, account_balances, cards, categories, merchant_mappings, merchant_aliases, budgets, budget_categories, transaction_rules, subscriptions. Use sqlite_master to discover the schema. Bind values with ? and args.",
		inputSchema: { type: "object", properties: { sql: { type: "string" }, args: { type: "array", items: {} }, limit: { type: "integer", default: 500 } }, required: ["sql"] } },
	{ name: "sql_exec", title: "Change the app database", annotations: write,
		description: "Run one write statement (INSERT/UPDATE/DELETE) on the app database. Prefer the dedicated tools; use this for fixes they don't cover. Confirms the statement ran; check the result with sql_query.",
		inputSchema: { type: "object", properties: { sql: { type: "string" }, args: { type: "array", items: {} } }, required: ["sql"] } },
	{ name: "rescan_sms", title: "Rescan SMS", annotations: { ...write, destructiveHint: false },
		description: "Start the app's SMS scan. Default picks up new messages; all: true re-reads every message in the tracking window. Either way, rows already saved are recognised and kept as they are (nothing is cleared).",
		inputSchema: { type: "object", properties: { all: { type: "boolean", default: false } } } },
	{ name: "tracking_start_date", title: "Tracking start date", annotations: { ...write, destructiveHint: false },
		description: "Read or set the tracking start date (stored in the app's settings: SMS scan period → custom date). SMS before it are ignored; each account's balance is seeded from the last balance its bank reported before it. Setting it makes the next scan read the whole window.",
		inputSchema: { type: "object", properties: { date: { type: "string", description: "YYYY-MM-DD; omit to read" } } } },
	{ name: "account_holder_name", title: "Account holder name", annotations: { ...write, destructiveHint: false },
		description: "Read or set the profile name. Payments to or from this name are treated as transfers between the user's own accounts and left out of totals (applies to transactions saved from now on).",
		inputSchema: { type: "object", properties: { name: { type: "string", description: "Full name as banks print it, e.g. on UPI transfers; omit to read" } } } },
	{ name: "create_recurring", title: "Add a regular payment", annotations: { ...write, destructiveHint: false },
		description: "Add a regular payment such as rent, a mess fee or money sent home. It appears under Subscriptions, counts as a bill due in Safe to spend, and is marked paid when a matching charge arrives: same payee at about the same amount, or — when the payee changes, like a new mess — a charge in the same category at half to one-and-a-half times the amount.",
		inputSchema: { type: "object", properties: {
			name: { type: "string", description: "Payee as the bank SMS shows it" }, amount: { type: "string" },
			next_date: { type: "string", description: "Next due date, YYYY-MM-DD" }, category: { type: "string", description: "Exact name from list_categories" },
			cycle: { type: "string", enum: ["Weekly", "Monthly", "Quarterly", "Yearly"], default: "Monthly" }, currency: { type: "string", default: "INR" },
		}, required: ["name", "amount", "next_date"] } },
	{ name: "create_budget", title: "Create budget", annotations: { ...write, destructiveHint: false },
		description: "Create a monthly budget. Without categories it caps all spending at limit; with categories each gets its own amount (use exact names from list_categories). type: LIMIT (cap spending), TARGET (save towards) or EXPECTED (planned income/expense).",
		inputSchema: { type: "object", properties: {
			name: { type: "string" }, limit: { type: "string", description: "Total, e.g. \"18665\"" },
			currency: { type: "string", default: "INR" }, type: { type: "string", enum: ["LIMIT", "TARGET", "EXPECTED"], default: "LIMIT" },
			categories: { type: "array", items: { type: "object", properties: { category: { type: "string" }, amount: { type: "string" } }, required: ["category", "amount"] } },
		}, required: ["name"] } },
	{ name: "scan_status", title: "SMS scan status", annotations: readOnly, description: "State and progress of the SMS scan.", inputSchema: none },
	{ name: "diagnostics", title: "App diagnostics", annotations: readOnly,
		description: "Recent problems from the app's background work (failed or skipped balance updates, scan errors) since the app started. clear: true empties the list after reading.",
		inputSchema: { type: "object", properties: { clear: { type: "boolean" } } } },
	{ name: "hidden_accounts", title: "Hide or show an account", annotations: { ...write, destructiveHint: false },
		description: "With no arguments, list hidden accounts (keys Bank_last4). With bank, last4 and hidden, hide or show that account; hidden accounts are left out of totals and their transactions are ignored.",
		inputSchema: { type: "object", properties: { ...bankLast4, hidden: { type: "boolean" } } } },
	{ name: "merge_accounts", title: "Merge accounts", annotations: write,
		description: "Merge a duplicate account into the real one: moves its transactions, re-links its cards and deletes the source. One-way.",
		inputSchema: { type: "object", properties: { source_bank: { type: "string" }, source_last4: { type: "string" }, target_bank: { type: "string" }, target_last4: { type: "string" } }, required: ["source_bank", "source_last4", "target_bank", "target_last4"] } },
	{ name: "delete_account", title: "Delete account", annotations: write,
		description: "Delete an account's balance history (its transactions stay). For accounts that don't exist, like another person's account picked up from a transfer SMS.",
		inputSchema: { type: "object", properties: bankLast4, required: ["bank", "last4"] } },
	{ name: "set_balance", title: "Set account balance", annotations: { ...write, destructiveHint: false },
		description: "Set an account's balance to the figure the user reads in their bank app, as of now. Later SMS transactions move from it. Use when a bank skipped some SMS and the balance drifted.",
		inputSchema: { type: "object", properties: { ...bankLast4, balance: { type: "string" } }, required: ["bank", "last4", "balance"] } },
	{ name: "split_transaction", title: "Split a bill", annotations: { ...write, destructiveHint: false },
		description: "Split a spend with people, like 'Split with' in the app: each share becomes money that person owes (shown under Loans), and only the user's part counts as spending. Money later received from them repays it automatically. An empty shares list removes the split.",
		inputSchema: { type: "object", properties: {
			transaction_id: { type: "integer", description: "From search_transactions or sql_query" },
			shares: { type: "array", items: { type: "object", properties: { name: { type: "string" }, amount: { type: "string" } }, required: ["name", "amount"] } },
		}, required: ["transaction_id", "shares"] } },
	{ name: "record_repayment", title: "Record money back", annotations: { ...write, destructiveHint: false },
		description: "Record money received from someone who owes the user a split share or loan: link an existing money-in transaction (transaction_id), or record an amount the bank never texted about.",
		inputSchema: { type: "object", properties: { name: { type: "string", description: "Person, as named in the split" }, transaction_id: { type: "integer" }, amount: { type: "string" } }, required: ["name"] } },
	{ name: "statement_preview", title: "Preview a statement import", annotations: readOnly,
		description: "Read a statement PDF from this computer (Google Pay, PhonePe, Paytm, slice, super.money, ICICI, SBI, Axis Bank) with the app's own parsers, and list every row with its index and whether the app already has it (from SMS or an earlier import). Writes nothing.",
		inputSchema: { type: "object", properties: { path: { type: "string", description: "Absolute path of the PDF on this computer" }, password: { type: "string" } }, required: ["path"] } },
	{ name: "statement_text", title: "Statement text", annotations: readOnly,
		description: "The text the app extracts from a statement PDF on this computer, and which parser (if any) claims it. For writing or fixing statement parsers.",
		inputSchema: { type: "object", properties: { path: { type: "string" }, password: { type: "string" } }, required: ["path"] } },
	{ name: "statement_import", title: "Import a statement", annotations: { ...write, destructiveHint: false },
		description: "Import a statement PDF from this computer. keep: the row indices from statement_preview to add (default: every row the app doesn't have yet). Rows already in the app are matched, not duplicated, and may gain details (payee name, reference).",
		inputSchema: { type: "object", properties: { path: { type: "string" }, password: { type: "string" }, keep: { type: "array", items: { type: "integer" } } }, required: ["path"] } },
	{ name: "link_card", title: "Link card to account", annotations: { ...write, destructiveHint: false },
		description: "Link a debit card (id from sql_query on cards) to the bank account it draws from, so its spends count on that account. Omit account_last4 to unlink.",
		inputSchema: { type: "object", properties: { card_id: { type: "integer" }, account_last4: { type: "string" } }, required: ["card_id"] } },
];

const DESKTOP_TOOLS = [
	{ name: "phone_status", title: "Phone status", annotations: readOnly,
		description: "Whether a phone is connected over adb, which FinanceTrack package is installed, and whether its bridge answers.", inputSchema: none },
	{ name: "read_sms", title: "Read SMS", annotations: readOnly,
		description: "Read the phone's SMS inbox (newest first). Filter by sender substring (e.g. AXISBK, SBIUPI), text substring, and date range. Returns sender, date and full text.",
		inputSchema: { type: "object", properties: {
			sender: { type: "string" }, query: { type: "string", description: "Case-insensitive text to find in the message" },
			from: { type: "string", description: "YYYY-MM-DD" }, to: { type: "string", description: "YYYY-MM-DD, inclusive" },
			limit: { type: "integer", default: 50, maximum: 2000 },
		} } },
];

const PHONE_NAMES = new Set([...PHONE_TOOLS, ...BRIDGE_TOOLS].map((t) => t.name));

// --- adb ---------------------------------------------------------------------------------

function adb(args, { input, timeout = 30000 } = {}) {
	return new Promise((resolve, reject) => {
		const child = execFile(ADB, args, { maxBuffer: 256 * 1024 * 1024, timeout, encoding: "utf8" }, (err, stdout, stderr) => {
			if (err) reject(new Error((stderr || err.message).trim()));
			else resolve(stdout);
		});
		if (input !== undefined) child.stdin.end(input);
	});
}

let pkg = process.env.FT_PACKAGE || null;
async function packageName() {
	if (pkg) return pkg;
	const list = await adb(["shell", "pm", "list", "packages"]);
	const installed = new Set(list.split(/\r?\n/).map((l) => l.replace("package:", "").trim()));
	pkg = CANDIDATE_PACKAGES.find((p) => installed.has(p)) || null;
	if (!pkg) throw new Error("FinanceTrack isn't installed on the connected phone.");
	return pkg;
}

let port = null;
async function forwardPort() {
	if (port) return port;
	const out = await adb(["forward", "tcp:0", `localabstract:${SOCKET}`]);
	port = Number(out.trim());
	return port;
}

async function wakeApp() {
	const p = await packageName();
	await adb(["shell", "am", "broadcast", "-n", `${p}/com.pennywiseai.tracker.localbridge.BridgeWakeReceiver`]);
	await new Promise((r) => setTimeout(r, 2500));
}

function bridgeOnce(name, args) {
	return new Promise(async (resolve, reject) => {
		let p;
		try { p = await forwardPort(); } catch (e) { return reject(e); }
		const sock = net.connect(p, "127.0.0.1");
		let buf = "";
		const timer = setTimeout(() => { sock.destroy(); reject(new Error("timeout")); }, 120000);
		sock.on("connect", () => sock.write(JSON.stringify({ id: 1, name, arguments: args || {} }) + "\n"));
		sock.on("data", (d) => {
			buf += d.toString("utf8");
			const nl = buf.indexOf("\n");
			if (nl >= 0) { clearTimeout(timer); sock.end(); resolve(JSON.parse(buf.slice(0, nl)).result); }
		});
		sock.on("error", (e) => { clearTimeout(timer); reject(e); });
		sock.on("close", () => { clearTimeout(timer); if (buf.indexOf("\n") < 0) reject(new Error("closed")); });
	});
}

async function bridge(name, args) {
	try {
		return await bridgeOnce(name, args);
	} catch (e) {
		if (String(e.message).includes("timeout")) throw e;
		port = null; // the forward may be stale (phone replugged)
		await wakeApp();
		return await bridgeOnce(name, args);
	}
}

// --- SMS ---------------------------------------------------------------------------------

function parseContentRows(raw) {
	const rows = [];
	for (const chunk of raw.split(/^Row: \d+ /m).slice(1)) {
		const m = chunk.match(/^_id=(\d+), address=(.*?), date=(\d+), body=([\s\S]*)$/);
		if (m) rows.push({ id: Number(m[1]), sender: m[2], date: Number(m[3]), body: m[4].replace(/\s+$/, "") });
	}
	return rows;
}

const dayMs = (s, end) => { const d = new Date(`${s}T00:00:00`); if (isNaN(d)) throw new Error(`Bad date ${s}`); return d.getTime() + (end ? 86400000 : 0); };

async function readSms({ sender, query, from, to, limit = 50 }) {
	const where = [];
	if (from) where.push(`date>=${dayMs(from)}`);
	if (to) where.push(`date<${dayMs(to, true)}`);
	// One shell string so the device shell sees the WHERE clause as a single argument.
	let cmd = "content query --uri content://sms/inbox --projection _id:address:date:body --sort 'date DESC'";
	if (where.length) cmd += ` --where '${where.join(" AND ")}'`;
	const rows = parseContentRows(await adb(["exec-out", cmd], { timeout: 120000 }));
	const s = sender?.toLowerCase(), q = query?.toLowerCase();
	const hits = rows.filter((r) => (!s || r.sender.toLowerCase().includes(s)) && (!q || r.body.toLowerCase().includes(q)));
	return {
		total_matches: hits.length,
		messages: hits.slice(0, Math.min(limit, 2000)).map((r) => ({ sender: r.sender, date: new Date(r.date).toISOString(), body: r.body })),
	};
}

async function phoneStatus() {
	const devices = (await adb(["devices", "-l"])).split(/\r?\n/).slice(1).filter(Boolean);
	const status = { devices };
	try {
		status.package = await packageName();
		const info = await bridge("bridge_info", {});
		status.bridge = info.isError ? info.content[0].text : JSON.parse(info.content[0].text);
	} catch (e) { status.error = e.message; }
	return status;
}

// --- MCP over stdio ----------------------------------------------------------------------

const text = (t, isError = false) => ({ content: [{ type: "text", text: typeof t === "string" ? t : JSON.stringify(t) }], isError });

async function callTool(name, args) {
	try {
		if (name === "phone_status") return text(await phoneStatus());
		if (name === "read_sms") return text(await readSms(args || {}));
		if (name === "statement_preview" || name === "statement_import" || name === "statement_text") {
			const { path, ...rest } = args || {};
			const pdf = (await import("node:fs/promises")).readFile(path);
			return await bridge(name, { ...rest, pdf_base64: (await pdf).toString("base64") });
		}
		if (PHONE_NAMES.has(name)) return await bridge(name, args);
		return text(`Unknown tool ${name}`, true);
	} catch (e) {
		return text(`FinanceTrack: ${e.message}. Is the phone connected with USB debugging allowed?`, true);
	}
}

const send = (msg) => process.stdout.write(JSON.stringify(msg) + "\n");
const rl = createInterface({ input: process.stdin });
rl.on("line", async (line) => {
	if (!line.trim()) return;
	let msg;
	try { msg = JSON.parse(line); } catch { return; }
	const { id, method, params } = msg;
	if (id === undefined) return; // notifications
	try {
		let result;
		if (method === "initialize") {
			result = {
				protocolVersion: params?.protocolVersion || "2025-06-18",
				capabilities: { tools: {} },
				serverInfo: { name: "financetrack", title: "FinanceTrack", version: "1.0.0" },
				instructions: "Reads and edits the FinanceTrack expense tracker on the user's USB-connected Android phone, and reads its SMS inbox. Amounts carry a currency; never add different currencies.",
			};
		} else if (method === "tools/list") {
			result = { tools: [...DESKTOP_TOOLS, ...PHONE_TOOLS, ...BRIDGE_TOOLS] };
		} else if (method === "tools/call") {
			result = await callTool(params.name, params.arguments);
		} else if (method === "ping") {
			result = {};
		} else {
			return send({ jsonrpc: "2.0", id, error: { code: -32601, message: `Method not found: ${method}` } });
		}
		send({ jsonrpc: "2.0", id, result });
	} catch (e) {
		send({ jsonrpc: "2.0", id, error: { code: -32603, message: e.message } });
	}
});
