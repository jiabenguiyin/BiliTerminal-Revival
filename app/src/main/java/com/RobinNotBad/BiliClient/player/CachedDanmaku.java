package com.RobinNotBad.BiliClient.player;

import android.content.Context;
import android.util.Xml;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import okhttp3.Response;

public final class CachedDanmaku {
    private static final String FILE = "danmaku.xml";
    private static final String BACKUP = ".danmaku-previous.xml";
    private static final int MAX_XML_BYTES = 8 * 1024 * 1024;

    private CachedDanmaku() { }

    public static VideoStorageUtil.Node find(VideoStorageUtil.Node folder) {
        VideoStorageUtil.Node current = folder.find(FILE);
        return current != null && current.isFile() ? current : folder.find(BACKUP);
    }

    /** Returns false when an old cache has no way to identify its original video part. */
    public static boolean update(Context context, CachedPlaybackItem item) throws Exception {
        VideoStorageUtil.Node folder = VideoStorageUtil.fromLocator(context, item.folder);
        requireCompletedVideo(folder);
        long cid = item.cid;
        VideoStorageUtil.Node old = find(folder);
        if (cid <= 0 && old != null && old.isFile() && old.length() <= MAX_XML_BYTES) {
            try {
                cid = readCid(old, false);
            } catch (Exception ignored) {
                // Some older caches contain no readable chatid.
            }
        }
        if (cid <= 0) return false;

        String temporary = ".danmaku-" + UUID.randomUUID() + ".xml";
        try (Response response = NetWorkUtil.get("https://comment.bilibili.com/" + cid + ".xml")) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("弹幕服务器返回 HTTP " + response.code());
            }
            requireCompletedVideo(folder);
            VideoStorageUtil.Node staged = folder.getOrCreateFile(temporary, "text/xml");
            writeXml(response.body().byteStream(), staged);
            long receivedCid = readCid(staged, true);
            if (receivedCid > 0 && receivedCid != cid) throw new IOException("弹幕与当前分 P 不匹配");
            requireCompletedVideo(folder);
            replace(folder, staged);
            return true;
        } finally {
            VideoStorageUtil.Node staged = folder.find(temporary);
            if (staged != null && staged.isFile()) staged.deleteRecursive();
        }
    }

    private static void requireCompletedVideo(VideoStorageUtil.Node folder) throws IOException {
        if (folder == null || !folder.isDirectory() || folder.find("video.mp4") == null
                || folder.find(".DOWNLOADING") != null) throw new IOException("缓存已变化，请刷新后重试");
    }

    private static void writeXml(InputStream raw, VideoStorageUtil.Node target) throws IOException {
        BufferedInputStream stream = new BufferedInputStream(raw);
        stream.mark(2);
        int first = stream.read();
        int second = stream.read();
        stream.reset();
        if (first < 0) throw new IOException("服务器未返回弹幕");
        Inflater inflater = null;
        InputStream decoded = stream;
        if (first == 0x1f && second == 0x8b) {
            decoded = new GZIPInputStream(stream);
        } else if (first != '<' && first != 0xef && !Character.isWhitespace(first)) {
            boolean zlib = second >= 0 && (first & 15) == 8 && ((first << 8) + second) % 31 == 0;
            inflater = new Inflater(!zlib);
            decoded = new InflaterInputStream(stream, inflater);
        }
        try (InputStream input = decoded; OutputStream output = target.openOutput(false)) {
            byte[] buffer = new byte[8192];
            int total = 0;
            for (int n; (n = input.read(buffer)) != -1; ) {
                total += n;
                if (total > MAX_XML_BYTES) throw new IOException("弹幕文件过大");
                output.write(buffer, 0, n);
            }
        } finally {
            if (inflater != null) inflater.end();
        }
    }

    private static long readCid(VideoStorageUtil.Node file, boolean validateAll) throws Exception {
        XmlPullParser xml = Xml.newPullParser();
        try (InputStream input = file.openInput()) {
            xml.setInput(input, null);
            if (xml.nextTag() != XmlPullParser.START_TAG || !"i".equals(xml.getName())) {
                throw new IOException("弹幕格式无效");
            }
            long cid = 0;
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.getEventType() == XmlPullParser.START_TAG && xml.getDepth() == 2
                        && "chatid".equals(xml.getName())) {
                    cid = Long.parseLong(xml.nextText().trim());
                    if (!validateAll) return cid;
                }
            }
            return cid;
        }
    }

    private static void replace(VideoStorageUtil.Node folder, VideoStorageUtil.Node staged) throws IOException {
        if (VideoStorageUtil.MODE_FILE.equals(folder.getMode())) {
            if (!staged.renameFile(FILE)) throw new IOException("更新弹幕文件失败");
            return;
        }
        VideoStorageUtil.Node current = folder.find(FILE);
        VideoStorageUtil.Node backup = folder.find(BACKUP);
        if (current != null) {
            if (backup != null && (!backup.isFile() || !backup.deleteRecursive()))
                throw new IOException("无法清理上一次弹幕备份");
            if (!current.renameFile(BACKUP)) throw new IOException("无法备份旧弹幕");
            backup = folder.find(BACKUP);
        }
        if (!staged.renameFile(FILE)) {
            if (backup != null) backup.renameFile(FILE);
            throw new IOException("无法更新授权目录中的弹幕");
        }
        if (backup != null && backup.isFile()) backup.deleteRecursive();
    }
}
