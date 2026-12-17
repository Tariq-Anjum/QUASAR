#!/usr/bin/env bash
# Downloads the speech-to-text engine (whisper.cpp) into the app so voice notes can be
# turned into text on the phone. Run once, from the project folder:  scripts/get-whisper.sh
set -euo pipefail
VERSION="${WHISPER_VERSION:-v1.9.6}"
DEST="app/src/main/cpp/whisper.cpp"
if [ -d "$DEST" ]; then
  echo "Already there: $DEST (delete it to fetch again)"
  exit 0
fi
git clone --depth 1 --branch "$VERSION" https://github.com/ggml-org/whisper.cpp "$DEST"
rm -rf "$DEST/.git"
echo "Done. The next build includes speech-to-text."
