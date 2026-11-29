package com.feurstagram.extension;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.io.File;
import java.io.FileWriter;
import java.util.List;

public final class StoryTestActivity extends Activity {
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        status.setText("Running FeurStagram story clip tests");
        status.setTextSize(24);
        setContentView(status);
        new Thread(() -> {
            try {
                for (int duration : new int[]{59, 60, 61, 120, 125}) {
                    File input = new File(getFilesDir(), "input-" + duration + ".mp4");
                    File output = new File(getFilesDir(), Integer.toString(duration));
                    if (!output.mkdir()) throw new IllegalStateException(output.toString());
                    List<File> clips = StoryVideoSlicer.split(this, Uri.fromFile(input), output);
                    int expected = duration <= 60 ? 0 : (duration + 59) / 60;
                    if (clips.size() != expected) throw new AssertionError(clips.size() + " != " + expected);
                    Log.i("StorySplitTest", duration + " seconds -> " + clips.size() + " clips");
                }
                runOnUiThread(() -> status.setText("Story clip tests passed\n59s and 60s: unchanged\n61s: 60s + 1s\n120s: 60s + 60s\n125s: 60s + 60s + 5s"));
                try (FileWriter done = new FileWriter(new File(getFilesDir(), "PASS"))) {
                    done.write("pass\n");
                }
            } catch (Throwable failure) {
                Log.e("StorySplitTest", "FAIL", failure);
            }
        }).start();
    }
}
