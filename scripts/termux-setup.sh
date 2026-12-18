#!/data/data/com.termux/files/usr/bin/bash
# Gets Termux ready for QUASAR: the official Claude, Codex (ChatGPT) and Antigravity (Gemini) tools, and
# rclone for OneDrive. Needs about 2 GB. Safe to run again: it only adds what is missing.
# You sign in afterwards, inside QUASAR: Settings, then Connections.
set -euo pipefail
[ "$(uname -o)" = Android ] || { echo "Run this inside the Termux app on your phone."; exit 1; }
export DEBIAN_FRONTEND=noninteractive PATH="$HOME/.local/bin:$PATH"
step() { printf '\n== %s\n' "$1"; }

step "Letting QUASAR use Termux"
# Termux still asks for its own permission per app; this only makes asking possible.
mkdir -p ~/.termux
touch ~/.termux/termux.properties
sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' ~/.termux/termux.properties
echo "allow-external-apps = true" >> ~/.termux/termux.properties
termux-reload-settings || true

step "ChatGPT and OneDrive tools"
if ! command -v codex >/dev/null || ! command -v rclone >/dev/null ||
   ! command -v proot-distro >/dev/null || ! command -v curl >/dev/null; then
  apt-get update -y
  apt-get install -y codex rclone proot-distro curl
fi

step "Gemini tool"
command -v agy > /dev/null || curl -fsSL https://antigravity.google/cli/install.sh | bash

step "Claude tool (it needs a small Linux space of its own)"
[ -d "$PREFIX/var/lib/proot-distro/containers/debian" ] || proot-distro install debian
proot-distro login debian -- bash -euc '
  [ -x /root/.local/bin/claude ] && exit
  apt-get update -qq
  apt-get install -y -qq curl ca-certificates
  curl -fsSL https://claude.ai/install.sh | bash'
# Opens sign-in pages in the phone's browser from inside that Linux space.
proot-distro login debian -- bash -euc '
  printf "%s\n" "#!/bin/sh" "PATH=/data/data/com.termux/files/usr/bin:\$PATH exec termux-open-url \"\$1\"" > /usr/local/bin/quasar-open
  chmod 755 /usr/local/bin/quasar-open'

step "Done"
echo "Go back to QUASAR: Settings, then Connections, and sign in to what you use."
