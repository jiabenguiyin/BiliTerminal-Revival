package com.RobinNotBad.BiliClient.activity.user;
import android.app.Instrumentation;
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
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;
import okio.Buffer;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UnfollowConfirmationInstrumentedTest {
    final Instrumentation ui=InstrumentationRegistry.getInstrumentation();
    final Map<String,Object> saved=new HashMap<>();final AtomicInteger posts=new AtomicInteger(),success=new AtomicInteger();
    final AtomicReference<String> createdGroup = new AtomicReference<>();
    final AtomicReference<HttpUrl> addGroupForm = new AtomicReference<>();
    final AtomicReference<HttpUrl> moveGroupForm = new AtomicReference<>();
    final AtomicInteger groupPosts = new AtomicInteger();
    final AtomicInteger deletedGroup = new AtomicInteger();
    final AtomicBoolean rejectGroupDeletion = new AtomicBoolean();
    boolean includeSystemGroup;
    final AtomicReference<String> memberTags = new AtomicReference<>("{\"7\":\"音乐\",\"-10\":\"特别关注\"}");
    AtomicReference<OkHttpClient> clients;OkHttpClient original;FollowUsersActivity host;AlertDialog dialog;
    @Before public void setup()throws Exception {
        for(String key:new String[]{"mid","dpi","density","player_ui_round","follow_group_mode","cookies"})saved.put(key,SharedPreferencesUtil.getSharedPreferences().getAll().get(key));
        SharedPreferencesUtil.getSharedPreferences().edit().putLong("mid",42).putFloat("dpi",1).putInt("density",-1).putBoolean("player_ui_round",false).putBoolean("follow_group_mode",false)
                .putString("cookies", "DedeUserID=42; SESSDATA=fixture; bili_jct=token").commit();
        Field field=NetWorkUtil.class.getDeclaredField("INSTANCE");field.setAccessible(true);clients=(AtomicReference<OkHttpClient>)field.get(null);original=clients.get();
        clients.set(new OkHttpClient.Builder().addInterceptor(chain->{
            String path = chain.request().url().encodedPath();
            String data = "{\"list\":[],\"total\":0}";
            int code = 0;
            if (path.endsWith("/relation/tags")) {
                JSONArray tags = new JSONArray();
                try {
                    if (includeSystemGroup) tags.put(groupJson(0, "默认分组", 0));
                    if (deletedGroup.get() != 7) tags.put(groupJson(7, "音乐", 1));
                    tags.put(groupJson(8, "空分组", 0));
                    if (createdGroup.get() != null) tags.put(groupJson(9, createdGroup.get(), 0));
                } catch (org.json.JSONException error) {
                    throw new AssertionError(error);
                }
                data = tags.toString();
            } else if (path.endsWith("/relation/tag/user")) {
                assertEquals("777", chain.request().url().queryParameter("fid"));
                data = memberTags.get();
            } else if (path.endsWith("/relation/tag/create") || path.endsWith("/relation/tag/del")
                    || path.endsWith("/tags/addUsers")
                    || path.endsWith("/tags/moveUsers")) {
                assertEquals("POST", chain.request().method());
                assertEquals("42", NetWorkUtil.getInfoFromCookie("DedeUserID", chain.request().header("Cookie")));
                Buffer body = new Buffer();
                chain.request().body().writeTo(body);
                HttpUrl form = HttpUrl.parse("https://fixture.invalid/?" + body.readUtf8());
                assertEquals("token", form.queryParameter("csrf"));
                groupPosts.incrementAndGet();
                if (path.endsWith("/tag/create")) createdGroup.set(form.queryParameter("tag"));
                else if (path.endsWith("/tag/del")) {
                    assertEquals("7", form.queryParameter("tagid"));
                    if (rejectGroupDeletion.get()) code = -400;
                    else deletedGroup.set(7);
                }
                else if (path.endsWith("/tags/addUsers")) addGroupForm.set(form);
                else moveGroupForm.set(form);
            } else if (path.endsWith("/relation/tag")) {
                assertEquals("7", chain.request().url().queryParameter("tagid"));
                assertEquals("1", chain.request().url().queryParameter("pn"));
                data = "[{\"mid\":777,\"uname\":\"音乐UP主\",\"face\":\"\"}]";
            } else if(path.endsWith("/relation/modify")) {
                posts.incrementAndGet();Buffer b=new Buffer();chain.request().body().writeTo(b);HttpUrl form=HttpUrl.parse("https://fixture.invalid/?"+b.readUtf8());assertEquals("777",form.queryParameter("fid"));assertEquals("2",form.queryParameter("act"));
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":" + code + ",\"data\":" + data + "}" )).build();
        }).build());
    }

    private static JSONObject groupJson(int id, String name, int count) throws org.json.JSONException {
        return new JSONObject().put("tagid", id).put("name", name).put("count", count);
    }
    @After public void cleanup(){finish();clients.set(original);SharedPreferences.Editor e=SharedPreferencesUtil.getSharedPreferences().edit();
        for(Map.Entry<String,Object> x:saved.entrySet()){Object v=x.getValue();if(v==null)e.remove(x.getKey());else if(v instanceof Long)e.putLong(x.getKey(),(Long)v);else if(v instanceof Integer)e.putInt(x.getKey(),(Integer)v);else if(v instanceof Boolean)e.putBoolean(x.getKey(),(Boolean)v);else if(v instanceof Float)e.putFloat(x.getKey(),(Float)v);else if(v instanceof String)e.putString(x.getKey(),(String)v);}e.commit();}
    @Test public void gapAndCancelNeverUnfollowButExplicitConfirmPostsOnlyOnce()throws Exception {
        launch();open();settle();ui.runOnMainSync(()->{
            Rect cancel=rect(dialog.getButton(-2)),confirm=rect(dialog.getButton(-1));assertSeparated(cancel,confirm);
            View root=dialog.getWindow().getDecorView();int[] origin=new int[2];root.getLocationOnScreen(origin);
            boolean row=confirm.left>=cancel.right;
            float x=(row?(cancel.right+confirm.left)/2f:cancel.exactCenterX())-origin[0],y=(row?cancel.exactCenterY():(cancel.bottom+confirm.top)/2f)-origin[1];long now=SystemClock.uptimeMillis();
            MotionEvent down=MotionEvent.obtain(now,now,0,x,y,0),up=MotionEvent.obtain(now,now+40,1,x,y,0);
            root.dispatchTouchEvent(down);root.dispatchTouchEvent(up);down.recycle();up.recycle();assertEquals(0,posts.get());
            dialog.getButton(-2).performClick();
        });assertEquals(0,posts.get());assertEquals(0,success.get());open();
        ui.runOnMainSync(()->{assertEquals("取消关注",dialog.getButton(-1).getText().toString());dialog.getButton(-1).performClick();dialog.getButton(-1).performClick();});
        await(()->success.get()==1);assertEquals(1,posts.get());
    }
    @Test public void denseSquareAndRoundDialogsKeepSeparateReachableActions()throws Exception {
        for(boolean round:new boolean[]{false,true}) {
            SharedPreferencesUtil.getSharedPreferences().edit().putFloat("dpi",round?2:1).putBoolean("player_ui_round",round).commit();launch();open();settle();
            ui.runOnMainSync(()->{
                View root=dialog.getWindow().getDecorView();Rect bounds=rect(root),cancel=rect(dialog.getButton(-2)),confirm=rect(dialog.getButton(-1));assertSeparated(cancel,confirm);
                assertTrue(bounds.contains(cancel));assertTrue(bounds.contains(confirm));assertTrue(root.getHeight()<=host.findViewById(android.R.id.content).getHeight());
                Bitmap image=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);root.draw(new Canvas(image));
                try(FileOutputStream out=new FileOutputStream(new File(host.getFilesDir(),"unfollow-confirm-"+round+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}catch(Exception e){throw new AssertionError(e);}finally{image.recycle();}
                dialog.getButton(-2).performClick();
            });finish();
        }assertEquals(0,posts.get());
    }

    @Test public void ownFollowingListSwitchesToSavedGroupsAndExpandsTheirUsers() throws Exception {
        launch();
        RecyclerView list = host.findViewById(R.id.recyclerView);
        View toggle = host.findViewById(R.id.follow_group_toggle);
        ui.runOnMainSync(() -> {
            assertEquals(View.VISIBLE, toggle.getVisibility());
            assertFalse(toggle.isSelected());
            assertTrue(toggle.performClick());
            assertTrue(toggle.isSelected());
            assertEquals(host.getString(R.string.follow_show_all), toggle.getContentDescription());
        });
        await(() -> list.getAdapter().getItemCount() == 2
                && list.findViewHolderForAdapterPosition(0) != null);
        ui.runOnMainSync(() -> {
            View group = list.findViewHolderForAdapterPosition(0).itemView;
            assertEquals("音乐", ((TextView) group.findViewById(R.id.groupName)).getText().toString());
            assertTrue(group.performClick());
        });
        await(() -> list.getAdapter().getItemCount() == 3
                && list.findViewHolderForAdapterPosition(1) != null
                && list.findViewHolderForAdapterPosition(1).itemView.findViewById(R.id.userName) != null);
        ui.runOnMainSync(() -> {
            TextView user = list.findViewHolderForAdapterPosition(1).itemView.findViewById(R.id.userName);
            assertEquals("音乐UP主", user.getText().toString());
        });
        assertTrue(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLLOW_GROUP_MODE, false));
        finish();
        launch();
        RecyclerView savedList = host.findViewById(R.id.recyclerView);
        await(() -> savedList.getAdapter().getItemCount() == 2);
        ui.runOnMainSync(() -> assertTrue(host.findViewById(R.id.follow_group_toggle).performClick()));
        await(() -> savedList.getAdapter().getItemCount() == 0);
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLLOW_GROUP_MODE, true));
        assertEquals(0, posts.get());
    }

    @Test public void groupIconKeepsTheSameSizeAsSearchOnASmallRoundScreen() throws Exception {
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putFloat("dpi", 1.5f).putBoolean("player_ui_round", true).commit();
        launch();
        ImageButton groups = host.findViewById(R.id.follow_group_toggle);
        ImageButton search = host.findViewById(R.id.library_search);
        EditText input = host.findViewById(R.id.library_keyword);
        View clear = host.findViewById(R.id.library_clear);
        await(() -> groups.getWidth() > 0 && input.getWidth() > 0);
        int[] originalWidth = {0};
        ui.runOnMainSync(() -> {
            assertTrue(host.findViewById(R.id.pageName).getTop() >= host.findViewById(R.id.timeText).getBottom());
            assertEquals(search.getTop(), groups.getTop());
            assertEquals(search.getHeight(), groups.getHeight());
            RectF icon = new RectF(groups.getDrawable().getBounds());
            groups.getImageMatrix().mapRect(icon);
            assertTrue(icon.width() <= groups.getWidth() - groups.getPaddingLeft() - groups.getPaddingRight() + 1);
            assertEquals(View.GONE, clear.getVisibility());
            assertTrue(input.getPaint().measureText(input.getHint().toString())
                    <= input.getWidth() - input.getPaddingLeft() - input.getPaddingRight());
            originalWidth[0] = input.getWidth();
            input.setText("测试");
            assertEquals(View.VISIBLE, clear.getVisibility());
        });
        await(() -> input.getWidth() < originalWidth[0]);
        ui.runOnMainSync(() -> input.setText(""));
        await(() -> input.getWidth() == originalWidth[0]);
        ui.runOnMainSync(() -> assertTrue(groups.performClick()));
        await(() -> ((RecyclerView) host.findViewById(R.id.recyclerView)).getAdapter().getItemCount() == 2);
        settle();
        ui.runOnMainSync(() -> {
            View root = host.getWindow().getDecorView();
            Bitmap image = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            try (FileOutputStream out = new FileOutputStream(new File(host.getFilesDir(), "follow-group-controls.png"))) {
                root.draw(new Canvas(image));
                image.compress(Bitmap.CompressFormat.PNG, 100, out);
            } catch (IOException error) {
                throw new AssertionError(error);
            } finally {
                image.recycle();
            }
        });
    }

    @Test public void createGroupOpensAnEditableDialogAndRefreshesTheList() throws Exception {
        launch();
        RecyclerView list = host.findViewById(R.id.recyclerView);
        View create = host.findViewById(R.id.follow_create_group);
        ui.runOnMainSync(() -> {
            assertEquals(View.GONE, create.getVisibility());
            host.findViewById(R.id.follow_group_toggle).performClick();
            assertEquals(View.VISIBLE, create.getVisibility());
            create.performClick();
        });
        await(() -> currentGroupDialog() != null
                && currentGroupDialog().findViewById(R.id.follow_group_name).hasWindowFocus());
        ui.runOnMainSync(() -> {
            AlertDialog editor = currentGroupDialog();
            EditText input = editor.findViewById(R.id.follow_group_name);
            assertTrue(input.isFocused());
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(editor.isShowing());
            assertEquals(0, groupPosts.get());
            input.setText("  动画 & 音乐  ");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        await(() -> list.getAdapter().getItemCount() == 3);
        assertEquals("动画 & 音乐", createdGroup.get());
        assertEquals(1, groupPosts.get());
    }

    @Test public void longPressCanAddOrMoveWithTheCorrectGroupIds() throws Exception {
        launch();
        RecyclerView list = host.findViewById(R.id.recyclerView);
        ui.runOnMainSync(() -> host.findViewById(R.id.follow_group_toggle).performClick());
        longPressGroupUser(list);
        tapGroupOption(0, "加入分组");
        tapGroupOption(0, "空分组");
        await(() -> addGroupForm.get() != null && list.getAdapter().getItemCount() == 2);
        assertEquals("8", addGroupForm.get().queryParameter("tagids"));
        assertEquals("777", addGroupForm.get().queryParameter("fids"));

        memberTags.set("{\"7\":\"音乐\",\"8\":\"空分组\",\"-10\":\"特别关注\"}");
        longPressGroupUser(list);
        tapGroupOption(1, "移动分组");
        tapGroupOption(0, "音乐");
        tapGroupOption(0, "默认分组");
        await(() -> moveGroupForm.get() != null && list.getAdapter().getItemCount() == 2);
        assertEquals("7", moveGroupForm.get().queryParameter("beforeTagids"));
        assertEquals("0", moveGroupForm.get().queryParameter("afterTagids"));
        assertEquals("777", moveGroupForm.get().queryParameter("fids"));
        assertEquals(2, groupPosts.get());
        assertEquals(0, posts.get());
    }

    @Test public void specialFollowIsManagedSeparatelyFromCustomGroups() throws Exception {
        memberTags.set("{\"7\":\"音乐\"}");
        launch();
        RecyclerView list = host.findViewById(R.id.recyclerView);
        ui.runOnMainSync(() -> host.findViewById(R.id.follow_group_toggle).performClick());
        longPressGroupUser(list);
        tapGroupOption(2, "特别关注");
        confirmSpecialFollow("设为特别关注");
        await(() -> addGroupForm.get() != null && list.getAdapter().getItemCount() == 2);
        assertEquals("-10,7", addGroupForm.get().queryParameter("tagids"));
        assertEquals("777", addGroupForm.get().queryParameter("fids"));

        memberTags.set("{\"7\":\"音乐\",\"-10\":\"特别关注\"}");
        longPressGroupUser(list);
        tapGroupOption(2, "特别关注");
        confirmSpecialFollow("取消特别关注");
        await(() -> moveGroupForm.get() != null && list.getAdapter().getItemCount() == 2);
        assertEquals("-10", moveGroupForm.get().queryParameter("beforeTagids"));
        assertEquals("0", moveGroupForm.get().queryParameter("afterTagids"));
        assertEquals("777", moveGroupForm.get().queryParameter("fids"));
        assertEquals(2, groupPosts.get());
        assertEquals(0, posts.get());
    }

    private void confirmSpecialFollow(String label) {
        await(() -> {
            AlertDialog dialog = currentGroupDialog();
            if (dialog == null || !dialog.isShowing()) return false;
            Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            return confirm != null && label.contentEquals(confirm.getText());
        });
        ui.runOnMainSync(() -> currentGroupDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    }

    @Test public void groupEditorRejectsSavingAfterTheAccountHasChanged() throws Exception {
        launch();
        ui.runOnMainSync(() -> {
            host.findViewById(R.id.follow_group_toggle).performClick();
            host.findViewById(R.id.follow_create_group).performClick();
        });
        await(() -> currentGroupDialog() != null && currentGroupDialog().isShowing());
        ui.runOnMainSync(() -> {
            AlertDialog editor = currentGroupDialog();
            EditText input = editor.findViewById(R.id.follow_group_name);
            input.setText("新分组");
            SharedPreferencesUtil.getSharedPreferences().edit()
                    .putLong("mid", 43).putString("cookies", "DedeUserID=43; SESSDATA=fixture2; bili_jct=token2").commit();
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        await(() -> !groupRequestRunning());
        assertEquals(0, groupPosts.get());
    }

    @Test public void deletionRequiresConfirmationAndRefreshesOnlyAfterSuccess() throws Exception {
        includeSystemGroup = true;
        launch();
        RecyclerView list = host.findViewById(R.id.recyclerView);
        ui.runOnMainSync(() -> host.findViewById(R.id.follow_group_toggle).performClick());
        await(() -> list.getAdapter().getItemCount() == 3
                && list.findViewHolderForAdapterPosition(1) != null);
        ui.runOnMainSync(() -> {
            assertTrue(list.findViewHolderForAdapterPosition(0).itemView.performLongClick());
            assertNull(currentGroupDialog());
            assertTrue(list.findViewHolderForAdapterPosition(1).itemView.performLongClick());
        });
        settle();
        ui.runOnMainSync(() -> {
            AlertDialog active = currentGroupDialog();
            assertSeparated(rect(active.getButton(AlertDialog.BUTTON_NEGATIVE)),
                    rect(active.getButton(AlertDialog.BUTTON_POSITIVE)));
            assertTrue(active.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        });
        assertEquals(0, groupPosts.get());

        rejectGroupDeletion.set(true);
        pressDeleteGroup(list);
        await(() -> !groupRequestRunning());
        assertEquals(1, groupPosts.get());
        assertEquals(0, deletedGroup.get());
        ui.runOnMainSync(() -> assertEquals(3, list.getAdapter().getItemCount()));

        rejectGroupDeletion.set(false);
        pressDeleteGroup(list);
        await(() -> list.getAdapter().getItemCount() == 2);
        assertEquals(7, deletedGroup.get());
        assertEquals(2, groupPosts.get());
        assertEquals(0, posts.get());
    }

    private void pressDeleteGroup(RecyclerView list) {
        ui.runOnMainSync(() -> {
            assertTrue(list.findViewHolderForAdapterPosition(1).itemView.performLongClick());
            Button confirm = currentGroupDialog().getButton(AlertDialog.BUTTON_POSITIVE);
            assertTrue(confirm.performClick());
            confirm.performClick();
        });
    }

    private void longPressGroupUser(RecyclerView list) {
        await(() -> list.getAdapter().getItemCount() == 2 && list.findViewHolderForAdapterPosition(0) != null);
        ui.runOnMainSync(() -> assertTrue(list.findViewHolderForAdapterPosition(0).itemView.performClick()));
        await(() -> list.getAdapter().getItemCount() == 3 && list.findViewHolderForAdapterPosition(1) != null);
        ui.runOnMainSync(() -> assertTrue(list.findViewHolderForAdapterPosition(1).itemView.performLongClick()));
    }

    private void tapGroupOption(int position, String label) {
        await(() -> {
            AlertDialog active = currentGroupDialog();
            ListView list = active == null ? null : active.getListView();
            return active != null && active.isShowing() && list != null && list.getCount() > position
                    && label.equals(list.getItemAtPosition(position));
        });
        ui.runOnMainSync(() -> {
            ListView rows = currentGroupDialog().getListView();
            assertTrue(rows.performItemClick(rows.getChildAt(position), position, rows.getItemIdAtPosition(position)));
        });
    }

    private AlertDialog currentGroupDialog() {
        return (AlertDialog) editorField("groupEditDialog");
    }

    private boolean groupRequestRunning() {
        return (boolean) editorField("groupRequestRunning");
    }

    private Object editorField(String name) {
        try {
            Field field = FollowUsersActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(host);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
    void launch()throws Exception {host=(FollowUsersActivity)ui.startActivitySync(new Intent(ui.getTargetContext(),FollowUsersActivity.class).putExtra("mid",42L).putExtra("mode",0).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));await(()->((RecyclerView)host.findViewById(R.id.recyclerView)).getAdapter()!=null);}
    void open(){ui.runOnMainSync(()->{try{UserInfo u=new UserInfo();u.mid=777;u.name="关注用户";u.relationAttribute=2;Method m=FollowUsersActivity.class.getDeclaredMethod("confirmCancelFollow",UserInfo.class,Runnable.class);m.setAccessible(true);assertEquals(true,m.invoke(host,u,(Runnable)success::incrementAndGet));Field f=FollowUsersActivity.class.getDeclaredField("cancelFollowDialog");f.setAccessible(true);dialog=(AlertDialog)f.get(host);assertNotNull(dialog);}catch(Exception e){throw new AssertionError(e);}});}
    void finish(){ui.runOnMainSync(()->{if(dialog!=null&&dialog.isShowing())dialog.dismiss();if(host!=null)host.finish();});ui.waitForIdleSync();host=null;dialog=null;}
    void settle(){ui.waitForIdleSync();SystemClock.sleep(120);ui.waitForIdleSync();}
    static Rect rect(View v){Rect r=new Rect();assertTrue(v.getGlobalVisibleRect(r));return r;}
    static void assertSeparated(Rect cancel,Rect confirm){String layout="Cancel="+cancel+", confirm="+confirm;assertTrue("gap "+layout,(confirm.left-cancel.right>=12||confirm.top-cancel.bottom>=10));assertTrue("cancel height "+layout,cancel.height()>=32);assertTrue("confirm height "+layout,confirm.height()>=32);assertTrue("cancel width "+layout,cancel.width()>60);assertTrue("confirm width "+layout,confirm.width()>60);}
    interface Check{boolean get();}void await(Check c){long end=SystemClock.uptimeMillis()+8000;boolean[] done={false};do{ui.runOnMainSync(()->done[0]=c.get());if(done[0])return;SystemClock.sleep(25);}while(SystemClock.uptimeMillis()<end);fail("Follow UI did not settle");}
}
