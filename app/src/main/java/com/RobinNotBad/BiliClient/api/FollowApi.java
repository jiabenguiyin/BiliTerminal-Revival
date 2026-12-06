package com.RobinNotBad.BiliClient.api;

//关注api
//2023-08-27

import com.RobinNotBad.BiliClient.model.FollowTag;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import okhttp3.Response;
import okhttp3.ResponseBody;


public class FollowApi {
    public static final int FOLLOW_TAG_PAGE_SIZE = 20;
    public static final int SPECIAL_FOLLOW_TAG = -10;
    private static final String RELATION_URL = "https://api.bilibili.com/x/relation";
    static String buildFollowingSearchUrl(long mid, int page, String keyword) {
        try {
            return "https://api.bilibili.com/x/relation/followings/search?vmid=" + mid
                    + "&pn=" + page + "&ps=50&name=" + URLEncoder.encode(keyword, "UTF-8");
        } catch (UnsupportedEncodingException ignored) {
            throw new IllegalStateException("UTF-8 unavailable");
        }
    }

    public static int searchFollowingList(long mid, int page, String keyword, List<UserInfo> userList)
            throws IOException, JSONException {
        if (page < 1 || page > 5) return 1;
        JSONObject callback = NetWorkUtil.getJson(buildFollowingSearchUrl(mid, page, keyword));
        int code = callback.optInt("code", -1);
        if (code != 0)
            throw new JSONException(code + "：" + callback.optString("message", "未知API错误"));
        JSONObject data = callback.getJSONObject("data");
        JSONArray list = data.getJSONArray("list");
        if (list.length() == 0) return 1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject userInfo = list.getJSONObject(i);
            userList.add(new UserInfo(userInfo.getLong("mid"), userInfo.getString("uname"),
                    userInfo.getString("face"), userInfo.optString("sign", ""),
                    0, 0, 0, true, "", 0, "", userInfo.optLong("mtime", 0), 0));
        }
        return 0;
    }

    public static int getFollowingList(long mid, int page, List<UserInfo> userList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/relation/followings?vmid=" + mid + "&pn=" + page + "&ps=20&order=desc&order_type=attention";
        JSONObject callback = NetWorkUtil.getJson(url);
        if (callback.optInt("code", -1) != 0)
            throw new JSONException(callback.optInt("code", -1) + "：" + callback.optString("message", "未知API错误"));
        JSONObject data = callback.getJSONObject("data");
        JSONArray list = data.getJSONArray("list");
        if (list.length() == 0) return 1;
        else {
            for (int i = 0; i < list.length(); i++) {
                JSONObject userInfo = list.getJSONObject(i);
                String name = userInfo.getString("uname");
                long uid = userInfo.getLong("mid");
                String avatar = userInfo.getString("face");
                String sign = userInfo.getString("sign");
                userList.add(new UserInfo(uid, name, avatar, sign, 0, 0, 0, true, "", 0, "", userInfo.optLong("mtime", 0), 0));
            }
            return 0;
        }
    }

    public static int getFollowerList(long mid, int page, List<UserInfo> userList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/relation/followers?vmid=" + mid + "&pn=" + page + "&ps=20&order=desc&order_type=attention";
        JSONObject callback = NetWorkUtil.getJson(url);
        if (callback.optInt("code", -1) != 0)
            throw new JSONException(callback.optInt("code", -1) + "：" + callback.optString("message", "未知API错误"));
        JSONObject data = callback.getJSONObject("data");
        JSONArray list = data.getJSONArray("list");
        if (list.length() == 0) return 1;
        else {
            for (int i = 0; i < list.length(); i++) {
                JSONObject userInfo = list.getJSONObject(i);
                String name = userInfo.getString("uname");
                long uid = userInfo.getLong("mid");
                String avatar = userInfo.getString("face");
                String sign = userInfo.getString("sign");
                userList.add(new UserInfo(uid, name, avatar, sign, 0, 0, 0, true, "", 0, "", userInfo.optLong("mtime", 0), 0));
            }
            return 0;
        }
    }

    public static List<FollowTag> getFollowTags() throws IOException, JSONException {
        return parseFollowTags(NetWorkUtil.getJson(RELATION_URL + "/tags"));
    }

    private static List<FollowTag> parseFollowTags(JSONObject callback) throws JSONException {
        requireSuccess(callback);
        JSONArray data = callback.getJSONArray("data");
        List<FollowTag> tagList = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject tag = data.getJSONObject(i);
            int tagid = tag.getInt("tagid");
            String name = tag.getString("name");
            int count = tag.getInt("count");
            tagList.add(new FollowTag(tagid, name, count));
        }
        return tagList;
    }

    private static void requireSuccess(JSONObject result) throws JSONException {
        int code = result.optInt("code", -1);
        if (code != 0) throw new JSONException(code + "：" + result.optString("message", "未知API错误"));
    }

    /** Keep each operation bound to the account that opened the editor. */
    public static final class GroupSession {
        private final long owner;
        private final String auth;
        private final String csrf;
        private final ArrayList<String> headers;

        public GroupSession(long owner) throws IOException {
            this.owner = owner;
            String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
            auth = NetWorkUtil.getInfoFromCookie("SESSDATA", cookie);
            csrf = NetWorkUtil.getInfoFromCookie("bili_jct", cookie);
            headers = new ArrayList<>(NetWorkUtil.webHeaders);
            headers.set(1, cookie);
            requireCurrent();
        }

        public boolean isCurrent() {
            Map<String, ?> preferences = SharedPreferencesUtil.getSharedPreferences().getAll();
            Object cookieValue = preferences.get(SharedPreferencesUtil.cookies);
            String current = cookieValue instanceof String ? (String) cookieValue : "";
            String cookieMid = NetWorkUtil.getInfoFromCookie("DedeUserID", current);
            return owner > 0 && Long.valueOf(owner).equals(preferences.get(SharedPreferencesUtil.mid))
                    && (cookieMid.isEmpty() || cookieMid.equals(Long.toString(owner)))
                    && !auth.isEmpty() && auth.equals(NetWorkUtil.getInfoFromCookie("SESSDATA", current))
                    && !csrf.isEmpty() && csrf.equals(NetWorkUtil.getInfoFromCookie("bili_jct", current));
        }

        private void requireCurrent() throws IOException {
            if (!isCurrent()) throw new IOException("登录信息不完整或账号已切换，请重新登录或重新操作");
        }

        public List<FollowTag> getTags() throws IOException, JSONException {
            requireCurrent();
            return parseFollowTags(NetWorkUtil.getJson(RELATION_URL + "/tags", headers));
        }

        public List<FollowTag> getUserTags(long fid) throws IOException, JSONException {
            requireCurrent();
            JSONObject result = NetWorkUtil.getJson(RELATION_URL + "/tag/user?fid=" + fid, headers);
            requireSuccess(result);
            List<FollowTag> tags = new ArrayList<>();
            JSONObject data = result.optJSONObject("data");
            if (data == null) {
                if (!result.isNull("data")) throw new JSONException("无法读取当前分组");
                return tags;
            }
            Iterator<String> keys = data.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                int tagId = Integer.parseInt(key);
                if (tagId > 0 || tagId == SPECIAL_FOLLOW_TAG)
                    tags.add(new FollowTag(tagId, data.getString(key), 0));
            }
            return tags;
        }

        public void createTag(String name) throws IOException, JSONException {
            submit("/tag/create", new NetWorkUtil.FormData().put("tag", name));
        }

        public void deleteTag(int tagId) throws IOException, JSONException {
            if (tagId <= 0) throw new IllegalArgumentException("只能删除自建分组");
            submit("/tag/del", new NetWorkUtil.FormData().put("tagid", tagId));
        }

        public void addUser(long fid, int tagId) throws IOException, JSONException {
            submit("/tags/addUsers", new NetWorkUtil.FormData().put("tagids", tagId).put("fids", fid));
        }

        public void moveUser(long fid, int source, int target) throws IOException, JSONException {
            submit("/tags/moveUsers", new NetWorkUtil.FormData()
                    .put("beforeTagids", source).put("afterTagids", target).put("fids", fid));
        }

        public boolean isSpecialFollow(long fid) throws IOException, JSONException {
            for (FollowTag tag : getUserTags(fid)) {
                if (tag.tagid == SPECIAL_FOLLOW_TAG) return true;
            }
            return false;
        }

        public void setSpecialFollow(long fid, boolean enabled) throws IOException, JSONException {
            List<FollowTag> membership = getUserTags(fid);
            boolean alreadySpecial = false;
            StringBuilder tagIds = new StringBuilder(Integer.toString(SPECIAL_FOLLOW_TAG));
            for (FollowTag tag : membership) {
                if (tag.tagid == SPECIAL_FOLLOW_TAG) alreadySpecial = true;
                else tagIds.append(',').append(tag.tagid);
            }
            if (alreadySpecial == enabled) return;
            if (enabled) {
                submit("/tags/addUsers", new NetWorkUtil.FormData().put("tagids", tagIds).put("fids", fid));
            } else {
                moveUser(fid, SPECIAL_FOLLOW_TAG, 0);
            }
        }

        private void submit(String path, NetWorkUtil.FormData form) throws IOException, JSONException {
            requireCurrent();
            try (Response response = NetWorkUtil.postOnce(RELATION_URL + path, form.put("csrf", csrf).toString(), headers)) {
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null) {
                    throw new IOException("未能确认分组操作结果（HTTP " + response.code() + "），请刷新后查看");
                }
                requireSuccess(new JSONObject(body.string()));
            }
        }
    }

    public static int getFollowTagUsers(int tagid, int page, List<UserInfo> userList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/relation/tag?tagid=" + tagid
                + "&pn=" + page + "&ps=" + FOLLOW_TAG_PAGE_SIZE;
        JSONObject callback = NetWorkUtil.getJson(url);
        if (callback.optInt("code", -1) != 0)
            throw new JSONException(callback.optInt("code", -1) + "：" + callback.optString("message", "未知API错误"));
        JSONArray data = callback.getJSONArray("data");
        if (data.length() == 0) return 1;
        else {
            for (int i = 0; i < data.length(); i++) {
                JSONObject userInfo = data.getJSONObject(i);
                String name = userInfo.getString("uname");
                long uid = userInfo.getLong("mid");
                String avatar = userInfo.getString("face");
                String sign = userInfo.optString("sign", "");
                userList.add(new UserInfo(uid, name, avatar, sign, 0, 0, 0, true, "", 0, "", 0));
            }
            return 0;
        }
    }
}
