#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?Set ANDROID_HOME to an SDK with android-35 and build-tools 35.0.0}"
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH"
tools="$sdk/build-tools/35.0.0"
platform="$sdk/platforms/android-35/android.jar"
out="$PWD/build"
mkdir -p "$out"
work=$(mktemp -d "$out/apk.XXXXXXXX")
cleanup() {
    python3 -c 'import shutil, sys; shutil.rmtree(sys.argv[1], ignore_errors=True)' "$work"
}
trap cleanup EXIT

mkdir -p "$work/classes" "$work/dex" "$work/assets"
cp guest/nnwreplace.py guest/setup.sh guest/bliss-live.json guest/bliss-live.cfg "$work/assets/"
"$tools/aapt2" compile --dir app/res -o "$work/res.zip"
"$tools/aapt2" link -I "$platform" --manifest app/AndroidManifest.xml \
    -A "$work/assets" -o "$work/resources.apk" "$work/res.zip"
javac --release 11 -classpath "$platform" -d "$work/classes" app/src/dev/nnwreplace/*.java
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --min-api 33 --lib "$platform" --output "$work/dex" "$work/classes.jar"
jar --update --file "$work/resources.apk" -C "$work/dex" classes.dex
"$tools/zipalign" -p -f 4 "$work/resources.apk" "$work/aligned.apk"
key=${NNW_DEBUG_KEYSTORE:-"$out/debug.keystore"}
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android \
        -alias androiddebugkey -dname 'CN=Android Debug' -keyalg RSA -keysize 2048 -validity 10000
fi
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$work/NNWReplace-debug.apk" "$work/aligned.apk"
"$tools/apksigner" verify "$work/NNWReplace-debug.apk"
mv "$work/NNWReplace-debug.apk" "$out/NNWReplace-debug.apk"
