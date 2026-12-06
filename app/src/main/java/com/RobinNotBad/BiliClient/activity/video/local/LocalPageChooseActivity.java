package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.video.PageChooseAdapter;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import java.util.ArrayList;

public class LocalPageChooseActivity extends BaseActivity {

    private AlertDialog deleteDialog;
    private boolean deleting;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        setTopbarBackAction(this::finish);
        TextView textView = findViewById(R.id.pageName);
        textView.setText("请选择分页");

        Intent intent = getIntent();
        ArrayList<String> pageList = intent.getStringArrayListExtra("pageList");
        ArrayList<String> videoFileList = intent.getStringArrayListExtra("videoFileList");
        ArrayList<String> danmakuFileList = intent.getStringArrayListExtra("danmakuFileList");
        ArrayList<String> subtitleFolderLocators = intent.getStringArrayListExtra("subtitleFolderLocators");
        ArrayList<String> pageFolderLocators = intent.getStringArrayListExtra("pageFolderLocators");
        @SuppressWarnings("unchecked")
        ArrayList<Boolean> audioOnlyList = (ArrayList<Boolean>) intent.getSerializableExtra("audioOnlyList");
        String folderLocator = intent.getStringExtra("folderLocator");

        PageChooseAdapter adapter = new PageChooseAdapter(this, pageList);
        adapter.setOnItemClickListener(position -> {
            if (deleting) return;
            if (!valid(position, pageList, videoFileList, danmakuFileList)) {
                MsgUtil.showMsg("分页数据已变更，请重新进入");
                return;
            }
            PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
            String mediaPath = videoFileList.get(position);
            playerData.videoUrl = mediaPath;
            playerData.danmakuUrl = danmakuFileList.get(position);
            playerData.title = pageList.get(position);
            playerData.cover = intent.getStringExtra("cover");
            try {
                Intent player = PlayerApi.jumpToPlayer(playerData);
                player.putExtra(com.RobinNotBad.BiliClient.player.CachedPlaybackSnapshot.TOKEN,
                        getIntent().getStringExtra(com.RobinNotBad.BiliClient.player.CachedPlaybackSnapshot.TOKEN));
                if (audioOnlyList != null && position < audioOnlyList.size()
                        && Boolean.TRUE.equals(audioOnlyList.get(position))) {
                    player.putExtra("audio_only", true);
                }
                if (subtitleFolderLocators != null && position < subtitleFolderLocators.size()) {
                    player.putExtra("local_subtitle_root", subtitleFolderLocators.get(position));
                }
                if (pageFolderLocators != null && position < pageFolderLocators.size()) {
                    player.putExtra("local_progress_folder", pageFolderLocators.get(position));
                }
                startActivity(player);
            } catch (ActivityNotFoundException e) {
                MsgUtil.showMsg("没有找到播放器，请检查是否安装");
            } catch (Exception e) {
                MsgUtil.err(e);
            }
        });

        adapter.setOnItemLongClickListener(position -> {
            if (deleting || (deleteDialog != null && deleteDialog.isShowing())
                    || !valid(position, pageList, videoFileList, danmakuFileList)) return;
            ArrayList<String> pages = new ArrayList<>(pageList);
            ArrayList<String> locators = pageFolderLocators == null
                    ? new ArrayList<>() : new ArrayList<>(pageFolderLocators);
            deleteDialog = CacheDeleteDialog.show(this, pages, position, positions -> {
                deleting = true;
                CenterThreadPool.run(() -> {
                    ArrayList<Integer> removed = new ArrayList<>();
                    for (int index : positions) {
                        if (index < locators.size() && valid(index, pages, videoFileList, danmakuFileList)
                                && VideoStorageUtil.deleteCompletedCache(this, locators.get(index))) {
                            removed.add(index);
                        }
                    }
                    if (removed.size() == pages.size()) deleteEmptyCollection(folderLocator);
                    runOnUiThread(() -> {
                        InstanceActivity instance = BiliTerminal.getInstanceActivityOnTop();
                        if (instance instanceof LocalListActivity) ((LocalListActivity) instance).refresh();
                        if (isDestroyed() || isFinishing()) return;
                        for (int i = removed.size() - 1; i >= 0; i--) {
                            int index = removed.get(i);
                            pageList.remove(index);
                            videoFileList.remove(index);
                            danmakuFileList.remove(index);
                            pageFolderLocators.remove(index);
                            if (subtitleFolderLocators != null && index < subtitleFolderLocators.size()) {
                                subtitleFolderLocators.remove(index);
                            }
                            if (audioOnlyList != null && index < audioOnlyList.size()) audioOnlyList.remove(index);
                        }
                        adapter.notifyDataSetChanged();
                        deleting = false;
                        MsgUtil.showMsg(removed.size() == positions.size()
                                ? getString(R.string.cache_delete_success, removed.size())
                                : getString(R.string.cache_delete_result, removed.size(), positions.size() - removed.size()));
                        if (pageList.isEmpty()) finish();
                    });
                });
            });
        });

        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);
    }

    private static boolean valid(int position, ArrayList<String> pages,
                                 ArrayList<String> videos, ArrayList<String> danmaku) {
        return pages != null && videos != null && danmaku != null && position >= 0
                && position < pages.size() && position < videos.size() && position < danmaku.size();
    }


    private void deleteEmptyCollection(String locator) {
        try {
            VideoStorageUtil.Node collection = VideoStorageUtil.fromLocator(this, locator);
            if (collection == null) return;
            for (VideoStorageUtil.Node child : collection.listChildren()) {
                // A new or incomplete part may exist outside the visible list.
                if (child.isDirectory()) return;
            }
            VideoStorageUtil.deleteCompletedCache(this, locator);
        } catch (java.io.IOException ignored) {
            // The selected parts are already gone. Leave the parent metadata in place.
        }
    }

    @Override
    protected void onDestroy() {
        if (deleteDialog != null) deleteDialog.dismiss();
        super.onDestroy();
    }
}
