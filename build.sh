#!/bin/bash
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/android}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-34/android.jar
KP=${KEY_PASS:-macropro}
ABIS=${ABIS:-arm64-v8a}          # 시험용 가상 폰은 ABIS=x86_64
ML=$(ls mlkit/jars/*.jar | tr '\n' ':')
rm -rf out && mkdir -p out/res out/gen out/classes out/dex
$BT/aapt2 compile --dir res -o out/res/
LR=""; for d in mlkit/res/*; do n=$(basename $d); $BT/aapt2 compile --dir $d -o out/lib_$n.zip; LR="$LR out/lib_$n.zip"; done
$BT/aapt2 link -o out/base.apk -I $AJ --manifest AndroidManifest.xml --java out/gen $LR -R $(ls out/res/*.flat | head -1) $(ls out/res/*.flat | tail -n +2 | sed 's/^/-R /') --auto-add-overlay \
  --extra-packages com.google.android.gms.base:com.google.android.gms.common:androidx.core:androidx.coordinatorlayout
javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath $AJ:$BT/core-lambda-stubs.jar -classpath $AJ:$ML -d out/classes $(find src out/gen -name '*.java') 2>&1 | grep -v "^Note:" || true
ls out/classes/com/chiro/macropro/MainActivity.class >/dev/null
$BT/d8 --release --min-api 30 --lib $AJ --output out/dex $(find out/classes -name '*.class') mlkit/jars/*.jar
cp out/base.apk out/unsigned.apk
(cd out/dex && zip -q ../unsigned.apk classes*.dex)
# 글자 인식 모델(압축 안 함)과 엔진
(cd mlkit && zip -q -0 -r ../out/unsigned.apk assets)
rm -rf out/lib && for a in $ABIS; do mkdir -p out/lib/$a && cp mlkit/jni/$a/*.so out/lib/$a/; done
(cd out && zip -q -r unsigned.apk lib)
$BT/zipalign -f -p 4 out/unsigned.apk out/aligned.apk
[ -f key.jks ] || { echo "key.jks 없음"; exit 1; }
$BT/apksigner sign --ks key.jks --ks-pass pass:$KP --key-pass pass:$KP --out out/MacroPRO.apk out/aligned.apk
$BT/apksigner verify out/MacroPRO.apk && ls -la out/MacroPRO.apk
