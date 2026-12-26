#!/usr/bin/env bash
# The whole of iMacPad6.apk on Linux: the GPU replayer (Rust), the engine (C, at the commit in engine/COMMIT with
# engine/pad6.patch), then the app. Needs ANDROID_HOME, ANDROID_NDK_HOME (r28c), Rust with the aarch64-linux-android
# target, JDK 17+, cmake, ninja, make, python3 and zip. ENGINE: where the engine is cloned (default ../hamachi-engine).
set -euo pipefail
cd "$(dirname "$0")"
engine=${ENGINE:-$PWD/../hamachi-engine}

CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang \
  cargo rustc --release --target aarch64-linux-android -p hayate-pvg --crate-type staticlib

if [ ! -d "$engine" ]; then
  git clone -b hamachi https://github.com/ushiushim0/hamachi-engine.git "$engine"
  git -C "$engine" checkout "$(cat engine/COMMIT)"
  git -C "$engine" submodule update --init --recursive
  git -C "$engine/android/third_party/libadrenotools/lib/linkernsbypass" apply ../../../linkernsbypass.patch
  git -C "$engine" apply "$PWD/engine/pad6.patch"
fi
make -C "$engine" -f android/Makefile NDK="$ANDROID_NDK_HOME" CMAKE="$(command -v cmake)" B=build/android-app PIC=1 PVG_VK=1 \
  PVG_VK_LIB="$PWD/target/aarch64-linux-android/release/libpvg_vk.a" -j"$(nproc)" hayate-lib

HAYATE_LIB=$engine/build/android-app/libhayate.so android/build-apk.sh
