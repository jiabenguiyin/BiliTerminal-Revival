package com.RobinNotBad.BiliClient.player;

import com.RobinNotBad.BiliClient.model.LocalVideo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;

/** Restores multipart cache order independently of filesystem directory enumeration. */
public final class CachedPageOrder {
    private CachedPageOrder() { }

    public static void sort(LocalVideo video) {
        if (video == null || video.pageList == null || video.pageList.size() < 2) return;
        int count = video.pageList.size();
        if (!aligned(count, video.pageFolderLocators)
                || !aligned(count, video.videoFileList)
                || !aligned(count, video.danmakuFileList)
                || !aligned(count, video.subtitleFolderLocators)
                || !aligned(count, video.audioOnlyList)
                || !aligned(count, video.sizeList)
                || !aligned(count, video.playbackItems)) return;

        boolean hasOriginalOrder = true;
        for (int i = 0; i < count; i++) {
            CachedPlaybackItem item = video.playbackItems.get(i);
            if (item == null || item.partIndex < 0) {
                hasOriginalOrder = false;
                break;
            }
            for (int j = 0; j < i; j++) {
                if (video.playbackItems.get(j).partIndex == item.partIndex) {
                    hasOriginalOrder = false;
                    break;
                }
            }
            if (!hasOriginalOrder) break;
        }

        ArrayList<Integer> order = new ArrayList<>(count);
        for (int i = 0; i < count; i++) order.add(i);
        if (hasOriginalOrder) {
            Collections.sort(order, (left, right) ->
                    compare(video.playbackItems.get(left).partIndex,
                            video.playbackItems.get(right).partIndex));
        } else {
            Collections.sort(order, new Comparator<Integer>() {
                @Override
                public int compare(Integer left, Integer right) {
                    int leftNumber = leadingNumber(video.pageList.get(left));
                    int rightNumber = leadingNumber(video.pageList.get(right));
                    int byNumber = CachedPageOrder.compare(leftNumber, rightNumber);
                    if (byNumber != 0) return byNumber;
                    return CachedPageOrder.compare(video.playbackItems.get(left).partIndex,
                            video.playbackItems.get(right).partIndex);
                }
            });
        }

        reorder(video.pageList, order);
        reorder(video.pageFolderLocators, order);
        reorder(video.videoFileList, order);
        reorder(video.danmakuFileList, order);
        reorder(video.subtitleFolderLocators, order);
        reorder(video.audioOnlyList, order);
        reorder(video.sizeList, order);
        reorder(video.playbackItems, order);
    }

    private static boolean aligned(int count, ArrayList<?> list) {
        return list != null && list.size() == count;
    }

    private static int leadingNumber(String title) {
        if (title == null) return Integer.MAX_VALUE;
        int index = title.length() > 0 && (title.charAt(0) == 'P' || title.charAt(0) == 'p') ? 1 : 0;
        int start = index;
        long value = 0;
        while (index < title.length()) {
            char ch = title.charAt(index);
            if (ch < '0' || ch > '9') break;
            value = value * 10 + ch - '0';
            if (value > Integer.MAX_VALUE) return Integer.MAX_VALUE;
            index++;
        }
        return index == start ? Integer.MAX_VALUE : (int) value;
    }

    private static int compare(int left, int right) {
        return left < right ? -1 : left == right ? 0 : 1;
    }

    private static <T> void reorder(ArrayList<T> values, ArrayList<Integer> order) {
        ArrayList<T> sorted = new ArrayList<>(order.size());
        for (Integer index : order) sorted.add(values.get(index));
        values.clear();
        values.addAll(sorted);
    }
}
