package com.RobinNotBad.BiliClient.service;

import android.content.Context;

import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil.Node;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;

/** A checkpoint is created only after both HTTP transfers have passed their length checks. */
final class PendingMux {
    private static final String FILE = ".cache-dash-ready.json";
    final Node video, audio;
    final boolean subtitlesSkipped;

    PendingMux(Node video, Node audio, boolean subtitlesSkipped) {
        this.video = video;
        this.audio = audio;
        this.subtitlesSkipped = subtitlesSkipped;
    }

    void save(DownloadSection task, Node folder) {
        try {
            long videoBytes = video.length(), audioBytes = audio.length();
            if (videoBytes <= 0 || audioBytes <= 0) return;
            JSONObject data = new JSONObject().put("id", task.id).put("aid", task.aid)
                    .put("cid", task.cid).put("qn", task.qn).put("subtitlesSkipped", subtitlesSkipped)
                    .put("video", video.getName()).put("videoBytes", videoBytes)
                    .put("audio", audio.getName()).put("audioBytes", audioBytes);
            Node checkpoint = folder.getOrCreateFile(FILE, "application/json");
            try (OutputStream output = checkpoint.openOutput(false)) {
                output.write(data.toString().getBytes("UTF-8"));
            }
        } catch (IOException | JSONException | RuntimeException error) {
            Logu.w("download", "保存合并进度失败：" + error.getClass().getSimpleName());
        }
    }

    static PendingMux read(Context context, DownloadSection task, Node folder) {
        if (folder == null || task.isAudioOnly() || task.episodeId > 0) return null;
        try {
            Node file = folder.find(FILE);
            if (file == null || !file.isFile()) return null;
            long length = file.length();
            if (length <= 0 || length > 1024 || folder.find(".DOWNLOADING") == null) return null;
            String text = VideoStorageUtil.readString(context, file.getUriString());
            if (text == null) return null;
            JSONObject data = new JSONObject(text);
            if (data.getLong("id") != task.id || data.getLong("aid") != task.aid
                    || data.getLong("cid") != task.cid || data.getInt("qn") != task.qn) return null;
            Node video = track(folder, data, "video");
            Node audio = track(folder, data, "audio");
            if (video == null || audio == null) return null;
            return new PendingMux(video, audio, data.optBoolean("subtitlesSkipped"));
        } catch (JSONException | RuntimeException invalid) {
            return null;
        }
    }

    private static Node track(Node folder, JSONObject data, String kind) throws JSONException {
        String name = data.getString(kind);
        if (!name.matches("\\.cache-dash-" + kind + "-[0-9a-f]{1,8}\\.m4s")) return null;
        long size = data.getLong(kind + "Bytes");
        Node file = folder.find(name);
        return file != null && file.isFile() && size > 0 && file.length() == size ? file : null;
    }
}
