package com.RobinNotBad.BiliClient.activity.video;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.widget.ListView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.ConfInfoApi;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class RecommendHideInstrumentedTest {
    private final Instrumentation ui = InstrumentationRegistry.getInstrumentation();
    private RecommendActivity home;

    @Test public void recommendationCanBeHiddenUndoneAndRemainsHiddenOnReentry() throws Exception {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        Map<String, ?> previous = prefs.getAll();
        String hiddenKey = SharedPreferencesUtil.RECOMMEND_HIDDEN_PREFIX + "42";
        String tutorial = "tutorial_ver_" + ui.getTargetContext().getResources().getStringArray(R.array.tutorial_list)[0];
        String[] keys = {hiddenKey, tutorial, SharedPreferencesUtil.mid, SharedPreferencesUtil.APP_RECOMMEND_EXPERIMENT,
                SharedPreferencesUtil.SNACKBAR_ENABLE, "wbi_mixin_key", "last_wbi"};
        Field clientField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        clientField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) clientField.get(null);
        OkHttpClient oldClient = clients.get();
        prefs.edit().remove(hiddenKey).putInt(tutorial, 99).putLong(SharedPreferencesUtil.mid, 42)
                .putBoolean(SharedPreferencesUtil.APP_RECOMMEND_EXPERIMENT, false)
                .putBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)
                .putString("wbi_mixin_key", "0123456789abcdef0123456789abcdef")
                .putInt("last_wbi", ConfInfoApi.getDateCurr()).commit();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain -> {
            String body = "{\"code\":0,\"data\":{}}";
            if (chain.request().url().encodedPath().endsWith("/feed/rcmd")) {
                assertEquals("GET", chain.request().method());
                body = "{\"code\":0,\"data\":{\"item\":[" + card(101) + "," + card(102) + "]}}";
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build());
        try {
            open(2);
            Field dialog = RecommendActivity.class.getDeclaredField("feedbackDialog");
            dialog.setAccessible(true);
            hideFirst(dialog);
            await(() -> count() == 1);
            assertTrue(prefs.getStringSet(hiddenKey, java.util.Collections.emptySet()).contains("a:101"));
            await(() -> home.findViewById(com.google.android.material.R.id.snackbar_action) != null);
            ui.runOnMainSync(() -> home.findViewById(com.google.android.material.R.id.snackbar_action).performClick());
            await(() -> count() == 2);
            hideFirst(dialog);
            await(() -> count() == 1);
            close();
            open(1);
            close();
            prefs.edit().putLong(SharedPreferencesUtil.mid, 43).commit();
            open(2);
        } finally {
            close();
            clients.set(oldClient);
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : keys) {
                Object value = previous.get(key);
                if (value == null) editor.remove(key);
                else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                else if (value instanceof Long) editor.putLong(key, (Long) value);
                else if (value instanceof String) editor.putString(key, (String) value);
                else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else if (value instanceof Set) {
                    @SuppressWarnings("unchecked") Set<String> strings = (Set<String>) value;
                    editor.putStringSet(key, strings);
                }
            }
            editor.commit();
        }
    }

    private static String card(int aid) {
        return "{\"id\":" + aid + ",\"bvid\":\"BVfixture" + aid + "\",\"pic\":\"\","
                + "\"title\":\"推荐视频 " + aid + "\",\"owner\":{\"name\":\"UP\"},\"stat\":{\"view\":5}}";
    }

    private void open(int expected) {
        home = (RecommendActivity) ui.startActivitySync(new Intent(ui.getTargetContext(), RecommendActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        await(() -> count() == expected && home.recyclerView.findViewHolderForAdapterPosition(0) != null);
    }

    private int count() {
        RecyclerView.Adapter<?> adapter = home.recyclerView.getAdapter();
        return adapter == null ? -1 : adapter.getItemCount();
    }

    private void hideFirst(Field dialogField) {
        await(() -> home.recyclerView.findViewHolderForAdapterPosition(0) != null);
        ui.runOnMainSync(() -> {
            assertTrue(home.recyclerView.findViewHolderForAdapterPosition(0).itemView.performLongClick());
            try {
                AlertDialog dialog = (AlertDialog) dialogField.get(home);
                ListView actions = dialog.getListView();
                assertEquals("不感兴趣", actions.getItemAtPosition(0));
                assertTrue(actions.performItemClick(actions.getChildAt(0), 0, actions.getItemIdAtPosition(0)));
            } catch (IllegalAccessException error) {
                throw new AssertionError(error);
            }
        });
    }

    private void close() {
        if (home == null) return;
        ui.runOnMainSync(home::finish);
        ui.waitForIdleSync();
        home = null;
    }

    private void await(Callable<Boolean> condition) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        AtomicBoolean ready = new AtomicBoolean();
        do {
            ui.runOnMainSync(() -> {
                try {
                    ready.set(condition.call());
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
            });
            if (ready.get()) return;
            SystemClock.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Recommendation list did not settle");
    }
}
