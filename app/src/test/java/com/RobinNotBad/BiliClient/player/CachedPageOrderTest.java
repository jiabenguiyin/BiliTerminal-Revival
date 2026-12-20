package com.RobinNotBad.BiliClient.player;

import com.RobinNotBad.BiliClient.model.LocalVideo;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class CachedPageOrderTest {
    private LocalVideo pages(String[] names, int[] originalIndexes) {
        LocalVideo video = new LocalVideo();
        video.pageList = new java.util.ArrayList<>();
        video.pageFolderLocators = new java.util.ArrayList<>();
        video.videoFileList = new java.util.ArrayList<>();
        video.danmakuFileList = new java.util.ArrayList<>();
        video.subtitleFolderLocators = new java.util.ArrayList<>();
        video.audioOnlyList = new java.util.ArrayList<>();
        video.sizeList = new java.util.ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            video.pageList.add(names[i]);
            video.pageFolderLocators.add("folder-" + names[i]);
            video.videoFileList.add("video-" + names[i]);
            video.danmakuFileList.add("danmaku-" + names[i]);
            video.subtitleFolderLocators.add("subtitles-" + names[i]);
            video.audioOnlyList.add(false);
            video.sizeList.add((long) i);

            CachedPlaybackItem item = new CachedPlaybackItem();
            item.media = "video-" + names[i];
            item.partIndex = originalIndexes[i];
            video.playbackItems.add(item);
        }
        return video;
    }

    @Test
    public void usesSavedPartIndexesAfterDirectoryOrderChanges() {
        LocalVideo video = pages(new String[]{"20.第五集", "14.第一集", "15.第二集"},
                new int[]{4, 0, 1});

        CachedPageOrder.sort(video);

        assertEquals(Arrays.asList("14.第一集", "15.第二集", "20.第五集"), video.pageList);
        assertEquals(Arrays.asList("video-14.第一集", "video-15.第二集", "video-20.第五集"),
                video.videoFileList);
        assertEquals(Arrays.asList("danmaku-14.第一集", "danmaku-15.第二集", "danmaku-20.第五集"),
                video.danmakuFileList);
        assertEquals(0, video.playbackItems.get(0).partIndex);
        assertEquals(1, video.playbackItems.get(1).partIndex);
        assertEquals(4, video.playbackItems.get(2).partIndex);
    }

    @Test
    public void oldCachesUseNumericNaturalOrderInsteadOfLexicographicOrder() {
        LocalVideo video = pages(new String[]{"10.第十集", "2.第二集", "1.第一集"},
                new int[]{-1, -1, -1});

        CachedPageOrder.sort(video);

        assertEquals(Arrays.asList("1.第一集", "2.第二集", "10.第十集"), video.pageList);
        assertEquals("video-1.第一集", video.playbackItems.get(0).media);
    }

    @Test
    public void leavesUnnumberedLegacyCachesInTheirExistingOrder() {
        LocalVideo video = pages(new String[]{"开场", "结尾"}, new int[]{-1, -1});

        CachedPageOrder.sort(video);

        assertEquals(Arrays.asList("开场", "结尾"), video.pageList);
    }
}
