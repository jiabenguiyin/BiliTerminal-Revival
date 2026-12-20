package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.os.Build;
import android.text.Html;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.ContextThemeWrapper;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.BilibiliVideoLinkParser;
import com.RobinNotBad.BiliClient.util.LinkUrlUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

public final class ClipboardVideoLinkPrompt {
    private static final String LAST_CHECKED_TIMESTAMP = "clipboard_video_last_checked_timestamp";
    private static final String LEGACY_LAST_PROMPTED_HASH = "clipboard_video_legacy_hash";
    private static boolean legacyListenerRegistered;

    private ClipboardVideoLinkPrompt() {}

    public static Runnable watchWhileResumed(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            return WindowFocusWatch.start(decor, () -> showIfPresent(activity));
        }
        // Older Android versions allow clipboard access as soon as the activity resumes.
        Runnable check = () -> showIfPresent(activity);
        decor.post(check);
        return () -> decor.removeCallbacks(check);
    }

    @RequiresApi(Build.VERSION_CODES.JELLY_BEAN_MR2)
    private static final class WindowFocusWatch {
        static Runnable start(View decor, Runnable check) {
            // Android grants clipboard access to the focused window. Post after focus is
            // dispatched so the OS has completed the transition from any dialog or overlay.
            Runnable whenFocused = () -> {
                if (decor.hasWindowFocus()) check.run();
            };
            ViewTreeObserver.OnWindowFocusChangeListener listener = focused -> {
                decor.removeCallbacks(whenFocused);
                if (focused) decor.post(whenFocused);
            };
            ViewTreeObserver registration = decor.getViewTreeObserver();
            registration.addOnWindowFocusChangeListener(listener);
            if (decor.hasWindowFocus()) decor.post(whenFocused);
            return () -> {
                decor.removeCallbacks(whenFocused);
                ViewTreeObserver current = decor.getViewTreeObserver();
                if (current.isAlive()) current.removeOnWindowFocusChangeListener(listener);
                if (current != registration && registration.isAlive())
                    registration.removeOnWindowFocusChangeListener(listener);
            };
        }
    }

    public static void showIfPresent(Activity activity) {
        if (isUnavailable(activity)) return;
        String url = readNewVideoUrl(activity);
        if (url == null) return;

        // The player uses a platform theme. Apply the app theme to the dialog only.
        ContextThemeWrapper dialogContext = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        AlertDialog dialog = new AlertDialog.Builder(dialogContext)
                .setTitle("发现分享链接")
                .setMessage("剪贴板中有一个 B 站视频，是否立即查看？")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即查看", (ignored, which) -> {
                    if (!isUnavailable(activity))
                        LinkUrlUtil.openSharedVideo(activity, url);
                })
                .create();
        TerminalDialogStyle.prepare(dialog);
        dialog.show();
    }

    private static boolean isUnavailable(Activity activity) {
        return activity == null || activity.isFinishing()
                || (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed());
    }

    private static String readNewVideoUrl(Activity activity) {
        try {
            ClipboardManager clipboard = (ClipboardManager) activity.getApplicationContext()
                    .getSystemService(Activity.CLIPBOARD_SERVICE);
            if (clipboard == null) return null;
            ClipDescription description = clipboard.getPrimaryClipDescription();
            if (description == null) return null;
            long previousTimestamp = SharedPreferencesUtil.getLong(LAST_CHECKED_TIMESTAMP, 0L);
            long timestamp = copyTimestamp(description);
            if (timestamp > 0 && timestamp == previousTimestamp) return null;
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null) return null;
            timestamp = copyTimestamp(clip.getDescription());
            if (timestamp > 0) {
                if (timestamp == previousTimestamp) return null;
                SharedPreferencesUtil.putLong(LAST_CHECKED_TIMESTAMP, timestamp);
                return videoUrlFromClip(clip);
            }

            watchLegacyClipboard(clipboard);
            String url = videoUrlFromClip(clip);
            String previousHash = SharedPreferencesUtil.getString(LEGACY_LAST_PROMPTED_HASH, "");
            if (url == null) {
                if (!previousHash.isEmpty()) SharedPreferencesUtil.removeValue(LEGACY_LAST_PROMPTED_HASH);
                return null;
            }
            String hash = ToolsUtil.md5(url);
            if (hash.equals(previousHash)) return null;
            SharedPreferencesUtil.putString(LEGACY_LAST_PROMPTED_HASH, hash);
            return url;
        } catch (SecurityException | IllegalStateException ignored) {
            return null;
        }
    }

    private static long copyTimestamp(ClipDescription description) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? description.getTimestamp() : 0L;
    }

    private static void watchLegacyClipboard(ClipboardManager clipboard) {
        if (legacyListenerRegistered) return;
        clipboard.addPrimaryClipChangedListener(() -> SharedPreferencesUtil.removeValue(LEGACY_LAST_PROMPTED_HASH));
        legacyListenerRegistered = true;
    }

    private static String videoUrlFromClip(ClipData clip) {
        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            CharSequence text = item.getText();
            String url = text == null ? null : BilibiliVideoLinkParser.extractVideoUrl(text.toString());
            if (url != null) return url;
            if (item.getUri() != null) {
                url = BilibiliVideoLinkParser.extractVideoUrl(item.getUri().toString());
                if (url != null) return url;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                String html = item.getHtmlText();
                if (html == null || html.length() > 65536) continue;
                Spanned parsed = Html.fromHtml(html);
                for (URLSpan span : parsed.getSpans(0, parsed.length(), URLSpan.class)) {
                    url = BilibiliVideoLinkParser.extractVideoUrl(span.getURL());
                    if (url != null) return url;
                }
            }
        }
        return null;
    }
}
