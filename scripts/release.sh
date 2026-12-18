#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ $# -gt 1 || (${1:-} != "" && ${1:-} != --yes) ]]; then
  echo "Usage: scripts/release.sh [--yes]" >&2
  exit 2
fi

version=$(sed -nE 's/^[[:space:]]*versionName = "([0-9]+(\.[0-9]+)+)"[[:space:]]*$/\1/p' app/build.gradle.kts)
[[ "$version" =~ ^[0-9]+(\.[0-9]+)+$ ]] || { echo "Couldn't read versionName." >&2; exit 1; }
tag="v$version"
notes="docs/releases/$version.md"
repo="Tariq-Anjum/QUASAR"
branch=$(git branch --show-current)

if [[ ${1:-} != --yes ]]; then
  printf 'Would check for a clean tree and a signed release build, then build QUASAR.apk, write SHA256SUMS, push %s and %s to %s, and publish using %s.\n' "${branch:-the current branch}" "$tag" "$repo" "$notes"
  exit
fi

fail() { printf '%s\n' "$1" >&2; exit 1; }
[[ -z $(git status --porcelain --untracked-files=normal) ]] || fail "Commit or put aside your changes first."
[[ -n "$branch" ]] || fail "Check out the branch to publish first."
[[ -s "$notes" ]] || fail "Add release notes in $notes first."
remote=$(git remote get-url --push origin)
case "$remote" in
  https://github.com/Tariq-Anjum/QUASAR|https://github.com/Tariq-Anjum/QUASAR.git|git@github.com:Tariq-Anjum/QUASAR.git) ;;
  *) fail "The origin push address isn't Tariq-Anjum/QUASAR." ;;
esac
command -v gh >/dev/null || fail "Install and sign in to GitHub CLI first."

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" && -f local.properties ]]; then
  sdk=$(sed -n 's/^sdk\.dir=//p' local.properties)
fi
[[ -n "$sdk" && -d "$sdk/build-tools" ]] || fail "Set ANDROID_HOME to the Android SDK."
signer=$(find "$sdk/build-tools" -mindepth 2 -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)
[[ -x "$signer" ]] || fail "Install Android Build Tools first."

head=$(git rev-parse HEAD)
existing=$(git rev-parse -q --verify "refs/tags/$tag^{commit}" || true)
[[ -z "$existing" || "$existing" == "$head" ]] || fail "$tag already points to another commit."
./gradlew assembleRelease

build=app/build/outputs/apk/release
metadata="$build/output-metadata.json"
[[ -f "$metadata" ]] || fail "The build did not produce an APK."
output=$(sed -nE 's/^[[:space:]]*"outputFile":[[:space:]]*"([^"]+)".*$/\1/p' "$metadata")
[[ "$output" == "app-release.apk" ]] || fail "The release build is unsigned."
apk="$build/$output"
[[ -f "$apk" ]] && "$signer" verify "$apk" || fail "The release is unsigned or has a bad signature."
[[ "$(git rev-parse HEAD)" == "$head" && -z $(git status --porcelain --untracked-files=normal) ]] ||
  fail "The checkout changed during the build."

out=app/build/publish
mkdir -p "$out"
cp "$apk" "$out/QUASAR.apk"
(cd "$out" && sha256sum QUASAR.apk > SHA256SUMS)
if [[ -z "$existing" ]]; then
  git tag "$tag" "$head"
fi
git push --atomic origin "$head:refs/heads/$branch" "refs/tags/$tag"
gh release create "$tag" "$out/QUASAR.apk" "$out/SHA256SUMS" --repo "$repo" --verify-tag --title "QUASAR $version" --notes-file "$notes"
