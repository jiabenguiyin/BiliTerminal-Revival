package com.RobinNotBad.BiliClient.util;

import android.net.Uri;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class SavedPictureFiles {
    private static final Pattern PICTURE_NAME = Pattern.compile(
            ".*\\.(jpe?g|png|gif|webp|bmp|ico|heic|heif|avif|wbmp)$", Pattern.CASE_INSENSITIVE);

    private SavedPictureFiles() {}

    public static List<File> list() {
        Map<File, Long> files = new HashMap<>();
        File configured = FileUtil.getPicturePath();
        File original = FileUtil.getDefaultPicturePath();
        boolean readable = collect(configured, files);
        if (!configured.equals(original)) readable = collect(original, files) && readable;
        if (!readable && files.isEmpty()) throw new SecurityException("Picture directory is unreadable");
        List<File> sorted = new ArrayList<>(files.keySet());
        Collections.sort(sorted, (first, second) -> {
            long firstTime = files.get(first);
            long secondTime = files.get(second);
            if (firstTime == secondTime) return first.compareTo(second);
            return firstTime < secondTime ? 1 : -1;
        });
        return sorted;
    }

    private static boolean collect(File directory, Map<File, Long> result) {
        if (!directory.exists()) return true;
        File[] files = directory.listFiles();
        if (files == null) return false;
        for (File file : files) {
            String name = file.getName();
            if (!name.startsWith(".") && PICTURE_NAME.matcher(trimUrlSuffix(name)).matches()
                    && file.isFile() && file.length() > 0) {
                result.put(file, file.lastModified());
            }
        }
        return true;
    }

    public static String fileName(String url, String mimeType) {
        String segment = Uri.parse(url).getLastPathSegment();
        String name = segment == null ? "" : trimUrlSuffix(segment);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        stem = stem.replaceAll("[\\p{Cntrl}]", "").trim();
        while (stem.startsWith(".")) stem = stem.substring(1);
        if (stem.isEmpty()) stem = "image-" + System.currentTimeMillis();
        return FileUtil.stringToFile(stem) + extensionForMime(mimeType);
    }

    private static String trimUrlSuffix(String name) {
        int suffix = name.indexOf('?');
        if (suffix >= 0) name = name.substring(0, suffix);
        suffix = name.indexOf('#');
        if (suffix >= 0) name = name.substring(0, suffix);
        int resize = name.lastIndexOf('@');
        if (resize > name.indexOf('.') && name.indexOf('.') >= 0) name = name.substring(0, resize);
        return name;
    }

    private static String extensionForMime(String mimeType) {
        if (mimeType == null) return ".jpg";
        switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/png": return ".png";
            case "image/gif": return ".gif";
            case "image/webp": return ".webp";
            case "image/bmp": return ".bmp";
            case "image/x-ico":
            case "image/x-icon": return ".ico";
            case "image/heic": return ".heic";
            case "image/heif": return ".heif";
            case "image/avif": return ".avif";
            case "image/vnd.wap.wbmp": return ".wbmp";
            default: return ".jpg";
        }
    }
}
