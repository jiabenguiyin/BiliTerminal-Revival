package com.RobinNotBad.BiliClient.util;

import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BilibiliVideoLinkParser {
    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_./@-])(?:https?://|bilibili://video/|(?://)?(?:(?:www\\.|m\\.)?bilibili\\.com/video/|(?:www\\.)?b23\\.tv/))"
                    + "[^\\s<>\\\"'\\u200b\\ufeff，。！？；、）》】」』]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_ID = Pattern.compile("BV[A-Za-z0-9]{10}|av[0-9]{1,19}",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_PATH = Pattern.compile(
            "^/video/(BV[A-Za-z0-9]{10}|av[0-9]{1,19})(?:/p[1-9][0-9]*)?/?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NATIVE_VIDEO = Pattern.compile(
            "^bilibili://video/(BV[A-Za-z0-9]{10}|(?:av)?[0-9]{1,19})/?(?:[?#].*)?$", Pattern.CASE_INSENSITIVE);

    private BilibiliVideoLinkParser() {}

    public static String extractVideoUrl(String text) {
        if (text == null || text.isEmpty()) return null;
        String id = text.trim();
        if (VIDEO_ID.matcher(id).matches()) return canonicalVideoUrl(id);
        Matcher matcher = URL_PATTERN.matcher(text);
        while (matcher.find()) {
            String url = normalize(trimTrailingPunctuation(matcher.group()));
            if (url != null) return url;
        }
        return null;
    }

    static String normalize(String value) {
        Matcher nativeVideo = NATIVE_VIDEO.matcher(value);
        if (nativeVideo.matches()) {
            return canonicalVideoUrl(nativeVideo.group(1));
        }
        if (value.startsWith("//")) value = "https:" + value;
        else if (!value.contains("://")) value = "https://" + value;
        URL url = webUrl(value);
        if (url == null) return null;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (("b23.tv".equals(host) || "www.b23.tv".equals(host)) && url.getPath().length() > 1)
            return "https://b23.tv" + url.getFile();
        return videoId(value) == null ? null : value;
    }

    private static String canonicalVideoUrl(String value) {
        String id = normalizeVideoId(value);
        return id == null ? null : "https://www.bilibili.com/video/" + id;
    }

    static String videoId(String value) {
        URL url = webUrl(value);
        if (url == null) return null;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (!"bilibili.com".equals(host) && !host.endsWith(".bilibili.com")) return null;
        Matcher videoPath = VIDEO_PATH.matcher(url.getPath());
        return videoPath.matches() ? normalizeVideoId(videoPath.group(1)) : null;
    }

    private static String normalizeVideoId(String id) {
        if (id.regionMatches(true, 0, "BV", 0, 2)) return "BV" + id.substring(2);
        String digits = id.regionMatches(true, 0, "av", 0, 2) ? id.substring(2) : id;
        try {
            long aid = Long.parseLong(digits);
            return aid > 0 ? "av" + aid : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static URL webUrl(String value) {
        try {
            URL url = new URL(value);
            return ("https".equalsIgnoreCase(url.getProtocol()) || "http".equalsIgnoreCase(url.getProtocol()))
                    && url.getUserInfo() == null ? url : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String trimTrailingPunctuation(String value) {
        int end = value.length();
        while (end > 0) {
            char ch = value.charAt(end - 1);
            if (".,!?;:)]}>，。！？；：、）》】」』".indexOf(ch) < 0) break;
            end--;
        }
        return value.substring(0, end);
    }
}
