# QUASAR's side of the conversation with Termux. The app sends this text with every request, so nothing
# here needs installing or updating. Arguments: port, pass, request, details. Input: the text for the AI.
# The answer goes back to the waiting app over this phone only; "pass" proves it comes from us.
export PATH="$HOME/.local/bin:$PATH"
port=$1 pass=$2 request=$3 what=$4
claude_home=$PREFIX/var/lib/proot-distro/containers/debian
fail() { printf '%s\n' "$1" >&2; exit 1; }
claude() { proot-distro login --isolated --bind "$PWD:/tmp/quasar-desk" -w /tmp/quasar-desk debian -- /root/.local/bin/claude "$@"; }

if [ "$request" = login ]; then
  echo "Signing in. Your browser opens; come back here when it says you are done."; echo
  case $what in
    # The Linux space can't open the phone's browser by itself: this small helper does it.
    claude) proot-distro login -e BROWSER=/usr/local/bin/quasar-open debian -- /root/.local/bin/claude auth login --claudeai ;;
    chatgpt) codex login ;;
    gemini) agy login ;;
    onedrive) rclone config create onedrive onedrive access_scopes "Files.Read Files.Read.All offline_access" disable_site_permission true ;;
  esac && echo && echo "All set. Go back to QUASAR." || echo "That didn't work. Go back to QUASAR and try again."
  read -r -p "Press Enter to close this." _
  exit
fi

[[ $port =~ ^[0-9]{1,5}$ && $pass =~ ^[0-9a-f]{32}$ ]] || fail BAD_REQUEST
{ exec 3<>"/dev/tcp/127.0.0.1/$port"; } 2>/dev/null || fail STOPPED
printf '%s\n' "$pass" >&3
umask 077
work=$(mktemp -d) || fail NO_SPACE
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/desk" && cd "$work/desk" || fail NO_SPACE

# Every AI runs in an empty folder with its tools switched off: it can read the text and answer, nothing else.
ask() {
  cat > ../in || fail NO_SPACE
  case $what in
    claude)
      [ -d "$claude_home" ] || fail NOT_INSTALLED
      claude auth status >/dev/null 2>&1 || fail SIGN_IN
      claude -p --tools "" --mcp-config '{"mcpServers":{}}' --strict-mcp-config --no-session-persistence --setting-sources "" --disable-slash-commands < ../in > ../out 2> ../err ;;
    chatgpt)
      command -v codex > /dev/null || fail NOT_INSTALLED
      codex login status >/dev/null 2>&1 || fail SIGN_IN
      codex exec -c web_search=disabled -c 'mcp_servers={}' --disable multi_agent --disable multi_agent_v2 --disable view_image \
        --disable shell_tool --disable unified_exec --disable apps --disable browser_use --disable computer_use \
        --skip-git-repo-check --ephemeral --ignore-user-config --ignore-rules --sandbox read-only --color never \
        -o ../out - < ../in > /dev/null 2> ../err ;;
    gemini)
      command -v agy > /dev/null || fail NOT_INSTALLED
      agy login --status >/dev/null 2>&1 || fail SIGN_IN
      agy --no-server --sandbox --disable-slash-commands --settings '{"permissions":{"allow":[],"deny":["command(*)","unsandboxed(*)","read_file(*)","write_file(*)","read_url(*)","execute_url(*)","download_url(*)","mcp(*)"]},"allowNonWorkspaceAccess":false}' \
        -p="$(cat ../in)" < /dev/null > ../out 2> ../err ;;
    *) fail BAD_REQUEST ;;
  esac 3>&-
  code=$?
  if [ $code -ne 0 ] || [ ! -s ../out ]; then
    grep -qiE "not logged in|not signed in|log ?in again|/login|unauthorized|401" ../out ../err 2> /dev/null && fail SIGN_IN
    fail NO_ANSWER
  fi
  cat ../out >&3
}

drive() {
  command -v rclone > /dev/null || fail NOT_INSTALLED
  rclone listremotes 2> /dev/null | grep -qx onedrive: || fail SIGN_IN
  rclone --retries 2 "$@" >&3 2> ../err || {
    grep -qiE "token|unauthenticated|invalid_grant|401" ../err && fail SIGN_IN
    fail NO_ANSWER
  }
}

serve() {
  case $request in
    ask) ask ;;
    list) drive lsjson --no-mimetype -- "onedrive:$what" ;;
    index) drive lsjson -R --files-only --fast-list --onedrive-delta --no-mimetype -- "onedrive:" ;;
    get) drive cat -- "onedrive:$what" ;;
    status)
      { [ -d "$claude_home" ] && claude auth status > /dev/null 2>&1 && echo claude
        codex login status > /dev/null 2>&1 && echo chatgpt
        agy login --status > /dev/null 2>&1 && echo gemini
        if command -v rclone > /dev/null; then
          remotes=$(rclone listremotes 2>/dev/null) || fail NO_ANSWER
          grep -qx onedrive: <<< "$remotes" && echo onedrive
        fi
        true; } 3>&- > ../out < /dev/null
      cat ../out >&3 ;;
    *) fail BAD_REQUEST ;;
  esac
}

# Put the tool in its own process group, so closing the app's socket stops the whole command.
set -m
serve <&0 &
worker=$!
trap 'kill -KILL -- "-$worker" ${watcher:+"$watcher"} 2>/dev/null; exit 124' TERM
( if ! IFS= read -r -n 1 <&3; then kill -TERM "$$" 2>/dev/null; fi ) &
watcher=$!
wait "$worker"
code=$?
kill "$watcher" 2>/dev/null
wait "$watcher" 2>/dev/null
exit "$code"
