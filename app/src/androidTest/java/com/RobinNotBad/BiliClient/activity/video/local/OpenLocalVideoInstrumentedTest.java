package com.RobinNotBad.BiliClient.activity.video.local;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OpenLocalVideoInstrumentedTest {
    private final Instrumentation ui = InstrumentationRegistry.getInstrumentation();

    @Test @SdkSuppress(minSdkVersion = 26)
    public void otherLocationsCanOpenADocumentInThePlayer() throws Exception {
        Context context = ui.getTargetContext();
        File media = new File(context.getCacheDir(), "本地播放测试.mp4");
        writeMedia(media);
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".FileProvider", media);
        AtomicReference<Intent> picked = new AtomicReference<>();
        Instrumentation.ActivityMonitor picker = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (!Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction())) return null;
                picked.set(new Intent(intent));
                return new Instrumentation.ActivityResult(Activity.RESULT_OK,
                        new Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            }
        };
        Activity browser = ui.startActivitySync(new Intent(context, OpenLocalVideoActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor playback = ui.addMonitor(PlayerActivity.class.getName(), null, false);
        ui.addMonitor(picker);
        PlayerActivity player = null;
        try {
            ui.runOnMainSync(() -> {
                View entry = browser.findViewById(R.id.local_video_other_locations);
                assertTrue(entry.isShown());
                assertTrue(entry.performClick());
            });
            player = (PlayerActivity) playback.waitForActivityWithTimeout(7000);
            assertNotNull("Selecting a video should launch the player", player);
            assertEquals("video/*", picked.get().getType());
            assertTrue(picked.get().getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
            assertEquals(uri.toString(), player.getIntent().getStringExtra("url"));
            assertEquals(media.getName(), player.getIntent().getStringExtra("title"));
            awaitPlayback(player);
        } finally {
            ui.removeMonitor(picker);
            ui.removeMonitor(playback);
            if (player != null) ui.runOnMainSync(player::finish);
            ui.runOnMainSync(browser::finish);
            ui.waitForIdleSync();
            media.delete();
        }
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void cacheOpensTheNativeBrowserAndReturningFromPlaybackKeepsTheFolder() throws Exception {
        File folder = new File(Environment.getExternalStorageDirectory(), "000-video-picker-test");
        assertTrue(folder.mkdir());
        File media = new File(folder, "小屏本地视频.mp4");
        AtomicReference<Intent> systemPicker = new AtomicReference<>();
        Instrumentation.ActivityMonitor unavailable = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction())
                        || Intent.ACTION_GET_CONTENT.equals(intent.getAction())) {
                    systemPicker.set(new Intent(intent));
                    throw new ActivityNotFoundException();
                }
                return null;
            }
        };
        LocalListActivity cache = null;
        OpenLocalVideoActivity browser = null;
        PlayerActivity player = null;
        Instrumentation.ActivityMonitor playback = ui.addMonitor(PlayerActivity.class.getName(), null, false);
        Instrumentation.ActivityMonitor browse = ui.addMonitor(OpenLocalVideoActivity.class.getName(), null, false);
        ui.addMonitor(unavailable);
        try {
            writeMedia(media);
            cache = (LocalListActivity) ui.startActivitySync(new Intent(ui.getTargetContext(), LocalListActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            View entry = cache.findViewById(R.id.cache_local_video);
            ui.runOnMainSync(() -> {
                assertTrue(entry.isShown());
                assertTrue(entry.performClick());
            });
            browser = (OpenLocalVideoActivity) browse.waitForActivityWithTimeout(7000);
            assertNotNull("The cache entry should open the terminal file browser", browser);
            RecyclerView files = browser.findViewById(R.id.recyclerView);
            clickFileRow(files, folder.getName());
            clickFileRow(files, media.getName());
            player = (PlayerActivity) playback.waitForActivityWithTimeout(7000);
            assertNotNull(player);
            assertEquals(media.getAbsolutePath(), player.getIntent().getStringExtra("url"));
            awaitPlayback(player);
            assertNull("Browsing and playing from cache must work without a system picker", systemPicker.get());
            ui.runOnMainSync(player::finish);
            View location = browser.findViewById(R.id.local_video_location);
            ui.waitForIdleSync();
            ui.runOnMainSync(() -> {
                assertTrue(((TextView) location).getText().toString().endsWith("/" + folder.getName()));
            });
            View up = browser.findViewById(R.id.local_video_up);
            ui.runOnMainSync(() -> assertTrue(up.performClick()));
            ui.waitForIdleSync();
            ui.runOnMainSync(() -> assertEquals(ui.getTargetContext().getString(R.string.local_video_storage),
                    ((TextView) location).getText().toString()));
        } finally {
            ui.removeMonitor(unavailable);
            ui.removeMonitor(playback);
            ui.removeMonitor(browse);
            if (player != null && !player.isFinishing()) ui.runOnMainSync(player::finish);
            if (browser != null) ui.runOnMainSync(browser::finish);
            if (cache != null) ui.runOnMainSync(cache::finish);
            ui.waitForIdleSync();
            media.delete();
            folder.delete();
        }
    }

    private void clickFileRow(RecyclerView list, String name) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        boolean[] clicked = {false};
        int[] nextPosition = {0};
        while (!clicked[0] && SystemClock.uptimeMillis() < deadline) {
            ui.runOnMainSync(() -> {
                for (int i = 0; i < list.getChildCount(); i++) {
                    View row = list.getChildAt(i);
                    TextView label = row.findViewById(R.id.text);
                    if (label != null && name.contentEquals(label.getText())) {
                        clicked[0] = row.performClick();
                        return;
                    }
                }
                if (list.getAdapter() != null && list.getAdapter().getItemCount() > 0) {
                    list.scrollToPosition(nextPosition[0]++ % list.getAdapter().getItemCount());
                }
            });
            if (!clicked[0]) SystemClock.sleep(40);
        }
        assertTrue("Could not select " + name, clicked[0]);
    }

    private void writeMedia(File media) throws Exception {
        try (InputStream input = ui.getContext().getAssets().open("player-gesture.mp4");
             FileOutputStream output = new FileOutputStream(media)) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
        }
    }

    private static void awaitPlayback(PlayerActivity player) throws Exception {
        Field prepared = PlayerActivity.class.getDeclaredField("isPrepared");
        prepared.setAccessible(true);
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (!prepared.getBoolean(player) && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(60);
        assertTrue("The existing decoder should prepare the selected file", prepared.getBoolean(player));
    }
}
