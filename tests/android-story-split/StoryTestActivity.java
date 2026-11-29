package com.feurstagram.extension;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.File;
import java.io.FileWriter;
import java.util.Collections;
import java.util.List;

public final class StoryTestActivity extends Activity {
    private TextView status;
    private LinearLayout layout;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(this);
        status.setText("Running FeurStagram story clip tests");
        status.setTextSize(24);
        status.setPadding(24, 24, 24, 24);
        layout.addView(status);
        setContentView(layout);
        new Thread(() -> {
            try {
                for (int duration : new int[]{59, 60, 61, 120}) {
                    File input = new File(getFilesDir(), "input-" + duration + ".mp4");
                    File output = new File(getFilesDir(), Integer.toString(duration));
                    if (!output.mkdir()) throw new IllegalStateException(output.toString());
                    List<File> clips = StoryVideoSlicer.split(this, Uri.fromFile(input), output);
                    int expected = duration <= 60 ? 0 : (duration + 59) / 60;
                    if (clips.size() != expected) throw new AssertionError(clips.size() + " != " + expected);
                    Log.i("StorySplitTest", duration + " seconds -> " + clips.size() + " clips");
                }
                runOnUiThread(() -> {
                    Uri shortVideo = Uri.fromFile(new File(getFilesDir(), "input-59.mp4"));
                    // Simulate an importer that overestimated the duration.
                    if (!StoryVideoSplit.start(this, shortVideo, 61000, this, Collections.singletonList(shortVideo))) {
                        Log.e("StorySplitTest", "FAIL: overestimated selection did not start");
                    }
                });
            } catch (Throwable failure) {
                Log.e("StorySplitTest", "FAIL", failure);
            }
        }).start();
    }

    public void feurstagramOpenStoryClips(List<StoryVideoSplit.Clip> clips, List<?> original) {
        try {
            if (!original.isEmpty()) {
                if (!clips.isEmpty()) throw new AssertionError("Short source should use the original selection");
                if (StoryVideoSplit.start(this, (Uri) original.get(0), 61000, this, original)) {
                    throw new AssertionError("Original selection re-entered the splitter");
                }
                Log.i("StorySplitTest", "Original importer fallback did not re-enter the splitter");
                status.setText("FeurStagram story split test\nSource video: 125 seconds");
                Log.i("StorySplitTest", "UI test ready");
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    Uri input = Uri.fromFile(new File(getFilesDir(), "input-125.mp4"));
                    if (!StoryVideoSplit.start(this, input, 125000, this, Collections.emptyList())) {
                        Log.e("StorySplitTest", "FAIL: story splitter did not start");
                    }
                }, 5000);
                return;
            }
            if (clips.size() != 3) throw new AssertionError("125 seconds produced " + clips.size() + " clips");
            File output = new File(getFilesDir(), "125");
            if (!output.mkdir()) throw new IllegalStateException(output.toString());
            for (StoryVideoSplit.Clip clip : clips) {
                if (!clip.file.renameTo(new File(output, clip.file.getName()))) {
                    throw new IllegalStateException(clip.file.toString());
                }
            }
            Log.i("StorySplitTest", "125 seconds -> 3 clips");
            status.setText("125s source → 3 stories\n" + clips.get(0).durationMs / 1000.0 + "s  +  "
                    + clips.get(1).durationMs / 1000.0 + "s  +  " + clips.get(2).durationMs / 1000.0 + "s");
            VideoView preview = new VideoView(this);
            layout.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
            preview.setVideoPath(new File(output, "story-3.mp4").getAbsolutePath());
            preview.setOnPreparedListener(player -> player.setLooping(true));
            preview.start();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try (FileWriter done = new FileWriter(new File(getFilesDir(), "PASS"))) {
                    done.write("pass\n");
                } catch (Exception failure) {
                    Log.e("StorySplitTest", "FAIL", failure);
                }
            }, 4500);
        } catch (Throwable failure) {
            Log.e("StorySplitTest", "FAIL", failure);
        }
    }
}
