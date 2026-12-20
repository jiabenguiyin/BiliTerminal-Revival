package com.RobinNotBad.BiliClient.activity.video.info;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.settings.UIPreviewActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class FavoriteEditResultInstrumentedTest {
    private final Instrumentation ui = InstrumentationRegistry.getInstrumentation();
    private final AtomicInteger writes = new AtomicInteger();
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient originalClient;
    private Map<String, ?> originalPrefs;
    private volatile boolean initiallyFavorite;
    private UIPreviewActivity host;
    private AddFavoriteActivity editor;
    private final AtomicInteger result = new AtomicInteger(Integer.MIN_VALUE);

    @Before @SuppressWarnings("unchecked")
    public void setup() throws Exception {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        originalPrefs = prefs.getAll();
        prefs.edit().putLong(SharedPreferencesUtil.mid, 42L).putBoolean("fav_single", false).commit();
        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        clients = (AtomicReference<OkHttpClient>) instance.get(null);
        originalClient = clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain -> {
            String body;
            if (chain.request().url().encodedPath().endsWith("/list-all")) {
                body = "{\"code\":0,\"data\":{\"list\":[{\"title\":\"测试收藏夹\",\"fid\":10,\"fav_state\":"
                        + (initiallyFavorite ? 1 : 0) + "}]}}";
            } else {
                if ("POST".equals(chain.request().method())) writes.incrementAndGet();
                body = "{\"code\":0,\"data\":{}}";
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build());
    }

    @After public void cleanup() {
        ui.runOnMainSync(() -> {
            if (editor != null && !editor.isFinishing()) editor.finish();
            if (host != null && !host.isFinishing()) host.finish();
        });
        ui.waitForIdleSync();
        clients.set(originalClient);
        SharedPreferences.Editor prefs = SharedPreferencesUtil.getSharedPreferences().edit();
        Object mid = originalPrefs.get(SharedPreferencesUtil.mid);
        if (mid == null) prefs.remove(SharedPreferencesUtil.mid);
        else prefs.putLong(SharedPreferencesUtil.mid, (Long) mid);
        Object single = originalPrefs.get("fav_single");
        if (single == null) prefs.remove("fav_single");
        else prefs.putBoolean("fav_single", (Boolean) single);
        prefs.commit();
    }

    @Test public void openingAnUnfavoritedVideoAndLeavingReturnsCanceled() {
        openEditor();
        ui.runOnMainSync(editor::onBackPressed);
        assertResult(Activity.RESULT_CANCELED);
        assertEquals(0, writes.get());
    }

    @Test public void removingTheLastFavoriteWaitsForTheResultBeforeReturning() {
        initiallyFavorite = true;
        openEditor();
        ui.runOnMainSync(() -> {
            editor.recyclerView.findViewHolderForAdapterPosition(0).itemView.performClick();
            editor.onBackPressed();
        });
        assertResult(AddFavoriteActivity.RESULT_DELETED);
        assertEquals(1, writes.get());
    }

    private void openEditor() {
        host = (UIPreviewActivity) ui.startActivitySync(new Intent(ui.getTargetContext(), UIPreviewActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor monitor = ui.addMonitor(AddFavoriteActivity.class.getName(), null, false);
        try {
            ui.runOnMainSync(() -> {
                host.getActivityResultRegistry().register("favorite-result-test",
                        new ActivityResultContracts.StartActivityForResult(), response -> result.set(response.getResultCode()))
                        .launch(new Intent(host, AddFavoriteActivity.class).putExtra("aid", 101L));
            });
            editor = (AddFavoriteActivity) monitor.waitForActivityWithTimeout(7000);
            assertNotNull(editor);
            RecyclerView list = editor.recyclerView;
            long deadline = SystemClock.uptimeMillis() + 5000;
            while (list.findViewHolderForAdapterPosition(0) == null && SystemClock.uptimeMillis() < deadline) {
                ui.waitForIdleSync();
                SystemClock.sleep(40);
            }
            assertNotNull("Fixture folder did not load", list.findViewHolderForAdapterPosition(0));
        } finally {
            ui.removeMonitor(monitor);
        }
    }

    private void assertResult(int expected) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (result.get() == Integer.MIN_VALUE && SystemClock.uptimeMillis() < deadline) {
            ui.waitForIdleSync();
            SystemClock.sleep(40);
        }
        assertEquals(expected, result.get());
    }
}
