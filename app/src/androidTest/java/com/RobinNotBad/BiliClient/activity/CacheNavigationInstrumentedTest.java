package com.RobinNotBad.BiliClient.activity;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.*;
import com.RobinNotBad.BiliClient.activity.video.local.*;
import com.RobinNotBad.BiliClient.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.Deflater;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import static org.junit.Assert.*;

/** Injects actual touch events: performClick() would miss the overlaid-empty-view regression. */
@RunWith(AndroidJUnit4.class)
public class CacheNavigationInstrumentedTest {
    private final Instrumentation ui=InstrumentationRegistry.getInstrumentation();
    private final Context context=ui.getTargetContext();
    private final ArrayList<Activity> owners=new ArrayList<>();
    private final Map<String,Object> saved=new HashMap<>();
    private File directory;
    private LocalListActivity cache;
    private static final String[] KEYS={"mid","cookies","save_path_video",VideoStorageUtil.PREF_MODE,VideoStorageUtil.PREF_TREE_URI,
            "dpi","density","paddingH_percent","paddingV_percent","player_ui_round","ui_landscape"};

    @Before public void setup()throws Exception{
        SharedPreferences prefs=SharedPreferencesUtil.getSharedPreferences();for(String key:KEYS)saved.put(key,prefs.getAll().get(key));
        directory=new File(context.getFilesDir(),"cache-navigation-"+System.nanoTime());assertTrue(directory.mkdir());
        prefs.edit().putLong("mid",0).putString("cookies","").putString("save_path_video",directory.getAbsolutePath())
                .putString(VideoStorageUtil.PREF_MODE,VideoStorageUtil.MODE_FILE).remove(VideoStorageUtil.PREF_TREE_URI)
                .putFloat("dpi",1f).putInt("density",-1).putInt("paddingH_percent",0).putInt("paddingV_percent",0)
                .putBoolean("player_ui_round",false).putBoolean("ui_landscape",false).commit();
    }
    @After public void cleanup()throws Exception{
        ui.runOnMainSync(()->{for(Activity a:owners)if(!a.isFinishing())a.finish();});ui.waitForIdleSync();
        remove(directory);
        SharedPreferences.Editor edit=SharedPreferencesUtil.getSharedPreferences().edit();
        for(String key:KEYS){Object v=saved.get(key);if(v==null)edit.remove(key);else if(v instanceof String)edit.putString(key,(String)v);
            else if(v instanceof Integer)edit.putInt(key,(Integer)v);else if(v instanceof Long)edit.putLong(key,(Long)v);
            else if(v instanceof Float)edit.putFloat(key,(Float)v);else edit.putBoolean(key,(Boolean)v);}edit.commit();
    }
    private void remove(File file){File[] rows=file.listFiles();if(rows!=null)for(File child:rows)remove(child);assertTrue(file.delete());}
    private <T extends Activity>T launch(Class<T> type)throws Exception{
        Instrumentation.ActivityMonitor monitor=ui.addMonitor(type.getName(),null,false);
        try{ui.runOnMainSync(()->context.startActivity(new Intent(context,type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            T a=type.cast(monitor.waitForActivityWithTimeout(7000));assertNotNull(a);owners.add(a);return a;
        }finally{ui.removeMonitor(monitor);}
    }
    private void openCache()throws Exception{
        cache=launch(LocalListActivity.class);
        await(()->((androidx.recyclerview.widget.RecyclerView)cache.findViewById(R.id.recyclerView)).getAdapter()!=null
                &&!((androidx.swiperefreshlayout.widget.SwipeRefreshLayout)cache.findViewById(R.id.swipeRefreshLayout)).isRefreshing());
    }
    private void tap(View view){
        long focusDeadline=SystemClock.uptimeMillis()+7000;
        while(!view.hasWindowFocus()&&SystemClock.uptimeMillis()<focusDeadline){
            dismissDebugCompatibilityWarning();
            SystemClock.sleep(30);
        }
        assertTrue("Touch target window did not receive focus",view.hasWindowFocus());
        float[] point=new float[2];ui.runOnMainSync(()->{
            Rect rect=new Rect();assertTrue(view.getLocalVisibleRect(rect));assertTrue(rect.width()>0&&rect.height()>0);
            int[] origin=new int[2];view.getLocationOnScreen(origin);
            point[0]=origin[0]+rect.centerX();point[1]=origin[1]+rect.centerY();
        });
        if(android.os.Build.VERSION.SDK_INT>=18){
            android.accessibilityservice.AccessibilityServiceInfo info=ui.getUiAutomation().getServiceInfo();
            info.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;ui.getUiAutomation().setServiceInfo(info);
            if(android.os.Build.VERSION.SDK_INT>=21){info.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;ui.getUiAutomation().setServiceInfo(info);}
            String resource=view.getResources().getResourceName(view.getId());Rect screen=null;
            long until=SystemClock.uptimeMillis()+3000;
            do{
                android.view.accessibility.AccessibilityNodeInfo root=focusedAccessibilityRoot();
                if(root!=null){
                    java.util.List<android.view.accessibility.AccessibilityNodeInfo> nodes=root.findAccessibilityNodeInfosByViewId(resource);
                    for(android.view.accessibility.AccessibilityNodeInfo node:nodes){if(node.isVisibleToUser()){Rect candidate=new Rect();node.getBoundsInScreen(candidate);if(!candidate.isEmpty())screen=candidate;}node.recycle();}
                    root.recycle();
                }
                if(screen!=null)break;SystemClock.sleep(40);
            }while(SystemClock.uptimeMillis()<until);
            if(screen==null){
                capture(cache,"cache-accessibility-failure.png");
                android.view.accessibility.AccessibilityNodeInfo node=focusedAccessibilityRoot();
                if(node!=null){dumpAccessibility(node,0);node.recycle();}
            }
            assertNotNull("No visible screen-space target for "+resource,screen);
            android.util.Log.i("CacheNavigationTest",resource+" view="+point[0]+","+point[1]+" screen="+screen);
            point[0]=screen.centerX();point[1]=screen.centerY();
        }
        long now=SystemClock.uptimeMillis();MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,point[0],point[1],0);
        MotionEvent up=MotionEvent.obtain(now,now+30,MotionEvent.ACTION_UP,point[0],point[1],0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{
            if(android.os.Build.VERSION.SDK_INT>=18){assertTrue(ui.getUiAutomation().injectInputEvent(down,true));assertTrue(ui.getUiAutomation().injectInputEvent(up,true));}
            else{ui.sendPointerSync(down);ui.sendPointerSync(up);}
        }finally{down.recycle();up.recycle();}
        ui.waitForIdleSync();
    }
    private android.view.accessibility.AccessibilityNodeInfo focusedAccessibilityRoot(){
        if(android.os.Build.VERSION.SDK_INT>=21){
            android.view.accessibility.AccessibilityNodeInfo focused=null;
            for(android.view.accessibility.AccessibilityWindowInfo window:ui.getUiAutomation().getWindows()){
                if(focused==null&&window.isFocused())focused=window.getRoot();
                window.recycle();
            }
            if(focused!=null)return focused;
        }
        return ui.getUiAutomation().getRootInActiveWindow();
    }
    private void dumpAccessibility(android.view.accessibility.AccessibilityNodeInfo node,int depth){
        if(depth>10)return;
        Rect bounds=new Rect();node.getBoundsInScreen(bounds);
        android.util.Log.i("CacheNavigationTest","NODE "+node.getViewIdResourceName()+" visible="+node.isVisibleToUser()+" bounds="+bounds+" text="+node.getText());
        for(int i=0;i<node.getChildCount();i++){
            android.view.accessibility.AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null){dumpAccessibility(child,depth+1);child.recycle();}
        }
    }
    private void dismissDebugCompatibilityWarning(){
        if(!com.RobinNotBad.BiliClient.BuildConfig.DEBUG||android.os.Build.VERSION.SDK_INT<28)return;
        // Accessibility requests must run off the app's UI thread to avoid blocking its response.
        android.accessibilityservice.AccessibilityServiceInfo info=ui.getUiAutomation().getServiceInfo();
        info.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        info.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.getUiAutomation().setServiceInfo(info);
        android.view.accessibility.AccessibilityNodeInfo root=focusedAccessibilityRoot();
        if(root==null)return;
        try{
            boolean warning=false;
            for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByViewId("android:id/message")){
                warning|=node.getText()!=null&&node.getText().toString().startsWith("Detected problems with API compatibility");
                node.recycle();
            }
            if(warning)for(android.view.accessibility.AccessibilityNodeInfo button:root.findAccessibilityNodeInfosByViewId("android:id/button1")){
                button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);button.recycle();
                android.util.Log.i("CacheNavigationTest","Dismissed Android debug-only API compatibility warning");
            }
        }finally{root.recycle();}
    }
    private void await(Callable<Boolean> condition){long end=SystemClock.uptimeMillis()+7000;AtomicBoolean ready=new AtomicBoolean();
        do{ui.runOnMainSync(()->{try{ready.set(condition.call());}catch(Exception e){throw new AssertionError(e);}});if(ready.get())return;SystemClock.sleep(30);}while(SystemClock.uptimeMillis()<end);fail("Timed out waiting for cache navigation");}
    private void capture(Activity owner,String name){ui.waitForIdleSync();ui.runOnMainSync(()->{View root=owner.getWindow().getDecorView();Bitmap b=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
        try(FileOutputStream out=new FileOutputStream(new File(context.getFilesDir(),name))){root.draw(new Canvas(b));b.compress(Bitmap.CompressFormat.PNG,100,out);}catch(Exception e){throw new AssertionError(e);}finally{b.recycle();}});}

    @Test public void emptyCacheTitleReceivesRealTouchInsteadOfOpeningDownloads()throws Exception{
        openCache();await(()->cache.findViewById(R.id.emptyTip).getVisibility()==View.VISIBLE);
        ui.runOnMainSync(() -> {
            assertEquals(View.GONE, cache.findViewById(R.id.cache_search_button).getVisibility());
            assertFalse(cache.findViewById(R.id.emptyTip).isClickable());
        });
        Instrumentation.ActivityMonitor menu=ui.addMonitor(MenuActivity.class.getName(),new Instrumentation.ActivityResult(0,null),true);
        Instrumentation.ActivityMonitor downloads=ui.addMonitor(DownloadListActivity.class.getName(),new Instrumentation.ActivityResult(0,null),true);
        try{tap(cache.findViewById(R.id.top));await(()->menu.getHits()+downloads.getHits()>0);assertEquals("empty overlay must leave header reachable",1,menu.getHits());assertEquals(0,downloads.getHits());}
        finally{ui.removeMonitor(menu);ui.removeMonitor(downloads);}
        capture(cache,"cache-empty-navigation.png");
    }
    @Test public void emptyCacheHasAReachableDownloadShortcutAndMenu()throws Exception{
        SharedPreferencesUtil.putBoolean("player_ui_round",true);SharedPreferencesUtil.putFloat("dpi",1.5f);
        openCache();await(()->cache.findViewById(R.id.emptyTip).getVisibility()==View.VISIBLE);
        Instrumentation.ActivityMonitor downloads=ui.addMonitor(DownloadListActivity.class.getName(),null,false);
        DownloadListActivity target;
        try{tap(cache.findViewById(R.id.cache_downloads));target=(DownloadListActivity)downloads.waitForActivityWithTimeout(5000);assertNotNull(target);owners.add(target);}
        finally{ui.removeMonitor(downloads);}
        ui.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);await(target::isFinishing);
        Instrumentation.ActivityMonitor menu=ui.addMonitor(MenuActivity.class.getName(),null,false);
        try{tap(cache.findViewById(R.id.top));Activity opened=menu.waitForActivityWithTimeout(5000);assertNotNull(opened);owners.add(opened);}
        finally{ui.removeMonitor(menu);}
    }
    @Test public void allSharedEmptyLayoutsKeepHeaderAndBodyTouchesSeparate()throws Exception{
        TestActivity host=launch(TestActivity.class);
        for(int layout:new int[]{R.layout.activity_simple_main_refresh,R.layout.activity_simple_refresh,R.layout.activity_simple_main_list}){
            int[] hits={0,0};View[] root={null};
            ui.runOnMainSync(()->{root[0]=host.getLayoutInflater().inflate(layout,null);host.setContentView(root[0]);
                View top=root[0].findViewById(R.id.top),empty=root[0].findViewById(R.id.emptyTip);
                top.setOnClickListener(v->hits[0]++);empty.setVisibility(View.VISIBLE);empty.setOnClickListener(v->hits[1]++);});
            ui.waitForIdleSync();tap(root[0].findViewById(R.id.top));assertEquals(1,hits[0]);assertEquals(0,hits[1]);
            tap(root[0].findViewById(R.id.emptyTip));assertEquals(1,hits[0]);assertEquals(1,hits[1]);
        }
    }
    @Test public void nonEmptyCacheStillShowsVideoAndLeavesHeaderReachable()throws Exception{
        File video=new File(directory,"缓存测试视频");assertTrue(video.mkdir());try(FileOutputStream out=new FileOutputStream(new File(video,"video.mp4"))){out.write(1);}
        openCache();ui.runOnMainSync(()->{assertEquals(View.GONE,cache.findViewById(R.id.emptyTip).getVisibility());
            assertEquals(1,((androidx.recyclerview.widget.RecyclerView)cache.findViewById(R.id.recyclerView)).getAdapter().getItemCount());});
        Instrumentation.ActivityMonitor menu=ui.addMonitor(MenuActivity.class.getName(),new Instrumentation.ActivityResult(0,null),true);
        try{tap(cache.findViewById(R.id.top));await(()->menu.getHits()==1);}finally{ui.removeMonitor(menu);}
        capture(cache,"cache-nonempty-navigation.png");
    }

    @Test public void pullingDownRefreshesBothEmptyAndPopulatedCache() throws Exception {
        SharedPreferencesUtil.putBoolean("player_ui_round", true);
        SharedPreferencesUtil.putFloat("dpi", 1.5f);
        openCache();
        RecyclerView list = cache.findViewById(R.id.recyclerView);
        View refreshArea = cache.findViewById(R.id.swipeRefreshLayout);
        await(() -> refreshArea.hasWindowFocus() && refreshArea.isShown());
        assertEquals(0, list.getAdapter().getItemCount());
        createMedia(new File(directory, "第一个缓存"));
        pullDown(refreshArea);
        await(() -> list.getAdapter().getItemCount() == 1);

        createMedia(new File(directory, "第二个缓存"));
        pullDown(refreshArea);
        await(() -> list.getAdapter().getItemCount() == 2);
    }

    private void pullDown(View area) {
        Rect bounds = new Rect();
        ui.runOnMainSync(() -> assertTrue(area.getGlobalVisibleRect(bounds)));
        long downTime = SystemClock.uptimeMillis();
        float start = bounds.top + bounds.height() * .08f;
        float end = bounds.top + bounds.height() * .95f;
        for (int i = 0; i <= 12; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent touch = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), start + (end - start) * i / 12f, 0);
            touch.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                ui.sendPointerSync(touch);
            } finally {
                touch.recycle();
            }
            SystemClock.sleep(20);
        }
    }

    @Test public void roundCacheSearchFiltersAndClosesFromItsOwnRow() throws Exception {
        SharedPreferencesUtil.putBoolean("player_ui_round", true);
        SharedPreferencesUtil.putFloat("dpi", 1.5f);
        createMedia(new File(directory, "搜索命中"));
        createMedia(new File(directory, "另一个缓存"));
        openCache();
        View search = cache.findViewById(R.id.cache_search_button);
        View panel = cache.findViewById(R.id.cache_search_panel);
        EditText field = cache.findViewById(R.id.cache_search_field);
        TextView status = cache.findViewById(R.id.emptyTip);
        RecyclerView list = cache.findViewById(R.id.recyclerView);
        await(() -> search.isShown() && list.getAdapter().getItemCount() == 2);
        assertNull(cache.findViewById(R.id.top).findViewById(R.id.cache_search_button));
        int windowHeight = cache.getWindow().getDecorView().getHeight();
        ui.runOnMainSync(() -> {
            View clock = cache.findViewById(R.id.timeText);
            View title = cache.findViewById(R.id.pageName);
            assertTrue("The cache title should clear the clock", title.getTop() >= clock.getBottom());
            for (int id : new int[]{R.id.cache_local_video, R.id.cache_downloads}) {
                TextView shortcut = cache.findViewById(id);
                assertEquals(1, shortcut.getLineCount());
                assertEquals(0, shortcut.getLayout().getEllipsisCount(0));
            }
        });

        tap(search);
        await(() -> panel.isShown() && field.hasFocus());
        ui.runOnMainSync(() -> {
            field.setText("搜索");
            field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        });
        await(() -> list.getAdapter().getItemCount() == 1);
        await(() -> cache.getWindow().getDecorView().getHeight() >= windowHeight);
        capture(cache, "cache-search-expanded.png");
        ui.runOnMainSync(() -> field.setText("没有匹配项"));
        await(() -> list.getAdapter().getItemCount() == 0 && status.isShown());
        assertEquals(context.getString(R.string.cache_search_no_results), status.getText().toString());
        tap(cache.findViewById(R.id.cache_search_close));
        await(() -> !panel.isShown() && list.getAdapter().getItemCount() == 2);
        assertEquals("", field.getText().toString());
    }

    @Test public void longPressSelectsCacheAndDeletesOnlyCheckedVideos() throws Exception {
        for (String name : new String[]{"甲", "乙", "丙"}) createMedia(new File(directory, name));
        openCache();
        AlertDialog choice = openCacheSelection(cache, 0);
        ui.runOnMainSync(() -> {
            assertEquals(3, choice.getListView().getCount());
            assertTrue(choice.getListView().isItemChecked(0));
            choice.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        assertEquals(3, directory.listFiles(File::isDirectory).length);

        String[] names = deleteFirstTwo(openCacheSelection(cache, 0));
        await(() -> {
            RecyclerView list = cache.findViewById(R.id.recyclerView);
            return list.getAdapter().getItemCount() == 1;
        });
        assertFalse(new File(directory, names[0]).exists());
        assertFalse(new File(directory, names[1]).exists());
        assertTrue(new File(directory, names[2]).isDirectory());
    }

    @Test public void longPressDeletesSelectedPartsAndKeepsUnfinishedDownloads() throws Exception {
        File collection = new File(directory, "测试分P");
        assertTrue(collection.mkdir());
        for (String name : new String[]{"P1", "P2", "P3"}) createMedia(new File(collection, name));
        File pending = new File(collection, "P4");
        createMedia(pending);
        assertTrue(new File(pending, ".DOWNLOADING").createNewFile());

        openCache();
        AlertDialog choice = openCacheSelection(cache, 0);
        ui.runOnMainSync(() -> choice.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        await(() -> !((androidx.swiperefreshlayout.widget.SwipeRefreshLayout)
                cache.findViewById(R.id.swipeRefreshLayout)).isRefreshing() && !choice.isShowing());
        assertTrue(new File(collection, "P1").isDirectory());
        assertTrue(pending.isDirectory());

        Instrumentation.ActivityMonitor monitor = ui.addMonitor(LocalPageChooseActivity.class.getName(), null, false);
        Activity parts;
        try {
            RecyclerView list = cache.findViewById(R.id.recyclerView);
            await(() -> list.findViewHolderForAdapterPosition(0) != null);
            ui.runOnMainSync(() -> assertTrue(list.findViewHolderForAdapterPosition(0).itemView.performClick()));
            parts = monitor.waitForActivityWithTimeout(5000);
            assertNotNull(parts);
            owners.add(parts);
        } finally {
            ui.removeMonitor(monitor);
        }
        String[] names = deleteFirstTwo(openCacheSelection(parts, 0));
        RecyclerView list = parts.findViewById(R.id.recyclerView);
        await(() -> list.getAdapter().getItemCount() == 1);
        assertFalse(new File(collection, names[0]).exists());
        assertFalse(new File(collection, names[1]).exists());
        assertTrue(new File(collection, names[2]).isDirectory());
        assertTrue(new File(pending, ".DOWNLOADING").isFile());
    }

    private void createMedia(File folder) throws IOException {
        assertTrue(folder.mkdir());
        try (FileOutputStream media = new FileOutputStream(new File(folder, "video.mp4"))) {
            media.write(1);
        }
    }

    @Test public void updatingCachedDanmakuUsesLegacyChatIdAndKeepsOldXmlOnFailure() throws Exception {
        File video = new File(directory, "旧缓存");
        createMedia(video);
        File xml = new File(video, "danmaku.xml");
        String original = "<i><chatid>123456</chatid><d p=\"0,1,25,1,0,0,0,0\">旧弹幕</d></i>";
        String updated = original.replace("旧弹幕", "新弹幕");
        try (FileOutputStream output = new FileOutputStream(xml)) {
            output.write(original.getBytes("UTF-8"));
        }
        byte[] compressed = deflate(updated.getBytes("UTF-8"));
        AtomicInteger requests = new AtomicInteger();
        java.lang.reflect.Field clientField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        clientField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) clientField.get(null);
        OkHttpClient previous = clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain -> {
            byte[] body = new byte[0];
            int code = 404;
            if ("/123456.xml".equals(chain.request().url().encodedPath())) {
                assertEquals("comment.bilibili.com", chain.request().url().host());
                code = 200;
                body = requests.getAndIncrement() == 0 ? new byte[]{'<', 'i', '>'} : compressed;
            }
            return new Response.Builder().request(chain.request()).code(code)
                    .protocol(Protocol.HTTP_1_1).message("fixture")
                    .body(ResponseBody.create(null, body)).build();
        }).build());
        try {
            openCache();
            selectCacheAction(openCacheActions(cache, 0), 0, R.string.cache_update_danmaku);
            await(() -> requests.get() == 1 && cache.findViewById(R.id.swipeRefreshLayout).isEnabled());
            assertEquals(original, FileUtil.readString(xml));
            selectCacheAction(openCacheActions(cache, 0), 0, R.string.cache_update_danmaku);
            await(() -> requests.get() == 2 && updated.equals(FileUtil.readString(xml)));
            assertEquals(1, new File(video, "video.mp4").length());
        } finally {
            clients.set(previous);
        }
    }

    private static byte[] deflate(byte[] xml) {
        Deflater compressor = new Deflater(6, true);
        try {
            compressor.setInput(xml);
            compressor.finish();
            byte[] result = new byte[xml.length + 100];
            return Arrays.copyOf(result, compressor.deflate(result));
        } finally {
            compressor.end();
        }
    }

    private AlertDialog openCacheActions(Activity owner, int position) throws Exception {
        RecyclerView list = owner.findViewById(R.id.recyclerView);
        await(() -> list.findViewHolderForAdapterPosition(position) != null
                && owner.findViewById(R.id.swipeRefreshLayout).isEnabled());
        ui.runOnMainSync(() -> assertTrue(list.findViewHolderForAdapterPosition(position).itemView.performLongClick()));
        java.lang.reflect.Field field = owner.getClass().getDeclaredField("cacheActions");
        field.setAccessible(true);
        AlertDialog dialog = (AlertDialog) field.get(owner);
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private void selectCacheAction(AlertDialog menu, int index, int label) {
        ui.runOnMainSync(() -> {
            ListView options = menu.getListView();
            assertEquals(context.getString(label), options.getItemAtPosition(index));
            assertTrue(options.performItemClick(options.getChildAt(index), index, options.getItemIdAtPosition(index)));
        });
    }

    private AlertDialog openCacheSelection(Activity owner, int position) throws Exception {
        if (owner instanceof LocalListActivity) {
            selectCacheAction(openCacheActions(owner, position), 1, R.string.cache_select_to_delete);
        } else {
            RecyclerView list = owner.findViewById(R.id.recyclerView);
            await(() -> list.findViewHolderForAdapterPosition(position) != null);
            ui.runOnMainSync(() -> assertTrue(list.findViewHolderForAdapterPosition(position).itemView.performLongClick()));
        }
        java.lang.reflect.Field field = owner.getClass().getDeclaredField("deleteDialog");
        field.setAccessible(true);
        AlertDialog dialog = (AlertDialog) field.get(owner);
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private String[] deleteFirstTwo(AlertDialog choice) {
        String[] names = new String[3];
        ui.runOnMainSync(() -> {
            ListView rows = choice.getListView();
            assertEquals(3, rows.getCount());
            assertTrue(rows.isItemChecked(0));
            for (int i = 0; i < names.length; i++) names[i] = rows.getItemAtPosition(i).toString();
            rows.performItemClick(rows.getChildAt(1), 1, rows.getItemIdAtPosition(1));
            assertTrue(rows.isItemChecked(1));
            assertFalse(rows.isItemChecked(2));
            assertEquals(context.getString(R.string.favorite_remove_selected, 2),
                    choice.getButton(AlertDialog.BUTTON_POSITIVE).getText().toString());
            choice.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        return names;
    }
    @Test public void storageEntryHasVisibleIconAndStillOpensStorage()throws Exception{
        SettingMainActivity settings=launch(SettingMainActivity.class);await(()->settings.findViewById(R.id.storageSetting)!=null);
        int iconId=context.getResources().getIdentifier("storageSetting_icon","id",context.getPackageName());assertTrue("storage entry icon missing",iconId!=0);
        View card=settings.findViewById(R.id.storageSetting);
        await(()->card.getWidth()>0&&card.getHeight()>0);
        ui.runOnMainSync(()->{ImageView icon=settings.findViewById(iconId);assertNotNull(icon.getDrawable());
            TextView title=settings.findViewById(context.getResources().getIdentifier("storageSetting_title","id",context.getPackageName()));
            View description=settings.findViewById(context.getResources().getIdentifier("storageSetting_description","id",context.getPackageName()));
            assertTrue("title and description must not overlap",title.getBottom()<=description.getTop());
            ((ScrollView)settings.findViewById(R.id.scrollView)).scrollTo(0,card.getTop());});
        ui.waitForIdleSync();SystemClock.sleep(120);capture(settings,"settings-storage-icon.png");
        Instrumentation.ActivityMonitor storage=ui.addMonitor(SettingStorageActivity.class.getName(),null,false);
        try{tap(card);Activity opened=storage.waitForActivityWithTimeout(5000);assertNotNull(opened);owners.add(opened);}
        finally{ui.removeMonitor(storage);}
    }
}
