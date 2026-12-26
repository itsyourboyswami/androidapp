#!/bin/bash
# Builds RGBMix.apk. Needs: aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 default-jdk (Ubuntu packages).
set -eo pipefail; cd "$(dirname "$0")"; J=/usr/lib/android-sdk/platforms/android-23/android.jar; B=$(mktemp -d); unset _JAVA_OPTIONS JAVA_TOOL_OPTIONS
PASS=${RGBMIX_KEY_PASS:?Set RGBMIX_KEY_PASS to the password of test.keystore first}
mkdir $B/classes; javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $J -sourcepath app/stubs -d $B/classes app/src/com/pankajkc/rgbmix/*.java; rm -rf $B/classes/android
dalvik-exchange --dex --min-sdk-version=24 --output=$B/classes.dex $B/classes
aapt package -f -M app/AndroidManifest.xml -S app/res -A app/assets -I $J -0 arsc -F $B/a.apk
python3 legacy.py $B/a.apk
mkdir $B/z; cp -r app/lib $B/z/lib; cp $B/classes.dex $B/z/; (cd $B/z; zip -q -r -9 $B/a.apk classes.dex lib)
zipalign -f 4 $B/a.apk $B/b.apk
[ -f test.keystore ] || keytool -genkeypair -keystore test.keystore -storepass "$PASS" -alias rgbmix -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=RGBMix test"
apksigner sign --ks test.keystore --ks-pass pass:"$PASS" --out RGBMix.apk $B/b.apk; rm -rf $B RGBMix.apk.idsig; ls -l RGBMix.apk
