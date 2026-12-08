#!/usr/bin/env bash
# Tests scripts/release-version.sh (Plan 8). Run from anywhere: scripts/release-version-test.sh
set -euo pipefail

script="$(dirname "$0")/release-version.sh"
fail=0

expect() { # <tag> <expected output, lines joined by spaces>
  local got
  got="$("$script" "$1" 2>&1 | tr '\n' ' ' | sed 's/ $//')" || true
  if [[ "$got" != "$2" ]]; then
    echo "FAIL $1: got '$got', want '$2'"
    fail=1
  fi
}

reject() { # <tag>
  if "$script" "$1" > /dev/null 2>&1; then
    echo "FAIL $1: accepted"
    fail=1
  fi
}

expect v1.0.0 "name=1.0.0 code=1000099 prerelease=false"
expect v1.0.0-rc.1 "name=1.0.0-rc.1 code=1000001 prerelease=true"
expect v1.0.0-rc.98 "name=1.0.0-rc.98 code=1000098 prerelease=true"
expect v1.2.3 "name=1.2.3 code=1020399 prerelease=false"
expect v0.9.0 "name=0.9.0 code=90099 prerelease=false"
expect v2000.99.99 "name=2000.99.99 code=2000999999 prerelease=false"
reject ""
reject 1.0.0
reject v1.0
reject v1.0.0.0
reject v01.0.0
reject v1.100.0
reject v2001.0.0
reject v1.0.0-rc.0
reject v1.0.0-rc.99
reject v1.0.0-beta
reject "v1.0.0 "

if [[ "$fail" == 0 ]]; then echo "release-version: all cases pass"; fi
exit "$fail"
