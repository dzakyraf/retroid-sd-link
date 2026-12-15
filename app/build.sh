#!/bin/bash
# Builds app/build/RetroidSDLink.apk with plain javac + aapt2 + d8 (no Gradle). Needs the Android SDK.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
JAR=$SDK/platforms/android-34/android.jar

rm -rf build && mkdir -p build/classes build/assets build/gen
cp ../device_files/*.sh build/assets/   # the app installs these onto the device itself
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk --manifest AndroidManifest.xml -I "$JAR" -A build/assets \
  --min-sdk-version 29 --target-sdk-version 33 --java build/gen build/res.zip
javac --release 8 -Xlint:-options -cp "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --lib "$JAR" --min-api 29 --output build $(find build/classes -name '*.class')
(cd build && zip -q unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias retroidlink -dname "CN=RetroidLink" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --out build/RetroidSDLink.apk build/aligned.apk
echo "built app/build/RetroidSDLink.apk"
