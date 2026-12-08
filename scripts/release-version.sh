#!/usr/bin/env bash
# Turns a release tag into the app's version (Plan 8) and prints it as GitHub Actions outputs:
#   name=<versionName>  code=<versionCode>  prerelease=<true|false>
# vX.Y.Z      -> X.Y.Z,      code X*1000000 + Y*10000 + Z*100 + 99
# vX.Y.Z-rc.N -> X.Y.Z-rc.N, code X*1000000 + Y*10000 + Z*100 + N   (N 1..98)
# so a release candidate sorts below its release and every later version above both. X <= 2000, Y and Z <= 99.
set -euo pipefail

tag="${1:-}"
pattern='^v(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)(-rc\.([1-9][0-9]?))?$'
if [[ ! "$tag" =~ $pattern ]]; then
  echo "release-version: '$tag' is not vX.Y.Z or vX.Y.Z-rc.N" >&2
  exit 1
fi
major="${BASH_REMATCH[1]}"
minor="${BASH_REMATCH[2]}"
patch="${BASH_REMATCH[3]}"
rc="${BASH_REMATCH[5]}"
if ((major > 2000)) || [[ "$rc" == "99" ]]; then
  echo "release-version: '$tag' is out of range (X <= 2000, N <= 98)" >&2
  exit 1
fi

base=$((major * 1000000 + minor * 10000 + patch * 100))
if [[ -n "$rc" ]]; then
  echo "name=$major.$minor.$patch-rc.$rc"
  echo "code=$((base + rc))"
  echo "prerelease=true"
else
  echo "name=$major.$minor.$patch"
  echo "code=$((base + 99))"
  echo "prerelease=false"
fi
