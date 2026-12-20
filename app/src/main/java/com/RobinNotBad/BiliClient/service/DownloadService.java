package com.RobinNotBad.BiliClient.service;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.annotation.MainThread;
import androidx.core.app.NotificationCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.CachedVideoMuxer;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RequestCancellation;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

import okhttp3.HttpUrl;
import okhttp3.Response;

public class DownloadService extends Service {
    private static final Handler CACHE_UI = new Handler(Looper.getMainLooper());
    private static final Set<Runnable> CACHE_COMPLETION_LISTENERS = new HashSet<>();

    public static volatile boolean started;
    public static volatile int exitCode;
    public static volatile float percent = -1;
    public static volatile String state;
    public static volatile DownloadSection section;
    private static long firstDown = -1;
    private static volatile boolean pauseRequested;
    private static volatile long deleteRequestedId = -1;
    private static volatile boolean workerRunning;
    private static volatile RequestCancellation transferRequest;

    final String NOTIFICATION_CHANNEL_ID = "biliterminal_download";
    final int FOREGROUND_ID = 1027;
    NotificationCompat.Builder statusBuilder, completionBuilder;
    NotificationManager notifyManager;
    PowerManager.WakeLock wakeLock;

    private String exitMessage = null;
    private String failureDetail;

    private Timer toastTimer, notifyTimer;

    private static final int NORMAL = 0;
    private static final int ERR_NETWORK = -1;
    private static final int ERR_JSON = -2;
    private static final int ERR_FILE = -3;
    private static final int ERR_DATABASE = -4;
    private static final int ERR_MERGE = -5;
    private static final int ERR_UNKNOWN = -7;
    private static final int EXIT_PAUSED = 1;
    private static final int EXIT_DELETED = 2;
    private static final int RECONNECT = 3;
    private static final int RESTART_TRANSFER = 4;
    private static final long[] RECONNECT_DELAYS_MS = {1500L, 3000L, 6000L};
    private static final long NETWORK_WAIT_MS = 120000L;
    private static final Pattern PARTIAL_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final Pattern UNSATISFIED_RANGE = Pattern.compile("bytes \\*/(\\d+)");

    public DownloadService() {
    }

    @Override
    public void onCreate() {
        super.onCreate();

        Logu.d("onCreate");

        notifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BiliClient:DownloadService");
            wakeLock.setReferenceCounted(false);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, "哔哩终端下载服务",
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("哔哩终端下载服务");
            channel.setSound(null, null);
            channel.enableVibration(false);

            notifyManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, DownloadListActivity.class);
        @SuppressLint("UnspecifiedImmutableFlag")
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, 0);
        statusBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载视频中")
                .setProgress(100, 0, false)
                .setContentIntent(pendingIntent)
                .setSound(null)
                .setVibrate(null)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);

        completionBuilder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.mipmap.icon)
                .setContentTitle("下载完成")
                .setContentIntent(pendingIntent)
                .setOngoing(false)
                .setSound(null)
                .setVibrate(null)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @SuppressLint("MutatingSharedPrefs")
    @Override
    public int onStartCommand(Intent serviceIntent, int flags, int startId) {
        Logu.d("onStartCommand");
        startForeground(FOREGROUND_ID, statusBuilder.build());
        acquireWakeLock();

        if (workerRunning) return Service.START_STICKY;

        started = true;
        workerRunning = true;
        pauseRequested = false;
        deleteRequestedId = -1;
        exitCode = ERR_UNKNOWN;
        startNotifyProgress();

        CenterThreadPool.run(() -> {
            boolean failed = false;
            boolean anySubtitlesSkipped = false;
            int completed = 0;
            int mergeFailures = 0;
            try {
            resetInterruptedDownloads();
            while (!failed && started) {
                DownloadSection section_tmp = getFirst();
                if (section_tmp == null)
                    break;

                section = section_tmp;
                failureDetail = null;

                try {
                    setState(section.id, "downloading");
                    toastState("检查缓存进度");
                    refreshDownloadList();
                    VideoStorageUtil.Node existing = section.getStoragePath(this, false);
                    PendingMux pending = PendingMux.read(this, section, existing);
                    PlayerData data = section.toPlayerData();
                    int result = NORMAL;
                    if (pending == null) {
                        toastState("获取下载链接");
                        result = withReconnect(() -> resolveDownload(section_tmp, data));
                        if (result != NORMAL) {
                            failed = true;
                            exitCode = result;
                            continue;
                        }
                    }

                    VideoStorageUtil.Node fileSign = null;

                    VideoStorageUtil.Node path = existing != null ? existing : section.getStoragePath(this, true);
                    if (path == null) {
                        failed = true;
                        exitCode = ERR_FILE;
                        continue;
                    }

                    boolean subtitlesSkipped = false;
                    if (pending != null) {
                        fileSign = path.find(".DOWNLOADING");
                        subtitlesSkipped = pending.subtitlesSkipped;
                        Logu.d("download", "从本地音视频轨继续合并");
                        result = mergeTracks(path, pending);
                    } else switch (section.type) {
                        case "video_single":
                        case "video_multi":
                            boolean multi = "video_multi".equals(section.type);
                            VideoStorageUtil.Node parent = multi ? VideoStorageUtil.taskDirectory(
                                    this, section.storageMode, section.storageRef, section.title, null, true) : path;
                            fileSign = path.getOrCreateFile(".DOWNLOADING", "application/octet-stream");

                            toastState("下载封面");
                            VideoStorageUtil.Node cover = parent.getOrCreateFile("cover.png", "image/png");
                            if (cover.length() == 0L) {
                                result = downFile(section.url_cover, cover);
                                if (result != NORMAL) {
                                    Logu.d("下载封面失败，继续下载视频");
                                }
                            }

                            if (!section.isAudioOnly()) {
                                toastState("下载字幕");
                                subtitlesSkipped = !downSubtitles(section_tmp.aid, section_tmp.cid, path);
                                if (!started) {
                                    failed = true;
                                    exitCode = getStoppedExitCode();
                                    continue;
                                }

                                toastState("下载弹幕");
                                result = withReconnect(() -> downDanmaku(data.danmakuUrl,
                                        path.getOrCreateFile("danmaku.xml", "text/xml")));
                                if (result != NORMAL && (section.episodeId<=0||result==EXIT_PAUSED||result==EXIT_DELETED)) {
                                    failed = true;
                                    exitCode = result;
                                    continue;
                                }
                            }

                            if (section.isAudioOnly()) {
                                toastState("下载音频");
                                result = downFile(data.audioUrl, data.audioBackupUrls,
                                        path.getOrCreateFile("audio.m4a", "audio/mp4"));
                            } else {
                                toastState("下载视频");
                                result = downloadVideo(data, path, subtitlesSkipped);
                            }
                            break;
                    }

                    if (result == ERR_MERGE && started) {
                        setFailure(section.id, failureText());
                        mergeFailures++;
                        section = null;
                        refreshDownloadList();
                        continue;
                    }
                    if (result != NORMAL) {
                        failed = true;
                        exitCode = result;
                        continue;
                    }
                    if (!started) {
                        failed = true;
                        exitCode = getStoppedExitCode();
                        continue;
                    }
                    com.RobinNotBad.BiliClient.player.CachedCollectionMetadata.writeCompleted(this, section, path);
                    if (fileSign != null && !fileSign.deleteRecursive()) {
                        failed = true;
                        exitCode = ERR_FILE;
                        failureDetail = "缓存已写入，但无法更新完成状态，请检查存储权限后重试";
                        continue;
                    }
                    if (pending != null || !section.isAudioOnly() && data.audioUrl != null && !data.audioUrl.isEmpty()) {
                        cleanMergedTracks(path);
                    }
                    deleteSection(section.id);
                    completed++;
                    anySubtitlesSkipped |= subtitlesSkipped;
                    notifyCacheCompleted();
                    notifyCompletion((subtitlesSkipped ? "视频已缓存，字幕未完整保存\n" : "下载成功：\n")
                            + section.name_short, (int) section.id);
                    section = null;
                } catch (IOException e) {
                    failed = true;
                    exitCode = ERR_FILE;
                    setState(section.id, "error");
                } finally {
                    if (failed && section != null) {
                        if (exitCode == EXIT_DELETED) {
                            long deletedId = section.id;
                            VideoStorageUtil.Node deletedFolder = null;
                            try {
                                deletedFolder = section.getStoragePath(this, false);
                            } catch (IOException ignored) {
                            }
                            deleteSection(deletedId);
                            if (deletedFolder != null) deletedFolder.deleteRecursive();
                            // Keep the task active until both the queue and storage are clean.
                            section = null;
                        } else if (exitCode == EXIT_PAUSED)
                            setState(section.id, "none");
                        else
                            setFailure(section.id, failureText());
                        refreshDownloadList();
                    }
                }
            }
            } catch (Exception error) {
                failed = true;
                exitCode = ERR_UNKNOWN;
                failureDetail = "下载中断，已保留进度，请重试";
                if (section != null) setFailure(section.id, failureDetail);
                Logu.e("download", "worker failed: " + error.getClass().getSimpleName());
            }
            if (!failed && !started && section != null) {
                failed = true;
                exitCode = getStoppedExitCode();
                if (exitCode == EXIT_PAUSED) setState(section.id, "none");
                else setFailure(section.id, failureText());
            }
            refreshDownloadList();

            if (!failed) {
                exitCode = NORMAL;
                exitMessage = completed > 0 ? "全部下载完成" : "没有等待下载的任务，请在下载列表查看失败原因";
                if (anySubtitlesSkipped) exitMessage = "下载完成，部分字幕未能保存";
                if (mergeFailures > 0) {
                    exitCode = ERR_MERGE;
                    exitMessage = mergeFailures + " 个视频合并失败，已保留音视频轨，可在下载列表重试";
                }
            } else
                switch (exitCode) {
                    case ERR_NETWORK:
                        exitMessage = "下载失败，网络错误";
                        break;
                    case ERR_JSON:
                        exitMessage = "下载失败，视频链接获取错误";
                        break;
                    case ERR_FILE:
                        exitMessage = "下载失败，文件错误";
                        break;
                    case ERR_DATABASE:
                        exitMessage = "下载失败，数据库错误";
                        break;
                    case ERR_UNKNOWN:
                        exitMessage = "下载被系统中断，请重新点击继续";
                        break;
                    case EXIT_PAUSED:
                        exitMessage = "下载已暂停";
                        break;
                    case EXIT_DELETED:
                        exitMessage = "下载任务已删除";
                        break;
                    default:
                        exitMessage = "下载失败，未知错误";
                }
            if (failed && exitCode < 0) exitMessage = failureText() + "，请在下载列表点击重试";
            // Report while the worker still owns its result. onDestroy used to
            // skip this after section had already been cleared, losing all feedback.
            notifyExit(exitMessage);
            section = null;
            workerRunning = false;
            stopSelf(startId);
        });

        return Service.START_STICKY;
    }

    private void fakeDownload() {
        setState(section.id, "downloading");
        percent = 0;
        refreshDownloadList();
        try {
            Thread.sleep(3000);
        } catch (Exception ignored) {
        }

        deleteSection(section.id);
        notifyCacheCompleted();
    }

    private void toastState(String newState) {
        percent = -1;
        state = newState;
        failureDetail = null;
        if (toastTimer != null)
            toastTimer.cancel();
    }

    private String failureText() {
        if (failureDetail != null && !failureDetail.isEmpty()) return failureDetail;
        if (exitCode == ERR_FILE) return (state == null ? "下载" : state) + "失败，无法写入文件，请检查存储空间和授权";
        if (exitCode == ERR_JSON) return (state == null ? "下载" : state) + "失败，返回数据异常";
        if (exitCode == ERR_NETWORK) return (state == null ? "下载" : state) + "失败，网络连接异常";
        return "下载中断，已保留进度";
    }

    private int transferFailure(int code, String detail) {
        failureDetail = (state == null ? "下载" : state) + "失败：" + detail;
        Logu.e("download", failureDetail);
        return code;
    }

    private interface DownloadAttempt {
        int run() throws IOException;
    }

    private int withReconnect(DownloadAttempt attempt) throws IOException {
        String phase = state;
        try {
            for (int retries = 0; started; retries++) {
                int result = attempt.run();
                if (!started) return getStoppedExitCode();
                if (result == NORMAL) failureDetail = null;
                if (result != RECONNECT) return result;
                if (retries == RECONNECT_DELAYS_MS.length) {
                    failureDetail += "，自动重连未成功";
                    return ERR_NETWORK;
                }
                state = "网络中断，正在重连（" + (retries + 1) + "/" + RECONNECT_DELAYS_MS.length + "）";
                if (!waitForNetwork(RECONNECT_DELAYS_MS[retries])) {
                    if (!started) return getStoppedExitCode();
                    failureDetail = "等待网络恢复超时，已保留进度";
                    return ERR_NETWORK;
                }
                state = phase;
            }
            return getStoppedExitCode();
        } finally {
            state = phase;
        }
    }

    private boolean waitForNetwork(long delayMs) {
        long now = SystemClock.elapsedRealtime();
        long retryAt = now + delayMs;
        long deadline = now + NETWORK_WAIT_MS;
        while (started && now < deadline) {
            if (now >= retryAt && isNetworkConnected()) return true;
            SystemClock.sleep(250);
            now = SystemClock.elapsedRealtime();
        }
        return false;
    }

    private boolean isNetworkConnected() {
        try {
            ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (manager == null) return true;
            NetworkInfo active = manager.getActiveNetworkInfo();
            return active != null && active.isConnected();
        } catch (SecurityException ignored) {
            return true;
        }
    }

    private int resolveDownload(DownloadSection task, PlayerData data) {
        try {
            data.qn = task.qn;
            if (task.episodeId > 0) {
                verifyDownloadAccount(task);
                com.RobinNotBad.BiliClient.api.BangumiDownloadApi.resolve(data);
                if (data.qn != task.qn)
                    throw new JSONException("所选缓存画质暂不可用，请删除该任务后重新选择可用画质");
                verifyDownloadAccount(task);
            } else if (task.isAudioOnly()) {
                PlayerApi.getAudioForDownload(data);
            } else {
                PlayerApi.getVideoForDownload(data);
            }
            return NORMAL;
        } catch (JSONException error) {
            failureDetail = downloadLinkFailure(error);
            return ERR_JSON;
        } catch (IOException error) {
            return transferFailure(RECONNECT, "网络连接中断");
        }
    }

    private static void verifyDownloadAccount(DownloadSection task) throws JSONException {
        if (task.accountMid > 0 && task.accountMid !=
                com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getLong("mid", 0)) {
            throw new JSONException("该番剧缓存任务属于其他账号，请切回原账号后重试");
        }
    }

    private void startNotifyProgress() {
        notifyTimer = new Timer();
        notifyTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                DownloadSection active = section;
                if (active == null || notifyTimer == null)
                    return;

                statusBuilder.setContentText(state + "：" + active.name_short);
                float progress = percent;
                statusBuilder.setProgress(100, Math.max(0, (int) (progress * 100)), progress < 0);
                notifyManager.notify(FOREGROUND_ID, statusBuilder.build());
            }
        }, 500, 500);
    }

    private void notifyExit(String content) {
        MsgUtil.showMsg(content);
        notifyManager.cancel(FOREGROUND_ID);
        completionBuilder.setContentTitle("下载结束");
        completionBuilder.setContentText(content);
        completionBuilder.setProgress(0, 0, false);
        notifyManager.notify(2, completionBuilder.build());
    }

    private void notifyCompletion(String content, int id) {
        MsgUtil.showMsg(content);
        completionBuilder.setContentText(content);
        notifyManager.notify(id % 100 + 100, completionBuilder.build());
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock != null && !wakeLock.isHeld())
                wakeLock.acquire(60 * 60 * 1000L);
        } catch (Exception e) {
            Logu.e("download", "wake lock acquire failed: " + e);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld())
                wakeLock.release();
        } catch (Exception e) {
            Logu.e("download", "wake lock release failed: " + e);
        }
    }

    private void refreshDownloadList() {
        if (DownloadListActivity.weakRef != null && DownloadListActivity.weakRef.get() != null) {
            DownloadListActivity.weakRef.get().refreshList(true);
        }
    }

    @MainThread
    public static void addCacheCompletionListener(Runnable listener) {
        CACHE_COMPLETION_LISTENERS.add(listener);
    }

    @MainThread
    public static void removeCacheCompletionListener(Runnable listener) {
        CACHE_COMPLETION_LISTENERS.remove(listener);
    }

    private void notifyCacheCompleted() {
        CACHE_UI.post(() -> {
            for (Runnable listener : new ArrayList<>(CACHE_COMPLETION_LISTENERS)) listener.run();
        });
    }

    /** Subtitle failures are local to each track. The caller handles pause and delete separately. */
    private boolean downSubtitles(long aid, long cid, VideoStorageUtil.Node folder) {
        RequestCancellation request = new RequestCancellation();
        transferRequest = request;
        try {
            if (!started) return false;
            SubtitleLink[] links = PlayerApi.getSubtitleLinks(aid, cid, request);
            VideoStorageUtil.Node directory = folder.find("subtitles");
            Set<String> saved = new HashSet<>();
            boolean complete = true;
            for (SubtitleLink link : links) {
                if (!started) return false;
                if (link.id == -1) continue;
                try {
                    String base = FileUtil.stringToFile(link.lang);
                    String name = base + ".json";
                    for (int index = 2; saved.contains(name); index++) name = base + "-" + index + ".json";
                    if (directory != null && PlayerApi.hasUsableSubtitle(this, directory.find(name))) {
                        saved.add(name);
                        continue;
                    }
                    byte[] bytes = PlayerApi.getSubtitleForDownload(link.url, request);
                    if (!started) return false;
                    if (directory == null) directory = folder.getOrCreateDirectory("subtitles");
                    VideoStorageUtil.Node file = directory.getOrCreateFile(name, "application/json");
                    try (OutputStream output = file.openOutput(false)) {
                        output.write(bytes);
                    } catch (IOException | RuntimeException error) {
                        file.deleteRecursive();
                        throw error;
                    }
                    saved.add(name);
                } catch (IOException | JSONException | RuntimeException error) {
                    if (!started) return false;
                    complete = false;
                    Logu.w("download", "跳过不可用的字幕轨：" + error.getClass().getSimpleName());
                }
            }
            return complete;
        } catch (IOException | JSONException | RuntimeException error) {
            if (started) Logu.w("download", "跳过不可用的字幕列表：" + error.getClass().getSimpleName());
            return false;
        } finally {
            transferRequest = null;
        }
    }

    private String downloadLinkFailure(JSONException error) {
        if (error instanceof PlayerApi.PlayApiException) {
            int code = ((PlayerApi.PlayApiException) error).code;
            if (code == -101) return "获取下载链接需要登录 B 站（-101）";
            return "获取下载链接失败，B 站返回代码 " + code + "，请确认该分 P 可以播放";
        }
        String message = error.getMessage();
        if (message != null && (section.episodeId > 0 || message.startsWith("所选清晰度"))) return message;
        return "B 站未返回可用的下载链接，请确认该分 P 可以播放或重新选择画质";
    }

    private int downloadVideo(PlayerData data, VideoStorageUtil.Node folder, boolean subtitlesSkipped) throws IOException {
        String videoUrl = data.videoUrl;
        String audioUrl = data.audioUrl;
        if (audioUrl == null || audioUrl.isEmpty() || Build.VERSION.SDK_INT < 18) {
            return downFile(videoUrl, data.videoBackupUrls, folder.getOrCreateFile("video.mp4", "video/mp4"));
        }
        VideoStorageUtil.Node video = downloadTrack(folder, videoUrl, "video");
        int result = downFile(videoUrl, data.videoBackupUrls, video);
        if (result != NORMAL) return result;
        toastState("下载音轨");
        VideoStorageUtil.Node audio = downloadTrack(folder, audioUrl, "audio");
        result = downFile(audioUrl, data.audioBackupUrls, audio);
        if (result != NORMAL) return result;
        PendingMux pending = new PendingMux(video, audio, subtitlesSkipped);
        pending.save(section, folder);
        return mergeTracks(folder, pending);
    }

    private int mergeTracks(VideoStorageUtil.Node folder, PendingMux pending) {
        long began = SystemClock.elapsedRealtime();
        toastState("准备合并音视频");
        try {
            boolean saved = CachedVideoMuxer.merge(this, folder, pending.video, pending.audio, () -> !started,
                    new CachedVideoMuxer.Progress() {
                        @Override public void onStage(String stage) {
                            if (!started) return;
                            Logu.d("download", "mux stage=" + stage + " elapsed_ms=" + (SystemClock.elapsedRealtime() - began));
                            toastState(stage);
                        }
                        @Override public void onProgress(float value) {
                            if (started) percent = value;
                        }
                    });
            if (!saved || !started) return getStoppedExitCode();
            return NORMAL;
        } catch (IOException | SecurityException error) {
            if (!started) return getStoppedExitCode();
            return transferFailure(ERR_MERGE, error instanceof CacheMuxService.StalledException
                    ? "合并长时间无进展，已保留音视频轨" : "已保留音视频轨，请检查存储空间及权限后重试");
        } finally {
            Logu.d("download", "mux end stage=" + state + " progress=" + percent + " stopped=" + !started
                    + " elapsed_ms=" + (SystemClock.elapsedRealtime() - began));
        }
    }

    private static void cleanMergedTracks(VideoStorageUtil.Node folder) {
        for (VideoStorageUtil.Node child : folder.listChildren()) {
            String name = child.getName();
            if (name != null && name.startsWith(".cache-dash-") && child.isFile()) child.deleteRecursive();
        }
    }

    private static VideoStorageUtil.Node downloadTrack(VideoStorageUtil.Node folder, String url, String kind)
            throws IOException {
        String path = android.net.Uri.parse(url).getPath();
        String stream = Integer.toHexString(path == null ? url.hashCode() : path.hashCode());
        return folder.getOrCreateFile(".cache-dash-" + kind + "-" + stream + ".m4s", "application/octet-stream");
    }

    private static final class TransferProgress {
        final boolean allowRangeRestart;
        long total = -1;
        long written = -1;
        String etag;
        boolean rangeRestarted;
        boolean restartPending;

        TransferProgress(boolean allowRangeRestart) {
            this.allowRangeRestart = allowRangeRestart;
        }
    }

    private int downFile(String url, VideoStorageUtil.Node file) throws IOException {
        return transferFile(url, Collections.emptyList(), file, new TransferProgress(false));
    }

    private int downFile(String url, List<String> backups, VideoStorageUtil.Node file) throws IOException {
        TransferProgress progress = new TransferProgress(true);
        return withReconnect(() -> transferFile(url, backups, file, progress));
    }

    private int transferFile(String url, List<String> backups, VideoStorageUtil.Node file,
                             TransferProgress progress) {
        RequestCancellation request = new RequestCancellation();
        transferRequest = request;
        try {
            while (started) {
                long existingSize = progress.restartPending ? 0L : file.length();
                if (progress.written >= 0 && progress.written != existingSize) {
                    return transferFailure(ERR_FILE, "已保存文件大小发生变化，已保留文件");
                }
                ArrayList<String> headers = new ArrayList<>(NetWorkUtil.webHeaders);
                Collections.addAll(headers, "Accept-Encoding", "identity");
                if (existingSize > 0L) {
                    Collections.addAll(headers, "Range", "bytes=" + existingSize + "-");
                    if (progress.etag != null) Collections.addAll(headers, "If-Range", progress.etag);
                }
                try (Response response = openDownload(url, backups, headers, request)) {
                    if (!started) return getStoppedExitCode();
                    int result = writeTransfer(response, file, existingSize, progress);
                    if (result != RESTART_TRANSFER) return result;
                } catch (IOException error) {
                    return started ? transferFailure(RECONNECT, "网络连接中断，已保留进度") : getStoppedExitCode();
                }
                // This range was rejected. Keep the old file until the new response delivers data.
                progress.rangeRestarted = true;
                progress.restartPending = true;
                progress.total = -1;
                progress.written = -1;
                progress.etag = null;
                percent = -1;
            }
            return getStoppedExitCode();
        } finally {
            transferRequest = null;
        }
    }

    private int writeTransfer(Response response, VideoStorageUtil.Node file, long existingSize,
                              TransferProgress progress) {
        String range = response.header("Content-Range", "");
        String etag = response.header("ETag");
        boolean changedTag = progress.etag != null && etag != null && !progress.etag.equals(etag);
        if (response.code() == 416 && existingSize > 0L) {
            Matcher unsatisfied = UNSATISFIED_RANGE.matcher(range);
            if (!changedTag && unsatisfied.matches() && Long.toString(existingSize).equals(unsatisfied.group(1))
                    && (progress.total < 0L || progress.total == existingSize)) {
                percent = 1f;
                return NORMAL;
            }
            if (progress.allowRangeRestart && !progress.rangeRestarted && response.header("Retry-After") == null) {
                return RESTART_TRANSFER;
            }
            return transferFailure(ERR_NETWORK, "续传范围被拒绝（HTTP 416），已保留进度");
        }
        if (!response.isSuccessful()) {
            return transferFailure(canRetryHttp(response) ? RECONNECT : ERR_NETWORK,
                    "服务器返回 HTTP " + response.code());
        }
        if (response.body() == null) return transferFailure(RECONNECT, "服务器未返回文件内容");
        String contentType = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
        if (contentType.startsWith("text/") || contentType.startsWith("application/json"))
            return transferFailure(ERR_NETWORK, "服务器返回了错误信息，未获取到文件");

        long responseSize = response.body().contentLength();
        long totalSize = responseSize;
        long responseEnd = responseSize;
        boolean append = existingSize > 0;
        if (response.code() == 206) {
            Matcher partial = PARTIAL_RANGE.matcher(range);
            if (!partial.matches())
                return transferFailure(ERR_NETWORK, "续传范围不匹配，已保留进度");
            try {
                long start = Long.parseLong(partial.group(1));
                long end = Long.parseLong(partial.group(2));
                totalSize = Long.parseLong(partial.group(3));
                if (start != existingSize || end < start || end >= totalSize
                        || (responseSize >= 0 && responseSize != end - start + 1)) {
                    return transferFailure(ERR_NETWORK, "续传范围不匹配，已保留进度");
                }
                responseEnd = end + 1;
            } catch (NumberFormatException error) {
                return transferFailure(ERR_NETWORK, "续传范围不匹配，已保留进度");
            }
        } else if (append) {
            // A full response must never erase or be appended to the user's partial file.
            return transferFailure(ERR_NETWORK, "服务器不支持本次续传（HTTP " + response.code() + "），已保留进度");
        }
        if ((progress.total >= 0 && totalSize != progress.total) || changedTag) {
            return transferFailure(ERR_NETWORK, "下载文件已变化，已保留进度");
        }
        int count;
        InputStream input = response.body().byteStream();
        byte[] buffer = new byte[1024 * 10];
        if (existingSize > 0 && totalSize > 0) percent = (float) existingSize / totalSize;
        try {
            count = input.read(buffer);
        } catch (IOException error) {
            return interruptedTransfer();
        }
        if (!started) return getStoppedExitCode();
        if (count <= 0) return transferFailure(RECONNECT, "文件未下载完整，已保留进度");
        if (responseEnd >= 0 && count > responseEnd - existingSize)
            return transferFailure(ERR_NETWORK, "收到超出续传范围的数据，已保留进度");

        if (etag != null && etag.startsWith("\"")) progress.etag = etag;
        progress.total = totalSize;
        progress.written = existingSize;

        try (OutputStream output = file.openOutput(append)) {
            progress.restartPending = false;
            while (started && count >= 0) {
                if (responseEnd >= 0 && count > responseEnd - progress.written)
                    return transferFailure(ERR_NETWORK, "收到超出续传范围的数据，已保留进度");
                output.write(buffer, 0, count);
                progress.written += count;
                if (totalSize > 0) percent = (float) progress.written / totalSize;
                try {
                    count = input.read(buffer);
                } catch (IOException error) {
                    return interruptedTransfer();
                }
            }
            output.flush();
        } catch (IOException | SecurityException error) {
            return transferFailure(ERR_FILE, "无法写入文件，请检查存储空间和授权");
        }
        if (!started) return getStoppedExitCode();
        if (progress.written == 0 || (totalSize >= 0 && progress.written != totalSize))
            return transferFailure(RECONNECT, "文件未下载完整，已保留进度");
        percent = 1f;
        return NORMAL;
    }

    private int interruptedTransfer() {
        return started ? transferFailure(RECONNECT, "传输中断，已保留进度") : getStoppedExitCode();
    }

    private static boolean canRetryHttp(Response response) {
        if (response.header("Retry-After") != null) return false;
        return response.code() == 408 || canSwitchDownloadSource(response.code());
    }

    private static boolean canSwitchDownloadSource(int code) {
        return code >= 500 && code < 600 && code != 501 && code != 505 && code != 511;
    }

    private Response openDownload(String primary, List<String> backups, ArrayList<String> headers,
                                  RequestCancellation cancellation) throws IOException {
        List<String> urls = new ArrayList<>(3);
        if (primary != null && HttpUrl.parse(primary) != null) urls.add(primary);
        for (String backup : backups) {
            if (urls.size() == 3) break;
            if (backup != null && HttpUrl.parse(backup) != null && !urls.contains(backup)) urls.add(backup);
        }
        for (int index = 0; index < urls.size() && started; index++) {
            boolean last = index + 1 == urls.size();
            Response response;
            try {
                response = NetWorkUtil.getCancellable(urls.get(index), headers, cancellation);
            } catch (IOException error) {
                if (last || !started) throw error;
                continue;
            }
            // Try only addresses for this representation already supplied by the playback API.
            // Preserve explicit denials and rate limits, and never restart a partially written transfer.
            int code = response.code();
            if (last || !started || !canSwitchDownloadSource(code)
                    || response.header("Retry-After") != null) return response;
            response.close();
        }
        throw new IOException("没有可用的下载地址");
    }

    private int getStoppedExitCode() {
        if (section != null && deleteRequestedId == section.id) return EXIT_DELETED;
        if (pauseRequested) return EXIT_PAUSED;
        return ERR_UNKNOWN;
    }

    private int downDanmaku(String danmaku, VideoStorageUtil.Node danmakuFile) {
        RequestCancellation request = new RequestCancellation();
        transferRequest = request;
        try {
            if (!started) return getStoppedExitCode();
            byte[] bytes;
            try (Response response = NetWorkUtil.getCancellable(danmaku, NetWorkUtil.webHeaders, request)) {
                if (!response.isSuccessful())
                    return transferFailure(canRetryHttp(response) ? RECONNECT : ERR_NETWORK,
                            "服务器返回 HTTP " + response.code());
                if (response.body() == null) return transferFailure(RECONNECT, "服务器未返回弹幕内容");
                bytes = decompress(response.body().bytes());
            } catch (IOException error) {
                return started ? transferFailure(RECONNECT, "网络连接中断") : getStoppedExitCode();
            }
            if (!started) return getStoppedExitCode();
            try (OutputStream output = danmakuFile.openOutput(false)) {
                output.write(bytes);
                output.flush();
            } catch (IOException e) {
                return ERR_FILE;
            }
            return NORMAL;
        } finally {
            transferRequest = null;
        }
    }

    @Override
    public void onDestroy() {
        Logu.d("结束");

        cancelTransfer();
        percent = -1;
        state = null;

        if (toastTimer != null)
            toastTimer.cancel();
        toastTimer = null;

        if (notifyTimer != null)
            notifyTimer.cancel();
        notifyTimer = null;
        releaseWakeLock();

        if (exitMessage == null)
            exitMessage = "下载服务已退出";

        Logu.d("退出下载服务");
        // The active worker owns this reference until its cleanup block completes.
        if (section != null && !workerRunning) {
            final long id = section.id;
            VideoStorageUtil.Node resolvedFolder = null;
            try {
                resolvedFolder = section.getStoragePath(this, false);
            } catch (IOException ignored) {
            }
            final VideoStorageUtil.Node folder = resolvedFolder;
            section = null;

            CenterThreadPool.run(() -> {
                notifyExit(exitMessage);
                if (exitCode != NORMAL) {
                    if (exitCode == EXIT_PAUSED) setState(id, "none");
                    else setFailure(id, "下载服务中断，已保留进度");
                    // Keep failed tasks and their partial files so the user can
                    // retry from the download list. Only an explicit delete
                    // is allowed to remove the task directory.
                    if (exitCode == EXIT_DELETED) {
                        if (folder != null) folder.deleteRecursive();
                    }
                }
                refreshDownloadList();
            });
        }

        super.onDestroy();
    }

    public static byte[] decompress(byte[] data) {
        byte[] output;
        Inflater decompresser = new Inflater(true);// 这个true是关键
        decompresser.reset();
        decompresser.setInput(data);
        ByteArrayOutputStream o = new ByteArrayOutputStream(data.length);
        try {
            byte[] buf = new byte[2048];
            while (!decompresser.finished()) {
                int i = decompresser.inflate(buf);
                o.write(buf, 0, i);
            }
            output = o.toByteArray();
        } catch (Exception e) {
            output = data;
            e.printStackTrace();
        } finally {
            try {
                o.close();
                decompresser.end();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return output;
    }

    public static DownloadSection getFirst() {
        Cursor cursor = null;
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getReadableDatabase();

            if (firstDown >= 0) {
                cursor = database.rawQuery("select * from download where id=? limit 1",
                        new String[]{String.valueOf(firstDown)});
                if (cursor != null && cursor.getCount() == 0) {
                    cursor.close();
                    cursor = null;
                }
            }
            if (cursor == null)
                cursor = database.rawQuery("select * from download where state!=? order by id asc limit 1", new String[]{"error"});

            firstDown = -1;

            if (cursor == null || cursor.getCount() == 0)
                return null;

            cursor.moveToFirst();
            return new DownloadSection(cursor);
        } catch (Exception e) {
            MsgUtil.err(e);
            return null;
        } finally {
            if (cursor != null)
                cursor.close();
            if (database != null)
                database.close();
        }
    }

    public static ArrayList<DownloadSection> getAll() {
        Cursor cursor = null;
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getReadableDatabase();
            cursor = database.rawQuery("select * from download", null);
            if (cursor == null || cursor.getCount() == 0)
                return null;

            ArrayList<DownloadSection> list = new ArrayList<>();
            while (cursor.moveToNext()) {
                list.add(new DownloadSection(cursor));
            }
            return list;
        } catch (Exception e) {
            MsgUtil.err(e);
            return new ArrayList<>();
        } finally {
            if (cursor != null)
                cursor.close();
            if (database != null)
                database.close();
        }
    }

    public static void deleteSection(long id) {
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getWritableDatabase();
            database.execSQL("delete from download where id=?", new Object[]{id});
            database.close();
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null)
                database.close();
        }
    }

    public static void clear() {
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getWritableDatabase();
            database.execSQL("delete from download", new Object[]{});
            database.close();
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null)
                database.close();
        }
    }

    public static void setState(long id, String state) {
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getWritableDatabase();
            database.execSQL("update download set state=?, last_error='' where id=?", new Object[]{state, id});
            database.close();
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null)
                database.close();
        }
    }

    private static void setFailure(long id, String detail) {
        DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
        try {
            helper.getWritableDatabase().execSQL("update download set state='error', last_error=? where id=?",
                    new Object[]{detail, id});
            org.json.JSONObject event = new org.json.JSONObject();
            event.put("task_id", id);
            event.put("state", "error");
            event.put("reason", detail);
            com.RobinNotBad.BiliClient.util.DiagnosticLogManager.record("download_failed", event);
            Logu.e("download", detail);
        } catch (Exception error) { MsgUtil.err(error); }
        finally { helper.close(); }
    }

    /**
     * Prepare a failed task for a user-requested retry. Keep the video/audio
     * payload and usable subtitle tracks. Each subtitle is checked independently
     * so an interrupted language cannot erase other cached languages.
     */
    public static void retry(long id) {
        CenterThreadPool.run(() -> {
            if (isCurrent(id)) return;
            DownloadSection retrySection = findById(id);
            if (retrySection == null) return;
            try {
                VideoStorageUtil.Node folder = retrySection.getStoragePath(BiliTerminal.context, false);
                if (folder != null && !retrySection.interruptedBySubtitles()
                        && PendingMux.read(BiliTerminal.context, retrySection, folder) == null) {
                    deleteChild(folder, "cover.png");
                    deleteChild(folder, "danmaku.xml");
                }
            } catch (IOException ignored) {
            }
            setState(id, "none");
            start(id);
        });
    }

    private static DownloadSection findById(long id) {
        Cursor cursor = null;
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getReadableDatabase();
            cursor = database.rawQuery("select * from download where id=? limit 1",
                    new String[]{String.valueOf(id)});
            if (cursor != null && cursor.moveToFirst()) return new DownloadSection(cursor);
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (cursor != null) cursor.close();
            if (database != null) database.close();
        }
        return null;
    }

    private static void deleteChild(VideoStorageUtil.Node folder, String name) {
        VideoStorageUtil.Node child = folder.find(name);
        if (child != null) child.deleteRecursive();
    }

    public static void resetInterruptedDownloads() {
        SQLiteDatabase database = null;
        try {
            DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
            database = helper.getWritableDatabase();
            database.execSQL("update download set state=? where state=?", new Object[]{"none", "downloading"});
            database.close();
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            if (database != null)
                database.close();
        }
    }

    // Reuse a matching task only on an explicit download request. Opening the list
    // or starting another video must not restart failed transfers on a metered link.
    private static boolean handleExistingDownload(SQLiteDatabase db, long aid, long cid, int qn, String downloadType) {
        DownloadSection existing;
        try (Cursor cursor = db.rawQuery("select * from download where aid=? and cid=? limit 1",
                new String[]{String.valueOf(aid), String.valueOf(cid)})) {
            if (!cursor.moveToFirst()) return false;
            existing = new DownloadSection(cursor);
        }
        if (existing.interruptedBySubtitles() && existing.episodeId <= 0
                && "video".equals(downloadType) && existing.qn == qn) {
            retry(existing.id);
            MsgUtil.showMsg("已继续原缓存任务");
        } else {
            MsgUtil.showMsg("该视频已在下载队列中");
        }
        return true;
    }

    public static void startDownload(String title, long aid, long cid, String cover, int qn, String downloadType,
                                     String audioUrl) {
        CenterThreadPool.run(() -> {
            SQLiteDatabase database = null;
            try {
                DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
                database = helper.getWritableDatabase();

                if (handleExistingDownload(database, aid, cid, qn, downloadType)) return;

                String storageMode = VideoStorageUtil.getCurrentMode();
                String storageRef = VideoStorageUtil.getCurrentReference();
                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url,storage_mode,storage_ref) values(?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_single", "none", aid, cid, qn, title, "", GlideUtil.url(cover),
                                downloadType, audioUrl, storageMode, storageRef});

                VideoStorageUtil.Node pathSingle = VideoStorageUtil.taskDirectory(
                        BiliTerminal.context, storageMode, storageRef, title, null, true);
                pathSingle.getOrCreateFile(".DOWNLOADING", "application/octet-stream");

                String msg = "已加入" + ("audio_only".equals(downloadType) ? "音频" : "视频") + "下载队列，可在下载列表查看进度";
                MsgUtil.showMsg(msg);

                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (database != null)
                    database.close();
            }
        });
    }

    public static void startDownload(String parent, String child, long aid, long cid, String cover, int qn,
                                     String downloadType, String audioUrl) {
        CenterThreadPool.run(() -> {
            SQLiteDatabase database = null;
            try {
                DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
                database = helper.getWritableDatabase();

                if (handleExistingDownload(database, aid, cid, qn, downloadType)) return;

                String storageMode = VideoStorageUtil.getCurrentMode();
                String storageRef = VideoStorageUtil.getCurrentReference();
                database.execSQL(
                        "insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url,storage_mode,storage_ref) values(?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_multi", "none", aid, cid, qn, parent, child, GlideUtil.url(cover),
                                downloadType, audioUrl, storageMode, storageRef});

                VideoStorageUtil.Node pathPage = VideoStorageUtil.taskDirectory(
                        BiliTerminal.context, storageMode, storageRef, parent, child, true);
                pathPage.getOrCreateFile(".DOWNLOADING", "application/octet-stream");

                String msg = "已加入" + ("audio_only".equals(downloadType) ? "音频" : "视频") + "下载队列，可在下载列表查看进度";
                MsgUtil.showMsg(msg);

                start(-1);
            } catch (Exception e) {
                MsgUtil.err(e);
            } finally {
                if (database != null)
                    database.close();
            }
        });
    }

    public static boolean queueBangumi(PlayerData data,String parent,String child,String cover)throws IOException {
        if(data.type!=PlayerData.TYPE_BANGUMI||data.episodeId<=0||data.aid<=0||data.cid<=0||data.qn<=0)
            throw new IOException("番剧缓存信息不完整");
        if(data.mid!=com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getLong("mid",0))
            throw new IOException("账号已变化，请重新选择剧集");
        try(DownloadSqlHelper helper=new DownloadSqlHelper(BiliTerminal.context);
            SQLiteDatabase db=helper.getWritableDatabase()){
            db.beginTransaction();
            try {
                try(Cursor exists=db.rawQuery("select id from download where aid=? and cid=?",
                        new String[]{String.valueOf(data.aid),String.valueOf(data.cid)})){
                    if(exists.moveToFirst()){db.setTransactionSuccessful();return false;}
                }
                String mode=VideoStorageUtil.getCurrentMode(),ref=VideoStorageUtil.getCurrentReference();
                VideoStorageUtil.taskDirectory(BiliTerminal.context,mode,ref,parent,child,true)
                        .getOrCreateFile(".DOWNLOADING","application/octet-stream");
                db.execSQL("insert into download(type,state,aid,cid,qn,title,child,cover,download_type,audio_url,storage_mode,storage_ref,episode_id,season_id,season_type,account_mid) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[]{"video_multi","none",data.aid,data.cid,data.qn,parent,child,GlideUtil.url(cover),
                                "video","",mode,ref,data.episodeId,data.seasonId,data.seasonType,data.mid});
                db.setTransactionSuccessful();return true;
            }finally{db.endTransaction();}
        }
    }

    public static synchronized void start(long first) {
        if (started || workerRunning)
            return;
        started = true;
        Logu.d("start");
        firstDown = first;

        Context context = BiliTerminal.context;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            context.startForegroundService(new Intent(context, DownloadService.class));
        else
            context.startService(new Intent(context, DownloadService.class));
    }

    public static boolean isCurrent(long id) {
        DownloadSection active = section;
        return workerRunning && active != null && active.id == id;
    }

    public static synchronized void pause() {
        if (!started)
            return;
        pauseRequested = true;
        exitCode = EXIT_PAUSED;
        cancelTransfer();
        percent = -1;
        state = "正在暂停";
    }

    public static synchronized void stopForDelete(long id) {
        if (!isCurrent(id))
            return;
        deleteRequestedId = id;
        pauseRequested = false;
        exitCode = EXIT_DELETED;
        cancelTransfer();
        percent = -1;
        state = "正在删除";
    }

    private static void cancelTransfer() {
        started = false;
        RequestCancellation active = transferRequest;
        if (active != null) active.cancel();
    }

}
