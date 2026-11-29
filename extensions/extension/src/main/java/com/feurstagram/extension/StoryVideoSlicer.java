package com.feurstagram.extension;

import android.content.Context;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Cuts local video on a worker thread before the normal story editor opens. */
final class StoryVideoSlicer {
    static final int STORY_LIMIT_MS = 60_000;
    private static final long STORY_LIMIT_US = STORY_LIMIT_MS * 1000L;
    private static final long CODEC_WAIT_US = 10_000;
    private static final long STALL_NS = 15_000_000_000L;

    private StoryVideoSlicer() {}

    static List<File> split(Context context, Uri input, File directory) throws IOException, InterruptedException {
        MediaExtractor source = new MediaExtractor();
        try {
            source.setDataSource(context, input, null);
            int video = findTrack(source, "video/");
            int audio = findTrack(source, "audio/");
            if (video < 0) throw new IOException("Missing video track");

            MediaFormat videoFormat = source.getTrackFormat(video);
            long duration = videoFormat.getLong(MediaFormat.KEY_DURATION);
            MediaMetadataRetriever metadata = new MediaMetadataRetriever();
            try {
                metadata.setDataSource(context, input);
                String durationMs = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (durationMs != null) duration = Math.min(duration, Long.parseLong(durationMs) * 1000L);
            } finally {
                metadata.release();
            }
            List<File> clips = new ArrayList<>();
            if (duration <= STORY_LIMIT_US) return clips;
            duration = videoEnd(source, video, duration);
            if (duration <= STORY_LIMIT_US) return clips;

            for (long start = 0; start < duration; start += STORY_LIMIT_US) {
                checkCancelled();
                long end = Math.min(start + STORY_LIMIT_US, duration);
                File clip = new File(directory, "story-" + (clips.size() + 1) + ".mp4");
                if (encodeClip(source, video, audio, videoFormat, start, end, clip)) {
                    clips.add(clip);
                } else {
                    clip.delete();
                    if (clips.isEmpty() || end != duration) throw new IOException("No frames in story clip");
                    // A container can report padding after the last displayable video frame.
                    if (clips.size() == 1) {
                        clips.get(0).delete();
                        clips.clear();
                    }
                }
            }
            return clips;
        } finally {
            source.release();
        }
    }

    private static long videoEnd(MediaExtractor source, int video, long duration) throws InterruptedException {
        source.selectTrack(video);
        try {
            source.seekTo(Math.max(0, duration - 2_000_000), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long last = -1;
            long previous = -1;
            long time;
            while ((time = source.getSampleTime()) >= 0) {
                checkCancelled();
                if (time > last) {
                    previous = last;
                    last = time;
                } else if (time < last && time > previous) {
                    previous = time;
                }
                source.advance();
            }
            // Android's MP4 extractor can include one extra frame of container
            // padding on reordered video. Use the display timeline in that case.
            if (previous >= 0) {
                long frameLength = last - previous;
                long sampleEnd = last + frameLength;
                long padding = duration - sampleEnd;
                if (padding > 0 && Math.abs(padding - frameLength) <= 1_000) {
                    return Math.round(sampleEnd / 1000.0) * 1000;
                }
            }
            return duration;
        } finally {
            source.unselectTrack(video);
        }
    }

    private static boolean encodeClip(MediaExtractor source, int video, int audio, MediaFormat input,
            long start, long end, File clip) throws IOException, InterruptedException {
        int width = input.getInteger(MediaFormat.KEY_WIDTH) & ~1;
        int height = input.getInteger(MediaFormat.KEY_HEIGHT) & ~1;
        int rotation = integerOr(input, MediaFormat.KEY_ROTATION, 0);
        MediaFormat output = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        int flexibleYuv = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible;
        input.setInteger(MediaFormat.KEY_COLOR_FORMAT, flexibleYuv);
        output.setInteger(MediaFormat.KEY_COLOR_FORMAT, flexibleYuv);
        output.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        output.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        output.setInteger(MediaFormat.KEY_BIT_RATE, (int) Math.max(500_000, Math.min(32_000_000, (long) width * height * 5)));

        MediaCodec decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
        try {
            MediaCodec encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            try {
                MediaMuxer muxer = new MediaMuxer(clip.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try {
                    muxer.setOrientationHint(rotation);
                    int audioOut = audio < 0 ? -1 : muxer.addTrack(source.getTrackFormat(audio));
                    decoder.configure(input, null, null, 0);
                    encoder.configure(output, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    decoder.start();
                    encoder.start();

                    source.selectTrack(video);
                    try {
                        source.seekTo(start, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        if (!encodeVideo(source, decoder, encoder, muxer, start, end, width, height)) return false;
                    } finally {
                        source.unselectTrack(video);
                    }
                    if (audioOut >= 0) copyAudio(source, audio, muxer, audioOut, start, end);
                    muxer.stop();
                    return true;
                } finally {
                    muxer.release();
                }
            } finally {
                encoder.release();
            }
        } finally {
            decoder.release();
        }
    }

    private static boolean encodeVideo(MediaExtractor source, MediaCodec decoder, MediaCodec encoder,
            MediaMuxer muxer, long start, long end, int width, int height)
            throws IOException, InterruptedException {
        MediaCodec.BufferInfo decoded = new MediaCodec.BufferInfo();
        MediaCodec.BufferInfo encoded = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        boolean framesDone = false;
        boolean encoderDone = false;
        boolean firstFrame = true;
        int pendingFrame = -1;
        int outputTrack = -1;
        MediaFormat encodedFormat = null;
        long deadline = System.nanoTime() + STALL_NS;

        while (true) {
            checkCancelled();
            boolean progressed = false;
            int result = encoder.dequeueOutputBuffer(encoded, CODEC_WAIT_US);
            if (result == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                encodedFormat = encoder.getOutputFormat();
                progressed = true;
            } else if (result >= 0) {
                if (encoded.size > 0 && (encoded.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    if (outputTrack < 0) {
                        outputTrack = muxer.addTrack(encodedFormat);
                        muxer.start();
                    }
                    muxer.writeSampleData(outputTrack, encoder.getOutputBuffer(result), encoded);
                }
                encoder.releaseOutputBuffer(result, false);
                if ((encoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    if (firstFrame || outputTrack < 0) return false;
                    // Set the duration of the last frame without submitting a duplicate.
                    encoded.set(0, 0, end - start, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    muxer.writeSampleData(outputTrack, ByteBuffer.allocate(0), encoded);
                    return true;
                }
                progressed = true;
            }

            if (!inputDone && !framesDone) {
                int index = decoder.dequeueInputBuffer(0);
                if (index >= 0) {
                    int bytes = source.readSampleData(decoder.getInputBuffer(index), 0);
                    inputDone = bytes < 0;
                    decoder.queueInputBuffer(index, 0, Math.max(0, bytes),
                            inputDone ? 0 : source.getSampleTime(),
                            inputDone ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!inputDone) source.advance();
                    progressed = true;
                }
            }

            if (!framesDone && pendingFrame < 0) {
                int index = decoder.dequeueOutputBuffer(decoded, 0);
                if (index >= 0) {
                    boolean lastFrame = (decoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (decoded.size > 0 && decoded.presentationTimeUs >= start && decoded.presentationTimeUs < end) {
                        pendingFrame = index;
                    } else {
                        decoder.releaseOutputBuffer(index, false);
                    }
                    framesDone = lastFrame || decoded.presentationTimeUs >= end;
                    progressed = true;
                }
            }

            if (pendingFrame >= 0 || (framesDone && !encoderDone)) {
                int index = encoder.dequeueInputBuffer(0);
                if (index >= 0) {
                    if (pendingFrame >= 0) {
                        try (Image from = decoder.getOutputImage(pendingFrame);
                             Image to = encoder.getInputImage(index)) {
                            copyFrame(from, to, width, height);
                        }
                        decoder.releaseOutputBuffer(pendingFrame, false);
                        long time = firstFrame ? 0 : decoded.presentationTimeUs - start;
                        encoder.queueInputBuffer(index, 0, width * height * 3 / 2, time, 0);
                        pendingFrame = -1;
                        firstFrame = false;
                    } else {
                        encoder.queueInputBuffer(index, 0, 0, end - start, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        encoderDone = true;
                    }
                    progressed = true;
                }
            }
            if (progressed) deadline = System.nanoTime() + STALL_NS;
            if (System.nanoTime() > deadline) throw new IOException("Video codec stalled");
        }
    }

    private static void copyFrame(Image from, Image to, int width, int height) throws IOException {
        if (from == null || to == null) throw new IOException("Codec did not expose YUV image buffers");
        Rect crop = from.getCropRect();
        if (width > crop.width() || height > crop.height()) throw new IOException("Video dimensions changed");
        Image.Plane[] source = from.getPlanes();
        Image.Plane[] target = to.getPlanes();
        for (int plane = 0; plane < 3; plane++) {
            int scale = plane == 0 ? 1 : 2;
            ByteBuffer input = source[plane].getBuffer();
            ByteBuffer output = target[plane].getBuffer();
            int inputPixel = source[plane].getPixelStride();
            int outputPixel = target[plane].getPixelStride();
            int inputRow = source[plane].getRowStride();
            int outputRow = target[plane].getRowStride();
            int first = (crop.top / scale) * inputRow + (crop.left / scale) * inputPixel;
            int columns = width / scale;
            for (int row = 0; row < height / scale; row++) {
                int in = first + row * inputRow;
                int out = row * outputRow;
                if (inputPixel == 1 && outputPixel == 1) {
                    input.limit(in + columns).position(in);
                    output.position(out);
                    output.put(input);
                } else {
                    for (int col = 0; col < columns; col++) {
                        output.put(out + col * outputPixel, input.get(in + col * inputPixel));
                    }
                }
            }
        }
    }

    private static void copyAudio(MediaExtractor source, int audio, MediaMuxer muxer, int output,
            long start, long end) throws InterruptedException, IOException {
        source.selectTrack(audio);
        try {
            source.seekTo(start, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaFormat format = source.getTrackFormat(audio);
            ByteBuffer data = ByteBuffer.allocateDirect(Math.max(64 * 1024,
                    integerOr(format, MediaFormat.KEY_MAX_INPUT_SIZE, 0)));
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long time;
            boolean wroteAudio = false;
            while ((time = source.getSampleTime()) >= 0 && time < end) {
                checkCancelled();
                if (time >= start) {
                    data.clear();
                    int size = source.readSampleData(data, 0);
                    if (size <= 0) throw new IOException("Missing audio sample");
                    info.set(0, size, time - start, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                    muxer.writeSampleData(output, data, info);
                    wroteAudio = true;
                }
                source.advance();
            }
            if (wroteAudio) {
                info.set(0, 0, end - start, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                muxer.writeSampleData(output, data, info);
            }
        } finally {
            source.unselectTrack(audio);
        }
    }

    private static int integerOr(MediaFormat format, String key, int fallback) {
        return format.containsKey(key) ? format.getInteger(key) : fallback;
    }

    private static int findTrack(MediaExtractor source, String prefix) {
        for (int track = 0; track < source.getTrackCount(); track++) {
            String mime = source.getTrackFormat(track).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) return track;
        }
        return -1;
    }

    private static void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }
}
