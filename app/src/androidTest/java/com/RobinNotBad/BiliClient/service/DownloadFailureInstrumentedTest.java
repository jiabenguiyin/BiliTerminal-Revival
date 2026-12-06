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
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.api.ConfInfoApi;
import com.RobinNotBad.BiliClient.helper.sql.DownloadSqlHelper;
import com.RobinNotBad.BiliClient.model.DownloadSection;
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
    final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
    AtomicReference<OkHttpClient> clients;OkHttpClient original;DownloadListActivity page;
    LocalListActivity cachePage;
    File root,folder;long id=-1;volatile String mode="fail",range;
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
                if ("play-error".equals(mode)) {
                    json = "{\"code\":-101,\"message\":\"账号未登录\"}";
                    return response(chain.request(), 200, json.getBytes("UTF-8"), "application/json", null);
                }
                if ("dash".equals(mode) && "144".equals(chain.request().url().queryParameter("fnval"))) {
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
            }else if(path.endsWith("/v2"))json="{\"code\":0,\"data\":{\"subtitle\":{\"subtitles\":[]}}}";
            else if(path.endsWith(".xml")){
                Deflater d=new Deflater(6,true);d.setInput("<i/>".getBytes("UTF-8"));d.finish();byte[] b=new byte[80];int n=d.deflate(b);d.end();
                return response(chain.request(),200,Arrays.copyOf(b,n),"application/octet-stream",null);
            }else if (path.endsWith(".m4s")) {
                mediaCalls.incrementAndGet();
                if ("/4k.m4s".equals(path)) return response(chain.request(), 567, new byte[0], "video/mp4", null);
                String fixture = path.endsWith("/audio.m4s") ? "cache-aac.m4a" : "cache-4k-hevc.mp4";
                try (InputStream in = ui.getContext().getAssets().open(fixture);
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] block = new byte[4096];
                    for (int n; (n = in.read(block)) != -1;) out.write(block, 0, n);
                    return response(chain.request(), 200, out.toByteArray(), "video/mp4", null);
                }
            }else if(path.endsWith("cover.png"))return response(chain.request(),500,new byte[0],"image/png",null);
            else if (path.endsWith("/backup.mp4")) {
                mediaCalls.incrementAndGet();
                assertEquals("bytes=2-", chain.request().header("Range"));
                return response(chain.request(), 206, new byte[]{3,4,5}, "video/mp4", "bytes 2-4/5");
            } else if(path.endsWith("video.mp4")){
                mediaCalls.incrementAndGet();range=chain.request().header("Range");
                if("pause".equals(mode)){entered.countDown();try{if(!release.await(8,TimeUnit.SECONDS))throw new IOException("fixture timed out");}catch(InterruptedException e){throw new IOException(e);}}
                if("fail".equals(mode) || "fallback".equals(mode))
                    return response(chain.request(),567,new byte[0],"video/mp4",null);
                if ("denied".equals(mode)) return response(chain.request(), 403, new byte[0], "video/mp4", null);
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
    @Test public void httpFailurePersistsReasonAndUserRetryResumesInsteadOfSilentlyWaiting()throws Exception {
        DownloadService.start(id);await(()->row()!=null&&"error".equals(row().state)&&!DownloadService.started);
        assertTrue(row().lastError.contains("HTTP 567"));assertEquals(1,mediaCalls.get());assertTrue(new File(folder,".DOWNLOADING").exists());
        ui.runOnMainSync(()->page.refreshList(false));
        await(()->{
            RecyclerView list=page.findViewById(R.id.recyclerView);if(list.getChildCount()==0)return false;
            TextView extra=list.getChildAt(0).findViewById(R.id.text_extra);return extra!=null&&extra.getText().toString().contains("HTTP 567");
        });capture("qa-download-error.png");
        try(FileOutputStream out=new FileOutputStream(new File(folder,"video.mp4"))){out.write(new byte[]{1,2});}
        mode="resume";DownloadService.retry(id);await(()->row()==null&&!DownloadService.started);
        assertEquals("bytes=2-",range);assertEquals(2,playCalls.get());assertEquals(2,mediaCalls.get());
        assertArrayEquals(complete,read(new File(folder,"video.mp4")));assertFalse(new File(folder,".DOWNLOADING").exists());
    }
    @Test public void ignoredRangeNeverOverwritesPartialFileAndStaysAnExplicitFailure()throws Exception {
        assertTrue(folder.mkdirs());File partial=new File(folder,"video.mp4");try(FileOutputStream out=new FileOutputStream(partial)){out.write(new byte[]{1,2});}
        mode="ignore";DownloadService.start(id);await(()->row()!=null&&"error".equals(row().state)&&!DownloadService.started);
        assertArrayEquals(new byte[]{1,2},read(partial));assertTrue(row().lastError.contains("206")||row().lastError.contains("续传"));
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
    void await(Check c)throws Exception{long end=SystemClock.uptimeMillis()+12000;do{if(c.get())return;SystemClock.sleep(30);}while(SystemClock.uptimeMillis()<end);fail("Download did not settle");}
    void capture(String name)throws Exception{ui.waitForIdleSync();ui.runOnMainSync(()->{View v=page.findViewById(android.R.id.content);Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);v.draw(new Canvas(b));try(FileOutputStream out=page.openFileOutput(name,0)){b.compress(Bitmap.CompressFormat.PNG,100,out);}catch(Exception e){throw new AssertionError(e);}finally{b.recycle();}});}
}
