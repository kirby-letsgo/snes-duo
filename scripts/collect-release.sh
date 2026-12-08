#!/usr/bin/env bash
# Collects a release's files into dist/ (Plan 8):
#   snesduo-<version>.apk                           the APK
#   <pack-id>.zip                                   each bundled pack, exactly as the APK carries it (assets/packs/)
#   snesduo-<version>-mapping.txt                   R8's mapping, to retrace Kotlin crash traces
#   snesduo-<version>-libsnesduo-arm64-v8a.so       the unstripped native library, to symbolize native crashes
#   snesduo-<version>-source.tar.gz                 the complete source with the bsnes submodule (GPL v3
#                                                   corresponding source; GitHub's tag archives leave submodules out)
#   SHA256SUMS.txt
# release.yml runs it; so does a local release (README › Release builds). Run from the repo root, on the tagged
# commit, after assembleRelease: scripts/collect-release.sh <apk> <versionName>
set -euo pipefail

apk="${1:?usage: scripts/collect-release.sh <apk> <versionName>}"
version="${2:?usage: scripts/collect-release.sh <apk> <versionName>}"
mapping=app/build/outputs/mapping/release/mapping.txt
native=app/build/intermediates/merged_native_libs/release/mergeReleaseNativeLibs/out/lib/arm64-v8a/libsnesduo.so
prefix="snesduo-$version"

if [[ -n "$(git status --porcelain --untracked-files=no)" ]]; then
  echo "collect-release: the work tree (or the bsnes submodule) has changes; commit or stash them first" >&2
  exit 1
fi

rm -rf dist
mkdir dist
cp "$apk" "dist/$prefix.apk"
unzip -j -q "$apk" 'assets/packs/*.zip' -d dist
cp "$mapping" "dist/$prefix-mapping.txt"
cp "$native" "dist/$prefix-libsnesduo-arm64-v8a.so"
if tar --version 2> /dev/null | grep -q 'GNU tar'; then
  rename=(--transform "s,^,$prefix/,")
else
  rename=(-s ",^,$prefix/,") # bsdtar (macOS)
fi
git ls-files --recurse-submodules -z | tar -czf "dist/$prefix-source.tar.gz" --null -T - "${rename[@]}"
# The file list is expanded before SHA256SUMS.txt exists, and the sums are written outside dist/, so the file never
# lists itself.
sums="$(mktemp)"
(cd dist && shasum -a 256 -- *) > "$sums"
mv "$sums" dist/SHA256SUMS.txt
chmod 644 dist/SHA256SUMS.txt
ls -l dist
