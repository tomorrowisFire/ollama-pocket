#!/usr/bin/env bash
set -euo pipefail
source_dir="$(cd "$(dirname "$0")" && pwd)"
out="$1"; keys="$2"
sdk="${ANDROID_SDK_ROOT:?disposable QA Android SDK required}"
tools="$sdk/build-tools/35.0.0"; lib="$sdk/platforms/android-35/android.jar"
[[ -f "$lib" && -f "$keys" && ! -e "$out" ]]
mkdir -m 700 "$out"; mkdir "$out/classes" "$out/dex"
javac --release 8 -cp "$lib" -d "$out/classes" "$source_dir/LiveStop.java"
jar cf "$out/helper.jar" -C "$out/classes" .
"$tools/d8" --lib "$lib" --min-api 30 --output "$out/dex" "$out/helper.jar"
"$tools/aapt2" link -I "$lib" --manifest "$source_dir/AndroidManifest.xml" -o "$out/unaligned.apk"
(cd "$out/dex"; zip -q -X -0 ../unaligned.apk classes.dex)
"$tools/zipalign" -f 4 "$out/unaligned.apk" "$out/aligned.apk"
"$tools/apksigner" sign --ks "$keys" --ks-pass pass:androidqaonly --key-pass pass:androidqaonly --ks-key-alias synthetic --out "$out/LocalStop-QA.apk" "$out/aligned.apk"
"$tools/apksigner" verify "$out/LocalStop-QA.apk"
"$tools/aapt" dump badging "$out/LocalStop-QA.apk" > "$out/qa-badging.txt"
grep -qF "package: name='dot.qa.onhandstop'" "$out/qa-badging.txt"
if grep -q '^uses-permission' "$out/qa-badging.txt"; then exit 1; fi
sha256sum "$out/LocalStop-QA.apk" | cut -d' ' -f1
