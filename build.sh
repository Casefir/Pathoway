#!/usr/bin/env bash
# Build Pathoway: native payload libs, pre-made mod menus, and Pathoway.apk.
# No Gradle needed (clang + aapt2 + javac + d8 + zipalign + apksigner).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-/opt/android-sdk}"
BT="$SDK/build-tools/37.0.0"
[ -x "$BT/aapt2" ] || BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | tail -1)"
ANDROID_JAR="${ANDROID_JAR:-/home/drake/toolchain/sdk/platforms/android-34/android.jar}"
[ -f "$ANDROID_JAR" ] || ANDROID_JAR="$(ls -d /opt/android-sdk/platforms/android-*/android.jar "$HOME"/toolchain/sdk/platforms/android-*/android.jar 2>/dev/null | tail -1)"
KEYSTORE="app/assets/signing.p12"
KS_PASS="pathoway"
KS_ALIAS="pathoway"

CLANG_FLAGS=(--target=aarch64-linux-android30 -O2 -fPIC -shared -nostdlib
    -fno-stack-protector -fno-unwind-tables -fno-asynchronous-unwind-tables
    -fno-exceptions -fno-rtti -mno-outline-atomics
    -Wl,--build-id=none -Wl,-z,max-page-size=4096)

mkdir -p build/native build/classes build/dex build/stage app/assets/libs mods

echo "[*] Building native payload"
clang "${CLANG_FLAGS[@]}" -o build/native/libpathoway_main.so native/pathoway_main.c
clang "${CLANG_FLAGS[@]}" -o build/native/libpathoway_shield.so native/pathoway_shield.c
clang "${CLANG_FLAGS[@]}" -DPRESET_ID=0 -o build/native/libpathoway_essentials.so native/pathoway_menu.c
clang "${CLANG_FLAGS[@]}" -DPRESET_ID=1 -o build/native/libpathoway_movement.so native/pathoway_menu.c
clang "${CLANG_FLAGS[@]}" -DPRESET_ID=2 -o build/native/libpathoway_party.so native/pathoway_menu.c
clang "${CLANG_FLAGS[@]}" -DPRESET_ID=3 -o build/native/libpathoway_full.so native/pathoway_menu.c

for f in libpathoway_main.so libpathoway_shield.so libpathoway_essentials.so \
         libpathoway_movement.so libpathoway_party.so libpathoway_full.so; do
    cp "build/native/$f" "app/assets/libs/$f"
done
cp build/native/libpathoway_essentials.so mods/libpathoway_essentials.so
cp build/native/libpathoway_movement.so mods/libpathoway_movement.so
cp build/native/libpathoway_party.so mods/libpathoway_party.so
cp build/native/libpathoway_full.so mods/libpathoway_full.so

if [ ! -f "$KEYSTORE" ]; then
    echo "[*] Generating signing key (PKCS12, legacy algorithms for Android compatibility)"
    keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
        -storepass "$KS_PASS" -keypass "$KS_PASS" -alias "$KS_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Pathoway, OU=Casefir, O=Pathoway, C=US" \
        -J-Dkeystore.pkcs12.keyProtectionAlgorithm=PBEWithSHA1AndDESede \
        -J-Dkeystore.pkcs12.certProtectionAlgorithm=PBEWithSHA1AndRC2_40 \
        -J-Dkeystore.pkcs12.macAlgorithm=HmacPBESHA1 >/dev/null 2>&1
fi

echo "[*] Compiling Java"
rm -rf build/classes build/dex build/stage
mkdir -p build/classes build/dex build/stage
javac --release 11 -nowarn -encoding UTF-8 -classpath "$ANDROID_JAR" -d build/classes \
    $(find app/java -name '*.java')

echo "[*] Dexing"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 29 --release --output build/dex \
    $(find build/classes -name '*.class')

echo "[*] Compiling resources"
"$BT/aapt2" compile --dir app/res -o build/res.zip

echo "[*] Linking resources + assets"
"$BT/aapt2" link -o build/stage/base.apk -I "$ANDROID_JAR" \
    --manifest app/AndroidManifest.xml -R build/res.zip -A app/assets \
    --min-sdk-version 29 --target-sdk-version 34 \
    --version-code 1 --version-name 1.0.0 --auto-add-overlay

echo "[*] Packaging"
cp build/stage/base.apk build/unsigned.apk
# Android 10+ needs classes.dex stored uncompressed and 4-byte aligned.
(cd build/dex && zip -0 -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk

echo "[*] Signing Pathoway.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --ks-key-alias "$KS_ALIAS" --v1-signing-enabled true --v2-signing-enabled true \
    --v3-signing-enabled true --out Pathoway.apk build/aligned.apk
"$BT/apksigner" verify --verbose Pathoway.apk | grep -E "Verifies|Verified using v3|Number of signers" || true
ls -l Pathoway.apk build/native/*.so
echo "OK"
