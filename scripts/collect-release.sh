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
# The source tarball is reproducible with GNU tar (CI's ubuntu runner; `gtar` from Homebrew on macOS): entries sorted
# by name, every mtime set to the tagged commit's date (or SOURCE_DATE_EPOCH), owner root, and gzip without a name
# or timestamp. bsdtar (macOS's own tar) has no --sort or --mtime, so a release collected with it isn't byte-identical.
mtime="${SOURCE_DATE_EPOCH:-$(git log -1 --format=%ct HEAD)}"
if tar --version 2> /dev/null | grep -q 'GNU tar'; then
  tar=tar
elif command -v gtar > /dev/null; then
  tar=gtar
else
  tar=""
fi
if [[ -n "$tar" ]]; then
  flags=(--transform "s,^,$prefix/," --sort=name --mtime="@$mtime" --owner=0 --group=0 --numeric-owner)
else
  tar=tar # bsdtar
  flags=(-s ",^,$prefix/," --uid 0 --gid 0 --numeric-owner)
  echo "collect-release: no GNU tar; the source tarball won't be reproducible" >&2
fi
git ls-files --recurse-submodules -z | "$tar" -cf - --null -T - "${flags[@]}" | gzip -n -9 > "dist/$prefix-source.tar.gz"
# The file list is expanded before SHA256SUMS.txt exists, and the sums are written outside dist/, so the file never
# lists itself.
sums="$(mktemp)"
(cd dist && shasum -a 256 -- *) > "$sums"
mv "$sums" dist/SHA256SUMS.txt
chmod 644 dist/SHA256SUMS.txt
ls -l dist
