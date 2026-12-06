package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class BilibiliVideoLinkParserTest {
    @Test public void acceptsCopiedIdsAndSchemeRelativeShareLinks() {
        assertEquals("https://www.bilibili.com/video/BV1ab411c7mD",
                BilibiliVideoLinkParser.extractVideoUrl(" BV1ab411c7mD\n"));
        assertEquals("https://www.bilibili.com/video/av12345",
                BilibiliVideoLinkParser.extractVideoUrl("AV12345"));
        assertEquals("https://b23.tv/AbC123",
                BilibiliVideoLinkParser.extractVideoUrl("复制链接：//b23.tv/AbC123。"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("https://evil.test/b23.tv/AbC123"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("文本包含 BV1ab411c7mD"));
    }

    @Test public void extractsVideoUrlFromOfficialShareText() {
        String link = "https://www.bilibili.com/video/BV1ab411c7mD/?share_source=copy";
        assertEquals(link, BilibiliVideoLinkParser.extractVideoUrl("【视频标题】\n" + link));
    }

    @Test public void acceptsAvAndShortShareLinks() {
        assertEquals("https://m.bilibili.com/video/av12345",
                BilibiliVideoLinkParser.extractVideoUrl("https://m.bilibili.com/video/av12345"));
        assertEquals("https://b23.tv/AbC123",
                BilibiliVideoLinkParser.extractVideoUrl("复制链接：https://b23.tv/AbC123。"));
    }

    @Test public void rejectsNonVideoAndLookalikeHosts() {
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("https://www.bilibili.com/read/cv123"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("https://bilibili.com.evil.test/video/BV1ab411c7mD"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("https://live.bilibili.com/123"));
    }

    @Test public void acceptsInteractiveShareTextWithNativeAndBareLinks() {
        String page = "https://www.bilibili.com/video/BV1g5pqeBEXP";
        assertEquals(page, BilibiliVideoLinkParser.extractVideoUrl(
                "【互动视频】bilibili://video/BV1g5pqeBEXP?share_source=copy。"));
        assertEquals(page + "/?share_source=copy", BilibiliVideoLinkParser.extractVideoUrl(
                "【互动视频】www.bilibili.com/video/BV1g5pqeBEXP/?share_source=copy"));
        assertEquals("BV1g5pqeBEXP", BilibiliVideoLinkParser.videoId(page + "/p2"));
        assertEquals("https://www.bilibili.com/video/av114574174986149",
                BilibiliVideoLinkParser.extractVideoUrl("bilibili://video/114574174986149"));
        assertEquals("https://b23.tv/AbC123",
                BilibiliVideoLinkParser.extractVideoUrl("www.b23.tv/AbC123"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("https://bili.invalid/bilibili://video/BV1g5pqeBEXP"));
        assertNull(BilibiliVideoLinkParser.extractVideoUrl("bilibili://video/9223372036854775808"));
    }
}
