#!/usr/bin/env bash
# Checks a crash fix before anything is pushed: what it may touch, how big it is, and that it adds a test.
# Usage: crash-guard.sh <base-ref>, from the repository, with the fix committed on HEAD.
set -euo pipefail
# Names are bytes. In a UTF-8 locale, grep takes a name that isn't valid UTF-8 for binary and says
# "binary file matches" on stderr instead of printing it, so a denied file would pass.
export LC_ALL=C
base="$1"

# Code that keeps cameras' passwords, talks to the network, syncs devices, locks the app or writes
# crash reports, everything that builds or runs Vigil, and the instructions and settings the agents
# read (a hook in .claude/ would run in the review job), are only changed with a person looking.
denied='^\.github/|(^|/)(AGENTS|CLAUDE|GEMINI)\.md$|(^|/)\.(claude|cursor|gemini|codex|vscode|devcontainer)(/|$)|(^|/)\.mcp\.json$|^\.cursorrules$|^\.gitmodules$|\.kts$|^gradle/|^gradle\.properties$|^gradlew|^build-logic/|^kotlin-js-store/|\.lock$|^webApp/|^tvApp/|^tools/|^iosApp/|^docs/|^desktopApp/native/|^core/sync/|^core/rtsp/|^feature/sync/|^feature/lock/|AndroidManifest\.xml$|\.plist$|\.entitlements$|\.pro$|/data/(remote|platform|local)/'
sensitive='(secret|keychain|keystore|keyring|credential|password|sync|onvif|rtsp|relay|http|tls|certificate|redact|crash|diagnostic|lock|auth)'

# Unquoted, one name a line, and a rename as both its names: a quoted name slips past the anchors.
files=$(git diff -z --name-only --no-renames "$base"...HEAD | tr '\0\n' '\n?')
[ -n "$files" ] || { echo "The fix changes nothing."; exit 1; }

bad=$(echo "$files" | grep -E "$denied" || true)
bad+=$(echo "$files" | grep -iE "$sensitive" || true)
if [ -n "$bad" ]; then
  echo "The fix touches files that need a person:"; echo "$bad"; exit 1
fi

count=$(echo "$files" | wc -l | tr -d ' ')
lines=$(git diff --numstat --no-renames "$base"...HEAD | awk '{ if ($1 == "-") bin = 1; n += $1 + $2 } END { print (bin ? -1 : n) }')
[ "$lines" -ge 0 ] || { echo "The fix changes a binary file."; exit 1; }
[ "$count" -le 10 ] || { echo "The fix changes $count files; at most 10."; exit 1; }
[ "$lines" -le 300 ] || { echo "The fix changes $lines lines; at most 300."; exit 1; }

echo "$files" | grep -qE '/src/[A-Za-z]*Test/' || { echo "The fix has no test."; exit 1; }
echo "Guard passed: $count files, $lines lines."
