#!/usr/bin/env bash
set -euo pipefail
build=build/story-split
pkg=com.feurstagram.storytest
trap 'adb logcat -d -s StorySplitTest FeurstagramStorySplit MediaCodec AndroidRuntime > "$build/results/logcat.txt"' EXIT
adb install -r "$build/test.apk"
adb shell pm clear "$pkg"
adb shell run-as "$pkg" mkdir -p files
for duration in 59 60 61 120 125; do
    adb push "$build/input-$duration.mp4" "/data/local/tmp/input-$duration.mp4"
    adb shell run-as "$pkg" cp "/data/local/tmp/input-$duration.mp4" "files/input-$duration.mp4"
done
adb shell am start -n "$pkg/com.feurstagram.extension.StoryTestActivity"
for attempt in $(seq 1 100); do
    if [ ! -e "$build/recording" ] && adb logcat -d -s StorySplitTest:I | grep 'UI test ready' >/dev/null; then
        touch "$build/recording"
        adb shell screenrecord --size 540x960 --bit-rate 1800000 --time-limit 55 /data/local/tmp/story-test.mp4 &
        recorder=$!
    fi
    if adb shell run-as "$pkg" test -e files/PASS; then break; fi
    if adb logcat -d -s StorySplitTest:E FeurstagramStorySplit:W | grep -E 'FAIL|Could not split' >/dev/null; then exit 1; fi
    sleep 4
done
adb shell run-as "$pkg" test -e files/PASS
for duration in 61 120 125; do
    for part in $(seq 1 "$(((duration + 59) / 60))"); do
        clip="$build/results/${duration}s-part$part.mp4"
        adb exec-out run-as "$pkg" cat "files/$duration/story-$part.mp4" > "$clip"
        expected=$((duration - (part - 1) * 60))
        if [ "$expected" -gt 60 ]; then expected=60; fi
        ffprobe -v error -show_streams -show_format -of json "$clip" | python3 -c '
import json, sys
report = json.load(sys.stdin)
want = int(sys.argv[1])
got = float(report["format"]["duration"])
assert abs(got - want) <= 0.025, (got, want)
assert {s["codec_type"] for s in report["streams"]} == {"audio", "video"}
print(f"{sys.argv[2]}: {got:.3f} s, video and audio")
' "$expected" "$clip" | tee -a "$build/results/durations.txt"
    done
done

if [ -n "${recorder:-}" ]; then
    adb shell pkill -INT screenrecord || true
    wait "$recorder" || true
    adb pull /data/local/tmp/story-test.mp4 "$build/results/story-test-screen.mp4"
fi
