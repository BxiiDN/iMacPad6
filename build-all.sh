#!/usr/bin/env bash
# The whole of iMacPad6.apk on Linux: the shader translator (metal2vulkan, at engine/METAL2VULKAN_COMMIT with
# engine/metal2vulkan.patch) and the GPU replayer (Rust), the engine (C, at the commit in engine/COMMIT with
# engine/pad6.patch), then the app. Needs ANDROID_HOME, ANDROID_NDK_HOME (r28c), Rust with the aarch64-linux-android
# target, JDK 17+, cmake, ninja, make, python3 and zip. ENGINE: where the engine is cloned (default ../hamachi-engine).
set -euo pipefail
cd "$(dirname "$0")"
engine=${ENGINE:-$PWD/../hamachi-engine}
shaders=$PWD/../metal2vulkan # Cargo.toml's [patch] names this place

if [ ! -d "$shaders" ]; then # without the validation corpus: 1.5 GB no build needs
  git clone --filter=blob:none --no-checkout -b hamachi https://github.com/ushiushim0/metal2vulkan.git "$shaders"
  git -C "$shaders" sparse-checkout set --no-cone '/*' '!/crates/metal2vulkan-validation/corpus/'
  git -C "$shaders" checkout "$(cat engine/METAL2VULKAN_COMMIT)"
  git -C "$shaders" apply "$PWD/engine/metal2vulkan.patch"
fi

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
