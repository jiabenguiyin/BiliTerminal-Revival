package com.RobinNotBad.BiliClient.activity.video.info;

import android.content.Intent;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.favorite.FolderChooseAdapter;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;

//添加收藏
//2023-08-28

public class AddFavoriteActivity extends RefreshListActivity {
    public static final int RESULT_ADDED = 1;
    public static final int RESULT_DELETED = -1;
    private FolderChooseAdapter adapter;
    private boolean finishAfterSaving;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setPageName("添加收藏");

        Intent intent = getIntent();
        long aid = intent.getLongExtra("aid", 0);

        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            MsgUtil.showMsg("还没有登录喵~");
            finish();
            return;
        }

        CenterThreadPool.run(() -> {
            try {
                ArrayList<String> folderList = new ArrayList<>();
                ArrayList<Long> fidList = new ArrayList<>();
                ArrayList<Boolean> stateList = new ArrayList<>();
                FavoriteApi.getFavoriteState(aid, folderList, fidList, stateList);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    adapter = new FolderChooseAdapter(this, folderList, fidList, stateList, aid, () -> {
                        if (finishAfterSaving) finish();
                    });
                    setAdapter(adapter);
                    setRefreshing(false);
                });
            } catch (Exception e) {
                loadFail(e);
            }
        });
    }

    @Override
    public void finish() {
        if (isFinishing()) return;
        if (adapter != null && adapter.isSaving()) {
            finishAfterSaving = true;
            return;
        }
        if (adapter != null && adapter.hasChanges()) {
            boolean favorite = adapter.isFavorite();
            setResult(favorite ? RESULT_ADDED : RESULT_DELETED);
            if (SharedPreferencesUtil.getBoolean("fav_notice", true)) {
                if (!favorite) MsgUtil.showMsg("删除成功");
                else MsgUtil.showMsg(adapter.wasFavorite() ? "更改成功" : "添加成功");
            }
        }
        super.finish();
    }
}
