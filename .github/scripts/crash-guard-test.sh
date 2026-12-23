#!/usr/bin/env bash
# Runs crash-guard.sh on small scratch repositories: what it must refuse and what it must let through.
# Usage: crash-guard-test.sh [guard], the one beside this script by default.
set -euo pipefail
guard=${1:-$(dirname "$0")/crash-guard.sh}
guard=$(cd "$(dirname "$guard")" && pwd)/$(basename "$guard")

# The guard's commits only, whoever runs this and however their git is set up. A hook exports
# GIT_DIR, and with it every repository below would be the caller's.
# shellcheck disable=SC2046
unset $(git rev-parse --local-env-vars)
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
# The guard runs in a UTF-8 locale, as on CI's runner, whatever the caller's: in the C locale a guard
# that stopped setting its own would still pass. macOS has en_US.UTF-8 but no C.UTF-8.
utf8=$(locale -a | grep -ixm1 -e 'C.utf8' -e 'C.UTF-8' -e 'en_US.UTF-8' -e 'en_US.utf8' || true)
[ -n "$utf8" ] || { echo "No UTF-8 locale to run the guard in."; exit 1; }
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
failed=0

# A repository whose base commit has .claude/settings.json, unless $4 says to leave it out. The
# fix adds a test, and $3 stages the rest: by hand, as a name the file system can't hold is only
# in the index.
check() {
  local expected=$1 name=$2 change=$3 base=${4:-settings} repo
  repo=$(mktemp -d "$scratch/repo.XXXXXX")
  (
    cd "$repo"
    git init -q
    mkdir -p feature/a/src/main feature/a/src/commonTest/kotlin
    if [ "$base" = settings ]; then mkdir .claude && echo '{}' > .claude/settings.json; fi
    git add -A && git commit -q --allow-empty -m base
    echo test > feature/a/src/commonTest/kotlin/ATest.kt
    git add -A
    eval "$change"
    git commit -q -m fix
  )
  if (cd "$repo" && LC_ALL=$utf8 bash "$guard" HEAD~1 > /dev/null 2>&1); then actual=pass; else actual=refuse; fi
  if [ "$actual" = "$expected" ]; then
    echo "ok: $name"
  else
    echo "FAILED: $name: expected $expected, got $actual"
    failed=1
  fi
}

check refuse 'a symlink named .claude' 'ln -s feature .claude && git add .claude' none
check refuse 'a symlink named sub/.claude' 'mkdir sub && ln -s ../feature sub/.claude && git add sub'
check refuse 'a file in .claude/' 'echo "{ }" > .claude/settings.json && git add .claude'
check refuse 'a rename out of .claude/' 'git mv .claude/settings.json feature/a/src/main/settings.json'
# Git keeps names as bytes; in a UTF-8 locale grep would take this one for binary.
check refuse 'a name that is not UTF-8' \
  'git update-index --add --cacheinfo "100644,$(echo x | git hash-object -w --stdin),core/sync/$(printf "\377").kt"'
check pass 'a file named .claude.md' 'echo notes > feature/a/src/main/.claude.md && git add feature'
check pass 'a plain fix with a test' 'echo "fun a() = 1" > feature/a/src/main/A.kt && git add feature'

exit "$failed"
