#!/usr/bin/env bash
# Regenerates docs/supported-banks.json from the live BankParserFactory registry
# (SupportedBanksDocTest). Run after adding/removing/renaming a bank parser; the
# parser test gate fails with a pointer here when it's stale.
set -euo pipefail
cd "$(dirname "$0")/.."

# --rerun-tasks: otherwise Gradle treats the test as UP-TO-DATE and skips the write.
UPDATE_SUPPORTED_BANKS=true ./gradlew :parser-core:jvmTest   --tests "com.pennywiseai.parser.core.SupportedBanksDocTest"   --rerun-tasks

echo "Updated docs/supported-banks.json."
