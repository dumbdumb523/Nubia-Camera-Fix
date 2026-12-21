#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

ANDROID_JAR="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-34/android.jar}"
XPOSED_JAR="${XPOSED_JAR:-/root/workspace/xposed-api-82.jar}"
AAPT2="${AAPT2:-aapt2}"
D8_JAR="${D8_JAR:-/root/workspace/r8.jar}"
KEYSTORE="${KEYSTORE:-build/nubiacamerafix.keystore}"
KEY_ALIAS="${KEY_ALIAS:-nubiacamerafix}"
KEY_PASS="${KEY_PASS:-nubiacamerafix}"
OUT="${OUT:-build/NubiaCameraFix-v1.0.apk}"

rm -rf build/gen build/classes build/dex build/res.zip build/base.apk \
    build/unsigned.apk build/aligned.apk
mkdir -p build/gen build/classes build/dex

"$AAPT2" compile --dir res -o build/res.zip
"$AAPT2" link -o build/base.apk -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml --java build/gen \
    -A assets --min-sdk-version 31 --target-sdk-version 34 build/res.zip

find src build/gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$ANDROID_JAR" -classpath "$XPOSED_JAR" \
    -d build/classes @build/sources.txt

(cd build/classes && jar cf ../classes.jar .)
java -cp "$D8_JAR" com.android.tools.r8.D8 \
    --lib "$ANDROID_JAR" --lib "$XPOSED_JAR" \
    --min-api 31 --output build/dex build/classes.jar

cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -r ../unsigned.apk classes.dex)
zipalign -f -p 4 build/unsigned.apk build/aligned.apk

if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KEY_PASS" \
        -keypass "$KEY_PASS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=NubiaCameraFix, OU=DSH, O=Local, L=Local, ST=Local, C=CN"
fi

apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KEY_PASS" \
    --key-pass "pass:$KEY_PASS" --ks-key-alias "$KEY_ALIAS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT" build/aligned.apk

echo "Built: $OUT"
