package com.feurstagram.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class StoryVideoSplit {
    private static final String TAG = "FeurstagramStorySplit";

    // The fallback re-enters the original importer synchronously on the UI thread.
    private static boolean openingOriginal;

    private StoryVideoSplit() {}

    public static boolean start(Activity activity, Uri source, int durationMs, Object gallery,
            List<?> original) {
        if (openingOriginal || source == null || durationMs <= StoryVideoSlicer.STORY_LIMIT_MS || unavailable(activity)) {
            return false;
        }
        Method open;
        try {
            open = gallery.getClass().getMethod("feurstagramOpenStoryClips", List.class, List.class);
        } catch (NoSuchMethodException failure) {
            Log.w(TAG, "Story gallery bridge unavailable", failure);
            return false;
        }

        ProgressBar spinner = new ProgressBar(activity);
        ViewGroup box = new android.widget.FrameLayout(activity);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(padding, padding, padding, padding);
        box.addView(spinner);
        AlertDialog progress = new AlertDialog.Builder(activity)
                .setTitle("Preparing story clips…")
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        File directory = new File(activity.getCacheDir(), "feurstagram-story-" + UUID.randomUUID());
        Thread worker = new Thread(() -> {
            try {
                if (!directory.mkdir()) throw new IOException("Could not create story cache");
                List<File> files = StoryVideoSlicer.split(activity, source, directory);
                List<Clip> clips = new ArrayList<>(files.size());
                for (File file : files) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    clips.add(new Clip(file));
                }
                activity.runOnUiThread(() -> {
                    if (!progress.isShowing() || unavailable(activity)) {
                        delete(directory);
                        return;
                    }
                    progress.dismiss();
                    try {
                        // An empty result means the gallery overestimated the source duration.
                        // Let the native selection continue with the original.
                        openingOriginal = clips.isEmpty();
                        open.invoke(gallery, clips, original);
                        if (clips.isEmpty()) {
                            delete(directory);
                        } else {
                            Toast.makeText(activity, clips.size() + " story clips ready", Toast.LENGTH_LONG).show();
                        }
                    } catch (ReflectiveOperationException failure) {
                        reportFailure(activity, failure);
                        delete(directory);
                    } finally {
                        openingOriginal = false;
                    }
                });
            } catch (Exception failure) {
                delete(directory);
                activity.runOnUiThread(() -> {
                    if (!progress.isShowing() || unavailable(activity)) return;
                    progress.dismiss();
                    if (!(failure instanceof InterruptedException)) reportFailure(activity, failure);
                });
            }
        }, "Feurstagram story video");
        progress.setOnDismissListener(dialog -> worker.interrupt());
        progress.show();
        worker.start();
        return true;
    }

    private static boolean unavailable(Activity activity) {
        return activity.isFinishing() || activity.isDestroyed();
    }

    private static void reportFailure(Activity activity, Exception failure) {
        Log.w(TAG, "Could not split story video", failure);
        Toast.makeText(activity, "Couldn't prepare story clips", Toast.LENGTH_LONG).show();
    }

    private static void delete(File directory) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) file.delete();
        }
        directory.delete();
    }

    public static final class Clip {
        public final File file;
        public final int durationMs;
        public final int width;
        public final int height;

        private Clip(File file) throws IOException {
            this.file = file;
            MediaMetadataRetriever metadata = new MediaMetadataRetriever();
            try {
                metadata.setDataSource(file.getPath());
                durationMs = Integer.parseInt(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                width = Integer.parseInt(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                height = Integer.parseInt(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            } finally {
                metadata.release();
            }
        }
    }
}
