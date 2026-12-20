package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.util.VideoStorageUtil.Node;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 24)
public class CachedVideoMuxerInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private Node folder, video, audio;

    private void prepare(Node root) throws IOException {
        folder = root.getOrCreateDirectory("mux-test-" + System.nanoTime());
        video = fixture("cache-4k-hevc.mp4", "video/mp4");
        audio = fixture("cache-aac.m4a", "audio/mp4");
    }

    private Node fixture(String name, String mime) throws IOException {
        Node track = folder.getOrCreateFile(name, mime);
        try (InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open(name);
             OutputStream out = track.openOutput(false)) {
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
        }
        return track;
    }

    @After public void cleanup() {
        if (folder != null) assertTrue(folder.deleteRecursive());
    }

    @Test public void pausedMergeKeepsTracksAndCanFinishWithProgress() throws Exception {
        prepare(VideoStorageUtil.root(context, VideoStorageUtil.MODE_FILE, context.getFilesDir().getPath()));
        cancelAndRetry(0f);
    }

    private Node blockingInput() throws Exception {
        prepare(VideoStorageUtil.root(context, VideoStorageUtil.MODE_FILE, context.getFilesDir().getPath()));
        File pipe = new File(folder.getUriString(), "blocked.m4s");
        assertEquals(0, new ProcessBuilder("/system/bin/toybox", "mkfifo", pipe.getAbsolutePath()).start().waitFor());
        return folder.find(pipe.getName());
    }

    private void assertNoTemporaryVideo() {
        for (Node child : folder.listChildren()) assertFalse(child.getName().startsWith(".cache-dash-merged"));
    }

    // Implement both callbacks explicitly so these tests can also run against the minified APK.
    private class Measurements extends ArrayList<Float> implements CachedVideoMuxer.Progress {
        @Override public void onStage(String stage) {}
        @Override public void onProgress(float fraction) {
            if (fraction == 1f) assertTrue(folder.find("video.mp4").length() > 0);
            add(fraction);
        }
    }

    @Test public void cancelUnblocksAStalledReaderAndNextMergeWorks() throws Exception {
        Node pipe = blockingInput();
        long[] reading = {0};
        assertFalse(CachedVideoMuxer.merge(context, folder, pipe, audio,
                () -> reading[0] != 0 && SystemClock.elapsedRealtime() - reading[0] >= 200,
                new CachedVideoMuxer.Progress() {
                    @Override public void onStage(String stage) {
                        if ("读取视频轨".equals(stage)) reading[0] = SystemClock.elapsedRealtime();
                        assertNotEquals("切换合并方式", stage);
                    }
                    @Override public void onProgress(float value) { fail("A blocked input cannot make progress"); }
                }, true));
        assertTrue(reading[0] > 0 && SystemClock.elapsedRealtime() - reading[0] < 5000);
        assertNull(folder.find("video.mp4"));
        assertNoTemporaryVideo();
        assertTrue(CachedVideoMuxer.merge(context, folder, video, audio, () -> false, new Measurements(), true));
        assertEquals(sampleCount(audio, "audio/"), sampleCount(folder.find("video.mp4"), "audio/"));
    }

    @Test public void stalledInputTimesOutAndSwitchesEngineOnlyOnce() throws Exception {
        Node pipe = blockingInput();
        ArrayList<String> stages = new ArrayList<>();
        long start = SystemClock.elapsedRealtime();
        assertTrue(CachedVideoMuxer.merge(context, folder, pipe, audio, () -> false,
                new CachedVideoMuxer.Progress() {
                    @Override public void onStage(String stage) {
                        stages.add(stage);
                        if ("切换合并方式".equals(stage)) {
                            assertTrue(SystemClock.elapsedRealtime() - start >= 30000);
                            assertNull(folder.find("video.mp4"));
                            assertTrue(new File(video.getUriString()).renameTo(new File(pipe.getUriString())));
                        }
                    }
                    @Override public void onProgress(float value) {}
                }, true));
        assertEquals(1, java.util.Collections.frequency(stages, "切换合并方式"));
        assertNoTemporaryVideo();
        assertEquals(sampleCount(pipe, "video/"), sampleCount(folder.find("video.mp4"), "video/"));
        assertEquals(sampleCount(audio, "audio/"), sampleCount(folder.find("video.mp4"), "audio/"));
    }

    @Test public void cancellingSafCopyDoesNotPublishPartialVideo() throws Exception {
        assumeTrue("Select a writable SAF directory before this test", VideoStorageUtil.isSafMode());
        prepare(VideoStorageUtil.currentRoot(context));
        cancelAndRetry(0.5f);
    }

    private void cancelAndRetry(float cancelAfter) throws Exception {
        long videoSize = video.length(), audioSize = audio.length();
        Measurements updates = new Measurements();
        assertFalse(CachedVideoMuxer.merge(context, folder, video, audio,
                () -> !updates.isEmpty() && updates.get(updates.size() - 1) > cancelAfter, updates));
        assertFalse(updates.isEmpty());
        assertFalse(updates.contains(1f));
        assertNull(folder.find("video.mp4"));
        assertNoTemporaryVideo();
        assertEquals(videoSize, video.length());
        assertEquals(audioSize, audio.length());

        updates.clear();
        assertTrue(CachedVideoMuxer.merge(context, folder, video, audio, () -> false, updates));
        float previous = 0f;
        for (float value : updates) {
            assertTrue(value > previous && value <= 1f);
            previous = value;
        }
        assertTrue(updates.size() > 2);
        assertEquals(1f, previous, 0f);
        if (folder.isSaf()) {
            assertTrue(updates.get(0) < 0.5f);
            assertTrue(updates.get(updates.size() - 2) > 0.5f);
        }
        Node result = folder.find("video.mp4");
        assertEquals(sampleCount(video, "video/"), sampleCount(result, "video/"));
        assertEquals(sampleCount(audio, "audio/"), sampleCount(result, "audio/"));
    }

    private int sampleCount(Node input, String prefix) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            if (input.isSaf()) extractor.setDataSource(context, Uri.parse(input.getUriString()), null);
            else extractor.setDataSource(input.getUriString());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                if (!extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith(prefix)) continue;
                extractor.selectTrack(i);
                int count = 0;
                while (extractor.getSampleTime() >= 0) {
                    count++;
                    if (!extractor.advance()) break;
                }
                assertTrue(count > 0);
                return count;
            }
            throw new AssertionError("Missing " + prefix);
        } finally {
            extractor.release();
        }
    }

    @Test public void invalidAudioDoesNotReportCompletion() throws Exception {
        prepare(VideoStorageUtil.root(context, VideoStorageUtil.MODE_FILE, context.getFilesDir().getPath()));
        try (OutputStream out = audio.openOutput(false)) {
            out.write(1);
        }
        Measurements updates = new Measurements();
        try {
            CachedVideoMuxer.merge(context, folder, video, audio, () -> false, updates);
            fail("Invalid audio must fail the merge");
        } catch (IOException expected) {
            assertFalse(updates.contains(1f));
            assertNull(folder.find("video.mp4"));
            assertNoTemporaryVideo();
            assertTrue(video.length() > 0);
            assertEquals(1, audio.length());
        }
    }
}
