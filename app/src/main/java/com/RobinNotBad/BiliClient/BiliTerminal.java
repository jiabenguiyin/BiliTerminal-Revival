package com.RobinNotBad.BiliClient;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;

import androidx.annotation.Nullable;
import androidx.multidex.MultiDex;

import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.DialogActivity;
import com.RobinNotBad.BiliClient.activity.SplashActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.util.AccountManager;
import com.RobinNotBad.BiliClient.ui.ClipboardVideoLinkPrompt;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.DiagnosticLogManager;
import com.RobinNotBad.BiliClient.util.DeviceProfile;
import com.RobinNotBad.BiliClient.util.HotConfigManager;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.PlayerCompatibilityUtil;
import com.RobinNotBad.BiliClient.util.PlayerSettingsUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.UiConfigurationUtil;

import org.json.JSONException;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

public class BiliTerminal extends Application {
    public static final String RETURNING_HOME = "terminal_returning_home";

    @SuppressLint("StaticFieldLeak")
    public static Context context;

    public static boolean DPI_FORCE_CHANGE = false;

    private static WeakReference<InstanceActivity> instance = new WeakReference<>(null);
    private static volatile boolean deferredInitializationStarted;
    private static boolean cacheMuxProcess;
    private static final Map<Activity, Boolean> activities = new WeakHashMap<>();
    private Activity clipboardCheckActivity;
    private Runnable stopClipboardCheck;

    private void stopClipboardWatch() {
        if (stopClipboardCheck != null) stopClipboardCheck.run();
        stopClipboardCheck = null;
        clipboardCheckActivity = null;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // The short-lived remux process must not migrate accounts, start the UI or write the main log.
        cacheMuxProcess = inCacheMuxProcess();
        if (cacheMuxProcess) return;
        if (context == null) {
            context = this;
            ErrorCatch.getInstance().init(context);
            SharedPreferencesUtil.sharedPreferences = getSharedPreferences("default", MODE_PRIVATE);
            AccountManager.migrateCurrentAccount();
            com.RobinNotBad.BiliClient.util.MessageUnreadCounter.initialize();
            PlayerSettingsUtil.repairStoredValues();
            UiConfigurationUtil.repairStoredValues(this);
            String savedPlayer = SharedPreferencesUtil.getString("player", "null");
            if ("mtvPlayer".equals(savedPlayer)) {
                SharedPreferencesUtil.putString("player", "terminalPlayer");
            }
            DiagnosticLogManager.initialize(this);
            DeviceProfile.init(this);
            registerDiagnosticLifecycleCallbacks();
            if (!SharedPreferencesUtil.sharedPreferences.contains("player_background_opt_in_migrated")) {
                SharedPreferencesUtil.sharedPreferences.edit()
                        .putBoolean("player_background", false)
                        .putBoolean("player_background_opt_in_migrated", true)
                        .apply();
            }
            if (PlayerCompatibilityUtil.prefersSoftwareCodec()
                    && !SharedPreferencesUtil.sharedPreferences.contains("player_huawei_software_codec_migrated")) {
                SharedPreferences.Editor editor = SharedPreferencesUtil.sharedPreferences.edit();
                if (!SharedPreferencesUtil.sharedPreferences.contains("player_codec")) {
                    editor.putBoolean("player_codec", false);
                }
                editor.putBoolean("player_huawei_software_codec_migrated", true).apply();
            }
            context = getFitDisplayContext(this);

            Logu.LOGV_ENABLED = SharedPreferencesUtil.getBoolean("dev_logv", true);
            Logu.LOGD_ENABLED = SharedPreferencesUtil.getBoolean("dev_logd", true);
            Logu.LOGI_ENABLED = SharedPreferencesUtil.getBoolean("dev_logi", true);

        }
    }

    public static boolean isCacheMuxProcess() {
        return cacheMuxProcess;
    }

    private boolean inCacheMuxProcess() {
        if (Build.VERSION.SDK_INT < 18) return false;
        String expected = getPackageName() + ":cache_mux";
        if (Build.VERSION.SDK_INT >= 28) return expected.equals(Application.getProcessName());
        try {
            ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            java.util.List<ActivityManager.RunningAppProcessInfo> processes =
                    manager == null ? null : manager.getRunningAppProcesses();
            if (processes != null) {
                for (ActivityManager.RunningAppProcessInfo process : processes) {
                    if (process.pid == android.os.Process.myPid()) return expected.equals(process.processName);
                }
            }
        } catch (RuntimeException ignored) {
            // Some watch ROMs restrict the process list. Inspect only our own name.
        }
        try (java.io.FileInputStream input = new java.io.FileInputStream("/proc/self/cmdline")) {
            for (int i = 0; i < expected.length(); i++) if (input.read() != expected.charAt(i)) return false;
            return input.read() == 0;
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    private void registerDiagnosticLifecycleCallbacks() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                activities.put(activity, Boolean.TRUE);
                com.RobinNotBad.BiliClient.util.PageMotion.apply(activity);
                DiagnosticLogManager.recordLifecycle(activity, "created");
            }

            @Override
            public void onActivityStarted(Activity activity) {
                DiagnosticLogManager.recordLifecycle(activity, "started");
            }

            @Override
            public void onActivityResumed(Activity activity) {
                com.RobinNotBad.BiliClient.util.PageMotion.apply(activity);
                DiagnosticLogManager.recordLifecycle(activity, "resumed");
                stopClipboardWatch();
                if (!(activity instanceof SplashActivity) && !(activity instanceof DialogActivity)) {
                    clipboardCheckActivity = activity;
                    stopClipboardCheck = ClipboardVideoLinkPrompt.watchWhileResumed(activity);
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
                if (clipboardCheckActivity == activity) stopClipboardWatch();
                com.RobinNotBad.BiliClient.util.PageMotion.apply(activity);
                DiagnosticLogManager.recordLifecycle(activity, "paused");
            }

            @Override
            public void onActivityStopped(Activity activity) {
                DiagnosticLogManager.recordLifecycle(activity, "stopped");
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                DiagnosticLogManager.recordLifecycle(activity, "state_saved");
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                activities.remove(activity);
                com.RobinNotBad.BiliClient.util.PageMotion.forget(activity);
                DiagnosticLogManager.recordLifecycle(activity, "destroyed");
            }
        });
    }

    /** Finish the task normally so Android cannot restore an unfinished screen after a SIGKILL. */
    public static void exit(Activity caller) {
        com.RobinNotBad.BiliClient.service.DownloadService.pause();
        com.RobinNotBad.BiliClient.service.PlaybackKeepAliveService.stop(caller);
        ArrayList<Activity> open = new ArrayList<>(activities.keySet());
        if (Build.VERSION.SDK_INT >= 21) caller.finishAndRemoveTask();
        else if (Build.VERSION.SDK_INT >= 16) caller.finishAffinity();
        else caller.finish();
        for (Activity activity : open) {
            if (activity != null && !activity.isFinishing()) activity.finish();
        }
    }

    /** Keep the current home instance and normally finish the detail/player stack above it. */
    public static void returnHome(Activity caller) {
        if (caller == null || caller.isFinishing()) return;
        InstanceActivity home = getInstanceActivityOnTop();
        int task = caller.getTaskId();
        if (home != null && (home.isFinishing() || home.getTaskId() != task
                || (Build.VERSION.SDK_INT >= 17 && home.isDestroyed()))) home = null;
        if (home == caller) return;
        ArrayList<Activity> open = new ArrayList<>(activities.keySet());
        Class<? extends Activity> destination = home == null ? null : home.getClass();
        if (destination == null) {
            String first = SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, "").split(";")[0];
            android.util.Pair<String, Class<? extends InstanceActivity>> entry =
                    com.RobinNotBad.BiliClient.activity.MenuActivity.btnNames.get(first);
            destination = entry == null ? com.RobinNotBad.BiliClient.activity.video.RecommendActivity.class : entry.second;
        }
        for (Activity activity : open) {
            if (activity != null && activity != home && activity.getTaskId() == task) {
                activity.getIntent().putExtra(RETURNING_HOME, true);
            }
        }
        caller.startActivity(new Intent(caller, destination)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        for (Activity activity : open) {
            if (activity != null && activity != home && activity.getTaskId() == task && !activity.isFinishing()) {
                activity.finish();
            }
        }
    }

    /** Starts optional network work after the first activity has rendered. */
    public static synchronized void startDeferredInitialization() {
        if (deferredInitializationStarted) return;
        deferredInitializationStarted = true;
        // Apply a previously verified relay configuration before SplashActivity
        // probes Bilibili on a separate background task.
        HotConfigManager.applyCachedConfig();
        // Do not queue unread checks behind hot-config and dynamic-feed requests.
        com.RobinNotBad.BiliClient.util.MessageUnreadCounter.refresh(false);
        runBackgroundCompat(() -> {
            try {
                HotConfigManager.initialize();
            } catch (Throwable error) {
                Logu.e("startup", "hot config initialization failed: " + error);
            }

            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, true)
                    && SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0) {
                try {
                    long updateBaseline = SharedPreferencesUtil.getLong("dynamic_update_baseline", 0);
                    int updateNum = DynamicApi.checkDynamicUpdate("all", updateBaseline);
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, updateNum);
                } catch (IOException | JSONException e) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
                }
            }

        });
    }

    public static synchronized void prepareForAccountChange() {
        deferredInitializationStarted = false;
    }

    /** Keeps old Dalvik startup independent from coroutine initialization. */
    public static void runBackgroundCompat(Runnable runnable) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.ICE_CREAM_SANDWICH_MR1) {
            new Thread(runnable, "bili-legacy-startup").start();
        } else {
            CenterThreadPool.run(runnable);
        }
    }

    public static void setInstance(InstanceActivity instanceActivity) {
        instance = new WeakReference<>(instanceActivity);
    }

    @Nullable
    public static InstanceActivity getInstanceActivityOnTop() {
        return instance.get();
    }

    /**
     * 重写attachBaseContext方法，用于调整应用内dpi
     * 尝试下这种风格代码是否会导致低版本设备异常
     *
     * @param old The origin context.
     */
    public static Context getFitDisplayContext(Context old) {
        float dpiTimes = UiConfigurationUtil.normalizeScale(
                SharedPreferencesUtil.getFloat("dpi", UiConfigurationUtil.DEFAULT_SCALE));
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return old;
        try {
            DisplayMetrics displayMetrics = old.getResources().getDisplayMetrics();
            Configuration configuration = new Configuration(old.getResources().getConfiguration());
            int baseDensity = Math.max(UiConfigurationUtil.MIN_DENSITY_DPI, displayMetrics.densityDpi);
            int storedDensity = SharedPreferencesUtil.getInt("density", -1);
            int shortestSide = Math.min(displayMetrics.widthPixels, displayMetrics.heightPixels);
            int densityBase = storedDensity >= UiConfigurationUtil.MIN_DENSITY_DPI
                    ? UiConfigurationUtil.normalizeDensity(storedDensity, baseDensity, shortestSide)
                    : baseDensity;
            int fittedDensity = UiConfigurationUtil.densityForScale(
                    dpiTimes, densityBase, shortestSide);
            if (!DPI_FORCE_CHANGE && fittedDensity == displayMetrics.densityDpi) return old;
            configuration.densityDpi = fittedDensity;
            return old.createConfigurationContext(configuration);
        } catch (Exception e) {
            //MsgUtil.err(e,old);
            return old;
        }
    }

    public static int getVersion() throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
    }

    public static boolean isDebugBuild() {
        return "debug".equals(BuildConfig.BUILD_TYPE);
    }

    public static void jumpToVideo(Context context, long aid) {
        TerminalContext.getInstance().enterVideoDetailPage(context, aid);
    }

    public static void jumpToVideo(Context context, String bvid) {
        TerminalContext.getInstance().enterVideoDetailPage(context, bvid);
    }

    public static void jumpToArticle(Context context, long cvid) {
        TerminalContext.getInstance().enterArticleDetailPage(context, cvid);
    }

    public static void jumpToUser(Context context, long mid) {
        Intent intent = new Intent();
        intent.setClass(context, UserInfoActivity.class);
        intent.putExtra("mid", mid);
        context.startActivity(intent);
    }

}
