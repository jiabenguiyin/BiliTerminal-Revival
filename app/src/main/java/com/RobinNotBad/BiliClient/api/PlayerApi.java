package com.RobinNotBad.BiliClient.api;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingPlayerChooseActivity;
import com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity;
import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.DashData;
import com.RobinNotBad.BiliClient.model.DashVideoStream;
import com.RobinNotBad.BiliClient.model.HighEnergyData;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Subtitle;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.DiagnosticLogManager;
import com.RobinNotBad.BiliClient.util.DeviceProfile;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RequestCancellation;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import okhttp3.HttpUrl;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class PlayerApi {
    private static final long PLAY_URL_CACHE_MS = 10 * 60 * 1000L;
    private static final int MAX_SUBTITLE_BYTES = 4 * 1024 * 1024;

    public static void startGettingUrl(PlayerData playerData) {
        Context context = BiliTerminal.context;

        Intent intent = new Intent()
                .setClass(context, JumpToPlayerActivity.class)
                .putExtra("data", playerData)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static void startDownloading(VideoInfo videoInfo, int page, int qn) {
        com.RobinNotBad.BiliClient.player.CachedCollectionMetadata.remember(videoInfo);
        if (qn <= DashData.QN_720P && SharedPreferencesUtil.getBoolean("dev_download_old", false)) {
            Context context = BiliTerminal.context;

            Intent intent = new Intent(context, JumpToPlayerActivity.class)
                    .putExtra("data", videoInfo.toPlayerData(page))
                    .putExtra("download", (videoInfo.pagenames.size() == 1 ? 1 : 2)) // 1：单页 2：分页
                    .putExtra("cover", videoInfo.cover)
                    .putExtra("parent_title", videoInfo.title)
                    .putExtra("qn", qn)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return;
        }

        if (videoInfo.cids.size() == 1)
            DownloadService.startDownload(videoInfo.title,
                    videoInfo.aid, videoInfo.cids.get(0),
                    videoInfo.cover,
                    qn, "video", "");
        else
            DownloadService.startDownload(videoInfo.title, videoInfo.pagenames.get(page),
                    videoInfo.aid, videoInfo.cids.get(page),
                    videoInfo.cover,
                    qn, "video", "");
    }

    /**
     * 开始仅音频下载
     *
     * @param videoInfo 视频信息
     * @param page      页码
     * @param qn        清晰度
     * @param audioUrl  音频流URL
     */
    public static void startDownloadingAudioOnly(VideoInfo videoInfo, int page, int qn, String audioUrl) {
        com.RobinNotBad.BiliClient.player.CachedCollectionMetadata.remember(videoInfo);
        if (videoInfo.cids.size() == 1)
            DownloadService.startDownload(videoInfo.title,
                    videoInfo.aid, videoInfo.cids.get(0),
                    videoInfo.cover,
                    qn, "audio_only", audioUrl);
        else
            DownloadService.startDownload(videoInfo.title, videoInfo.pagenames.get(page),
                    videoInfo.aid, videoInfo.cids.get(page),
                    videoInfo.cover,
                    qn, "audio_only", audioUrl);
    }

    public static void getDownloadQualities(PlayerData data) throws IOException, JSONException {
        if (android.os.Build.VERSION.SDK_INT >= 18) {
            try {
                DashData dash = requestDownloadDash(data);
                if (downloadAudio(dash) != null) {
                    ArrayList<Integer> qualities = new ArrayList<>();
                    for (int qn : DashData.getSupportedQualityOrder()) {
                        if (downloadVideo(dash, qn, android.os.Build.VERSION.SDK_INT) != null) qualities.add(qn);
                    }
                    if (!qualities.isEmpty()) {
                        data.qnValueList = new int[qualities.size()];
                        for (int i = 0; i < qualities.size(); i++) data.qnValueList[i] = qualities.get(i);
                        return;
                    }
                }
            } catch (IOException | JSONException unavailable) {
                Logu.d("download-quality", "DASH unavailable, checking progressive streams");
            }
        }
        getVideo(data, true);
    }

    public static void getVideoForDownload(PlayerData data) throws IOException, JSONException {
        int requested = data.qn;
        Exception progressiveFailure = null;
        if (requested <= DashData.QN_720P || android.os.Build.VERSION.SDK_INT < 18
                || android.os.Build.VERSION.SDK_INT <= 25 && requested == DashData.QN_1080P) {
            try {
                getExactProgressiveDownload(data, requested);
                return;
            } catch (IOException | JSONException error) {
                if (android.os.Build.VERSION.SDK_INT < 18 || requested <= 0) throw error;
                progressiveFailure = error;
            }
        }
        data.qn = requested;
        try {
            applyDashDownload(data, requestDownloadDash(data), android.os.Build.VERSION.SDK_INT);
            return;
        } catch (IOException | JSONException dashFailure) {
            if (progressiveFailure == null) {
                try {
                    getExactProgressiveDownload(data, requested);
                    return;
                } catch (JSONException unavailable) {
                    if (unavailable instanceof PlayApiException && !(dashFailure instanceof PlayApiException))
                        throw unavailable;
                    // Preserve a DASH network error so the download list can report a retryable failure.
                }
            }
            if (progressiveFailure instanceof PlayApiException && !(dashFailure instanceof PlayApiException))
                throw (PlayApiException) progressiveFailure;
            throw dashFailure;
        }
    }

    private static void getExactProgressiveDownload(PlayerData data, int requested) throws IOException, JSONException {
        data.qn = requested;
        getVideo(data, true);
        if (requested > 0 && data.qn != requested) throw new JSONException("所选清晰度暂不可缓存");
    }

    private static DashData requestDownloadDash(PlayerData data) throws IOException, JSONException {
        String query = "?avid=" + data.aid + "&cid=" + data.cid + "&qn=120&fnval=144&fnver=0&fourk=1&platform=pc";
        JSONObject play = requestPlayDataWithFallback("https://api.bilibili.com/x/player/wbi/playurl" + query,
                "https://api.bilibili.com/x/player/playurl" + query, true);
        return DashData.fromJson(play.getJSONObject("dash"));
    }

    static void applyDashDownload(PlayerData data, DashData dash, int sdk) throws JSONException {
        DashVideoStream video = downloadVideo(dash, data.qn, sdk);
        DashAudioStream audio = downloadAudio(dash);
        if (video == null || audio == null) throw new JSONException("所选清晰度暂不可缓存，请选择其他画质");
        data.videoUrl = firstStreamUrl(video.baseUrl, video.backupUrl);
        data.audioUrl = firstStreamUrl(audio.baseUrl, audio.backupUrl);
        setBackupUrls(data, otherStreamUrls(video.baseUrl, video.backupUrl, data.videoUrl));
        setAudioBackupUrls(data, otherStreamUrls(audio.baseUrl, audio.backupUrl, data.audioUrl));
        data.danmakuUrl = "https://comment.bilibili.com/" + data.cid + ".xml";
    }

    private static List<String> otherStreamUrls(String primary, List<String> backups, String selected) {
        List<String> others = new ArrayList<>();
        if (primary != null && !primary.isEmpty() && !primary.equals(selected)) others.add(primary);
        if (backups != null) {
            for (String url : backups) {
                if (url != null && !url.equals(selected)) others.add(url);
            }
        }
        return others;
    }

    private static DashVideoStream downloadVideo(DashData dash, int qn, int sdk) {
        if (sdk < 18) return null;
        DashVideoStream hevc = null;
        for (DashVideoStream stream : dash.videoStreams) {
            if (stream.id != qn || !hasDownloadUrl(stream.baseUrl, stream.backupUrl)) continue;
            if (stream.codecid == 7 || stream.codecs.startsWith("avc")) return stream;
            if (sdk >= 24 && (stream.codecid == 12 || stream.codecs.startsWith("hev") || stream.codecs.startsWith("hvc"))
                    && hevc == null) hevc = stream;
        }
        return hevc;
    }

    private static DashAudioStream downloadAudio(DashData dash) {
        DashAudioStream best = null;
        for (DashAudioStream stream : dash.audioStreams) {
            if (!stream.codecs.startsWith("mp4a")
                    && !(stream.codecs.isEmpty() && "audio/mp4".equals(stream.mimeType))) continue;
            if (hasDownloadUrl(stream.baseUrl, stream.backupUrl)
                    && (best == null || stream.bandwidth > best.bandwidth)) best = stream;
        }
        return best;
    }

    private static boolean hasDownloadUrl(String primary, List<String> backups) {
        String url = pickBestUrl(primary, backups);
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

    /** Audio downloads do not depend on a video quality list or a playable video representation. */
    public static void getAudioForDownload(PlayerData playerData) throws JSONException, IOException {
        clearAudioDownloadData(playerData);
        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";
        String query = buildDashPlayQuery(playerData);
        JSONObject data = requestPlayDataWithFallback(
                "https://api.bilibili.com/x/player/wbi/playurl" + query,
                "https://api.bilibili.com/x/player/playurl" + query, true);
        applyAudioDownloadData(playerData, data);
    }

    static void applyAudioDownloadData(PlayerData playerData, JSONObject data) throws JSONException {
        clearAudioDownloadData(playerData);
        JSONObject dashJson = data.optJSONObject("dash");
        if (dashJson == null) throw new JSONException("该视频暂未返回可单独缓存的音频流");
        DashData dash = new DashData();
        dash.duration = dashJson.optInt("duration", 0);
        dash.audioStreams = DashAudioStream.fromJsonArray(dashJson.optJSONArray("audio"));
        for (int i = dash.audioStreams.size() - 1; i >= 0; i--) {
            DashAudioStream stream = dash.audioStreams.get(i);
            boolean hasUrl = stream != null && stream.baseUrl != null && !stream.baseUrl.trim().isEmpty();
            if (!hasUrl && stream != null && stream.backupUrl != null) {
                for (String backup : stream.backupUrl) {
                    if (backup != null && !backup.trim().isEmpty()) { hasUrl = true; break; }
                }
            }
            if (!hasUrl) dash.audioStreams.remove(i);
        }
        DashAudioStream audio = dash.getBestCompatibleAudioStream();
        if (audio == null) throw new JSONException("该视频没有可单独缓存的音频流");
        playerData.audioUrl = firstStreamUrl(audio.baseUrl, audio.backupUrl);
        setAudioBackupUrls(playerData, otherStreamUrls(audio.baseUrl, audio.backupUrl, playerData.audioUrl));
        playerData.dashData = dash;
        playerData.timeStamp = System.currentTimeMillis();
    }

    private static void clearAudioDownloadData(PlayerData data) {
        data.qn = 0;
        data.timeStamp = 0;
        data.videoUrl = "";
        data.videoBackupUrls.clear();
        data.audioUrl = "";
        data.audioBackupUrls.clear();
        data.dashData = null;
    }

    /**
     * 解析视频（DASH格式）
     *
     * @param playerData 传入aid、cid、qn等必要数据
     */
    public static void getVideoDash(PlayerData playerData) throws JSONException, IOException {
        int requestedQn = playerData.qn;
        playerData.timeStamp = 0;
        playerData.videoUrl = "";
        playerData.videoBackupUrls.clear();
        playerData.audioUrl = "";
        playerData.audioBackupUrls.clear();
        // Keep the official URL here; the current global relay mode is applied at use time.
        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";

        String query = buildDashPlayQuery(playerData);
        String wbiUrl = "https://api.bilibili.com/x/player/wbi/playurl" + query;
        String legacyUrl = "https://api.bilibili.com/x/player/playurl" + query;
        JSONObject data = requestPlayDataWithFallback(wbiUrl, legacyUrl, true);

        // 解析DASH数据
        if (data.has("dash")) {
            JSONObject dashJson = data.getJSONObject("dash");
            playerData.dashData = DashData.fromJson(dashJson);

            // 设置视频URL（选择指定清晰度的视频流）
            int selectQn = requestedQn;
            if (requestedQn <= 0 && DeviceProfile.get() == DeviceProfile.Tier.COMPAT) {
                // 1.1.6: 兼容档自动档优先 720P；接口没有 720P 时再回退到 360P
                selectQn = DeviceProfile.autoQuality();
            }
            DashVideoStream videoStream = playerData.dashData.getVideoStream(selectQn);
            if (videoStream == null) {
                throw new JSONException("接口未返回所选清晰度的视频流，请切换普通画质后重试");
            }
            int actualQn = videoStream.id > 0 ? videoStream.id : requestedQn;
            playerData.qn = actualQn;
            playerData.videoUrl = firstStreamUrl(videoStream.baseUrl, videoStream.backupUrl);
            setBackupUrls(playerData, videoStream.backupUrl);
            JSONObject streamDetails = new JSONObject();
            try {
                streamDetails.put("requested_qn", requestedQn);
                streamDetails.put("actual_qn", actualQn);
                streamDetails.put("stream_id", videoStream.id);
                streamDetails.put("width", videoStream.width);
                streamDetails.put("height", videoStream.height);
                streamDetails.put("frame_rate", videoStream.frameRate);
                streamDetails.put("codecid", videoStream.codecid);
                streamDetails.put("device_profile", DeviceProfile.get().name());
            } catch (JSONException ignored) {
            }
            DiagnosticLogManager.record("player_video_stream_selected", streamDetails);

            DashAudioStream audioStream = playerData.dashData.getBestCompatibleAudioStream();
            if (audioStream != null) {
                playerData.audioUrl = firstStreamUrl(audioStream.baseUrl, audioStream.backupUrl);
                setAudioBackupUrls(playerData, audioStream.backupUrl);
            }
        } else {
            if (requestedQn <= 0) {
                // 1.1.6: 兼容档自动档 durl 优先 720P，其余保持原请求档位
                playerData.qn = DeviceProfile.get() == DeviceProfile.Tier.COMPAT
                        ? DeviceProfile.autoQuality() : 80;
            }
            getVideo(playerData, true);
            return;
        }

        playerData.cidHistory = data.optLong("last_play_cid", 0);
        playerData.progress = data.optInt("last_play_time", 0);

        if (playerData.cidHistory == 0) {
            playerData.cidHistory = playerData.cid;
            playerData.progress = 0;
        }
        Logu.d("history", playerData.progress + "," + playerData.cidHistory);

        applyPlaybackMetadata(playerData, data);
        playerData.timeStamp = System.currentTimeMillis();
    }

    static String buildDashPlayQuery(PlayerData playerData) {
        // 1.1.6: 按设备档位钳制请求画质 —— 高端设备请求 4K 顶层档以获取全部清晰度描述；
        // 中低端设备只请求档位上限内的画质，降低响应体积与低端设备的解析负担。
        int topQn = DeviceProfile.requestTopTier4k() ? DashData.QN_4K : DashData.QN_1080P;
        int qn = Math.min(topQn, DeviceProfile.maxQuality());
        // Capable devices use one unified DASH timeline; COMPAT stays on durl.
        boolean fourk = DeviceProfile.useUnifiedDashPlayer();
        return "?"
                + "avid=" + playerData.aid
                + "&cid=" + playerData.cid
                + "&qn=" + qn
                + "&fnval=16&fnver=0"
                + "&fourk=" + (fourk ? 1 : 0)
                + "&platform=pc"
                + "&voice_balance=1"
                + "&gaia_source=pre-load"
                + "&isGaiaAvoided=true";
    }

    public static void getVideoForPlayback(PlayerData playerData) throws JSONException, IOException {
        if(playerData.qn<0)playerData.qn=com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality.defaultQuality(BiliTerminal.context);
        int requestedQn = playerData.qn;
        // 1.1.6: 兼容档直接走 durl 单播放器，不先请求 DASH 再回退。
        // Android 4.x/低内存设备不需要解析 DASH 元数据，这能减少一次网络请求、
        // JSON 解析和播放器初始化，避免低配机打开视频后明显变慢。
        if (!DeviceProfile.useUnifiedDashPlayer() && !DeviceProfile.useDashDualPlayer()) {
            if (requestedQn <= 0) playerData.qn = DeviceProfile.autoQuality();
            getVideo(playerData, false);
            return;
        }
        try {
            getVideoDash(playerData);
        } catch (IOException | JSONException dashError) {
            fallbackToProgressivePlayback(playerData, requestedQn, dashError);
            return;
        }
        if (!usesProgressivePlayback(playerData.qn)) return;

        int resolvedQn = playerData.qn;
        String dashVideoUrl = playerData.videoUrl;
        ArrayList<String> dashVideoBackups = new ArrayList<>(playerData.videoBackupUrls);
        String dashAudioUrl = playerData.audioUrl;
        ArrayList<String> dashAudioBackups = new ArrayList<>(playerData.audioBackupUrls);
        String[] availableLabels = playerData.qnStrList;
        int[] availableValues = playerData.qnValueList;

        playerData.timeStamp = 0L;
        getVideo(playerData, false);
        if (playerData.qn != resolvedQn) {
            // The progressive endpoint occasionally applies its own downgrade. Keep
            // the already resolved DASH stream instead of unexpectedly dropping to 480P.
            playerData.videoUrl = dashVideoUrl;
            playerData.videoBackupUrls.clear();
            playerData.videoBackupUrls.addAll(dashVideoBackups);
            playerData.audioUrl = dashAudioUrl;
            playerData.audioBackupUrls.clear();
            playerData.audioBackupUrls.addAll(dashAudioBackups);
        }
        playerData.qn = resolvedQn;
        playerData.qnStrList = availableLabels;
        playerData.qnValueList = availableValues;
    }

    private static void fallbackToProgressivePlayback(PlayerData playerData, int requestedQn,
                                                      Exception dashError)
            throws IOException, JSONException {
        playerData.qn = requestedQn;
        playerData.dashData = null;
        try {
            getVideo(playerData, false);
            Logu.w("player-quality", "DASH unavailable, using progressive playback: "
                    + dashError.getClass().getSimpleName());
        } catch (IOException progressiveError) {
            progressiveError.addSuppressed(dashError);
            throw progressiveError;
        } catch (JSONException progressiveError) {
            progressiveError.addSuppressed(dashError);
            throw progressiveError;
        }
    }

    static boolean usesProgressivePlayback(int qn) {
        // Ordinary qualities are available as a muxed stream. Keeping audio and video
        // in one player avoids the clock drift that separate DASH players develop on
        // long videos, seeks and speed changes. High-frame-rate/member qualities still
        // require DASH because the progressive endpoint degrades them to a lower tier.
        return qn == 6 || qn == 16 || qn == 32 || qn == 64 || qn == 80;
    }

    static boolean automaticQualityUsesProgressivePlayback(int requestedQn, int resolvedQn) {
        return requestedQn <= 0 && usesProgressivePlayback(resolvedQn);
    }

    /**
     * 解析视频
     *
     * @param playerData 传入aid、cid、qn等必要数据，可以使用VideoInfo.toPlayerData
     * @param download   是否下载
     */
    public static void getVideo(PlayerData playerData, boolean download) throws JSONException, IOException {
        // 只有缓存时间和播放地址都有效时才复用；失败请求绝不能占住十分钟缓存。
        long now = System.currentTimeMillis();
        if (isUsableCachedPlayUrl(playerData, now))
            return;

        playerData.timeStamp = 0;
        playerData.videoUrl = "";
        playerData.videoBackupUrls.clear();
        playerData.audioUrl = "";
        playerData.audioBackupUrls.clear();

        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";

        String query = buildVideoPlayQuery(playerData);
        String wbiUrl = "https://api.bilibili.com/x/player/wbi/playurl" + query;
        String legacyUrl = "https://api.bilibili.com/x/player/playurl" + query;
        JSONObject data;
        try {
            data = requestPlayDataWithFallback(wbiUrl, legacyUrl, false);
        } catch (IOException | JSONException error) {
            clearFailedPlayUrl(playerData);
            throw error;
        }
        JSONArray durl = data.optJSONArray("durl");
        applyDurlUrls(playerData, durl);
        int responseQuality = data.optInt("quality", playerData.qn);
        if (DashData.isSupportedQuality(responseQuality)) playerData.qn = responseQuality;
        playerData.cidHistory = data.optLong("last_play_cid", 0);
        playerData.progress = data.optInt("last_play_time", 0);

        if (playerData.cidHistory == 0) {
            playerData.cidHistory = playerData.cid;
            playerData.progress = 0;
        }
        Logu.d("history", playerData.progress + "," + playerData.cidHistory);

        applyPlaybackMetadata(playerData, data);
        playerData.timeStamp = now;
    }

    static String buildVideoPlayQuery(PlayerData playerData) {
        // 自动档由 DeviceProfile.autoQuality() 预先解析；用户明确选择普通 1080P 时，
        // 兼容档也应按原请求获取单文件 durl，不能因为设备分档静默降到 720P。
        int qn = Math.min(DashData.normalizeRequestedQuality(playerData.qn), DeviceProfile.maxQuality());
        boolean fourk = DeviceProfile.useDashDualPlayer()
                && DeviceProfile.get() != DeviceProfile.Tier.COMPAT;
        return "?"
                + "avid=" + playerData.aid
                + "&cid=" + playerData.cid
                + "&qn=" + qn
                + "&fnval=0&fnver=0"
                + "&fourk=" + (fourk ? 1 : 0)
                + "&platform=pc"
                + "&voice_balance=1"
                + "&gaia_source=pre-load"
                + "&isGaiaAvoided=true";
    }

    private static boolean isUsableCachedPlayUrl(PlayerData playerData, long now) {
        long age = now - playerData.timeStamp;
        return playerData.timeStamp > 0
                && age >= 0
                && age < PLAY_URL_CACHE_MS
                && playerData.videoUrl != null
                && (playerData.videoUrl.startsWith("https://") || playerData.videoUrl.startsWith("http://"));
    }

    private static void clearFailedPlayUrl(PlayerData playerData) {
        playerData.timeStamp = 0;
        playerData.videoUrl = "";
        playerData.videoBackupUrls.clear();
    }

    private static JSONObject requestPlayDataWithFallback(String wbiUrl, String legacyUrl, boolean requireDash)
            throws JSONException, IOException {
        Exception firstError;
        try {
            JSONObject data = getPlayData(NetWorkUtil.getJson(ConfInfoApi.signWBI(wbiUrl), NetWorkUtil.webHeaders));
            if (hasRequiredPlayData(data, requireDash)) return data;
            firstError = new JSONException(requireDash ? "WBI 接口未返回 DASH 数据" : "WBI 接口未返回 durl 数据");
        } catch (IOException | JSONException error) {
            firstError = error;
        }

        try {
            JSONObject data = getPlayData(NetWorkUtil.getJson(legacyUrl, NetWorkUtil.webHeaders));
            if (hasRequiredPlayData(data, requireDash)) return data;
            throw new JSONException(requireDash ? "兼容接口未返回 DASH 数据" : "兼容接口未返回 durl 数据");
        } catch (IOException error) {
            if (firstError instanceof PlayApiException) throw (PlayApiException) firstError;
            error.addSuppressed(firstError);
            throw error;
        } catch (JSONException error) {
            if (firstError instanceof PlayApiException && !(error instanceof PlayApiException))
                throw (PlayApiException) firstError;
            error.addSuppressed(firstError);
            throw error;
        }
    }

    private static boolean hasRequiredPlayData(JSONObject data, boolean requireDash) {
        if (requireDash) return data.optJSONObject("dash") != null;
        JSONArray durl = data.optJSONArray("durl");
        return durl != null && durl.length() > 0;
    }

    private static void applyDurlUrls(PlayerData playerData, JSONArray durl) throws JSONException {
        if (durl == null || durl.length() == 0) {
            throw new JSONException("未返回可播放地址，可能需要登录、会员权限或切换清晰度");
        }
        JSONObject item = durl.optJSONObject(0);
        if (item == null) throw new JSONException("播放地址格式异常");
        String url = item.optString("url", item.optString("base_url", ""));
        JSONArray backups = item.optJSONArray("backup_url");
        if (backups == null) backups = item.optJSONArray("backupUrl");
        if (url.isEmpty() && backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String backup = backups.optString(i, "");
                if (!backup.isEmpty()) {
                    url = backup;
                    break;
                }
            }
        }
        if (url.isEmpty()) throw new JSONException("播放接口返回了空地址");

        playerData.videoUrl = url;
        playerData.videoBackupUrls.clear();
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                addBackupUrl(playerData, backups.optString(i, ""));
            }
        }
        // 1.1.6: 国内镜像优先排序 —— 把 upos-sz-mirror*（国内可达）排前，
        // Akamai 海外边缘（edge.mountaintoys.cn）排后，从源头降低 -10000 硬解打开失败率
        ArrayList<String> candidates = new ArrayList<>();
        candidates.add(playerData.videoUrl);
        candidates.addAll(playerData.videoBackupUrls);
        List<String> ranked = sortUrlsByHost(candidates);
        if (!ranked.isEmpty()) {
            playerData.videoUrl = ranked.get(0);
            playerData.videoBackupUrls.clear();
            for (int i = 1; i < ranked.size(); i++) {
                playerData.videoBackupUrls.add(ranked.get(i));
            }
        }
    }

    private static String firstStreamUrl(String primary, java.util.List<String> backups) throws JSONException {
        // 1.1.6: 主备源一起按主机优先级挑选，而不是无脑用主源（主源常是 Akamai 海外边缘）
        String best = pickBestUrl(primary, backups);
        if (best == null || best.isEmpty()) {
            throw new JSONException("DASH 流没有可用地址");
        }
        return best;
    }

    private static void setBackupUrls(PlayerData playerData, java.util.List<String> backups) {
        playerData.videoBackupUrls.clear();
        if (backups == null) return;
        List<String> candidates = new ArrayList<>();
        for (String backup : backups) {
            if (backup == null || backup.isEmpty()) continue;
            if (!candidates.contains(backup)) candidates.add(backup);
        }
        playerData.videoBackupUrls.addAll(sortUrlsByHost(candidates));
    }

    private static void setAudioBackupUrls(PlayerData playerData, java.util.List<String> backups) {
        playerData.audioBackupUrls.clear();
        if (backups == null) return;
        List<String> candidates = new ArrayList<>();
        for (String backup : backups) {
            if (backup == null || backup.isEmpty() || backup.equals(playerData.audioUrl)
                    || candidates.contains(backup)) continue;
            candidates.add(backup);
        }
        playerData.audioBackupUrls.addAll(sortUrlsByHost(candidates));
    }

    // ==================== 1.1.6: 播放源主机优先级 ====================

    /** 国内镜像 CDN（upos-sz-mirror*，国内网络可达性最好）rank=0；bilivideo.com 其他节点 rank=1；
     *  其他第三方 CDN rank=2；Akamai 海外边缘（mountaintoys/akamaized，国内设备打开失败率高）rank=3。 */
    private static int urlHostRank(String url) {
        if (url == null) return 9;
        try {
            String host = Uri.parse(url).getHost();
            if (host == null) return 9;
            String h = host.toLowerCase(Locale.US);
            if (h.contains("mirrorbd") || h.contains("mirrorali") || h.contains("mirrorcos")
                    || h.contains("mirrorks") || h.contains("mirrorbda1")) return 0;
            if (h.contains("bilivideo.com")) return 1;
            if (h.contains("mountaintoys") || h.contains("akamaized")) return 3;
            return 2;
        } catch (Exception ignored) {
            return 9;
        }
    }

    /** 从主备候选里挑出主机优先级最高的 URL（同 rank 保持原顺序）。 */
    private static String pickBestUrl(String primary, java.util.List<String> backups) {
        String best = primary;
        int bestRank = urlHostRank(primary);
        if (backups != null) {
            for (String backup : backups) {
                if (backup == null || backup.isEmpty()) continue;
                int rank = urlHostRank(backup);
                if (best == null || best.isEmpty() || rank < bestRank) {
                    bestRank = rank;
                    best = backup;
                }
            }
        }
        return best;
    }

    /** 按主机优先级稳定排序 URL 列表。 */
    private static List<String> sortUrlsByHost(List<String> urls) {
        ArrayList<String> sorted = new ArrayList<>();
        for (int rank = 0; rank <= 3; rank++) {
            for (String url : urls) {
                if (urlHostRank(url) == rank) sorted.add(url);
            }
        }
        for (String url : urls) {
            if (urlHostRank(url) > 3) sorted.add(url);
        }
        return sorted;
    }

    private static void addBackupUrl(PlayerData playerData, String backup) {
        if (backup == null || backup.isEmpty() || backup.equals(playerData.videoUrl)
                || playerData.videoBackupUrls.contains(backup)) return;
        playerData.videoBackupUrls.add(backup);
    }

    private static void applyPlaybackMetadata(PlayerData playerData, JSONObject data) {
        playerData.clipSegments = com.RobinNotBad.BiliClient.player.PlaybackSegments.normalize(data.optJSONArray("clip_info_list"));
        ArrayList<Integer> values = extractAdvertisedQualityValues(data);

        ArrayList<String> orderedLabels = new ArrayList<>();
        ArrayList<Integer> orderedValues = new ArrayList<>();
        for (int supportedQuality : DashData.getSupportedQualityOrder()) {
            if (!values.contains(supportedQuality)) continue;
            if (playerData.dashData != null && playerData.dashData.hasVideo()
                    && !playerData.dashData.hasVideoStreamForQuality(supportedQuality)) continue;
            orderedValues.add(supportedQuality);
            orderedLabels.add(DashData.getQualityLabel(supportedQuality));
        }
        if (orderedValues.isEmpty() && playerData.dashData != null && playerData.dashData.hasVideo()) {
            for (int supportedQuality : DashData.getSupportedQualityOrder()) {
                if (!playerData.dashData.hasVideoStreamForQuality(supportedQuality)) continue;
                orderedValues.add(supportedQuality);
                orderedLabels.add(DashData.getQualityLabel(supportedQuality));
            }
        }
        if (orderedValues.isEmpty() && (playerData.dashData == null || !playerData.dashData.hasVideo())) {
            // Some valid durl responses omit both quality-description arrays.
            // Offer only the quality actually returned, never an invented/default tier.
            int actual = data.optInt("quality", 0);
            JSONArray durl = data.optJSONArray("durl");
            JSONObject stream = durl == null ? null : durl.optJSONObject(0);
            boolean hasUrl = stream != null && !stream.optString("url", stream.optString("base_url", "")).isEmpty();
            JSONArray backups = stream == null ? null : stream.optJSONArray("backup_url");
            if (!hasUrl && backups != null) for (int i = 0; i < backups.length(); i++) {
                if (!backups.optString(i, "").isEmpty()) { hasUrl = true; break; }
            }
            if (hasUrl && DashData.isSupportedQuality(actual)) {
                orderedValues.add(actual);
                orderedLabels.add(DashData.getQualityLabel(actual));
            }
        }
        playerData.qnStrList = orderedLabels.toArray(new String[0]);
        playerData.qnValueList = new int[orderedValues.size()];
        for (int i = 0; i < orderedValues.size(); i++) playerData.qnValueList[i] = orderedValues.get(i);
        JSONObject details = new JSONObject();
        try {
            details.put("selected_qn", data.optInt("quality", 0));
            details.put("durl_count", data.optJSONArray("durl") == null ? 0 : data.optJSONArray("durl").length());
            details.put("available_count", orderedValues.size());
            details.put("available_qn", joinQualityValues(orderedValues));
        } catch (JSONException ignored) {
        }
        DiagnosticLogManager.record("player_quality_response", details);
        Logu.d("qn_str", Arrays.toString(playerData.qnStrList));
        Logu.d("qn_val", Arrays.toString(playerData.qnValueList));
    }

    static int[] extractAvailableQualityValues(JSONObject data, DashData dashData) {
        PlayerData playerData = new PlayerData();
        playerData.dashData = dashData;
        applyPlaybackMetadata(playerData, data);
        return playerData.qnValueList;
    }

    private static ArrayList<Integer> extractAdvertisedQualityValues(JSONObject data) {
        ArrayList<Integer> values = new ArrayList<>();
        JSONArray qualities = data.optJSONArray("accept_quality");
        if (qualities != null) {
            for (int i = 0; i < qualities.length(); i++) {
                int quality = qualities.optInt(i);
                if (DashData.isSupportedQuality(quality) && !values.contains(quality)) values.add(quality);
            }
        }
        if (!values.isEmpty()) return values;

        JSONArray formats = data.optJSONArray("support_formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject format = formats.optJSONObject(i);
                if (format == null) continue;
                int quality = format.optInt("quality", 0);
                if (DashData.isSupportedQuality(quality) && !values.contains(quality)) values.add(quality);
            }
        }
        return values;
    }

    private static String joinQualityValues(ArrayList<Integer> values) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) result.append(',');
            result.append(values.get(i));
        }
        return result.toString();
    }

    private static JSONObject getPlayData(JSONObject body) throws JSONException {
        int code = body.optInt("code", 0);
        if (code != 0) {
            String message = body.optString("message", body.optString("msg", "接口返回 " + code));
            throw new PlayApiException(code, "：" + message);
        }
        if (!body.has("data") || body.isNull("data")) {
            throw new JSONException("：视频接口没有返回可用数据");
        }
        return body.getJSONObject("data");
    }

    public static final class PlayApiException extends JSONException {
        public final int code;

        private PlayApiException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * 解析番剧，和普通视频的api不一样
     *
     * @param playerData 传入aid、cid、qn等必要数据
     */
    public static void getBangumi(PlayerData playerData) throws JSONException, IOException {
        NetWorkUtil.FormData reqData = new NetWorkUtil.FormData()
                .setUrlParam(true)
                .put("aid", playerData.aid)
                .put("cid", playerData.cid)
                .put("fnval", 1)
                .put("fnvar", 0)
                .put("qn", playerData.qn)
                .put("season_type", Math.max(1, playerData.seasonType))
                .put("session",
                        ToolsUtil.md5(
                                String.valueOf(System.currentTimeMillis() - SystemClock.currentThreadTimeMillis())))
                .put("platform", "pc");

        if (playerData.episodeId > 0) reqData.put("ep_id", playerData.episodeId);
        JSONObject body = NetWorkUtil.getJson("https://api.bilibili.com/pgc/player/web/v2/playurl" + reqData);
        int code = body.optInt("code", -1);
        if (code != 0 && code != -404) throw new JSONException("番剧取流失败（" + code + "）");
        JSONObject result = body.optJSONObject("result");
        JSONObject data = result == null ? null : result.optJSONObject("video_info");
        if (data == null || data.optJSONArray("durl") == null || data.optJSONArray("durl").length() == 0)
            body = NetWorkUtil.getJson("https://api.bilibili.com/pgc/player/web/playurl" + reqData);
        applyBangumiResponse(playerData, body);
    }

    static void applyBangumiResponse(PlayerData playerData, JSONObject body) throws JSONException {
        if (body.optInt("code", -1) != 0) throw new JSONException("番剧取流失败（" + body.optInt("code", -1) + "）");
        JSONObject result = body.getJSONObject("result");
        JSONObject data = result.optJSONObject("video_info");
        if (data == null) data = result;
        JSONArray durl = data.getJSONArray("durl");
        applyDurlUrls(playerData, durl);

        playerData.danmakuUrl = "https://comment.bilibili.com/" + playerData.cid + ".xml";

        applyPlaybackMetadata(playerData, data);
        if (SharedPreferencesUtil.getBoolean("player_from_last", true))
            playerData.progress = (int) com.RobinNotBad.BiliClient.util.BangumiProgressStore.position(
                    playerData.seasonId, playerData.episodeId, playerData.cid);
    }

    /**
     * 跳转到播放器
     *
     * @param playerData 传入aid、cid、qn等必要数据
     * @return 播放器跳转Intent
     */
    public static Intent jumpToPlayer(PlayerData playerData) {
        Context context = BiliTerminal.context;
        // Built-in and external players both follow the explicit global relay mode.
        String externalVideoUrl = NetWorkUtil.routeUrlForRelay(playerData.videoUrl);
        String externalDanmakuUrl = NetWorkUtil.routeUrlForRelay(playerData.danmakuUrl);
        Logu.v("准备跳转", "--------");
        Logu.v("视频标题", playerData.title);
        Logu.v("视频地址", playerData.videoUrl);
        Logu.v("弹幕地址", playerData.danmakuUrl);
        Logu.v("准备跳转", "--------");

        Intent intent = new Intent();
        switch (playerData.explicitOnlineQueue ? "terminalPlayer" : SharedPreferencesUtil.getString("player", "null")) {
            case "terminalPlayer":
                intent.setClass(context, PlayerActivity.class);
                intent.putExtra("url", playerData.videoUrl);
                intent.putStringArrayListExtra("backup_urls", playerData.videoBackupUrls);
                intent.putExtra("audio_url", playerData.audioUrl);
                intent.putStringArrayListExtra("audio_backup_urls", playerData.audioBackupUrls);
                intent.putExtra("danmaku", playerData.danmakuUrl);
                intent.putExtra("danmaku_count", playerData.danmakuCount);
                intent.putExtra("title", playerData.title);
                intent.putExtra("cover", playerData.cover);
                intent.putExtra("content_type", playerData.type);
                intent.putExtra("clip_segments", playerData.clipSegments);
                intent.putExtra("pgc_season", playerData.seasonId);
                intent.putExtra("pgc_episode", playerData.episodeId);
                intent.putExtra("pgc_type", playerData.seasonType);
                intent.putExtra("aid", playerData.aid);
                intent.putExtra("cid", playerData.cid);
                intent.putExtra("mid", playerData.mid);
                intent.putExtra("progress", playerData.progress);
                intent.putExtra("live_mode", playerData.isLive());
                intent.putExtra("collection_playback_allowed", playerData.isVideo());
                if (playerData.isVideo()) intent.putExtra(FavoritePlaybackSource.TOKEN, playerData.favoritePlaybackToken);
                intent.putExtra(FavoritePlaybackSource.EXPLICIT, playerData.explicitOnlineQueue);
                if (playerData.qnStrList != null && playerData.qnValueList != null) {
                    intent.putExtra("qnStrList", playerData.qnStrList);
                    intent.putExtra("qnValueList", playerData.qnValueList);
                    intent.putExtra("currentQuality", playerData.qn);
                }
                if (playerData.pagenames != null && playerData.cids != null && playerData.pagenames.size() > 1) {
                    intent.putStringArrayListExtra("pagenames", playerData.pagenames);
                    long[] cidArray = new long[playerData.cids.size()];
                    for (int i = 0; i < playerData.cids.size(); i++) {
                        cidArray[i] = playerData.cids.get(i);
                    }
                    intent.putExtra("cids", cidArray);
                    intent.putExtra("currentPageIndex", playerData.currentPageIndex);
                }
                break;

            case "aliangPlayer":
                intent.setClassName(context.getString(R.string.player_package_aliang),
                        "com.aliangmaker.media.PlayVideoActivity");
                intent.putExtra("name", playerData.title);
                intent.putExtra("danmaku", externalDanmakuUrl);
                intent.putExtra("live_mode", playerData.isLive());

                intent.setData(Uri.parse(externalVideoUrl));

                if (!playerData.isLocal()) {
                    Map<String, String> headers = new HashMap<>();
                    headers.put("Cookie", SharedPreferencesUtil.getString("cookies", ""));
                    headers.put("Referer", "https://www.bilibili.com/");
                    intent.putExtra("cookie", (Serializable) headers);
                    intent.putExtra("agent", NetWorkUtil.USER_AGENT_WEB);
                    intent.putExtra("progress", playerData.progress * 1000L);
                }
                intent.setAction(Intent.ACTION_VIEW);

                break;

            default:
                intent.setClass(context, SettingPlayerChooseActivity.class);
                break;
        }
        return intent;
    }

    public static Uri getVideoUri(Context context, String path) {
        File file = new File(path);
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", file);

        // 因为在文件夹里放了.nomedia标识，现在不能用这个了
        /*
         * Cursor cursor = context.getContentResolver().query(MediaStore.Video.Media.
         * EXTERNAL_CONTENT_URI,
         * new String[]{MediaStore.Video.Media._ID},
         * MediaStore.Video.Media.DATA + "=? ",
         * new String[]{path}, null);
         * if (cursor != null && cursor.moveToFirst()) {
         *
         * @SuppressLint("Range") int id =
         * cursor.getInt(cursor.getColumnIndex(MediaStore.Video.VideoColumns._ID));
         * Uri baseUri = Uri.parse("content://media/external/video/media");
         * cursor.close();
         * return Uri.withAppendedPath(baseUri, String.valueOf(id));
         * } else {
         * if (cursor != null) cursor.close();
         * ContentValues values = new ContentValues();
         * values.put(MediaStore.Video.Media.DATA, path);
         * return context.getContentResolver().insert(MediaStore.Video.Media.
         * EXTERNAL_CONTENT_URI, values);
         * }
         */
    }

    /**
     * 通过本地文件获取字幕
     *
     * @param folder 字幕文件夹
     * @return 字幕列表
     */
    public static SubtitleLink[] getSubtitleLinks(File folder) {
        File[] files = folder.listFiles(file -> file.getName().endsWith(".json") && file.isFile() && file.length() > 0);
        SubtitleLink[] links = new SubtitleLink[files != null ? (files.length + 1) : 1];
        if (files != null)
            for (int i = 0; i < files.length; i++) {
                links[i] = new SubtitleLink(i, files[i].getName(), files[i].toString(), false);
            }
        links[links.length - 1] = new SubtitleLink(-1, "不显示字幕", "null", false);
        return links;
    }

    /**
     * 获取视频的字幕链接列表
     *
     * @param aid aid
     * @param cid cid
     * @return 链接列表
     */
    public static SubtitleLink[] getSubtitleLinks(long aid, long cid) throws JSONException, IOException {
        return getSubtitleLinks(aid, cid, null);
    }

    public static SubtitleLink[] getSubtitleLinks(long aid, long cid, RequestCancellation cancellation)
            throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/player/wbi/v2?aid=" + aid
                + "&cid=" + cid;
        url = ConfInfoApi.signWBI(url);
        JSONObject response = cancellation == null ? NetWorkUtil.getJson(url)
                : new JSONObject(requestSubtitleText(url, cancellation));
        if (response.optInt("code", 0) != 0) throw new JSONException("字幕列表请求失败");
        JSONObject metadata = response.getJSONObject("data").optJSONObject("subtitle");
        JSONArray subtitles = metadata == null ? null : metadata.optJSONArray("subtitles");
        ArrayList<SubtitleLink> links = new ArrayList<>();
        for (int i = 0; subtitles != null && i < subtitles.length(); i++) {
            JSONObject subtitle = subtitles.optJSONObject(i);
            if (subtitle == null) continue;
            String address = subtitle.optString("subtitle_url").trim();
            if (address.startsWith("//")) address = "https:" + address;
            if (HttpUrl.parse(address) == null) continue;
            long id = subtitle.optLong("id", i);
            if (id == -1) continue;
            String lang = subtitle.optString("lan_doc").trim();
            if (lang.isEmpty()) lang = subtitle.optString("lan", "字幕" + (i + 1));
            links.add(new SubtitleLink(id, lang, address, subtitle.optInt("type") == 1));
        }
        links.add(new SubtitleLink(-1, "不显示字幕", "null", false));
        return links.toArray(new SubtitleLink[0]);
    }

    private static String requestSubtitleText(String url, RequestCancellation cancellation) throws IOException {
        try (Response response = NetWorkUtil.getCancellable(url, NetWorkUtil.webHeaders, cancellation)) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("字幕请求失败 HTTP " + response.code());
            // Limit decoded bytes even when a watch receives a chunked or compressed response.
            if (body.contentLength() > MAX_SUBTITLE_BYTES || body.source().request(MAX_SUBTITLE_BYTES + 1L))
                throw new IOException("字幕文件过大");
            return body.string();
        }
    }

    /** Validate the contents with the offline player's parser before creating a visible track. */
    public static byte[] getSubtitleForDownload(String url, RequestCancellation cancellation)
            throws JSONException, IOException {
        String text = requestSubtitleText(url, cancellation);
        JSONObject data = new JSONObject(text);
        if (parseSubtitles(data).length == 0) throw new JSONException("未获取到可用字幕");
        return text.getBytes("UTF-8");
    }

    public static boolean hasUsableSubtitle(Context context, VideoStorageUtil.Node file) {
        if (file == null || !file.isFile() || file.length() > MAX_SUBTITLE_BYTES) return false;
        try {
            Subtitle[] cues = getSubtitle(context, file.getUriString());
            return cues != null && cues.length > 0;
        } catch (JSONException | RuntimeException ignored) {
            return false;
        }
    }

    private static boolean hasSubtitleData(VideoStorageUtil.Node file) {
        if (file.length() > 0) return true;
        if (!file.isSaf()) return false;
        // Some document providers report zero even for a readable stream.
        try (InputStream in = file.openInput()) {
            return in.read() != -1;
        } catch (IOException | SecurityException ignored) {
            return false;
        }
    }

    public static java.util.List<com.RobinNotBad.BiliClient.model.ViewPoint> getViewPoints(long aid, long cid) throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/player/wbi/v2?aid=" + aid
                + "&cid=" + cid;
        url = ConfInfoApi.signWBI(url);
        JSONObject data = NetWorkUtil.getJson(url).getJSONObject("data");

        java.util.List<com.RobinNotBad.BiliClient.model.ViewPoint> viewPoints = new java.util.ArrayList<>();
        
        JSONArray viewPointsArray = data.optJSONArray("view_points");
        if (viewPointsArray != null) {
            for (int i = 0; i < viewPointsArray.length(); i++) {
                JSONObject vp = viewPointsArray.getJSONObject(i);
                String content = vp.optString("content", "");
                int from = vp.optInt("from", 0);
                int to = vp.optInt("to", 0);
                int type = vp.optInt("type", 0);
                String imgUrl = vp.optString("imgUrl", "");
                String logoUrl = vp.optString("logoUrl", "");
                
                viewPoints.add(new com.RobinNotBad.BiliClient.model.ViewPoint(content, from, to, type, imgUrl, logoUrl));
            }
        }
        
        return viewPoints;
    }

    public static long getInteractionGraphVersion(long aid, long cid) throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/player/wbi/v2?aid=" + aid
                + "&cid=" + cid;
        url = ConfInfoApi.signWBI(url);
        JSONObject data = NetWorkUtil.getJson(url).getJSONObject("data");
        
        if (data.has("interaction") && !data.isNull("interaction")) {
            JSONObject interaction = data.getJSONObject("interaction");
            if (interaction.has("graph_version")) {
                return interaction.getLong("graph_version");
            }
        }
        
        return 0;
    }

    /**
     * 通过链接获取字幕
     *
     * @param url 传入链接，可通过getSubtitleLinks()获取
     * @return 逐条字幕的列表，每条包含文本和始末时间，时间以秒为单位
     */
    public static Subtitle[] getSubtitle(String url) throws JSONException, IOException {
        return parseSubtitles(NetWorkUtil.getJson(url));
    }

    private static Subtitle[] parseSubtitles(JSONObject data) throws JSONException {
        if (data.optInt("code", 0) != 0) throw new JSONException("字幕接口返回错误");
        JSONArray body = data.getJSONArray("body");
        Subtitle[] subtitles = new Subtitle[body.length()];
        int count = 0;
        for (int i = 0; i < body.length(); i++) {
            JSONObject single = body.optJSONObject(i);
            if (single == null || single.isNull("content")) continue;
            double from = single.optDouble("from");
            double to = single.optDouble("to");
            String content = single.optString("content");
            if (!(to > from) || Double.isInfinite(from) || Double.isInfinite(to) || content.isEmpty()) continue;
            subtitles[count++] = new Subtitle(content, from, to);
        }
        return count == subtitles.length ? subtitles : Arrays.copyOf(subtitles, count);
    }

    /**
     * 通过本地文件获取字幕
     *
     * @param file 传入json文件
     * @return 逐条字幕的列表，每条包含文本和始末时间，时间以秒为单位
     */
    public static Subtitle[] getSubtitle(File file) throws JSONException {
        String str = FileUtil.readString(file);
        return str == null ? null : parseSubtitles(new JSONObject(str));
    }


    /** Local subtitle list from a File path or SAF directory locator. */
    public static SubtitleLink[] getSubtitleLinks(Context context, String folderLocator) {
        try {
            VideoStorageUtil.Node folder = VideoStorageUtil.fromLocator(context, folderLocator);
            if (folder == null || !folder.isDirectory()) {
                return new SubtitleLink[]{new SubtitleLink(-1, "不显示字幕", "null", false)};
            }
            ArrayList<SubtitleLink> links = new ArrayList<>();
            int id = 0;
            for (VideoStorageUtil.Node child : folder.listChildren()) {
                String name = child.getName();
                if (child.isFile() && name != null && name.endsWith(".json") && hasSubtitleData(child)) {
                    links.add(new SubtitleLink(id++, name, child.getUriString(), false));
                }
            }
            links.add(new SubtitleLink(-1, "不显示字幕", "null", false));
            return links.toArray(new SubtitleLink[0]);
        } catch (Exception e) {
            return new SubtitleLink[]{new SubtitleLink(-1, "不显示字幕", "null", false)};
        }
    }

    /** Local subtitle body from either a filesystem path or content URI. */
    public static Subtitle[] getSubtitle(Context context, String reference) throws JSONException {
        String str = VideoStorageUtil.readString(context, reference);
        return str == null ? null : parseSubtitles(new JSONObject(str));
    }

    /**
     * 获取高能进度条数据
     */
    public static HighEnergyData getHighEnergyData(long cid, long aid) {
        try {
            String url = "https://bvc.bilivideo.com/pbp/data?cid=" + cid;
            if (aid > 0) {
                url += "&aid=" + aid;
            }

            JSONObject response = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders);

            if (response == null) {
                Logu.w("高能进度条", "响应为空");
                return null;
            }

            int code = response.optInt("code", -1);
            if (code != 0 && code != -1) {
                Logu.w("高能进度条", "API返回错误码: " + code);
                return null;
            }

            HighEnergyData data = new HighEnergyData();
            data.stepSec = response.optInt("step_sec", 10);
            data.tagStr = response.optString("tagstr", "");
            data.debug = response.optString("debug", "");

            JSONObject events = response.optJSONObject("events");
            if (events != null) {
                JSONArray defaultArray = events.optJSONArray("default");
                if (defaultArray != null && defaultArray.length() > 0) {
                    float[] eventData = new float[defaultArray.length()];
                    for (int i = 0; i < defaultArray.length(); i++) {
                        eventData[i] = (float) defaultArray.optDouble(i, 0.0);
                    }
                    data.events = eventData;
                    Logu.d("高能进度条", "成功获取 " + eventData.length + " 个数据点，采样间隔: " + data.stepSec + "秒");
                } else {
                    Logu.w("高能进度条", "default数组为空或不存在");
                    data.events = new float[0];
                }
            } else {
                Logu.w("高能进度条", "events对象不存在");
                data.events = new float[0];
            }

            return data;
        } catch (Exception e) {
            Logu.e("高能进度条", "获取失败: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }
}
