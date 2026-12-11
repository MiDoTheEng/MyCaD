#!/usr/bin/env bash
# Cross-compiles LibreDWG's dwg2dxf and dxf2dwg for Android and installs them as
# app/src/main/jniLibs/<abi>/libdwg2dxf.so and libdxf2dwg.so (an executable packaged like a library so Android
# extracts it to the app's native library folder, where it may be executed).
# LibreDWG is GPL-3.0-or-later: https://www.gnu.org/software/libredwg/
set -euo pipefail

VERSION="${LIBREDWG_VERSION:-0.13.3}"
API=29
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
[ -n "$NDK" ] || { echo "Android NDK not found"; exit 1; }
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${WORK:-$ROOT/build-native}"
OUT="$ROOT/native-out"
mkdir -p "$WORK" "$OUT"

cd "$WORK"
if [ ! -d "libredwg-$VERSION" ]; then
  curl -sSL -o libredwg.tar.xz "https://github.com/LibreDWG/libredwg/releases/download/$VERSION/libredwg-$VERSION.tar.xz"
  tar xf libredwg.tar.xz
  # MyCaD fix: TEXT dataflags were inverted in DXF import (rotation/width lost in DWG)
  (cd "libredwg-$VERSION" && patch -p1 < "$ROOT/scripts/libredwg-text-dataflags.patch")
fi

build_abi() {
  local abi="$1" triple="$2" cc="$3"
  local dir="$WORK/build-$abi"
  rm -rf "$dir"; mkdir -p "$dir"; cd "$dir"     # out-of-tree build keeps the source timestamps intact
  export CC="$TC/bin/$cc" AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" STRIP="$TC/bin/llvm-strip"
  export CFLAGS="-O2 -fPIE" LDFLAGS="-pie"
  "$WORK/libredwg-$VERSION/configure" --host="$triple" --disable-shared --enable-static --disable-bindings \
      --disable-python --disable-dependency-tracking --enable-release --disable-json --disable-werror --disable-Werror --enable-compile-warnings=no -q \
      || { cat config.log | tail -80; exit 1; }
  make -j"$(nproc)" -C src >/dev/null
  make -j"$(nproc)" -C programs dwg2dxf dxf2dwg >/dev/null
  mkdir -p "$OUT/$abi"
  "$STRIP" -o "$OUT/$abi/libdwg2dxf.so" programs/dwg2dxf
  "$STRIP" -o "$OUT/$abi/libdxf2dwg.so" programs/dxf2dwg
  ls -la "$OUT/$abi/"
  cd "$WORK"
}

build_abi arm64-v8a  aarch64-linux-android    "aarch64-linux-android$API-clang"
build_abi armeabi-v7a armv7a-linux-androideabi "armv7a-linux-androideabi$API-clang"
echo "$VERSION" > "$OUT/VERSION"
