package com.RobinNotBad.BiliClient.util;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;

import com.RobinNotBad.BiliClient.service.CacheMuxService;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/** Writes the two downloaded tracks into the existing offline MP4 format. */
@TargetApi(18)
public final class CachedVideoMuxer {
    public interface Cancellation {
        boolean shouldStop();
    }

    public interface Progress {
        /** Fraction of the merge, including the final copy for document storage. */
        void onProgress(float fraction);
        default void onStage(String stage) {}
    }

    private CachedVideoMuxer() {}

    public static boolean merge(Context context, VideoStorageUtil.Node folder, VideoStorageUtil.Node picture,
                                VideoStorageUtil.Node sound, Cancellation cancel, Progress progress) throws IOException {
        return merge(context, folder, picture, sound, cancel, progress, Build.VERSION.SDK_INT <= 25);
    }

    static boolean merge(Context context, VideoStorageUtil.Node folder, VideoStorageUtil.Node picture,
                         VideoStorageUtil.Node sound, Cancellation cancel, Progress progress,
                         boolean portableFirst) throws IOException {
        if (cancel.shouldStop()) return false;
        File directory = folder.isSaf() ? context.getCacheDir() : new File(folder.getUriString());
        float muxShare = folder.isSaf() ? 0.5f : 1f;
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean portable = attempt == 0 ? portableFirst : !portableFirst;
            if (cancel.shouldStop()) return false;
            File temporary = File.createTempFile(".cache-dash-merged-", ".mp4", directory);
            try {
                progress.onStage(attempt == 0 ? "准备合并音视频" : "切换合并方式");
                Logu.d("download", "mux start engine=" + (portable ? "java" : "system")
                        + " attempt=" + (attempt + 1) + " saf=" + folder.isSaf());
                try {
                    if (!CacheMuxService.run(context, temporary, picture, sound, portable, cancel, new Progress() {
                        @Override public void onStage(String stage) { progress.onStage(stage); }
                        @Override public void onProgress(float value) { progress.onProgress(muxShare * value); }
                    })) return false;
                    if (temporary.length() <= 0) throw new IOException("Empty merged video");
                } catch (IOException error) {
                    if (cancel.shouldStop()) return false;
                    Logu.w("download", "mux stopped: " + error.getMessage());
                    if (attempt == 0) continue;
                    throw error;
                }
                if (cancel.shouldStop()) return false;
                progress.onStage("保存视频");
                if (folder.isSaf()) {
                    progress.onProgress(muxShare);
                    if (!copyToDocument(temporary, folder, cancel, progress, muxShare)) return false;
                } else if (!temporary.renameTo(new File(folder.getUriString(), "video.mp4"))) {
                    throw new IOException("Unable to save merged video");
                }
                progress.onProgress(1f);
                return true;
            } finally {
                temporary.delete();
            }
        }
        throw new IOException("No available muxer");
    }

    /** Only the bound worker writes the temporary file. It cannot publish a cancelled job. */
    public static void writeTemporary(Context context, File temporary, VideoStorageUtil.Node picture,
                                      VideoStorageUtil.Node sound, boolean portable, Progress progress) throws IOException {
        if (portable) CompatibleMp4Muxer.write(temporary, picture, sound, progress);
        else mux(context, temporary, picture, sound, progress);
    }

    private static boolean copyToDocument(File temporary, VideoStorageUtil.Node folder, Cancellation cancel,
                                          Progress progress, float muxShare) throws IOException {
        if (cancel.shouldStop()) return false;
        long total = temporary.length(), copied = 0;
        VideoStorageUtil.Node existing = folder.find("video.mp4");
        VideoStorageUtil.Node output = existing != null ? existing : folder.getOrCreateFile("video.mp4", "video/mp4");
        boolean complete = false;
        try {
            try (FileInputStream input = new FileInputStream(temporary);
                 OutputStream stream = output.openOutput(false)) {
                byte[] bytes = new byte[64 * 1024];
                int read;
                while (!cancel.shouldStop() && (read = input.read(bytes)) != -1) {
                    stream.write(bytes, 0, read);
                    copied += read;
                    progress.onProgress(Math.min(0.9999f, muxShare + (1f - muxShare) * copied / total));
                }
            }
            if (cancel.shouldStop()) return false;
            if (copied != total) throw new IOException("Incomplete merged video copy");
            complete = true;
            return true;
        } finally {
            if (!complete && existing == null) output.deleteRecursive();
        }
    }

    private static void mux(Context context, File output, VideoStorageUtil.Node picture,
                            VideoStorageUtil.Node sound, Progress progress) throws IOException {
        long pictureBytes = picture.length(), soundBytes = sound.length();
        long total = pictureBytes > 0 && soundBytes > 0 ? pictureBytes + soundBytes : -1;
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            progress.onStage("读取视频轨");
            MediaFormat videoFormat = track(context, video, picture, "video/");
            progress.onStage("读取音轨");
            MediaFormat audioFormat = track(context, audio, sound, "audio/");
            progress.onStage("准备写入音视频");
            muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (videoFormat.containsKey("rotation-degrees")) {
                int rotation = videoFormat.getInteger("rotation-degrees");
                if (rotation == 90 || rotation == 180 || rotation == 270) muxer.setOrientationHint(rotation);
            }
            int videoTrack = muxer.addTrack(videoFormat);
            int audioTrack = muxer.addTrack(audioFormat);
            muxer.start();
            int maxSample = Math.max(bufferSize(videoFormat), bufferSize(audioFormat));
            ByteBuffer buffer = ByteBuffer.allocateDirect(maxSample);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int videoSamples = 0, audioSamples = 0;
            long written = 0;
            long videoTime = video.getSampleTime(), audioTime = audio.getSampleTime();
            progress.onStage("合并音视频");
            while (true) {
                if (videoTime < 0 && audioTime < 0) break;
                boolean writeVideo = audioTime < 0 || videoTime >= 0 && videoTime <= audioTime;
                MediaExtractor source = writeVideo ? video : audio;
                buffer.clear();
                int size = source.readSampleData(buffer, 0);
                if (size <= 0 || size > maxSample) throw new IOException("Invalid encoded sample");
                int flags = (source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_SYNC_FRAME : 0;
                info.set(0, size, writeVideo ? videoTime : audioTime, flags);
                muxer.writeSampleData(writeVideo ? videoTrack : audioTrack, buffer, info);
                if (writeVideo) videoSamples++; else audioSamples++;
                // Count accepted sample bytes, not timestamps (B frames can arrive out of order).
                // Container headers are not copied. Reserve 100% until the output is closed and saved.
                written += size;
                progress.onProgress(total > 0 ? Math.min(0.9999f, (float) written / total) : -1f);
                long nextTime = source.advance() ? source.getSampleTime() : -1;
                if (writeVideo) videoTime = nextTime; else audioTime = nextTime;
            }
            if (videoSamples == 0 || audioSamples == 0) throw new IOException("Incomplete media tracks");
            progress.onStage("写入音视频索引");
            muxer.stop();
            progress.onProgress(0.9999f);
        } catch (RuntimeException error) {
            throw new IOException("Cannot mux cached tracks", error);
        } finally {
            video.release();
            audio.release();
            if (muxer != null) {
                try { muxer.release(); } catch (RuntimeException ignored) { }
            }
        }
    }

    private static int bufferSize(MediaFormat format) throws IOException {
        int minimum = format.containsKey(MediaFormat.KEY_WIDTH) && format.getInteger(MediaFormat.KEY_WIDTH) > 1920
                ? 4 * 1024 * 1024 : 1024 * 1024;
        if (!format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) return minimum;
        int size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE);
        if (size > 16 * 1024 * 1024) throw new IOException("Media sample exceeds cache buffer limit");
        return Math.max(minimum, size);
    }

    private static MediaFormat track(Context context, MediaExtractor extractor, VideoStorageUtil.Node input,
                                     String mimePrefix) throws IOException {
        if (!input.isSaf()) {
            extractor.setDataSource(input.getUriString());
        } else {
            try (AssetFileDescriptor file = context.getContentResolver()
                    .openAssetFileDescriptor(Uri.parse(input.getUriString()), "r")) {
                if (file == null) throw new IOException("Unable to read cache track");
                long length = file.getDeclaredLength();
                if (length < 0) extractor.setDataSource(file.getFileDescriptor());
                else extractor.setDataSource(file.getFileDescriptor(), file.getStartOffset(), length);
            }
        }
        for (int index = 0; index < extractor.getTrackCount(); index++) {
            MediaFormat format = extractor.getTrackFormat(index);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(mimePrefix)) {
                extractor.selectTrack(index);
                return format;
            }
        }
        throw new IOException("Downloaded file is missing a media track");
    }
}
