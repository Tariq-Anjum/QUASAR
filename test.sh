#!/usr/bin/env bash
# Checks the app's inner workings (sync, note formats, budget sums, AI prompts).
# Needs only Java 17 or newer. Run from the project folder:  ./test.sh
set -euo pipefail
cd "$(dirname "$0")"
./gradlew -p core-check test --console=plain
