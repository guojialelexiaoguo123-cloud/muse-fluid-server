#!/usr/bin/env bash
# 手工构建（aapt2 + javac + d8 + apksigner），纯 Java 无第三方库。
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-sdk}"
BT="$SDK/build-tools/37.0.0"
JAR="$SDK/platforms/android-37/android.jar"
JDK="${JAVA_HOME:-$HOME/workspace/tools/jdk17}"
export PATH="$JDK/bin:$PATH"
OUT=build; rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" -I "$JAR" --manifest AndroidManifest.xml \
  --java "$OUT/gen" "$OUT/res.zip"
find src "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -classpath "$JAR" -d "$OUT/classes" @"$OUT/sources.txt"
"$BT/d8" --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
cd "$OUT" && zip -q app-unsigned.apk dex/classes.dex && cd ..
"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
if [ -f release.keystore ]; then
  "$BT/apksigner" sign --ks release.keystore --ks-pass pass:"${KEYSTORE_PASS:-musefluid2026}" \
    --ks-key-alias muse-fluid-server --key-pass pass:"${KEYSTORE_PASS:-musefluid2026}" \
    --out "$OUT/muse-fluid-server.apk" "$OUT/app-aligned.apk"
  "$BT/apksigner" verify --print-certs "$OUT/muse-fluid-server.apk" | head -3
  echo "APK: $OUT/muse-fluid-server.apk"
else
  echo "无 release.keystore，仅生成未签名 $OUT/app-aligned.apk"
fi
