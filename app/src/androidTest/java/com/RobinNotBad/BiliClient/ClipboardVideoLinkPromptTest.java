package com.RobinNotBad.BiliClient;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.settings.TestActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.ui.ClipboardVideoLinkPrompt;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ClipboardVideoLinkPromptTest {
    @Test @SdkSuppress(minSdkVersion = 18)
    public void checksClipboardWhenTheWindowRegainsFocusAfterAnOverlay() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        if (Looper.myLooper() == null) Looper.prepare();
        ClipboardManager clipboard = (ClipboardManager) target.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
        Activity activity = openTestActivity(instrumentation, target);
        android.app.AlertDialog[] overlay = new android.app.AlertDialog[1];
        try {
            instrumentation.runOnMainSync(() -> {
                overlay[0] = new android.app.AlertDialog.Builder(activity)
                        .setMessage("启动时的遮挡弹窗").setPositiveButton("关闭", null).show();
            });
            long focusDeadline = SystemClock.uptimeMillis() + 3000L;
            while (!overlay[0].getWindow().getDecorView().hasWindowFocus()
                    && SystemClock.uptimeMillis() < focusDeadline) {
                SystemClock.sleep(30L);
            }
            assertTrue("The overlay must hold focus before copying",
                    overlay[0].getWindow().getDecorView().hasWindowFocus());
            clipboard.setPrimaryClip(ClipData.newPlainText("Bilibili",
                    "https://www.bilibili.com/video/BV1g5pqeBEXP"));
            SystemClock.sleep(900L);
            assertFalse(hasSharePrompt(instrumentation));
            instrumentation.runOnMainSync(overlay[0]::dismiss);
            awaitSharePrompt(instrumentation);
        } finally {
            if (overlay[0] != null) instrumentation.runOnMainSync(overlay[0]::dismiss);
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test @SdkSuppress(minSdkVersion = 16)
    public void copiesVideoAnchorWhenPlainTextOnlyContainsTheTitle() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        if (Looper.myLooper() == null) Looper.prepare();
        ClipboardManager clipboard = (ClipboardManager) target.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newHtmlText("Bilibili", "视频标题",
                "<a href=\"https://www.bilibili.com/video/BV1ab411c7mD/?p=2&amp;share_source=copy\">视频标题</a>"));
        Activity activity = openTestActivity(instrumentation, target);
        try {
            awaitSharePrompt(instrumentation);
        } finally {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test public void cancellingSuppressesTheSameCopyButRecopyingTheLinkPromptsAgain() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        if (Looper.myLooper() == null) Looper.prepare();
        ClipboardManager clipboard = (ClipboardManager) target.getSystemService(Context.CLIPBOARD_SERVICE);
        String link = "https://www.bilibili.com/video/BV1g5pqeBEXP/?share_source=dedup_fixture";
        clipboard.setPrimaryClip(ClipData.newPlainText("Bilibili", link));
        Activity first = openTestActivity(instrumentation, target);
        Activity second = null;
        try {
            awaitSharePrompt(instrumentation);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            instrumentation.waitForIdleSync();
            assertFalse(hasSharePrompt(instrumentation));
            instrumentation.runOnMainSync(first::finish);
            instrumentation.waitForIdleSync();

            second = openTestActivity(instrumentation, target);
            Activity reopened = second;
            instrumentation.runOnMainSync(() -> ClipboardVideoLinkPrompt.showIfPresent(reopened));
            SystemClock.sleep(750L);
            instrumentation.waitForIdleSync();
            assertFalse("Reopening with the same clipboard copy should stay silent", hasSharePrompt(instrumentation));

            clipboard.setPrimaryClip(ClipData.newPlainText("Bilibili", link));
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> ClipboardVideoLinkPrompt.showIfPresent(reopened));
            awaitSharePrompt(instrumentation);
        } finally {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            if (second != null) instrumentation.runOnMainSync(second::finish);
            instrumentation.runOnMainSync(first::finish);
        }
    }

    private static Activity openTestActivity(android.app.Instrumentation instrumentation, Context target) {
        return instrumentation.startActivitySync(new Intent(target, TestActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static void awaitSharePrompt(android.app.Instrumentation instrumentation) {
        long deadline = SystemClock.uptimeMillis() + 5000L;
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync();
            if (hasSharePrompt(instrumentation)) return;
            SystemClock.sleep(60L);
        }
        assertTrue("The app should offer to open the copied video", hasSharePrompt(instrumentation));
    }

    private static boolean hasSharePrompt(android.app.Instrumentation instrumentation) {
        AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        try {
            List<AccessibilityNodeInfo> titles = root.findAccessibilityNodeInfosByText("发现分享链接");
            boolean visible = !titles.isEmpty();
            for (AccessibilityNodeInfo title : titles) title.recycle();
            return visible;
        } finally {
            root.recycle();
        }
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void nativeInteractiveVideoInAnotherClipboardItemOpensItsDetail() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        if (Looper.myLooper() == null) Looper.prepare();
        ClipboardManager clipboard = (ClipboardManager) target.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Bilibili", "【互动视频】");
        clip.addItem(new ClipData.Item(Uri.parse("bilibili://video/BV1g5pqeBEXP?share_source=copy")));
        clipboard.setPrimaryClip(clip);
        Activity activity = instrumentation.startActivitySync(new Intent(target, TestActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        AtomicReference<Intent> opened = new AtomicReference<>();
        android.app.Instrumentation.ActivityMonitor monitor = new android.app.Instrumentation.ActivityMonitor() {
            @Override public android.app.Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (intent.getComponent() == null
                        || !VideoInfoActivity.class.getName().equals(intent.getComponent().getClassName())) return null;
                opened.set(new Intent(intent));
                return new android.app.Instrumentation.ActivityResult(Activity.RESULT_OK, null);
            }
        };
        instrumentation.addMonitor(monitor);
        try {
            instrumentation.runOnMainSync(() -> ClipboardVideoLinkPrompt.showIfPresent(activity));
            long deadline = SystemClock.uptimeMillis() + 5000L;
            while (opened.get() == null && SystemClock.uptimeMillis() < deadline) {
                AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
                if (root != null) {
                    List<AccessibilityNodeInfo> actions = root.findAccessibilityNodeInfosByText("立即查看");
                    for (AccessibilityNodeInfo action : actions) {
                        if (action.isClickable()) action.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        action.recycle();
                    }
                    root.recycle();
                }
                instrumentation.waitForIdleSync();
                SystemClock.sleep(60L);
            }
            assertNotNull("The copied interactive video should open inside the app", opened.get());
            assertEquals("BV1g5pqeBEXP", opened.get().getStringExtra("bvid"));
        } finally {
            instrumentation.removeMonitor(monitor);
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test public void foregroundingWithOfficialShareTextShowsOpenPrompt() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        if (Looper.myLooper() == null) Looper.prepare();
        ClipboardManager clipboard = (ClipboardManager) target.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Bilibili", "【测试视频】\nhttps://www.bilibili.com/video/BV1ab411c7mD/?share_source=copy"));

        Activity activity = instrumentation.startActivitySync(new Intent(target, TestActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            long deadline = SystemClock.uptimeMillis() + 5000L;
            boolean found = false;
            while (SystemClock.uptimeMillis() < deadline) {
                instrumentation.waitForIdleSync();
                AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
                if (root != null) {
                    found = !root.findAccessibilityNodeInfosByText("发现分享链接").isEmpty()
                            && !root.findAccessibilityNodeInfosByText("立即查看").isEmpty()
                            && !root.findAccessibilityNodeInfosByText("取消").isEmpty();
                    root.recycle();
                }
                if (found) break;
                SystemClock.sleep(100L);
            }
            assertTrue("Opening the app should offer to open the copied Bilibili video", found);
        } finally {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""));
            instrumentation.runOnMainSync(activity::finish);
        }
    }
}
