#!/bin/bash
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/android}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-34/android.jar
KP=${KEY_PASS:-macropro}
rm -rf out && mkdir -p out/res out/gen out/classes out/dex
$BT/aapt2 compile --dir res -o out/res/
$BT/aapt2 link -o out/base.apk -I $AJ --manifest AndroidManifest.xml --java out/gen out/res/*.flat --auto-add-overlay
javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath $AJ:$BT/core-lambda-stubs.jar -classpath $AJ -d out/classes $(find src out/gen -name '*.java') 2>&1 | grep -v "^Note:" || true
ls out/classes/com/chiro/macropro/MainActivity.class >/dev/null
$BT/d8 --release --min-api 30 --lib $AJ --output out/dex $(find out/classes -name '*.class')
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 out/unsigned.apk out/aligned.apk
[ -f key.jks ] || { echo "key.jks 없음"; exit 1; }
$BT/apksigner sign --ks key.jks --ks-pass pass:$KP --key-pass pass:$KP --out out/MacroPRO.apk out/aligned.apk
$BT/apksigner verify out/MacroPRO.apk && ls -la out/MacroPRO.apk
