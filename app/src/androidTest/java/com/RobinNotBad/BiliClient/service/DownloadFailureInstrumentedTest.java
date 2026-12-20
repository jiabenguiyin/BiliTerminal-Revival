package com.RobinNotBad.BiliClient.service;

import android.app.Instrumentation;
import android.content.*;
import android.database.*;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.ConfInfoApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.Subtitle;
import com.RobinNotBad.BiliClient.model.SubtitleLink;
import com.RobinNotBad.BiliClient.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.Deflater;
import okhttp3.*;
import static org.junit.Assert.*;

/** Real service and files, with every HTTP request intercepted locally. */
@RunWith(AndroidJUnit4.class)
public class DownloadFailureInstrumentedTest {
    final Instrumentation ui=InstrumentationRegistry.getInstrumentation();final Context context=ui.getTargetContext();
    final Map<String,Object> saved=new HashMap<>();final AtomicInteger mediaCalls=new AtomicInteger(),playCalls=new AtomicInteger();
    final AtomicInteger audioCalls = new AtomicInteger();
    final AtomicInteger subtitleCalls = new AtomicInteger();
    final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
    AtomicReference<OkHttpClient> clients;OkHttpClient original;DownloadListActivity page;
    LocalListActivity cachePage;
    File root,folder;long id=-1;volatile String mode="fail",range,ifRange;
    final byte[] complete={1,2,3,4,5};
    @Before public void setup()throws Exception {
        assertFalse("Owned test emulator has an active download",DownloadService.started);
        List<DownloadSection> existing=DownloadService.getAll();
        if(existing!=null)for(DownloadSection s:existing)assertEquals("Unexpected queued task", "error",s.state);
        SharedPreferences prefs=SharedPreferencesUtil.getSharedPreferences();
        for(String k:new String[]{"wbi_mixin_key","last_wbi","mid","dpi","density","save_path_video",
                VideoStorageUtil.PREF_MODE,VideoStorageUtil.PREF_TREE_URI})saved.put(k,prefs.getAll().get(k));
        prefs.edit().putString("wbi_mixin_key","0123456789abcdef0123456789abcdef").putInt("last_wbi",ConfInfoApi.getDateCurr())
                .putLong("mid",0).putFloat("dpi",1f).putInt("density",-1).commit();
        root=new File(context.getFilesDir(),"download-qa-"+System.nanoTime());assertTrue(root.mkdir());folder=new File(root,"qa-video");
        Field f=NetWorkUtil.class.getDeclaredField("INSTANCE");f.setAccessible(true);clients=(AtomicReference<OkHttpClient>)f.get(null);original=clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain->{
            String path=chain.request().url().encodedPath();String json="{\"code\":0,\"data\":{}}";
            if(path.contains("playurl")){
                if ("link-cut".equals(mode)) throw new java.net.SocketException("fixture lost network");
                if ("play-error".equals(mode)) {
                    json = "{\"code\":-101,\"message\":\"账号未登录\"}";
                    return response(chain.request(), 200, json.getBytes("UTF-8"), "application/json", null);
                }
                if (("dash".equals(mode) || "dash-range".equals(mode))
                        && "144".equals(chain.request().url().queryParameter("fnval"))) {
                    assertEquals("120", chain.request().url().queryParameter("qn"));
                    assertEquals("1", chain.request().url().queryParameter("fourk"));
                    json = "{\"code\":0,\"data\":{\"dash\":{\"video\":["
                            + "{\"id\":120,\"codecid\":12,\"baseUrl\":\"https://qa.invalid/4k.m4s\","
                            + "\"backupUrl\":[\"https://qa.invalid/backup-4k.m4s\"],\"codecs\":\"hvc1\"},"
                            + "{\"id\":80,\"codecid\":7,\"baseUrl\":\"https://qa.invalid/1080.m4s\",\"codecs\":\"avc1\"}],"
                            + "\"audio\":[{\"id\":30280,\"baseUrl\":\"https://qa.invalid/audio.m4s\",\"codecs\":\"mp4a.40.2\"}]}}}";
                    return response(chain.request(), 200, json.getBytes("UTF-8"), "application/json", null);
                }
                playCalls.incrementAndGet();json="{\"code\":0,\"data\":{\"quality\":16,\"durl\":[{\"url\":\"https://qa.invalid/video.mp4\",\"backup_url\":[]}],\"accept_quality\":[16],\"accept_description\":[\"360P\"]}}";
                if ("fallback".equals(mode) || "denied".equals(mode))
                    json = json.replace("\"backup_url\":[]", "\"backup_url\":[\"https://qa.invalid/backup.mp4\"]");
            } else if (path.endsWith("/v2")) {
                if ("subtitle-missing".equals(mode)) json = "{\"code\":0,\"data\":{}}";
                else if ("subtitle-list-error".equals(mode)) throw new IOException("subtitle list offline");
                else {
                    String tracks = "";
                    if (mode.startsWith("subtitle-") || "dash".equals(mode)) {
                        tracks = "{\"id\":1,\"lan_doc\":\"中文\",\"subtitle_url\":\"//qa.invalid/subtitle/zh\"}";
                        if ("subtitle-languages".equals(mode) || "subtitle-recover".equals(mode)) {
                            tracks += ",{\"id\":2,\"lan_doc\":\"English\",\"subtitle_url\":\"https://qa.invalid/subtitle/en\"}"
                                    + ",{\"id\":3,\"lan_doc\":\"日本語\",\"subtitle_url\":\"//qa.invalid/subtitle/ja\"}";
                        }
                        if ("subtitle-mixed".equals(mode)) {
                            tracks = "null,{\"id\":2,\"lan_doc\":\"无地址\"},"
                                    + "{\"id\":3,\"lan_doc\":\"拒绝\",\"subtitle_url\":\"https://qa.invalid/subtitle/403\"},"
                                    + "{\"id\":4,\"lan_doc\":\"错误页\",\"subtitle_url\":\"https://qa.invalid/subtitle/error\"},"
                                    + "{\"id\":5,\"lan_doc\":\"损坏\",\"subtitle_url\":\"https://qa.invalid/subtitle/bad\"},"
                                    + tracks;
                        }
                    }
                    json = "{\"code\":0,\"data\":{\"subtitle\":{\"subtitles\":[" + tracks + "]}}}";
                }
            } else if (path.startsWith("/subtitle/")) {
                subtitleCalls.incrementAndGet();
                if ("subtitle-pause".equals(mode)) {
                    entered.countDown();
                    try { release.await(8, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new IOException(e); }
                }
                if ("subtitle-offline".equals(mode)) throw new IOException("subtitle offline");
                String type = "subtitle-mixed".equals(mode) ? "text/plain; charset=utf-8" : "application/json; charset=utf-8";
                String text = "{\"body\":[{\"from\":0.25,\"to\":2,\"content\":\"离线字幕\"}]}";
                if ("subtitle-languages".equals(mode) || "subtitle-recover".equals(mode)) {
                    String content = path.endsWith("/ja") ? "日本語字幕" : path.endsWith("/en") ? "English captions" : "中文字幕";
                    if (path.endsWith("/en")) type = "text/plain";
                    if (path.endsWith("/ja")) type = "application/octet-stream";
                    text = "{\"body\":[null,{\"from\":\"0\",\"to\":3600,\"content\":\"" + content + "\"},{}]}";
                }
                if (path.endsWith("/error")) text = "{\"code\":-403,\"message\":\"denied\"}";
                if (path.endsWith("/bad")) text = "{\"body\":[{}]}";
                return response(chain.request(), path.endsWith("/403") ? 403 : 200, text.getBytes("UTF-8"), type, null)
                        .newBuilder().header("Content-Type", type).build();
            }
            else if(path.endsWith(".xml")){
                Deflater d=new Deflater(6,true);d.setInput("<i/>".getBytes("UTF-8"));d.finish();byte[] b=new byte[80];int n=d.deflate(b);d.end();
                return response(chain.request(),200,Arrays.copyOf(b,n),"application/octet-stream",null);
            }else if (path.endsWith(".m4s")) {
                mediaCalls.incrementAndGet();
                if ("/4k.m4s".equals(path)) return response(chain.request(), 567, new byte[0], "video/mp4", null);
                boolean audio = path.endsWith("/audio.m4s");
                String fixture = audio ? "cache-aac.m4a" : "cache-4k-hevc.mp4";
                if ("dash-range".equals(mode) && audio) {
                    if (audioCalls.incrementAndGet() == 1) return interruptedResponse(chain.request());
                    if (chain.request().header("Range") != null) {
                        assertEquals("bytes=2-", chain.request().header("Range"));
                        return response(chain.request(), 416, new byte[0], "audio/mp4", null);
                    }
                }
                try (InputStream in = ui.getContext().getAssets().open(fixture);
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] block = new byte[4096];
                    for (int n; (n = in.read(block)) != -1;) out.write(block, 0, n);
                    byte[] bytes = out.toByteArray();
                    if ("dash-range".equals(mode) && !audio && chain.request().header("Range") != null) {
                        assertEquals("bytes=" + bytes.length + "-", chain.request().header("Range"));
                        return response(chain.request(), 416, new byte[0], "video/mp4", "bytes */" + bytes.length);
                    }
                    return response(chain.request(), 200, bytes, "video/mp4", null);
                }
            }else if(path.endsWith("cover.png"))return response(chain.request(),500,new byte[0],"image/png",null);
            else if (path.endsWith("/backup.mp4")) {
                mediaCalls.incrementAndGet();
                assertEquals("bytes=2-", chain.request().header("Range"));
                return response(chain.request(), 206, new byte[]{3,4,5}, "video/mp4", "bytes 2-4/5");
            } else if(path.endsWith("video.mp4")){
                mediaCalls.incrementAndGet();range=chain.request().header("Range");
                if ("subtitle-languages".equals(mode)) {
                    try (InputStream in = ui.getContext().getAssets().open("player-gesture.mp4")) {
                        return response(chain.request(), 200, NetWorkUtil.readStream(in), "video/mp4", null);
                    }
                }
                if ("subtitle-recover".equals(mode) && "bytes=2-".equals(range))
                    return response(chain.request(), 206, new byte[]{3,4,5}, "video/mp4", "bytes 2-4/5");
                if ("media-json".equals(mode)) return response(chain.request(), 200, "{}".getBytes("UTF-8"),
                        "application/json", null).newBuilder().header("Content-Type", "application/json").build();
                ifRange=chain.request().header("If-Range");
                if ("interrupt".equals(mode) && range == null) return interruptedResponse(chain.request());
                if ("interrupt".equals(mode) && "bytes=2-".equals(range))
                    return response(chain.request(), 206, new byte[]{3,4,5}, "video/mp4", "bytes 2-4/5")
                            .newBuilder().header("ETag", "\"fixture\"").build();
                if ("range-chunks".equals(mode)) {
                    if (range == null) return response(chain.request(), 206, new byte[]{1,2}, "video/mp4", "bytes 0-1/5");
                    return response(chain.request(), 206, new byte[]{3,4,5}, "video/mp4", "bytes 2-4/5");
                }
                if ("rejected-range".equals(mode)) {
                    if (range != null) return response(chain.request(), 416, new byte[0], "video/mp4", "bytes */1");
                    return response(chain.request(), 403, new byte[0], "video/mp4", null);
                }
                if("pause".equals(mode)){entered.countDown();try{if(!release.await(8,TimeUnit.SECONDS))throw new IOException("fixture timed out");}catch(InterruptedException e){throw new IOException(e);}}
                if("fail".equals(mode) || "fallback".equals(mode))
                    return response(chain.request(),567,new byte[0],"video/mp4",null);
                if ("denied".equals(mode)) return response(chain.request(), 403, new byte[0], "video/mp4", null);
                if ("rate-limited".equals(mode)) return response(chain.request(), 429, new byte[0], "video/mp4", null)
                        .newBuilder().header("Retry-After", "60").build();
                if("resume".equals(mode))return response(chain.request(),206,new byte[]{3,4,5},"video/mp4","bytes 2-4/5");
                return response(chain.request(),200,complete,"video/mp4",null);
            }
            return response(chain.request(),200,json.getBytes("UTF-8"),"application/json",null);
        }).build());
        page=(DownloadListActivity)ui.startActivitySync(new Intent(context,DownloadListActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        DownloadSqlHelper helper=new DownloadSqlHelper(context);
        try{
            ContentValues values=new ContentValues();values.put("type","video_single");values.put("state","none");values.put("aid",9999991L);
            values.put("cid",9999992L);values.put("qn",16);values.put("title","qa-video");values.put("child","");
            values.put("cover","https://qa.invalid/cover.png");values.put("download_type","video");
            values.put("storage_mode",VideoStorageUtil.MODE_FILE);values.put("storage_ref",root.getAbsolutePath());
            id=helper.getWritableDatabase().insertOrThrow("download",null,values);assertTrue(id>0);
        }finally{helper.close();}
    }
    @After public void cleanup()throws Exception {
        DownloadService.pause();release.countDown();await(()->!DownloadService.started&&DownloadService.section==null);
        if(id>0)DownloadService.deleteSection(id);
        if(cachePage!=null)ui.runOnMainSync(cachePage::finish);
        if(page!=null)ui.runOnMainSync(page::finish);ui.waitForIdleSync();
        if(clients!=null)clients.set(original);if(root!=null)delete(root);
        SharedPreferences.Editor edit=SharedPreferencesUtil.getSharedPreferences().edit();
        for(Map.Entry<String,Object>e:saved.entrySet()){Object v=e.getValue();if(v==null)edit.remove(e.getKey());else if(v instanceof Integer)edit.putInt(e.getKey(),(Integer)v);
            else if(v instanceof Long)edit.putLong(e.getKey(),(Long)v);else if(v instanceof Float)edit.putFloat(e.getKey(),(Float)v);else edit.putString(e.getKey(),(String)v);}edit.commit();
    }
    private void assertCached(File target) throws Exception {
        DownloadService.start(id);
        await(() -> !DownloadService.started && DownloadService.section == null);
        DownloadSection remaining = row();
        assertNull(remaining == null ? null : remaining.lastError, remaining);
        assertFalse(new File(target, ".DOWNLOADING").exists());
        assertArrayEquals(complete, read(new File(target, "video.mp4")));
    }

    private void assertOfflineSubtitle(File target) throws Exception {
        File subtitles = new File(target, "subtitles");
        assertArrayEquals(new String[]{"中文.json"}, subtitles.list());
        Subtitle[] cues = PlayerApi.getSubtitle(context, new File(subtitles, "中文.json").getAbsolutePath());
        assertEquals(1, cues.length);
        assertEquals("离线字幕", cues[0].content);
        assertEquals(0.25, cues[0].from, 0.0001);
    }

    @Test public void jsonSubtitleIsSavedAndReadableByOfflinePlayer() throws Exception {
        mode = "subtitle-json";
        assertCached(folder);
        assertOfflineSubtitle(folder);
        assertEquals(1, subtitleCalls.get());
    }

    private File interruptedSubtitleTask(boolean multi) throws Exception {
        mode = "subtitle-recover";
        try (DownloadSqlHelper helper = new DownloadSqlHelper(context)) {
            helper.getWritableDatabase().execSQL("UPDATE download SET state='error',last_error=?,type=?,child=? WHERE id=?",
                    new Object[]{"下载字幕失败：服务器返回了错误信息，未获取到文件",
                            multi ? "video_multi" : "video_single", multi ? "P2" : "", id});
        }
        File target = multi ? new File(folder, "P2") : folder;
        File tracks = new File(target, "subtitles");
        assertTrue(tracks.mkdirs());
        assertTrue(new File(target, ".DOWNLOADING").createNewFile());
        try (OutputStream video = new FileOutputStream(new File(target, "video.mp4"))) {
            video.write(new byte[]{1, 2});
        }
        try (Writer out = new FileWriter(new File(tracks, "中文.json"))) {
            out.write("{\"body\":[{\"from\":0,\"to\":12,\"content\":\"旧版已保存\"}]}");
        }
        assertTrue(new File(tracks, "English.json").createNewFile());
        try (Writer out = new FileWriter(new File(tracks, "日本語.json"))) { out.write("{"); }
        return target;
    }

    private void assertRecovered(File target) throws Exception {
        await(() -> !DownloadService.started && row() == null);
        assertEquals(1, mediaCalls.get());
        assertEquals("bytes=2-", range);
        assertArrayEquals(complete, read(new File(target, "video.mp4")));
        assertFalse(new File(target, ".DOWNLOADING").exists());
        assertEquals(2, subtitleCalls.get());
        File tracks = new File(target, "subtitles");
        assertEquals("旧版已保存", PlayerApi.getSubtitle(new File(tracks, "中文.json"))[0].content);
        assertEquals("English captions", PlayerApi.getSubtitle(new File(tracks, "English.json"))[0].content);
        assertEquals("日本語字幕", PlayerApi.getSubtitle(new File(tracks, "日本語.json"))[0].content);
    }

    @Test public void listResumesOldSubtitleFailureWithoutErasingGoodTracks() throws Exception {
        File target = interruptedSubtitleTask(false);
        ui.runOnMainSync(() -> page.refreshList(false));
        RecyclerView list = page.findViewById(R.id.recyclerView);
        AtomicReference<View> item = new AtomicReference<>();
        await(() -> {
            ui.runOnMainSync(() -> {
                for (int index = 0; index < list.getChildCount(); index++) {
                    View child = list.getChildAt(index);
                    TextView title = child.findViewById(R.id.text_title);
                    TextView extra = child.findViewById(R.id.text_extra);
                    if (title.getText().toString().startsWith("qa-video")
                            && extra.getText().toString().contains("点击继续缓存")) item.set(child);
                }
            });
            return item.get() != null;
        });
        assertFalse(DownloadService.started);
        ui.runOnMainSync(() -> item.get().performClick());
        assertRecovered(target);
    }

    @Test public void requestingSameVideoContinuesOriginalTask() throws Exception {
        File target = interruptedSubtitleTask(false);
        DownloadService.startDownload("qa-video", 9999991L, 9999992L, "", 16, "video", "");
        assertRecovered(target);
    }

    @Test public void requestingSamePartContinuesOriginalTask() throws Exception {
        File target = interruptedSubtitleTask(true);
        DownloadService.startDownload("qa-video", "P2", 9999991L, 9999992L, "", 16, "video", "");
        assertRecovered(target);
    }

    @Test public void threeDownloadedTracksPlayOfflineEvenWithMalformedCues() throws Exception {
        mode = "subtitle-languages";
        DownloadService.start(id);
        await(() -> !DownloadService.started && row() == null);
        assertEquals(3, subtitleCalls.get());
        File tracks = new File(folder, "subtitles");
        assertTrue(new File(tracks, "empty.json").createNewFile());
        SubtitleLink[] links = PlayerApi.getSubtitleLinks(context, tracks.getAbsolutePath());
        assertEquals(4, links.length);
        assertEquals(4, PlayerApi.getSubtitleLinks(tracks).length);
        assertEquals(-1, links[3].id);
        Map<String, String> expected = new HashMap<>();
        expected.put("中文.json", "中文字幕");
        expected.put("English.json", "English captions");
        expected.put("日本語.json", "日本語字幕");
        PlayerActivity player = (PlayerActivity) ui.startActivitySync(new Intent(context, PlayerActivity.class)
                .putExtra("url", new File(folder, "video.mp4").getAbsolutePath())
                .putExtra("title", "离线多语言测试").putExtra("local_subtitle_root", tracks.getAbsolutePath())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            RecyclerView list = player.findViewById(R.id.subtitle_list);
            TextView caption = player.findViewById(R.id.text_subtitle);
            View button = player.findViewById(R.id.subtitle_btn);
            await(button::hasOnClickListeners);
            for (int index = 0; index < 3; index++) {
                int position = index;
                if (!list.isShown()) ui.runOnMainSync(button::performClick);
                await(() -> list.isShown() && list.getAdapter() != null && list.getAdapter().getItemCount() == 4);
                ui.runOnMainSync(() -> list.scrollToPosition(position));
                AtomicReference<String> selected = new AtomicReference<>();
                await(() -> {
                    ui.runOnMainSync(() -> {
                        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
                        if (holder == null) return;
                        TextView option = holder.itemView.findViewById(R.id.btn);
                        selected.set(option.getText().toString());
                        option.performClick();
                    });
                    return selected.get() != null;
                });
                String text = expected.remove(selected.get());
                assertNotNull(text);
                await(() -> text.contentEquals(caption.getText()));
            }
            assertTrue(expected.isEmpty());
            assertEquals(3, subtitleCalls.get());
        } finally {
            ui.runOnMainSync(player::finish);
            ui.waitForIdleSync();
        }
    }

    @Test public void multiPartKeepsTextSubtitleAfterBrokenTracks() throws Exception {
        mode = "subtitle-mixed";
        try (DownloadSqlHelper helper = new DownloadSqlHelper(context)) {
            helper.getWritableDatabase().execSQL("UPDATE download SET type='video_multi', child='P2' WHERE id=?", new Object[]{id});
        }
        File part = new File(folder, "P2");
        assertCached(part);
        assertOfflineSubtitle(part);
        assertEquals(4, subtitleCalls.get());
    }

    @Test public void noSubtitleMetadataStillCachesVideo() throws Exception {
        mode = "subtitle-missing";
        assertCached(folder);
        assertFalse(new File(folder, "subtitles").exists());
    }

    @Test public void subtitleListNetworkFailureDoesNotStopVideo() throws Exception {
        mode = "subtitle-list-error";
        assertCached(folder);
        assertEquals(0, subtitleCalls.get());
    }

    @Test public void subtitleTransferFailureLeavesNoEmptyTrack() throws Exception {
        mode = "subtitle-offline";
        assertCached(folder);
        assertFalse(new File(folder, "subtitles/中文.json").exists());
    }

    @Test public void unwritableSubtitleFolderDoesNotBlockVideo() throws Exception {
        mode = "subtitle-json";
        assertTrue(folder.mkdir());
        File obstruction = new File(folder, "subtitles");
        assertTrue(obstruction.createNewFile());
        assertCached(folder);
        assertTrue(obstruction.isFile());
    }

    @Test public void deleteDuringSubtitleStopsBeforeVideo() throws Exception {
        mode = "subtitle-pause";
        DownloadService.start(id);
        assertTrue(entered.await(8, TimeUnit.SECONDS));
        DownloadService.stopForDelete(id);
        release.countDown();
        await(() -> !DownloadService.started && DownloadService.section == null);
        assertNull(row());
        assertEquals(0, mediaCalls.get());
        assertFalse(folder.exists());
    }

    @Test public void pauseDuringSubtitleDoesNotStartVideo() throws Exception {
        mode = "subtitle-pause";
        DownloadService.start(id);
        assertTrue(entered.await(8, TimeUnit.SECONDS));
        DownloadService.pause();
        release.countDown();
        await(() -> !DownloadService.started && DownloadService.section == null);
        assertEquals("none", row().state);
        assertEquals(0, mediaCalls.get());
        assertTrue(new File(folder, ".DOWNLOADING").isFile());
        assertFalse(new File(folder, "subtitles/中文.json").exists());
    }

    @Test public void jsonResponseStillRejectedForVideo() throws Exception {
        mode = "media-json";
        DownloadService.start(id);
        await(() -> !DownloadService.started && DownloadService.section == null);
        assertEquals("error", row().state);
        assertTrue(row().lastError.contains("下载视频"));
        assertTrue(new File(folder, ".DOWNLOADING").isFile());
    }

    @Test public void httpFailurePersistsReasonAndUserRetryResumesInsteadOfSilentlyWaiting()throws Exception {
        DownloadService.start(id);await(()->row()!=null&&"error".equals(row().state)&&!DownloadService.started);
        assertTrue(row().lastError.contains("HTTP 567"));assertEquals(4,mediaCalls.get());assertTrue(new File(folder,".DOWNLOADING").exists());
        ui.runOnMainSync(()->page.refreshList(false));
        await(()->{
            RecyclerView list=page.findViewById(R.id.recyclerView);if(list.getChildCount()==0)return false;
            TextView extra=list.getChildAt(0).findViewById(R.id.text_extra);return extra!=null&&extra.getText().toString().contains("HTTP 567");
        });capture("qa-download-error.png");
        try(FileOutputStream out=new FileOutputStream(new File(folder,"video.mp4"))){out.write(new byte[]{1,2});}
        mode="resume";DownloadService.retry(id);await(()->row()==null&&!DownloadService.started);
        assertEquals("bytes=2-",range);assertEquals(2,playCalls.get());assertEquals(5,mediaCalls.get());
        assertArrayEquals(complete,read(new File(folder,"video.mp4")));assertFalse(new File(folder,".DOWNLOADING").exists());
    }
    @Test public void ignoredRangeNeverOverwritesPartialFileAndStaysAnExplicitFailure()throws Exception {
        assertTrue(folder.mkdirs());File partial=new File(folder,"video.mp4");try(FileOutputStream out=new FileOutputStream(partial)){out.write(new byte[]{1,2});}
        mode="ignore";DownloadService.start(id);await(()->row()!=null&&"error".equals(row().state)&&!DownloadService.started);
        assertArrayEquals(new byte[]{1,2},read(partial));assertTrue(row().lastError.contains("206")||row().lastError.contains("续传"));
    }

    @Test public void rejectedRangeAndDeniedFullRequestPreservePartialBytes() throws Exception {
        assertTrue(folder.mkdirs());
        File partial = new File(folder, "video.mp4");
        try (FileOutputStream output = new FileOutputStream(partial)) {
            output.write(new byte[]{1, 2});
        }
        mode = "rejected-range";
        DownloadService.start(id);
        await(() -> row() != null && "error".equals(row().state) && !DownloadService.started);
        assertEquals(2, mediaCalls.get());
        assertNull(range);
        assertTrue(row().lastError.contains("HTTP 403"));
        assertArrayEquals(new byte[]{1, 2}, read(partial));
        assertTrue(new File(folder, ".DOWNLOADING").isFile());
    }

    @Test public void interruptedBodyReconnectsAndAppendsOnlyMissingBytes() throws Exception {
        mode = "interrupt";
        DownloadService.start(id);
        await(() -> row() == null && !DownloadService.started);
        assertEquals(2, mediaCalls.get());
        assertEquals("bytes=2-", range);
        assertEquals("\"fixture\"", ifRange);
        assertArrayEquals(complete, read(new File(folder, "video.mp4")));
        assertFalse(new File(folder, ".DOWNLOADING").exists());
    }

    @Test public void shortPartialResponseContinuesUntilTheDeclaredTotalIsWritten() throws Exception {
        mode = "range-chunks";
        DownloadService.start(id);
        await(() -> row() == null && !DownloadService.started);
        assertEquals("bytes=2-", range);
        assertEquals(2, mediaCalls.get());
        assertArrayEquals(complete, read(new File(folder, "video.mp4")));
    }

    @Test public void retriesGettingTheDownloadLinkAfterTheNetworkReturns() throws Exception {
        mode = "link-cut";
        DownloadService.start(id);
        await(this::isReconnecting);
        mode = "complete";
        await(() -> row() == null && !DownloadService.started);
        assertEquals(1, mediaCalls.get());
        assertArrayEquals(complete, read(new File(folder, "video.mp4")));
    }

    @Test public void pausingDuringReconnectKeepsBytesAndCancelsTheNextRequest() throws Exception {
        mode = "interrupt";
        DownloadService.start(id);
        await(this::isReconnecting);
        DownloadService.pause();
        await(() -> !DownloadService.started && DownloadService.section == null);
        assertEquals("none", row().state);
        assertEquals(1, mediaCalls.get());
        assertArrayEquals(new byte[]{1,2}, read(new File(folder, "video.mp4")));
    }

    @Test public void deletingDuringReconnectStopsTheTaskAndRemovesItsPartialFile() throws Exception {
        mode = "interrupt";
        DownloadService.start(id);
        await(this::isReconnecting);
        DownloadService.stopForDelete(id);
        await(() -> row() == null && !DownloadService.started && DownloadService.section == null);
        assertEquals(1, mediaCalls.get());
        assertFalse(folder.exists());
    }

    @Test public void rateLimitIsReportedWithoutRepeatedRequests() throws Exception {
        mode = "rate-limited";
        DownloadService.start(id);
        await(() -> row() != null && "error".equals(row().state) && !DownloadService.started);
        assertTrue(row().lastError.contains("HTTP 429"));
        assertEquals(1, mediaCalls.get());
    }

    private boolean isReconnecting() {
        String state = DownloadService.state;
        return state != null && state.startsWith("网络中断，正在重连");
    }

    private Response interruptedResponse(Request request) {
        ResponseBody body = new ResponseBody() {
            private final okio.BufferedSource source = okio.Okio.buffer(new okio.Source() {
                private boolean sent;

                @Override public long read(okio.Buffer sink, long byteCount) throws IOException {
                    if (sent) throw new java.net.SocketException("fixture connection reset");
                    sink.write(new byte[]{1,2});
                    sent = true;
                    return 2;
                }

                @Override public okio.Timeout timeout() { return okio.Timeout.NONE; }

                @Override public void close() { }
            });

            @Override public MediaType contentType() { return MediaType.parse("video/mp4"); }

            @Override public long contentLength() { return complete.length; }

            @Override public okio.BufferedSource source() { return source; }
        };
        return response(request, 200, complete, "video/mp4", null).newBuilder()
                .header("ETag", "\"fixture\"").body(body).build();
    }

    @Test public void server567UsesOfficialBackupAndResumesTheSameFile() throws Exception {
        mode = "fallback";
        assertTrue(folder.mkdir());
        try (FileOutputStream out = new FileOutputStream(new File(folder, "video.mp4"))) {
            out.write(new byte[]{1,2});
        }
        DownloadService.start(id);
        await(() -> !DownloadService.started && (row() == null || "error".equals(row().state)));
        assertNull(row() == null ? null : row().lastError, row());
        assertEquals(2, mediaCalls.get());
        assertArrayEquals(complete, read(new File(folder, "video.mp4")));
        assertFalse(new File(folder, ".DOWNLOADING").exists());
    }

    @Test public void permissionDenialDoesNotTryBackupAddresses() throws Exception {
        mode = "denied";
        DownloadService.start(id);
        await(() -> row() != null && "error".equals(row().state) && !DownloadService.started);
        assertEquals(1, mediaCalls.get());
        assertTrue(row().lastError.contains("HTTP 403"));
    }

    @Test public void playApiBusinessCodeIsVisibleWhenNoMediaAddressWasIssued() throws Exception {
        mode = "play-error";
        DownloadService.start(id);
        await(() -> row() != null && "error".equals(row().state) && !DownloadService.started);
        assertEquals(0, mediaCalls.get());
        assertTrue(row().lastError.contains("需要登录"));
        assertTrue(row().lastError.contains("-101"));
    }
    @Test public void explicitPauseRemainsResumableAndIsNotMarkedAsNetworkFailure()throws Exception {
        mode="pause";DownloadService.start(id);assertTrue(entered.await(8,TimeUnit.SECONDS));DownloadService.pause();release.countDown();
        await(()->!DownloadService.started&&DownloadService.section==null);assertNotNull(row());assertEquals("none",row().state);assertEquals("",row().lastError);
        assertTrue(new File(folder,".DOWNLOADING").exists());
    }

    @Test public void finishedDownloadAppearsWhileCachePageStaysOpen() throws Exception {
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putString("save_path_video", root.getAbsolutePath())
                .putString(VideoStorageUtil.PREF_MODE, VideoStorageUtil.MODE_FILE)
                .remove(VideoStorageUtil.PREF_TREE_URI)
                .commit();
        cachePage = (LocalListActivity) ui.startActivitySync(new Intent(context, LocalListActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        RecyclerView list = cachePage.findViewById(R.id.recyclerView);
        SwipeRefreshLayout swipe = cachePage.findViewById(R.id.swipeRefreshLayout);
        await(() -> cacheCount(list, swipe, 0));

        mode = "pause";
        DownloadService.start(id);
        assertTrue(entered.await(8, TimeUnit.SECONDS));
        assertTrue(new File(folder, ".DOWNLOADING").isFile());
        assertTrue(cacheCount(list, swipe, 0));
        release.countDown();

        await(() -> cacheCount(list, swipe, 1));
        await(() -> row() == null && !DownloadService.started);
        assertArrayEquals(complete, read(new File(folder, "video.mp4")));
        assertFalse(new File(folder, ".DOWNLOADING").exists());
        ui.runOnMainSync(() -> assertEquals(View.GONE, cachePage.findViewById(R.id.emptyTip).getVisibility()));
    }

    private boolean cacheCount(RecyclerView list, SwipeRefreshLayout swipe, int count) {
        AtomicBoolean matches = new AtomicBoolean();
        ui.runOnMainSync(() -> matches.set(list.getAdapter() != null
                && list.getAdapter().getItemCount() == count && !swipe.isRefreshing()));
        return matches.get();
    }
    @Test public void fourKDownloadListsRealDashesAndWritesAnOfflineMp4WithSound() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 24);
        mode = "dash";
        com.RobinNotBad.BiliClient.model.PlayerData request = row().toPlayerData();
        com.RobinNotBad.BiliClient.api.PlayerApi.getDownloadQualities(request);
        assertArrayEquals(new int[]{120, 80}, request.qnValueList);
        DownloadSqlHelper helper = new DownloadSqlHelper(context);
        try {
            helper.getWritableDatabase().execSQL("UPDATE download SET qn=120 WHERE id=?", new Object[]{id});
        } finally {
            helper.close();
        }
        DownloadService.start(id);
        await(() -> !DownloadService.started && (row() == null || "error".equals(row().state)));
        assertNull(row() == null ? null : row().lastError, row());
        assertEquals(3, mediaCalls.get());
        assertFalse(new File(folder, ".DOWNLOADING").exists());
        assertOfflineSubtitle(folder);
        android.media.MediaExtractor extractor = new android.media.MediaExtractor();
        try {
            extractor.setDataSource(new File(folder, "video.mp4").getAbsolutePath());
            assertEquals(2, extractor.getTrackCount());
            android.media.MediaFormat video = extractor.getTrackFormat(0);
            assertEquals("video/hevc", video.getString(android.media.MediaFormat.KEY_MIME));
            assertEquals(3840, video.getInteger(android.media.MediaFormat.KEY_WIDTH));
            assertEquals(2160, video.getInteger(android.media.MediaFormat.KEY_HEIGHT));
            assertEquals("audio/mp4a-latm", extractor.getTrackFormat(1).getString(android.media.MediaFormat.KEY_MIME));
        } finally {
            extractor.release();
        }
    }

    @Test public void pausedAudioTrackRestartsAfterBare416AndFinishedVideoTrackIsReused() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 24);
        mode = "dash-range";
        try (DownloadSqlHelper helper = new DownloadSqlHelper(context)) {
            helper.getWritableDatabase().execSQL("UPDATE download SET qn=120 WHERE id=?", new Object[]{id});
        }
        DownloadService.start(id);
        await(this::isReconnecting);
        DownloadService.pause();
        await(() -> !DownloadService.started && DownloadService.section == null);
        assertEquals("none", row().state);
        assertEquals(1, audioCalls.get());

        DownloadService.retry(id);
        await(() -> !DownloadService.started && (row() == null || "error".equals(row().state)));
        assertNull(row() == null ? null : row().lastError, row());
        assertEquals(3, audioCalls.get());
        assertEquals(7, mediaCalls.get());
        assertFalse(new File(folder, ".DOWNLOADING").exists());
        android.media.MediaExtractor extractor = new android.media.MediaExtractor();
        try {
            extractor.setDataSource(new File(folder, "video.mp4").getAbsolutePath());
            assertEquals(2, extractor.getTrackCount());
            assertEquals("audio/mp4a-latm", extractor.getTrackFormat(1).getString(android.media.MediaFormat.KEY_MIME));
        } finally {
            extractor.release();
        }
    }

    private VideoStorageUtil.Node cacheTrack(VideoStorageUtil.Node directory, String name, String asset) throws Exception {
        VideoStorageUtil.Node track = directory.getOrCreateFile(name, "application/octet-stream");
        try (InputStream in = ui.getContext().getAssets().open(asset); OutputStream out = track.openOutput(false)) {
            out.write(NetWorkUtil.readStream(in));
        }
        return track;
    }

    private PendingMux prepareLocalMerge() throws Exception {
        DownloadSection task = row();
        VideoStorageUtil.Node directory = task.getStoragePath(context, true);
        directory.getOrCreateFile(".DOWNLOADING", "application/octet-stream");
        PendingMux pending = new PendingMux(
                cacheTrack(directory, ".cache-dash-video-abc.m4s", "cache-4k-hevc.mp4"),
                cacheTrack(directory, ".cache-dash-audio-def.m4s", "cache-aac.m4a"), false);
        pending.save(task, directory);
        assertNotNull(PendingMux.read(context, task, directory));
        return pending;
    }

    @Test public void retryAfterBothTracksFinishDoesNotRequestMediaOrPlayUrl() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 24);
        prepareLocalMerge();
        mode = "link-cut";
        DownloadService.retry(id);
        await(() -> row() == null && !DownloadService.started);
        assertEquals(0, mediaCalls.get());
        assertEquals(0, playCalls.get());
        assertFalse(new File(folder, ".DOWNLOADING").exists());
        for (File file : folder.listFiles()) assertFalse(file.getName().startsWith(".cache-dash-"));
        android.media.MediaExtractor media = new android.media.MediaExtractor();
        try {
            media.setDataSource(new File(folder, "video.mp4").getAbsolutePath());
            assertEquals(2, media.getTrackCount());
        } finally { media.release(); }
    }

    @Test public void changedTaskOrTrackIsNeverTreatedAsReady() throws Exception {
        PendingMux pending = prepareLocalMerge();
        DownloadSection task = row();
        VideoStorageUtil.Node directory = task.getStoragePath(context, false);
        task.cid++;
        assertNull(PendingMux.read(context, task, directory));
        task.cid--;
        try (OutputStream out = pending.audio.openOutput(false)) { out.write(1); }
        assertNull(PendingMux.read(context, task, directory));
        assertTrue(pending.video.length() > 1);
    }

    @Test public void brokenMergeKeepsSourcesAndAllowsNextVideoToFinish() throws Exception {
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 24);
        PendingMux pending = prepareLocalMerge();
        try (OutputStream out = pending.audio.openOutput(false)) { out.write(1); }
        pending.save(row(), row().getStoragePath(context, false));
        mode = "complete";
        long next;
        try (DownloadSqlHelper helper = new DownloadSqlHelper(context)) {
            SQLiteDatabase db = helper.getWritableDatabase();
            db.execSQL("INSERT INTO download(type,state,aid,cid,qn,title,child,cover,download_type,storage_mode,storage_ref) "
                    + "SELECT type,'none',aid,cid+1,qn,'qa-next',child,cover,download_type,storage_mode,storage_ref "
                    + "FROM download WHERE id=?", new Object[]{id});
            next = DatabaseUtils.longForQuery(db, "SELECT last_insert_rowid()", null);
        }
        try {
            DownloadService.start(id);
            await(() -> !DownloadService.started && DownloadService.section == null);
            assertEquals("error", row().state);
            assertTrue(row().lastError.contains("已保留音视频轨"));
            assertTrue(pending.video.exists() && pending.audio.exists());
            assertTrue(new File(folder, ".DOWNLOADING").exists());
            assertFalse(new File(folder, "video.mp4").exists());
            assertArrayEquals(complete, read(new File(root, "qa-next/video.mp4")));
        } finally {
            DownloadService.deleteSection(next);
        }
    }

    @Test public void versionFiveMigrationPreservesQueuedTaskAndAddsEmptyReason() {
        SQLiteDatabase db=SQLiteDatabase.create(null);DownloadSqlHelper helper=new DownloadSqlHelper(context);
        try{
            db.execSQL("CREATE TABLE download(id INTEGER PRIMARY KEY,state TEXT,title TEXT)");
            db.execSQL("INSERT INTO download VALUES(7,'none','old-task')");helper.onUpgrade(db,5,6);
            try(Cursor c=db.rawQuery("SELECT title,state,last_error FROM download WHERE id=7",null)){
                assertTrue(c.moveToFirst());assertEquals("old-task",c.getString(0));assertEquals("none",c.getString(1));assertEquals("",c.getString(2));
            }
        }finally{db.close();helper.close();}
    }
    Response response(Request req,int code,byte[] bytes,String type,String range){Response.Builder b=new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
            .code(code).message("fixture").body(ResponseBody.create(MediaType.parse(type),bytes));if(range!=null)b.header("Content-Range",range);return b.build();}
    DownloadSection row(){List<DownloadSection> all=DownloadService.getAll();if(all!=null)for(DownloadSection s:all)if(s.id==id)return s;return null;}
    byte[] read(File p)throws Exception{try(InputStream in=new FileInputStream(p);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[]b=new byte[50];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}}
    void delete(File p)throws Exception{assertTrue(p.getCanonicalPath().startsWith(root.getCanonicalPath()));File[]children=p.listFiles();if(children!=null)for(File c:children)delete(c);p.delete();}
    interface Check{boolean get();}
    void await(Check c)throws Exception{long end=SystemClock.uptimeMillis()+20000;do{if(c.get())return;SystemClock.sleep(30);}while(SystemClock.uptimeMillis()<end);fail("Download did not settle");}
    void capture(String name)throws Exception{ui.waitForIdleSync();ui.runOnMainSync(()->{View v=page.findViewById(android.R.id.content);Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);v.draw(new Canvas(b));try(FileOutputStream out=page.openFileOutput(name,0)){b.compress(Bitmap.CompressFormat.PNG,100,out);}catch(Exception e){throw new AssertionError(e);}finally{b.recycle();}});}
}
