#!/bin/bash
set -euo pipefail
src="$1"; out="$2"
mkdir -p "$out/classes" "$out/dex"
bt="$ANDROID_HOME/build-tools/35.0.0"
api="$ANDROID_HOME/platforms/android-35/android.jar"
test -f "$api"
javac --release 17 -classpath "$api" -d "$out/classes" "$src/src/dot/qa/offlinetts/VoiceControl.java"
mapfile -t classes < <(find "$out/classes" -name '*.class' -type f | sort)
test "${#classes[@]}" -eq 2
"$bt/d8" --min-api 35 --lib "$api" --output "$out/dex" "${classes[@]}"
"$bt/aapt2" link -I "$api" --manifest "$src/AndroidManifest.xml" -o "$out/base.apk"
(cd "$out/dex"; zip -q "$out/base.apk" classes.dex)
"$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
keytool -genkeypair -keystore "$out/ephemeral.p12" -storetype PKCS12 -storepass localqa123 \
  -alias qafocus -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Disposable Offline Speech QA' 2>/dev/null
"$bt/apksigner" sign --ks "$out/ephemeral.p12" --ks-pass pass:localqa123 --out "$out/synthetic.apk" "$out/aligned.apk"
"$bt/apksigner" verify "$out/synthetic.apk"
