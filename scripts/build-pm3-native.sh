#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PLUGIN_DIR="${PM3_PLUGIN_DIR:-$ROOT/_temp/plugin-crate/tauri-plugin-proxmark3-0.2.9}"
NDK="${NDK_HOME:-/media/claws/6632f294-6f51-4bcc-af3b-341ede92a868/var/tmp/pm5-build/sdk/ndk/27.2.12479018}"
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
OUT_SO="$ROOT/app/src/main/jniLibs/arm64-v8a/libpm3jni.so"
BUILD_CACHE="${PM3_PREBUILT_DIR:-}"

if [ ! -x "$CC" ]; then
  echo "Android NDK clang not found at: $CC" >&2
  exit 1
fi

if [ ! -d "$PLUGIN_DIR/shim" ]; then
  echo "Proxmark3 plugin shim not found at: $PLUGIN_DIR/shim" >&2
  exit 1
fi

if [ -z "$BUILD_CACHE" ]; then
  for candidate in \
    /media/claws/6632f294-6f51-4bcc-af3b-341ede92a868/var/tmp/pm5-build/cargo-target/aarch64-linux-android/debug/build/tauri-plugin-proxmark3/*/out \
    "$ROOT/_temp/pm3-android-build"
  do
    if [ -f "$candidate/libpm3bridge.a" ] && [ -f "$candidate/pm3build/libpm3rrg_rdv4_static.a" ]; then
      BUILD_CACHE="$candidate"
      break
    fi
  done
fi

if [ -z "$BUILD_CACHE" ] || [ ! -f "$BUILD_CACHE/libpm3bridge.a" ]; then
  echo "Building Proxmark3 static archives from $PLUGIN_DIR..."
  WORK="$ROOT/_temp/pm3-android-build"
  PM3BUILD="$WORK/pm3build"
  mkdir -p "$PM3BUILD"
  cmake -S "$PLUGIN_DIR/proxmark3/client" -B "$PM3BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-26 \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_PROJECT_INCLUDE="$PLUGIN_DIR/cmake/pm3x_configure.cmake" \
    -DEMBED_BZIP2=ON \
    -DEMBED_LZ4=ON \
    -DSKIP_PTHREAD=ON \
    -DSKIP_READLINE=ON \
    -DSKIP_QT=ON \
    -DSKIP_BT=ON \
    -DSKIP_GD=ON \
    -DSKIP_WHEREAMI=ON
  cmake --build "$PM3BUILD" --target pm3rrg_rdv4_static -j"$(nproc)"
  "$CC" -c -fPIC -O2 -D_ISOC99_SOURCE -Wno-old-style-declaration \
    -I"$PLUGIN_DIR/shim" \
    -I"$PLUGIN_DIR/proxmark3/common" \
    -I"$PLUGIN_DIR/proxmark3/common_fpga" \
    -I"$PLUGIN_DIR/proxmark3/include" \
    -I"$PLUGIN_DIR/proxmark3/client/src" \
    -I"$PLUGIN_DIR/proxmark3/client/include" \
    -I"$PLUGIN_DIR/proxmark3/common/mbedtls" \
    "$PLUGIN_DIR/shim/pm3_bridge.c" -o "$WORK/pm3_bridge.o"
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar" rcs "$WORK/libpm3bridge.a" "$WORK/pm3_bridge.o"
  BUILD_CACHE="$WORK"
fi

PM3BUILD="$BUILD_CACHE/pm3build"
mkdir -p "$(dirname "$OUT_SO")"

echo "Linking $OUT_SO against $BUILD_CACHE..."
"$CC" -shared -fPIC -O2 -Wl,--gc-sections -Wl,-soname,libpm3jni.so \
  -I"$PLUGIN_DIR/shim" \
  "$ROOT/app/src/main/cpp/pm3_jni.c" \
  "$BUILD_CACHE/libpm3bridge.a" \
  "$PM3BUILD/libpm3rrg_rdv4_static.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_mbedtls.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_cliparser.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_lua.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_tinycbor.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_amiibo.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_reveng.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_hardnested.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_id48.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_mqtt.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_jansson.a" \
  "$PM3BUILD/deps/libpm3rrg_rdv4_whereami.a" \
  "$PM3BUILD/deps/bzip2/src/bzip2/libbz2.a" \
  "$PM3BUILD/deps/lz4/src/lz4/lib/liblz4.a" \
  -lm -lz -llog \
  -o "$OUT_SO"

ls -lh "$OUT_SO"
nm -D "$OUT_SO" | grep "Java_com_rockybukake_proxmarkfield"
