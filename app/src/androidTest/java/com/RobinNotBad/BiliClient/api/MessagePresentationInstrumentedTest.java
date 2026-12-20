package com.RobinNotBad.BiliClient.api;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import android.widget.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.TestActivity;
import com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity;
import com.RobinNotBad.BiliClient.activity.user.MySpaceActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.adapter.message.*;
import com.RobinNotBad.BiliClient.model.*;
import com.RobinNotBad.BiliClient.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import static org.junit.Assert.*;

/** Uses only local intercepted responses, including the displayed comment thread. */
@RunWith(AndroidJUnit4.class)
public class MessagePresentationInstrumentedTest {
    private static final long OID=963160301L,ROOT=963160302L,TARGET=963160303L;
    private static final long SOURCE_ID = 673160304L;
    private final Instrumentation ui=InstrumentationRegistry.getInstrumentation();
    private final Context app=ui.getTargetContext();
    private final List<Activity> activities=new ArrayList<>();
    private final List<Request> requests=Collections.synchronizedList(new ArrayList<>());
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient oldClient;
    private Map<String,?> saved;
    private String targetLink;
    private volatile JSONObject likeItem;
    private JSONObject replyNoticeItem;
    private JSONObject atNoticeItem;
    private String expectedReplyType = "1";
    @Before public void setup()throws Exception{
        saved=new HashMap<>(SharedPreferencesUtil.getSharedPreferences().getAll());
        AccountManager.saveLogin("DedeUserID=42; SESSDATA=message-fixture; bili_jct=fixture-csrf","");
        SharedPreferencesUtil.putBoolean("relay_always_on",false);
        targetLink="bilibili://comment/detail/1/"+OID+"/"+ROOT+"/?anchor="+TARGET;
        Field field=NetWorkUtil.class.getDeclaredField("INSTANCE");field.setAccessible(true);
        clients=(AtomicReference<OkHttpClient>)field.get(null);oldClient=clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain->{
            Request request=chain.request();requests.add(request);
            String path=request.url().encodedPath();
            try{
                JSONObject data=new JSONObject();
                if(path.endsWith("/myinfo"))data.put("mid",42).put("name","硬币小数测试").put("money",14.6);
                else if(path.endsWith("/nav"))data.put("mid",42).put("isLogin",true).put("money",14.6);
                else if(path.endsWith("/x/msgfeed/reply")){
                    JSONObject item = replyNoticeItem;
                    JSONObject user = new JSONObject().put("mid", 7).put("nickname", "回复用户")
                            .put("avatar", "").put("fans", 0).put("follow", false);
                    data.put("items", new JSONArray().put(new JSONObject().put("id", 772).put("reply_time", 201)
                            .put("user", user).put("item", item)));
                }else if(path.endsWith("/x/msgfeed/at")){
                    JSONObject user = new JSONObject().put("mid", 7).put("nickname", "提及用户")
                            .put("avatar", "").put("fans", 0).put("follow", false);
                    data.put("items", new JSONArray().put(new JSONObject().put("id", 773).put("at_time", 202)
                            .put("user", user).put("item", atNoticeItem)));
                }else if(path.endsWith("/x/msgfeed/like")){
                    JSONObject item=likeItem!=null?likeItem:new JSONObject().put("type","reply").put("item_id",888)
                            .put("business_id",0).put("title","被点赞的评论").put("native_uri",targetLink)
                            .put("uri","https://www.bilibili.com/video/BV1i4411Q7Py/");
                    JSONObject row=new JSONObject().put("id",771).put("like_time",200).put("counts",1).put("item",item)
                            .put("users",new JSONArray().put(new JSONObject().put("mid",7).put("nickname","点赞用户")
                                    .put("avatar","").put("fans",0).put("follow",false)));
                    data.put("latest",new JSONObject().put("items",new JSONArray().put(row)));
                    data.put("total",new JSONObject().put("items",new JSONArray()).put("cursor",new JSONObject().put("is_end",true)));
                }else if(path.endsWith("/reply/reply")){
                    assertEquals(String.valueOf(OID),request.url().queryParameter("oid"));
                    assertEquals(String.valueOf(ROOT),request.url().queryParameter("root"));
                    assertEquals(expectedReplyType,request.url().queryParameter("type"));
                    data.put("root",reply(ROOT,0)).put("replies",new JSONArray().put(reply(TARGET,ROOT)))
                            .put("page",new JSONObject().put("size",20).put("num",1).put("count",1));
                }
                String body=new JSONObject().put("code",0).put("data",data).toString();
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                        .body(ResponseBody.create(MediaType.parse("application/json"),body)).build();
            }catch(JSONException error){throw new IOException(error);}
        }).build());
    }
    private JSONObject reply(long id,long root)throws JSONException{
        return new JSONObject().put("rpid",id).put("oid",OID).put("root",root).put("parent",root)
                .put("ctime",1700000000).put("like",1).put("rcount",1).put("replies",new JSONArray())
                .put("member",new JSONObject().put("mid",42).put("uname","评论用户").put("avatar","").put("is_senior_member",0)
                        .put("level_info",new JSONObject().put("current_level",6))
                        .put("vip",new JSONObject().put("vipStatus",0).put("nickname_color","")))
                .put("reply_control",new JSONObject()).put("content",new JSONObject().put("message",id==TARGET?"目标评论":"根评论"))
                .put("up_action",new JSONObject().put("like",false).put("reply",false));
    }
    @After public void cleanup(){
        ui.runOnMainSync(()->{for(Activity a:activities)a.finish();});ui.waitForIdleSync();
        clients.set(oldClient);
        SharedPreferences.Editor e=SharedPreferencesUtil.getSharedPreferences().edit().clear();
        for(Map.Entry<String,?> row:saved.entrySet()){
            Object value=row.getValue();String key=row.getKey();
            if(value instanceof String)e.putString(key,(String)value);else if(value instanceof Long)e.putLong(key,(Long)value);
            else if(value instanceof Integer)e.putInt(key,(Integer)value);else if(value instanceof Boolean)e.putBoolean(key,(Boolean)value);
            else if(value instanceof Float)e.putFloat(key,(Float)value);else if(value instanceof Set)e.putStringSet(key,(Set<String>)value);
        }
        e.commit();NetWorkUtil.refreshHeaders();
    }
    private <T extends Activity>T launch(Class<T> type,Intent intent){
        T activity=(T)ui.startActivitySync(intent.setClass(app,type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));activities.add(activity);return activity;
    }
    private static class CaptureContext extends ContextWrapper{
        Intent started;CaptureContext(Context base){super(base);}
        @Override public void startActivity(Intent intent){started=new Intent(intent);}
    }
    @Test public void ownCoinBalanceShowsOneDecimalOnTheActualProfilePage()throws Exception{
        MySpaceActivity page=launch(MySpaceActivity.class,new Intent());
        await(()->((TextView)page.findViewById(R.id.userFans))!=null&&((TextView)page.findViewById(R.id.userFans)).getText().toString().contains("14.6硬币"));
        assertEquals(14.6,UserInfoApi.getCurrentUserCoin(),.000001);
    }
    @Test public void unreadReplyCardsHaveAFrameAndRecyclingRemovesIt()throws Exception{
        TestActivity host=launch(TestActivity.class,new Intent());
        MessageCard card=new MessageCard();card.getType=MessageCard.GET_TYPE_REPLY;card.content="新回复";card.readStateKnown=true;card.isNew=true;
        ui.runOnMainSync(()->{
            NoticeAdapter adapter=new NoticeAdapter(host,Collections.singletonList(card));
            NoticeHolder holder=adapter.onCreateViewHolder(new FrameLayout(host),0);
            adapter.onBindViewHolder(holder,0);assertTrue(holder.noticeCard.getStrokeWidth()>0);
            card.isNew=false;adapter.onBindViewHolder(holder,0);assertEquals(0,holder.noticeCard.getStrokeWidth());
            card.isNew=true;card.readStateKnown=false;adapter.onBindViewHolder(holder,0);assertEquals(0,holder.noticeCard.getStrokeWidth());
            card.readStateKnown=true;adapter.onBindViewHolder(holder,0);adapter.onViewRecycled(holder);
            assertEquals(0,holder.noticeCard.getStrokeWidth());
        });
    }
    @Test public void aLikedChildCommentOpensAndHighlightsTheActualReply()throws Exception{
        MessageCard card=MessageApi.getLikeMsg(0,0).second.get(0);
        TestActivity host=launch(TestActivity.class,new Intent());CaptureContext context=new CaptureContext(host);
        ui.runOnMainSync(()->{
            NoticeHolder holder=new NoticeHolder(View.inflate(context,R.layout.cell_message,null));
            holder.showMessage(card,context);holder.noticeCard.performClick();
        });
        Intent intent=context.started;assertNotNull(intent);assertEquals(ReplyInfoActivity.class.getName(),intent.getComponent().getClassName());
        assertEquals(OID,intent.getLongExtra("oid",0));assertEquals(ROOT,intent.getLongExtra("rpid",0));assertEquals(TARGET,intent.getLongExtra("seekReply",0));
        ReplyInfoActivity thread=launch(ReplyInfoActivity.class,intent);
        await(()->value(thread,"replyAdapter")!=null&&((List<?>)value(thread,"replyList")).size()==2);
        assertEquals(TARGET,value(value(thread,"replyAdapter"),"highlightRpid"));
        boolean replyRequest=false;for(Request q:requests)if(q.url().encodedPath().endsWith("/reply/reply"))replyRequest=true;
        assertTrue(replyRequest);
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void likedCommentOpensItsVideoFromTheThreadHeader() throws Exception {
        likeItem = sourceNotice("reply", 1, "https://www.bilibili.com/video/BV1i4411Q7Py/")
                .put("native_uri", targetLink).put("source_id", 888);
        MessageCard card = MessageApi.getLikeMsg(0, 0).second.get(0);
        Intent video = openReplySource(card, VideoInfoActivity.class, true);
        assertEquals("BV1i4411Q7Py", video.getStringExtra("bvid"));
        assertEquals(0L, video.getLongExtra("aid", -1));
        assertEquals(-1L, video.getLongExtra("seekReply", 0));
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void likedCommentWithOnlyANativeLinkUsesTheVideoAid() throws Exception {
        likeItem = new JSONObject().put("type", "reply").put("title", "被点赞的评论")
                .put("native_uri", targetLink);
        MessageCard card = MessageApi.getLikeMsg(0, 0).second.get(0);
        Intent video = openReplySource(card, VideoInfoActivity.class, false);
        assertEquals(OID, video.getLongExtra("aid", -1));
        assertEquals(-1L, video.getLongExtra("seekReply", 0));
    }

    private JSONObject sourceNotice(String kind, int business, String url) throws JSONException {
        return new JSONObject().put("type", kind).put("business_id", business)
                .put("subject_id", OID).put("root_id", ROOT).put("source_id", TARGET)
                .put("target_id", ROOT).put("title", "旧评论内容").put("source_content", "对评论的回复")
                .put("uri", url);
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void replyNotificationOpensTheOriginalVideo() throws Exception {
        replyNoticeItem = sourceNotice("reply", 1, "https://www.bilibili.com/video/BV1i4411Q7Py/#reply" + TARGET);
        Intent video = openReplySource(VideoInfoActivity.class, true);
        assertEquals(0L, video.getLongExtra("aid", -1));
        assertEquals("BV1i4411Q7Py", video.getStringExtra("bvid"));
        assertEquals(-1L, video.getLongExtra("seekReply", 0));
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void atMeReplyAlsoOpensTheReplyPageAndShowsSourceButton() throws Exception {
        atNoticeItem = sourceNotice("reply", 1, "https://www.bilibili.com/video/BV1i4411Q7Py/#reply" + TARGET);
        MessageCard card = MessageApi.getAtMsg(0, 0).second.get(0);
        assertEquals(MessageCard.GET_TYPE_AT, card.getType);
        assertEquals("reply", card.itemType);
        assertNotNull(card.replyInfo);
        Intent video = openReplySource(card, VideoInfoActivity.class, true);
        assertEquals(0L, video.getLongExtra("aid", -1));
        assertEquals("BV1i4411Q7Py", video.getStringExtra("bvid"));
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void imageDynamicReplyUsesTheDynamicIdInsteadOfTheCommentOid() throws Exception {
        expectedReplyType = "11";
        replyNoticeItem = sourceNotice("reply", 11, "https://t.bilibili.com/" + SOURCE_ID)
                .put("item_id", TARGET);
        Intent dynamic = openReplySource(OpusInfoActivity.class, true);
        assertEquals(SOURCE_ID, dynamic.getLongExtra("id", 0));
        assertTrue(dynamic.getBooleanExtra("fromDynamic", false));
        assertEquals(-1L, dynamic.getLongExtra("seekReply", 0));
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void articleReplyUsesTheArticleIdFromItsSourceLink() throws Exception {
        expectedReplyType = "12";
        replyNoticeItem = sourceNotice("article", 12, "https://www.bilibili.com/read/cv" + SOURCE_ID);
        Intent article = openReplySource(OpusInfoActivity.class, false);
        assertEquals(SOURCE_ID, article.getLongExtra("id", 0));
        assertFalse(article.getBooleanExtra("fromDynamic", false));
        assertEquals(-1L, article.getLongExtra("seekReply", 0));
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void otherReplyTypesKeepTheirOfficialSourceLink() throws Exception {
        expectedReplyType = "14";
        String link = "https://www.bilibili.com/audio/au" + SOURCE_ID;
        replyNoticeItem = sourceNotice("audio", 14, link);
        assertEquals(link, openReplySource(null, false).getDataString());
    }

    @Test @SdkSuppress(minSdkVersion = 26)
    public void olderVideoReplyWithoutCommentIdsKeepsItsTextAndSourceLink() throws Exception {
        replyNoticeItem = new JSONObject().put("type", "reply").put("source_content", "旧通知的回复")
                .put("uri", "https://www.bilibili.com/video/BV1i4411Q7Py/");
        Intent video = openReplySource(VideoInfoActivity.class, true);
        assertEquals("BV1i4411Q7Py", video.getStringExtra("bvid"));
        assertFalse(requests.stream().anyMatch(request -> request.url().encodedPath().endsWith("/reply/reply")));
    }

    private Intent openReplySource(Class<? extends Activity> destination, boolean tapPreview) throws Exception {
        return openReplySource(MessageApi.getReplyMsg(0, 0).second.get(0), destination, tapPreview);
    }

    private Intent openReplySource(MessageCard card, Class<? extends Activity> destination,
                                   boolean tapPreview) throws Exception {
        TestActivity host = launch(TestActivity.class, new Intent());
        CaptureContext context = new CaptureContext(host);
        ui.runOnMainSync(() -> {
            NoticeHolder holder = new NoticeHolder(View.inflate(context, R.layout.cell_message, null));
            holder.showMessage(card, context);
            View entry = tapPreview ? holder.itemView.findViewById(R.id.cardView) : holder.action;
            assertTrue(entry.performClick());
        });
        assertNotNull(context.started);
        assertEquals(ReplyInfoActivity.class.getName(), context.started.getComponent().getClassName());
        assertTrue("Source-page entry extra missing for notification type " + card.getType
                        + " and item type " + card.itemType,
                context.started.getBooleanExtra(ReplyInfoActivity.EXTRA_SHOW_SOURCE_PAGE, false));
        ReplyInfoActivity thread = launch(ReplyInfoActivity.class, context.started);
        Button source = thread.findViewById(R.id.reply_source_page);
        assertNotNull(source);
        assertEquals("进入页面", source.getText().toString());
        boolean hasThread = context.started.getLongExtra("oid", 0) > 0
                && context.started.getLongExtra("rpid", 0) > 0;
        View list = thread.findViewById(hasThread ? R.id.swipeRefreshLayout : R.id.emptyTip);
        await(() -> source.getHeight() > 0 && list.getHeight() > 0
                && (!hasThread || value(thread, "replyAdapter") != null));
        ui.runOnMainSync(() -> {
            assertTrue(source.getTop() >= thread.findViewById(R.id.top).getBottom());
            assertTrue(source.getBottom() <= list.getTop());
            assertTrue(source.getWidth() > list.getWidth() / 2);
            if (hasThread) assertEquals(TARGET, value(value(thread, "replyAdapter"), "highlightRpid"));
            else assertEquals(card.content, ((TextView) list).getText().toString());
        });
        assertFalse(requests.stream().anyMatch(request -> request.url().encodedPath().equals("/x/web-interface/view")));

        AtomicReference<Intent> opened = new AtomicReference<>();
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                boolean matchingActivity = destination != null && intent.getComponent() != null
                        && destination.getName().equals(intent.getComponent().getClassName());
                boolean matchingWebUrl = destination == null && Intent.ACTION_VIEW.equals(intent.getAction())
                        && intent.getDataString() != null;
                if (!matchingActivity && !matchingWebUrl) return null;
                opened.set(new Intent(intent));
                return new Instrumentation.ActivityResult(Activity.RESULT_OK, null);
            }
        };
        ui.addMonitor(monitor);
        try {
            ui.runOnMainSync(() -> assertTrue(source.performClick()));
        } finally {
            ui.removeMonitor(monitor);
        }
        assertNotNull(opened.get());
        return opened.get();
    }
    @Test public void legacyBvCommentLinksCarryTheSeekTargetInsteadOfOpeningOnlyTheVideo()throws Exception{
        likeItem = new JSONObject().put("type", "reply").put("business_id", 1)
                .put("item_id", 888).put("subject_id", OID).put("title", "旧通知里的评论")
                .put("uri", "https://www.bilibili.com/video/BV1i4411Q7Py/");
        MessageCard card=MessageApi.getLikeMsg(0,0).second.get(0);
        assertEquals(888,card.targetId);
        TestActivity host=launch(TestActivity.class,new Intent());CaptureContext context=new CaptureContext(host);
        ui.runOnMainSync(()->{
            NoticeHolder holder=new NoticeHolder(View.inflate(context,R.layout.cell_message,null));
            holder.showMessage(card,context);holder.itemView.findViewById(R.id.cardView).performClick();
        });
        assertEquals(VideoInfoActivity.class.getName(),context.started.getComponent().getClassName());
        assertEquals(888,context.started.getLongExtra("seekReply",0));assertEquals(888,context.started.getLongExtra("seekRoot",0));
        assertEquals(0,context.started.getLongExtra("aid",-1));
        assertEquals("BV1i4411Q7Py",context.started.getStringExtra("bvid"));
    }
    @Test public void aLikedDanmakuShowsItsTextAndOpensOnlyItsParentVideo() throws Exception {
        likeItem = new JSONObject().put("type", "video").put("business", "弹幕")
                .put("item_id", 987654321).put("subject_id", 876543210)
                .put("title", "测试弹幕")
                .put("uri", "https://www.bilibili.com/video/BV1cG411e75o/");
        MessageCard card = MessageApi.getLikeMsg(0, 0).second.get(0);
        assertEquals(MessageTarget.DANMAKU, card.itemType);
        assertTrue(card.content.contains("点赞了你的弹幕"));
        assertNull(card.videoCard);
        TestActivity host = launch(TestActivity.class, new Intent());
        CaptureContext context = new CaptureContext(host);
        ui.runOnMainSync(() -> {
            NoticeHolder holder = new NoticeHolder(View.inflate(context, R.layout.cell_message, null));
            holder.showMessage(card, context);
            assertEquals(View.GONE, holder.likeThanks.getVisibility());
            View preview = holder.itemView.findViewById(R.id.cardView);
            assertEquals("测试弹幕", ((TextView) preview.findViewById(R.id.content)).getText().toString());
            preview.performClick();
        });
        assertNotNull(context.started);
        assertEquals(VideoInfoActivity.class.getName(), context.started.getComponent().getClassName());
        assertEquals("BV1cG411e75o", context.started.getStringExtra("bvid"));
        assertEquals(0, context.started.getLongExtra("aid", -1));
        assertEquals(-1, context.started.getLongExtra("seekReply", 0));
    }
    private Object value(Object owner,String name){
        try{Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}catch(Exception e){throw new AssertionError(e);}
    }
    private interface Check{boolean okay();}
    private void await(Check check)throws Exception{
        long end=SystemClock.elapsedRealtime()+15000;boolean[] okay={false};
        while(SystemClock.elapsedRealtime()<end){ui.runOnMainSync(()->okay[0]=check.okay());if(okay[0])return;SystemClock.sleep(50);}
        throw new AssertionError("Timed out");
    }
}
