#!/usr/bin/env bash
set -euxo pipefail
build="$PWD/build/story-split"
mkdir -p "$build"/{classes,dex,results}
tool=$(find "$ANDROID_HOME/build-tools" -maxdepth 1 -mindepth 1 -type d | sort -V | tail -1)
android=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
test=tests/android-story-split
javac --release 8 -cp "$android" -d "$build/classes" "$test/StoryTestActivity.java" \
    extensions/extension/src/main/java/com/feurstagram/extension/StoryVideo{Slicer,Split}.java
jar cf "$build/test.jar" -C "$build/classes" .
"$tool/d8" --lib "$android" --min-api 23 --output "$build/dex" "$build/test.jar"
"$tool/aapt2" link -I "$android" --manifest "$test/AndroidManifest.xml" -o "$build/unsigned.apk"
(cd "$build/dex" && zip -q "$build/unsigned.apk" classes.dex)
"$tool/zipalign" 4 "$build/unsigned.apk" "$build/aligned.apk"
keytool -genkeypair -keystore "$build/debug.jks" -keyalg RSA -keysize 2048 -validity 1 \
    -alias test -dname CN=StoryTest -storepass android -keypass android
"$tool/apksigner" sign --ks "$build/debug.jks" --ks-pass pass:android --out "$build/test.apk" "$build/aligned.apk"
for duration in 59 60 61 120 125; do
    ffmpeg -y -hide_banner -loglevel error -filter_threads 1 -threads 2 \
        -f lavfi -i "testsrc2=size=270x480:rate=12:duration=$duration" \
        -f lavfi -i "sine=frequency=440:duration=$duration" \
        -vf "drawtext=fontfile=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf:text='%{pts\\:hms}':fontsize=24:fontcolor=white:box=1:boxcolor=black:x=(w-tw)/2:y=h-55" \
        -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 84 -bf 2 -c:a aac "$build/input-$duration.mp4"
done
