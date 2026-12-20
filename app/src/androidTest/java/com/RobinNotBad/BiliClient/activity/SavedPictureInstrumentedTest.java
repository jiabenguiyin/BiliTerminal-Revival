package com.RobinNotBad.BiliClient.activity;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SavedPictureInstrumentedTest {
    private final Instrumentation ui = InstrumentationRegistry.getInstrumentation();
    private final Context context = ui.getTargetContext();
    private final ArrayList<Activity> pages = new ArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();
    private File directory;
    private byte[] image;
    private String originalPath;
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient originalClient;

    @Before
    public void setUp() throws Exception {
        directory = new File(context.getCacheDir(), "saved-picture-" + System.nanoTime());
        assertTrue(directory.mkdir());
        originalPath = SharedPreferencesUtil.getString("save_path_pictures", null);
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putString("save_path_pictures", directory.getAbsolutePath()).commit();
        try (InputStream input = ui.getContext().getAssets().open("image-viewer/small.png");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            image = output.toByteArray();
        }
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        clients = (AtomicReference<OkHttpClient>) field.get(null);
        originalClient = clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/octet-stream"), image)).build();
        }).build());
    }

    @After
    public void cleanUp() {
        ui.runOnMainSync(() -> {
            for (Activity page : pages) page.finish();
        });
        ui.waitForIdleSync();
        SharedPreferencesUtil.getSharedPreferences().edit().putString("save_path_pictures", originalPath).commit();
        if (clients != null) clients.set(originalClient);
        File[] files = directory == null ? null : directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        if (directory != null) directory.delete();
    }

    @Test
    public void existingPicturesOpenFromDownloadsWithoutNetwork() throws Exception {
        String legacyName = "旧图.png@720w.webp?from=download";
        try (FileOutputStream output = new FileOutputStream(new File(directory, legacyName))) {
            output.write(image);
        }
        assertTrue(new File(directory, ".image-incomplete.tmp").createNewFile());
        DownloadListActivity downloads = launch(DownloadListActivity.class, new Intent(context, DownloadListActivity.class));
        SavedPicturesActivity pictures = open(SavedPicturesActivity.class,
                () -> assertTrue(downloads.findViewById(R.id.open_saved_pictures).performClick()));
        RecyclerView grid = pictures.findViewById(R.id.recyclerView);
        AtomicReference<ImageView> selected = new AtomicReference<>();
        await(() -> {
            for (int index = 0; index < grid.getChildCount(); index++) {
                View child = grid.getChildAt(index);
                if (child instanceof ImageView && legacyName.contentEquals(child.getContentDescription())) {
                    selected.set((ImageView) child);
                    return child.getWidth() > 0 && child.getHeight() > 0;
                }
            }
            return false;
        });
        ui.runOnMainSync(() -> assertTrue(grid.getAdapter().getItemCount() >= 1));
        ImageViewerActivity viewer = open(ImageViewerActivity.class,
                () -> assertTrue(selected.get().performClick()));
        assertPictureLoaded(viewer);
        assertEquals(0, requests.get());
    }

    @Test
    public void completedPictureUsesDecodedFileTypeAndOpensTheSavedCopy() throws Exception {
        Intent intent = new Intent(context, DownloadActivity.class)
                .putExtra("link", "https://picture.invalid/sample.jpeg@200w.webp?token=fixture")
                .putExtra("media_scan", true)
                .putExtra("path", directory.getAbsolutePath());
        DownloadActivity download = launch(DownloadActivity.class, intent);
        await(() -> download.findViewById(R.id.preview_saved_picture).isShown());
        File saved = new File(directory, "sample.png");
        assertEquals(image.length, saved.length());
        assertEquals(1, directory.listFiles().length);
        ImageViewerActivity viewer = open(ImageViewerActivity.class,
                () -> assertTrue(download.findViewById(R.id.preview_saved_picture).performClick()));
        assertPictureLoaded(viewer);
        assertEquals(1, requests.get());
    }

    private void assertPictureLoaded(ImageViewerActivity viewer) {
        await(() -> {
            SubsamplingScaleImageView image = findTiles(viewer.findViewById(R.id.viewPager));
            return image != null && image.isImageLoaded();
        });
        ui.runOnMainSync(() -> assertEquals(View.GONE, viewer.findViewById(R.id.btn_download).getVisibility()));
    }

    private SubsamplingScaleImageView findTiles(View node) {
        if (node instanceof SubsamplingScaleImageView) return (SubsamplingScaleImageView) node;
        if (node instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) node;
            for (int index = 0; index < group.getChildCount(); index++) {
                SubsamplingScaleImageView image = findTiles(group.getChildAt(index));
                if (image != null) return image;
            }
        }
        return null;
    }

    private <T extends Activity> T launch(Class<T> type, Intent intent) {
        return open(type, () -> context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
    }

    private <T extends Activity> T open(Class<T> type, Runnable action) {
        Instrumentation.ActivityMonitor monitor = ui.addMonitor(type.getName(), null, false);
        try {
            ui.runOnMainSync(action);
            Activity page = monitor.waitForActivityWithTimeout(6000);
            assertNotNull(type.getSimpleName(), page);
            pages.add(page);
            return type.cast(page);
        } finally {
            ui.removeMonitor(monitor);
        }
    }

    private interface Condition {
        boolean matches();
    }

    private void await(Condition condition) {
        long end = SystemClock.uptimeMillis() + 12000;
        boolean[] done = {false};
        do {
            ui.runOnMainSync(() -> done[0] = condition.matches());
            if (done[0]) return;
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < end);
        fail("The picture screen did not settle");
    }
}
