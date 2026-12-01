package com.RobinNotBad.BiliClient.util;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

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

    private CachedVideoMuxer() {}

    public static boolean merge(Context context, VideoStorageUtil.Node folder, VideoStorageUtil.Node picture,
                                VideoStorageUtil.Node sound, Cancellation cancel) throws IOException {
        File temporary = folder.isSaf() ? File.createTempFile("offline-mux-", ".mp4", context.getCacheDir())
                : new File(folder.getUriString(), ".cache-dash-merged.mp4");
        try {
            if (!mux(context, temporary, picture, sound, cancel) || cancel.shouldStop()) return false;
            if (!folder.isSaf()) {
                if (!temporary.renameTo(new File(folder.getUriString(), "video.mp4"))) {
                    throw new IOException("Unable to save merged video");
                }
            } else {
                VideoStorageUtil.Node output = folder.getOrCreateFile("video.mp4", "video/mp4");
                try (FileInputStream input = new FileInputStream(temporary);
                     OutputStream stream = output.openOutput(false)) {
                    byte[] bytes = new byte[64 * 1024];
                    int read;
                    while (!cancel.shouldStop() && (read = input.read(bytes)) != -1) stream.write(bytes, 0, read);
                }
                if (cancel.shouldStop()) return false;
            }
            return true;
        } finally {
            temporary.delete();
        }
    }

    private static boolean mux(Context context, File output, VideoStorageUtil.Node picture,
                               VideoStorageUtil.Node sound, Cancellation cancel) throws IOException {
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            MediaFormat videoFormat = track(context, video, picture, "video/");
            MediaFormat audioFormat = track(context, audio, sound, "audio/");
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
            while (!cancel.shouldStop()) {
                long videoTime = video.getSampleTime(), audioTime = audio.getSampleTime();
                if (videoTime < 0 && audioTime < 0) break;
                boolean writeVideo = audioTime < 0 || videoTime >= 0 && videoTime <= audioTime;
                MediaExtractor source = writeVideo ? video : audio;
                buffer.clear();
                int size = source.readSampleData(buffer, 0);
                if (size <= 0 || size > maxSample) throw new IOException("Invalid encoded sample");
                int flags = (source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_SYNC_FRAME : 0;
                info.set(0, size, source.getSampleTime(), flags);
                muxer.writeSampleData(writeVideo ? videoTrack : audioTrack, buffer, info);
                if (writeVideo) videoSamples++; else audioSamples++;
                source.advance();
            }
            if (cancel.shouldStop()) return false;
            if (videoSamples == 0 || audioSamples == 0) throw new IOException("Incomplete media tracks");
            muxer.stop();
            return true;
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
