#!/bin/bash
# Builds Turnip (Mesa, MIT) from source and packs it as a driver package of upstream's form (port/platform/gpu_driver.h):
# build.sh WORK_DIR [MESA_COMMIT|newest]. Needs git, meson, ninja, bison, flex, python with mako, pyyaml and packaging, and the
# Android NDK. The package ends up in WORK_DIR/package/thor-turnip.zip; Gradle takes it with -PthorTurnip=WORK_DIR/package.
set -e
MESA=${2:-f34bb012bd20e01836fad006dc0ae587c132ece9}   # main, 24 December 2026, 27.0.0-devel
W=$(realpath "$1")
SDK=${ANDROID_HOME:-$HOME/android/sdk}; NDK=${ANDROID_NDK_HOME:-$SDK/ndk/28.2.13676358}
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin; S=$W/src/mesa
mkdir -p "$W/src"
[ -d "$S/.git" ] || { git init -q "$S"; git -C "$S" remote add origin https://gitlab.freedesktop.org/mesa/mesa.git; }
if [ "$MESA" = newest ]; then git -C "$S" fetch -q --depth 1 origin HEAD; git -C "$S" checkout -q FETCH_HEAD
elif [ "$(git -C "$S" rev-parse -q --verify HEAD)" != "$MESA" ]; then
  git -C "$S" fetch -q --depth 1 origin "$MESA"; git -C "$S" checkout -q "$MESA"; fi
cat > "$W/cross.txt" <<C
[binaries]
ar = '$BIN/llvm-ar'
c = ['$BIN/aarch64-linux-android33-clang']
cpp = ['$BIN/aarch64-linux-android33-clang++', '-fno-exceptions', '-fno-unwind-tables', '-fno-asynchronous-unwind-tables', '--start-no-unused-arguments', '-static-libstdc++', '--end-no-unused-arguments']
c_ld = 'lld'
cpp_ld = 'lld'
strip = '$BIN/llvm-strip'
pkg-config = '/bin/false'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
C
[ -f "$W/build/build.ninja" ] || meson setup "$W/build" "$S" --cross-file "$W/cross.txt" --buildtype release \
  -Dplatforms=android -Dplatform-sdk-version=33 -Dandroid-stub=true -Dgallium-drivers= -Dvulkan-drivers=freedreno \
  -Dfreedreno-kmds=kgsl -Degl=disabled -Dglx=disabled -Dgbm=disabled -Dopengl=false -Dllvm=disabled -Dzstd=disabled \
  -Dandroid-libbacktrace=disabled -Db_lto=false
ninja -C "$W/build" src/freedreno/vulkan/libvulkan_freedreno.so
"$(dirname "$(realpath "$0")")/pack.py" "$W/build/src/freedreno/vulkan/libvulkan_freedreno.so" "$BIN/llvm-strip" "$S" "$W/package"
