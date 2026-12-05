# FinanceTrack

A private expense tracker for Android. It reads bank SMS and UPI app notifications on
the phone and keeps accounts, cards, spending and budgets up to date. Nothing leaves
the phone.

- Balances from SMS for 170+ banks, card outstanding from the bank's available limit
- Imports Google Pay, super.money, SBI, PhonePe, Paytm, ICICI and slice statements without duplicates
- Splits and repayments, subscriptions, budgets, rules, backup and CSV export
- Updates itself from GitHub Releases

## Install

Download the latest APK from [Releases](https://github.com/JittoJoseph/FinanceTrack/releases)
and open it. Later versions arrive in the app. Updates keep your data.

## Build

Needs JDK 21 and the Android SDK.

```bash
./init.sh                        # compile and unit tests
./gradlew :app:assembleRelease   # signed if RELEASE_* keys are in local.properties
```

Every push to `main` with a new `versionName` publishes a signed release.

## Desktop access

`tools/financetrack-mcp` is an MCP server that reads and edits the app's data over USB
through adb, so Claude or any other MCP client can work with it.

## License

AGPL-3.0. FinanceTrack is a modified version of
[PennyWise AI](https://github.com/sarim2000/pennywiseai-tracker) by Sarim Ahmed.
