# Building iMacPad6

`./build-all.sh` builds everything on Linux, without Gradle, and leaves `build/android-apk/iMacPad6.apk`.

| Part | Built from | Output |
| --- | --- | --- |
| GPU replayer (`hayate-pvg`, Metal → Vulkan) | `crates/` plus [metal2vulkan's `hamachi` branch](https://github.com/ushiushim0/metal2vulkan/tree/hamachi), at the commit in `engine/METAL2VULKAN_COMMIT`, with `engine/metal2vulkan.patch` (in `../metal2vulkan`) | `libpvg_vk.a` |
| Engine (JIT, devices, installer) | [hamachi-engine](https://github.com/ushiushim0/hamachi-engine/tree/hamachi) at the commit in `engine/COMMIT`, with `engine/pad6.patch` | `libhayate.so` + Vulkan driver hooks |
| App (Java, resources) | `android/`, by `android/build-apk.sh` | `iMacPad6.apk` |

## Tools

- `ANDROID_NDK_HOME`: Android NDK r28c
- `ANDROID_HOME`: an Android SDK with build-tools 36.0.0 and platforms/android-36
- Rust with `rustup target add aarch64-linux-android`
- JDK 17 or later, cmake, ninja, make, python3, zip

## Signing

The first build makes a key in `HAYATE_KEYS` (default: `imacpad6-keys` beside the repository). Keep it: Android only updates an
installed app with an APK signed by the same key. For GitHub Actions, put the keystore (base64) and its password in the
repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASS`.

`HAYATE_DEBUG=1` makes a debuggable build with the adb debugging intents.

## Changing the engine

Edit the clone (`../hamachi-engine`), then: `git -C ../hamachi-engine diff --ignore-submodules=all > engine/pad6.patch`.
Its tests for the patch are `lack_*` in `tests/jit_programs.S`.

## Notes

- The app is installed as `app.imacpad6.pipa`; its code and libraries keep the original's names (`dev.hayate.android`, Hayate).
- Nothing of Apple's is in the repository or the APK: the app downloads macOS and the boot ROM from
  Apple on the phone. Do not commit restore images, firmware, or shaders dumped from a guest
  (`.gitignore` lists them).
