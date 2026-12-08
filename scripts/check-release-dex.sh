#!/usr/bin/env bash
# Checks that the release APK keeps every name the native code binds (Plan 8):
#  - dex: each `external fun` of NativeCore, NativeScript and NativeRa, under its own class and name; and
#    NativeRa.Listener's onRequest/onEvent/onLog on the interface and on every class that implements it
#    (jni_ra.c looks them up with GetMethodID on the listener's class);
#  - native: lib/arm64-v8a/libsnesduo.so is in the APK and exports
#    Java_com_kirbyletsgo_snesduo_engine_<Class>_<method> for each of those `external fun`s.
# Run from the repo root: scripts/check-release-dex.sh <apk>
# Needs build-tools 35.0.0 (dexdump) and NDK 27.2.12479018 (llvm-nm) under ANDROID_HOME (or ANDROID_SDK_ROOT, or
# the macOS default SDK).
set -euo pipefail
export LC_ALL=C # dexdump prints string constants' raw bytes; awk must not try to decode them

apk="${1:?usage: scripts/check-release-dex.sh <apk>}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
dexdump="$sdk/build-tools/35.0.0/dexdump"
nm="$(ls "$sdk"/ndk/27.2.12479018/toolchains/llvm/prebuilt/*/bin/llvm-nm 2> /dev/null | head -1 || true)"
if [[ ! -x "$dexdump" || -z "$nm" ]]; then
  echo "check-release-dex: needs $dexdump and NDK 27.2.12479018's llvm-nm" >&2
  exit 2
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
unzip -q "$apk" 'classes*.dex' -d "$work"
if ! unzip -q "$apk" 'lib/arm64-v8a/libsnesduo.so' -d "$work"; then
  echo "check-release-dex: lib/arm64-v8a/libsnesduo.so is missing from $apk" >&2
  exit 1
fi

listener='Lcom/kirbyletsgo/snesduo/engine/NativeRa$Listener;'
# From dexdump: "M <class descriptor> <member>" for every method and field, and "I <class descriptor>" for every
# class whose Interfaces list names NativeRa.Listener.
# dexdump's warnings go to a file, shown only if it fails: a failed dump must not pass as "no names found".
for dex in "$work"/classes*.dex; do
  if ! "$dexdump" "$dex" >> "$work/dexdump.txt" 2> "$work/dexdump.err"; then
    echo "check-release-dex: dexdump failed on $(basename "$dex"):" >&2
    cat "$work/dexdump.err" >&2
    exit 2
  fi
done
awk -v q="'" -v listener="$listener" '
  function quoted(s,   a) { a = index(s, q); s = substr(s, a + 1); return substr(s, 1, index(s, q) - 1) }
  /^  Class descriptor/ { cur = quoted($0); inInterfaces = 0; next }
  /^  Interfaces/ { inInterfaces = 1; next }
  /^  [A-Za-z]/ { inInterfaces = 0 }
  inInterfaces && /^    #[0-9]/ { if (quoted($0) == listener) print "I " cur; next }
  /\(in L[^;]*;\)/ { cls = $0; sub(/.*\(in /, "", cls); sub(/\).*/, "", cls); next }
  /^ +name +: / && cls != "" { print "M " cls " " quoted($0) }
' "$work/dexdump.txt" | sort -u > "$work/dex.txt"
"$nm" -D --defined-only "$work/lib/arm64-v8a/libsnesduo.so" | awk '{ print $NF }' | sort -u > "$work/symbols.txt"

missing=0
fail() {
  echo "check-release-dex: $1" >&2
  missing=1
}

engine=engine/src/main/java/com/kirbyletsgo/snesduo/engine
for name in NativeCore NativeScript NativeRa; do
  # || true: with pipefail, a file without matches would otherwise end the script before the message below.
  methods="$(grep -oE 'external fun [A-Za-z0-9]+' "$engine/$name.kt" | awk '{ print $3 }' || true)"
  if [[ -z "$methods" ]]; then
    echo "check-release-dex: no external funs found in $engine/$name.kt" >&2
    exit 2
  fi
  for method in $methods; do
    grep -qxF "M Lcom/kirbyletsgo/snesduo/engine/$name; $method" "$work/dex.txt" || fail "dex lacks $name.$method"
    grep -qxF "Java_com_kirbyletsgo_snesduo_engine_${name}_$method" "$work/symbols.txt" \
      || fail "libsnesduo.so doesn't export Java_com_kirbyletsgo_snesduo_engine_${name}_$method"
  done
done

implementers="$(awk '$1 == "I" { print $2 }' "$work/dex.txt")"
if [[ -z "$implementers" ]]; then fail "no class implements NativeRa.Listener"; fi
for callback in onRequest onEvent onLog; do
  grep -qxF "M $listener $callback" "$work/dex.txt" || fail "NativeRa.Listener lacks $callback"
  for cls in $implementers; do
    grep -qxF "M $cls $callback" "$work/dex.txt" || fail "$cls (implements NativeRa.Listener) lacks $callback"
  done
done

if [[ "$missing" == 0 ]]; then echo "check-release-dex: JNI names kept in $apk (dex and libsnesduo.so)"; fi
exit "$missing"
