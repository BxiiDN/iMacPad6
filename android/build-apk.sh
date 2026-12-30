#!/usr/bin/env bash
# Builds iMacPad6.apk on Linux with the Android SDK tools only, no Gradle (from Hamachi-emu's build-apk.ps1).
#   ANDROID_HOME       an SDK with build-tools/36.0.0 and platforms/android-36
#   ANDROID_NDK_HOME   the Android NDK r28c
#   HAYATE_LIB         hamachi-engine's libhayate.so, with the Vulkan hook libraries beside it
#   HAYATE_KEYS        where the signing key is kept (made there on the first build; default: ../../imacpad6-keys)
#   HAYATE_DEBUG=1     a debuggable build with the adb debugging intents, else a release build
#   HAYATE_VERSION_CODE / HAYATE_VERSION_NAME
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
repo=$(dirname "$here")
bt=$ANDROID_HOME/build-tools/36.0.0
jar=$ANDROID_HOME/platforms/android-36/android.jar
ndkbin=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
lib=${HAYATE_LIB:-$repo/../hamachi-engine/build/android-app/libhayate.so}
out=$repo/build/android-apk
code=${HAYATE_VERSION_CODE:-13}
name=${HAYATE_VERSION_NAME:-1.4.6-pad6}
app_id=app.imacpad6.pipa

rm -rf "$out"
mkdir -p "$out"/{gen,classes,dex,apk/lib/arm64-v8a}

# All five are needed: without the shim and the hooks no Turnip driver loads, and the Pad 6 shows a black screen.
for l in libhayate.so libhook_impl.so libmain_hook.so libfile_redirect_hook.so libhayate_vk_shim.so; do
  "$ndkbin/llvm-strip" --strip-all -o "$out/apk/lib/arm64-v8a/$l" "$(dirname "$lib")/$l"
done

manifest=$here/AndroidManifest.xml
if [ -z "${HAYATE_DEBUG:-}" ]; then
  # Not debuggable; the Mac's activity started only from inside the app, without the adb debugging intents.
  python3 - "$manifest" "$out/AndroidManifest.xml" <<'P'
import re, sys
m = open(sys.argv[1], encoding='utf-8').read()
m = m.replace('android:debuggable="true"', 'android:debuggable="false"')
m = re.sub(r'(android:name="\.MainActivity"\s+)android:exported="true"', r'\1android:exported="false"', m)
m = re.sub(r'\s*<!-- Debugging: keys[^>]*-->\s*<intent-filter>\s*<action android:name="dev\.hayate\.android\.KEY" />.*?</intent-filter>', '', m, flags=re.S)
if 'debuggable="true"' in m or 'dev.hayate.android.KEY' in m or m.count('exported="true"') != 1:
    sys.exit('release manifest: debugging left in')
open(sys.argv[2], 'w', encoding='utf-8').write(m)
P
  manifest=$out/AndroidManifest.xml
fi

"$bt/aapt2" compile --dir "$here/res" -o "$out/res.zip"
# The Java package (and the engine's JNI names) stay dev.hayate.android; the installed app has its own id.
"$bt/aapt2" link -o "$out/unsigned.apk" -I "$jar" --manifest "$manifest" --java "$out/gen" \
  --rename-manifest-package "$app_id" --min-sdk-version 33 --target-sdk-version 34 \
  --version-code "$code" --version-name "$name" "$out/res.zip"

find "$here/src" "$out/gen" -name '*.java' > "$out/sources.txt"
javac -encoding UTF-8 --release 11 -Xlint:-options -classpath "$jar" -d "$out/classes" @"$out/sources.txt"
find "$out/classes" -name '*.class' > "$out/classes.txt"
"$bt/d8" --release --min-api 33 --lib "$jar" --output "$out/dex" @"$out/classes.txt"

cp "$out/dex/classes.dex" "$out/apk/"
(cd "$out/apk" && zip -q -0 "$out/unsigned.apk" classes.dex && zip -q -r "$out/unsigned.apk" lib)
"$bt/zipalign" -f -p 4 "$out/unsigned.apk" "$out/aligned.apk"

keys=${HAYATE_KEYS:-$repo/../imacpad6-keys}
if [ ! -f "$keys/imacpad6.keystore" ]; then
  (umask 077; mkdir -p "$keys"; head -c 24 /dev/urandom | base64 | tr -d '\n' > "$keys/keystore.pass")
  keytool -genkeypair -keystore "$keys/imacpad6.keystore" -storepass:file "$keys/keystore.pass" -alias imacpad6 \
    -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA -validity 9000 -dname 'CN=iMacPad6'
fi
"$bt/apksigner" sign --ks "$keys/imacpad6.keystore" --ks-pass "file:$keys/keystore.pass" --min-sdk-version 33 \
  --out "$out/iMacPad6.apk" "$out/aligned.apk"
"$bt/apksigner" verify --min-sdk-version 33 "$out/iMacPad6.apk"
ls -l "$out/iMacPad6.apk"
