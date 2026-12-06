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
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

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
    private volatile boolean workerRunning;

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
    private static final int ERR_UNKNOWN = -7;
    private static final int EXIT_PAUSED = 1;
    private static final int EXIT_DELETED = 2;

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
            int completed = 0;
            try {
            resetInterruptedDownloads();
            while (!failed && started) {
                DownloadSection section_tmp = getFirst();
                if (section_tmp == null)
                    break;

                section = section_tmp;
                failureDetail = null;

                // 获取视频链接
                PlayerData data = section.toPlayerData();
                try {

                    // 如果是仅音频下载，使用DASH格式获取音频流
                    if(section.episodeId>0){
                        if(section.accountMid>0&&section.accountMid!=com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getLong("mid",0))
                            throw new JSONException("该番剧缓存任务属于其他账号，请切回原账号后重试");
                        com.RobinNotBad.BiliClient.api.BangumiDownloadApi.resolve(data);
                        if(data.qn!=section.qn)throw new JSONException("所选缓存画质暂不可用，请删除该任务后重新选择可用画质");
                        if(section.accountMid>0&&section.accountMid!=com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getLong("mid",0))
                            throw new JSONException("账号已变化，请切回原账号后重试缓存");
                    } else if (section.isAudioOnly()) {
                        // Queued/retried downloads must use a fresh URL; the address
                        // saved when the task was created may already have expired.
                        PlayerApi.getAudioForDownload(data);
                    } else {
                        PlayerApi.getVideoForDownload(data);
                    }
                } catch (JSONException e) {
                    failed = true;
                    exitCode = ERR_JSON;
                    failureDetail = downloadLinkFailure(e);
                    setFailure(section.id, failureDetail);
                    refreshDownloadList();
                    continue;
                } catch (IOException e) {
                    failed = true;
                    exitCode = ERR_NETWORK;
                    failureDetail = "获取下载链接时网络连接失败";
                    setFailure(section.id, failureDetail);
                    continue;
                }

                if (!started) {
                    failed = true;
                    exitCode = getStoppedExitCode();
                    break;
                }

                try {
                    setState(section.id, "downloading");
                    percent = 0;
                    refreshDownloadList();

                    VideoStorageUtil.Node fileSign = null;

                    int result;
                    VideoStorageUtil.Node path = section.getStoragePath(this, true);
                    if (path == null) {
                        failed = true;
                        exitCode = ERR_FILE;
                        continue;
                    }

                    switch (section.type) {
                        case "video_single":
                            fileSign = path.getOrCreateFile(".DOWNLOADING", "application/octet-stream");

                            toastState("下载封面");
                            result = downFile(section.url_cover, path.getOrCreateFile("cover.png", "image/png"));
                            if (result != NORMAL) {
                                // Cover art is optional metadata. A transient
                                // cover-host failure must not block the video.
                                Logu.d("下载封面失败，继续下载视频");
                            }

                            if (!section.isAudioOnly()) {
                                toastState("下载字幕");
                                result = downSubtitles(section.aid, section.cid, path);
                                if (result != NORMAL && (section.episodeId<=0||result==EXIT_PAUSED||result==EXIT_DELETED)) {
                                    failed = true;
                                    exitCode = result;
                                    continue;
                                }

                                toastState("下载弹幕");
                                result = downDanmaku(data.danmakuUrl,
                                        path.getOrCreateFile("danmaku.xml", "text/xml"));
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
                                result = downloadVideo(data, path);
                            }
                            if (result != NORMAL) {
                                failed = true;
                                exitCode = result;
                                continue;
                            }
                            break;

                        case "video_multi":
                            VideoStorageUtil.Node parent = VideoStorageUtil.taskDirectory(
                                    this, section.storageMode, section.storageRef, section.title, null, true);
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
                                result = downSubtitles(section.aid, section.cid, path);
                                if (result != NORMAL && (section.episodeId<=0||result==EXIT_PAUSED||result==EXIT_DELETED)) {
                                    failed = true;
                                    exitCode = result;
                                    continue;
                                }

                                toastState("下载弹幕");
                                result = downDanmaku(data.danmakuUrl,
                                        path.getOrCreateFile("danmaku.xml", "text/xml"));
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
                                result = downloadVideo(data, path);
                            }
                            if (result != NORMAL) {
                                failed = true;
                                exitCode = result;
                                continue;
                            }
                            break;
                    }

                    com.RobinNotBad.BiliClient.player.CachedCollectionMetadata.writeCompleted(this, section, path);
                    if (fileSign != null && !fileSign.deleteRecursive()) {
                        failed = true;
                        exitCode = ERR_FILE;
                        failureDetail = "缓存已写入，但无法更新完成状态，请检查存储权限后重试";
                        continue;
                    }
                    deleteSection(section.id);
                    completed++;
                    notifyCacheCompleted();
                    notifyCompletion("下载成功：\n" + section.name_short, (int) section.id);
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
                            section = null;
                            deleteSection(deletedId);
                            if (deletedFolder != null) deletedFolder.deleteRecursive();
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
            stopSelf();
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
        state = newState;
        failureDetail = null;
        percent = 0;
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

    private void startNotifyProgress() {
        notifyTimer = new Timer();
        notifyTimer.schedule(new TimerTask() {
            @Override
            public void run() {
                if (section == null || notifyTimer == null)
                    return;

                statusBuilder.setContentText(state + "：" + section.name_short);
                statusBuilder.setProgress(100, (int) (percent * 100), false);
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

    private int downSubtitles(long aid, long cid, VideoStorageUtil.Node folder) {
        try {
            SubtitleLink[] subtitleLinks = PlayerApi.getSubtitleLinks(aid, cid);
            if (subtitleLinks.length == 0) return NORMAL;

            VideoStorageUtil.Node subtitleFolder = folder.getOrCreateDirectory("subtitles");
            for (SubtitleLink subtitleLink : subtitleLinks) {
                if (subtitleLink.id != -1) {
                    VideoStorageUtil.Node subtitleFile = subtitleFolder.getOrCreateFile(
                            FileUtil.stringToFile(subtitleLink.lang) + ".json", "application/json");
                    int result = downFile(subtitleLink.url, subtitleFile);
                    if (result != NORMAL) return result;
                }
            }
        } catch (IOException e) {
            return ERR_NETWORK;
        } catch (JSONException e) {
            return ERR_JSON;
        }
        return NORMAL;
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

    private int downloadVideo(PlayerData data, VideoStorageUtil.Node folder) throws IOException {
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
        toastState("合并音视频");
        try {
            if (!CachedVideoMuxer.merge(this, folder, video, audio, () -> !started)) return getStoppedExitCode();
        } catch (IOException error) {
            Logu.w("download", "Mux failed: " + error.getClass().getSimpleName());
            return transferFailure(ERR_FILE, "合并音视频失败，请检查可用空间或重新选择画质");
        }
        for (VideoStorageUtil.Node child : folder.listChildren()) {
            String name = child.getName();
            if (name != null && name.startsWith(".cache-dash-") && child.isFile()) child.deleteRecursive();
        }
        return NORMAL;
    }

    private static VideoStorageUtil.Node downloadTrack(VideoStorageUtil.Node folder, String url, String kind)
            throws IOException {
        String path = android.net.Uri.parse(url).getPath();
        String stream = Integer.toHexString(path == null ? url.hashCode() : path.hashCode());
        return folder.getOrCreateFile(".cache-dash-" + kind + "-" + stream + ".m4s", "application/octet-stream");
    }

    private int downFile(String url, VideoStorageUtil.Node file) throws IOException {
        return downFile(url, Collections.emptyList(), file);
    }

    private int downFile(String url, List<String> backups, VideoStorageUtil.Node file) throws IOException {
        long existingSize = file.isFile() ? file.length() : 0L;
        ArrayList<String> headers = new ArrayList<>(NetWorkUtil.webHeaders);
        if (existingSize > 0L) {
            headers.add("Range");
            headers.add("bytes=" + existingSize + "-");
        }

        Response response;
        try {
            response = openDownload(url, backups, headers);
        } catch (IOException e) {
            if (!started) return getStoppedExitCode();
            return transferFailure(ERR_NETWORK, "网络连接中断");
        }

        try (Response closeableResponse = response) {
            if (!started) return getStoppedExitCode();
            if (response.code() == 416 && existingSize > 0L) {
                String contentRange = response.header("Content-Range", "");
                int slash = contentRange.lastIndexOf('/');
                if (slash >= 0) {
                    try {
                        if (Long.parseLong(contentRange.substring(slash + 1)) == existingSize) return NORMAL;
                    } catch (NumberFormatException ignored) {
                    }
                }
                return transferFailure(ERR_NETWORK, "续传范围被拒绝（HTTP 416），已保留进度");
            }
            if (!response.isSuccessful()) return transferFailure(ERR_NETWORK, "服务器返回 HTTP " + response.code());
            if (response.body() == null) return transferFailure(ERR_NETWORK, "服务器未返回文件内容");
            String contentType = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
            if (contentType.contains("text/html")) return transferFailure(ERR_NETWORK, "服务器返回了网页，未获取到文件");

            boolean append = existingSize > 0L;
            if (append) {
                // Never overwrite a partial file when a proxy/server ignores Range.
                // Keeping the partial file lets the next manual retry try again.
                if (response.code() != 206) {
                    Logu.d("下载续传", "服务器未返回206，保留已有进度：" + response.code());
                    return transferFailure(ERR_NETWORK, "服务器不支持本次续传（HTTP " + response.code() + "），已保留进度");
                }
                String contentRange = response.header("Content-Range", "");
                if (!contentRange.startsWith("bytes " + existingSize + "-")) {
                    Logu.d("下载续传", "Content-Range不匹配，保留已有进度：" + contentRange);
                    return transferFailure(ERR_NETWORK, "续传范围不匹配，已保留进度");
                }
            }

            long responseSize = response.body().contentLength();
            long expectedSize = responseSize >= 0L ? existingSize + responseSize : -1L;
            long completeSize = existingSize;

            OutputStream outputStream;
            try {
                outputStream = file.openOutput(append);
            } catch (IOException e) {
                Logu.e("下载文件", e.toString());
                return transferFailure(ERR_FILE, "无法写入文件，请检查存储空间和授权");
            }

            try (InputStream inputStream = response.body().byteStream();
                 OutputStream closeableOutput = outputStream) {
                int len;
                byte[] bytes = new byte[1024 * 10];
                while ((len = inputStream.read(bytes)) != -1 && started) {
                    closeableOutput.write(bytes, 0, len);
                    completeSize += len;
                    if (expectedSize > 0L) percent = 1.0f * completeSize / expectedSize;
                }
                closeableOutput.flush();
            } catch (IOException e) {
                // A failed transfer must remain resumable. Do not fall back to a
                // full request here, otherwise a weak network discards progress.
                Logu.d("下载续传", "传输中断，保留已有文件：" + e);
                return transferFailure(ERR_NETWORK, "传输中断，已保留进度");
            }
            if (!started) return getStoppedExitCode();
            if (completeSize == 0 || expectedSize >= 0L && completeSize != expectedSize)
                return transferFailure(ERR_NETWORK, "文件未下载完整，已保留进度");
            return NORMAL;
        }
    }

    private Response openDownload(String primary, List<String> backups, ArrayList<String> headers) throws IOException {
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
                response = NetWorkUtil.getDownload(urls.get(index), headers);
            } catch (IOException error) {
                if (last || !started) throw error;
                continue;
            }
            // Try only addresses for this representation already supplied by the playback API.
            // Preserve explicit denials and rate limits, and never restart a partially written transfer.
            int code = response.code();
            if (last || !started || code < 500 || code >= 600 || code == 511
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

    private int downDanmaku(String danmaku, VideoStorageUtil.Node danmakuFile) throws IOException {
        Response response;
        try {
            response = NetWorkUtil.get(danmaku);
        } catch (IOException e) {
            return ERR_NETWORK;
        }
        try (Response closeable = response) {
            if (!response.isSuccessful() || response.body() == null) return ERR_NETWORK;
            byte[] bytes = decompress(response.body().bytes());
            try (OutputStream output = danmakuFile.openOutput(false)) {
                output.write(bytes);
                output.flush();
            } catch (IOException e) {
                return ERR_FILE;
            }
        }
        return NORMAL;
    }

    @Override
    public void onDestroy() {
        Logu.d("结束");

        started = false;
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
     * payload so downFile() can resume, but discard metadata that may be
     * truncated from the previous attempt.
     */
    public static void retry(long id) {
        CenterThreadPool.run(() -> {
            DownloadSection retrySection = findById(id);
            if (retrySection == null) return;
            try {
                VideoStorageUtil.Node folder = retrySection.getStoragePath(BiliTerminal.context, false);
                if (folder != null) {
                    deleteChild(folder, "cover.png");
                    deleteChild(folder, "danmaku.xml");
                    VideoStorageUtil.Node subtitles = folder.find("subtitles");
                    if (subtitles != null) subtitles.deleteRecursive();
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

    public static void startDownload(String title, long aid, long cid, String cover, int qn, String downloadType,
                                     String audioUrl) {
        CenterThreadPool.run(() -> {
            SQLiteDatabase database = null;
            Cursor cursor = null;
            try {
                DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
                database = helper.getWritableDatabase();

                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该视频已在下载队列中");
                    return;
                }
                if (cursor != null)
                    cursor.close();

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
                if (cursor != null)
                    cursor.close();
                if (database != null)
                    database.close();
            }
        });
    }

    public static void startDownload(String parent, String child, long aid, long cid, String cover, int qn,
                                     String downloadType, String audioUrl) {
        CenterThreadPool.run(() -> {
            SQLiteDatabase database = null;
            Cursor cursor = null;
            try {
                DownloadSqlHelper helper = new DownloadSqlHelper(BiliTerminal.context);
                database = helper.getWritableDatabase();

                cursor = database.rawQuery("select * from download where aid=? and cid=?",
                        new String[]{String.valueOf(aid), String.valueOf(cid)});
                if (cursor != null && cursor.getCount() > 0) {
                    MsgUtil.showMsg("该视频已在下载队列中");
                    return;
                }
                if (cursor != null)
                    cursor.close();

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
                if (cursor != null)
                    cursor.close();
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

    public static void start(long first) {
        if (started)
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
        return started && section != null && section.id == id;
    }

    public static void pause() {
        if (!started)
            return;
        pauseRequested = true;
        exitCode = EXIT_PAUSED;
        started = false;
    }

    public static void stopForDelete(long id) {
        if (!isCurrent(id))
            return;
        deleteRequestedId = id;
        pauseRequested = false;
        exitCode = EXIT_DELETED;
        started = false;
    }

}
