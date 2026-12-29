#!/bin/bash
# Builds build/Tasks.apk from ../index.html.
# Needs ANDROID_HOME (platforms;android-35, build-tools;35.0.0) and KEYSTORE + KEY_PASS (the signing key, kept out of this repo).
set -euo pipefail
cd "$(dirname "$0")"
BT="$ANDROID_HOME/build-tools/35.0.0"; JAR="$ANDROID_HOME/platforms/android-35/android.jar"
rm -rf build; mkdir -p build/{assets,gen,classes}
cp ../index.html ../icon.svg ../icon-180.png build/assets/
cp ../icon-192.png res/mipmap-xxxhdpi/icon.png
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -A build/assets --java build/gen -o build/raw.apk build/res.zip
javac -nowarn --release 11 -cp "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 24 --lib "$JAR" --output build $(find build/classes -name '*.class')
(cd build && zip -qj raw.apk classes.dex)
"$BT/zipalign" -f -P 16 4 build/raw.apk build/Tasks.apk
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEY_PASS build/Tasks.apk
"$BT/apksigner" verify --min-sdk-version 24 build/Tasks.apk && ls -l build/Tasks.apk
