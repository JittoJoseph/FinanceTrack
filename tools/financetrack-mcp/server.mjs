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

// Tools the phone answers over USB only; the shared ones are in the app's agent_tools.json.
const USB_TOOLS = [
	{ name: "sql_query", title: "Query the app database", annotations: readOnly,
		description: "Run a read-only SQL query on the app's Room database (SQLite). Tables include transactions, account_balances, cards, categories, merchant_mappings, merchant_aliases, budgets, budget_categories, transaction_rules, subscriptions. Use sqlite_master to discover the schema. Bind values with ? and args.",
		inputSchema: { type: "object", properties: { sql: { type: "string" }, args: { type: "array", items: {} }, limit: { type: "integer", default: 500 } }, required: ["sql"] } },
	{ name: "sql_exec", title: "Change the app database", annotations: write,
		description: "Run one write statement (INSERT/UPDATE/DELETE) on the app database. Prefer the dedicated tools; use this for fixes they don't cover. Confirms the statement ran; check the result with sql_query.",
		inputSchema: { type: "object", properties: { sql: { type: "string" }, args: { type: "array", items: {} } }, required: ["sql"] } },
	{ name: "diagnostics", title: "App diagnostics", annotations: readOnly,
		description: "Recent problems from the app's background work (failed or skipped balance updates, scan errors) since the app started. clear: true empties the list after reading.",
		inputSchema: { type: "object", properties: { clear: { type: "boolean" } } } },
	{ name: "statement_preview", title: "Preview a statement import", annotations: readOnly,
		description: "Read a statement PDF from this computer (Google Pay, PhonePe, Paytm, slice, super.money, ICICI, SBI, Axis Bank) with the app's own parsers, and list every row with its index and whether the app already has it (from SMS or an earlier import). Writes nothing.",
		inputSchema: { type: "object", properties: { path: { type: "string", description: "Absolute path of the PDF on this computer" }, password: { type: "string" } }, required: ["path"] } },
	{ name: "statement_text", title: "Statement text", annotations: readOnly,
		description: "The text the app extracts from a statement PDF on this computer, and which parser (if any) claims it. For writing or fixing statement parsers.",
		inputSchema: { type: "object", properties: { path: { type: "string" }, password: { type: "string" } }, required: ["path"] } },
	{ name: "statement_import", title: "Import a statement", annotations: { ...write, destructiveHint: false },
		description: "Import a statement PDF from this computer. keep: the row indices from statement_preview to add (default: every row the app doesn't have yet). Rows already in the app are matched, not duplicated, and may gain details (payee name, reference).",
		inputSchema: { type: "object", properties: { path: { type: "string" }, password: { type: "string" }, keep: { type: "array", items: { type: "integer" } } }, required: ["path"] } },
];

const SHARED_TOOLS = JSON.parse(readFileSync(
	join(dirname(fileURLToPath(import.meta.url)), "..", "..", "app", "src", "main", "assets", "agent_tools.json"), "utf8",
)).shared.map(({ needs, ...tool }) => tool);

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

const PHONE_NAMES = new Set([...SHARED_TOOLS, ...USB_TOOLS].map((t) => t.name));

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
			result = { tools: [...DESKTOP_TOOLS, ...SHARED_TOOLS, ...USB_TOOLS] };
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
