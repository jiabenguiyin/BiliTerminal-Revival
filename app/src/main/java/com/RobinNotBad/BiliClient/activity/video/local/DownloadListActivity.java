package com.RobinNotBad.BiliClient.activity.video.local;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.RelativeLayout;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.SavedPicturesActivity;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.DownloadAdapter;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;
import com.google.android.material.button.MaterialButton;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Timer;
import java.util.TimerTask;

public class DownloadListActivity extends RefreshListActivity {
    public static WeakReference<DownloadListActivity> weakRef;
    DownloadAdapter adapter;
    Timer timer;
    boolean emptyTipShown;
    boolean firstRefresh = true;
    boolean created;
    ArrayList<DownloadSection> sections;
    private float lastPercent = -1;
    private String lastState = null;
    private long lastDownloadingId = -1;
    private int longClickPosition = -1;
    private long longClickTimestamp;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setPageName("下载列表");
        addSavedPicturesButton();
        setRefreshing(false);
        weakRef = new WeakReference<>(this);

        CenterThreadPool.run(() -> {
            created = true;
            refreshList(false);

            timer = new Timer();
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    if (adapter == null || !created || isDestroyed())
                        return;
                    DownloadSection active = DownloadService.section;
                    if (active == null) return;
                    float percent = DownloadService.percent;
                    String state = DownloadService.state;
                    if (lastDownloadingId == active.id && lastPercent == percent
                            && android.text.TextUtils.equals(lastState, state)) return;
                    lastDownloadingId = active.id;
                    lastPercent = percent;
                    lastState = state;
                    runOnUiThread(() -> {
                        if (isDestroyed() || !DownloadService.isCurrent(active.id)) return;
                        int pos = findDownloadingPosition(active.id);
                        if (pos >= 0) adapter.notifyItemChanged(pos);
                    });
                }
            }, 300, 500);
        });

    }

    private void addSavedPicturesButton() {
        MaterialButton pictures = new MaterialButton(this);
        pictures.setId(R.id.open_saved_pictures);
        pictures.setText(R.string.saved_pictures);
        pictures.setSingleLine();
        pictures.setOnClickListener(view -> startActivity(new Intent(this, SavedPicturesActivity.class)));
        RelativeLayout.LayoutParams buttonParams = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, MsgUtil.dp(this, 40));
        int margin = getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
        buttonParams.setMargins(margin, 0, margin, 0);
        buttonParams.addRule(RelativeLayout.BELOW, R.id.top);
        ((RelativeLayout) swipeRefreshLayout.getParent()).addView(pictures, buttonParams);
        for (View content : new View[]{swipeRefreshLayout, emptyView}) {
            RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) content.getLayoutParams();
            params.addRule(RelativeLayout.BELOW, pictures.getId());
            content.setLayoutParams(params);
        }
    }

    private int findDownloadingPosition(long id) {
        ArrayList<DownloadSection> items = adapter.downloadList;
        if (items == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id == id) {
                return i;
            }
        }
        return -1;
    }

    @SuppressLint("NotifyDataSetChanged")
    public void refreshList(boolean fromOutside) {
        if (this.isDestroyed() || !created)
            return;
        Log.d("debug", "刷新下载列表");

        sections = DownloadService.getAll();

        if (sections == null || sections.isEmpty()) {
            if (!emptyTipShown) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        MsgUtil.showMsg("下载列表为空");
                        showEmptyView();
                    }
                });
                emptyTipShown = true;
            }
        } else {
            for (DownloadSection s : sections) {
                Log.d("debug-download", s.name_short);
            }

            if (emptyTipShown) {
                emptyTipShown = false;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        hideEmptyView();
                    }
                });
            }

            if (firstRefresh) {
                adapter = new DownloadAdapter(DownloadListActivity.this, sections);
                adapter.setOnClickListener(new OnItemClickListener() {
                    @Override
                    public void onItemClick(int position) {
                        CenterThreadPool.run(new Runnable() {
                            @Override
                            public void run() {
                                Log.d("debug-download", "click:" + position);
                                if (sections == null || position < 0 || position >= sections.size())
                                    return;

                                DownloadSection section = sections.get(position);
                                if (section.state.equals("downloading")) {
                                    if (DownloadService.isCurrent(section.id)) {
                                        DownloadService.pause();
                                    } else {
                                        DownloadService.retry(section.id);
                                    }
                                    return;
                                }
                                DownloadService.retry(section.id);
                            }
                        });
                    }
                });

                adapter.setOnLongClickListener(new OnItemLongClickListener() {
                    @Override
                    public void onItemLongClick(int position) {
                        CenterThreadPool.run(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    if (sections == null || position < 0 || position >= sections.size())
                                        return;

                                    final DownloadSection delete = sections.get(position);
                                    if (delete == null)
                                        return;

                                    long timestamp = System.currentTimeMillis();
                                    if (longClickPosition != position || timestamp - longClickTimestamp > 4000) {
                                        longClickPosition = position;
                                        longClickTimestamp = timestamp;
                                        MsgUtil.showMsg("再次长按删除任务");
                                        return;
                                    }
                                    longClickPosition = -1;

                                    if (DownloadService.isCurrent(delete.id)) {
                                        DownloadService.stopForDelete(delete.id);
                                        MsgUtil.showMsg("正在停止并删除任务");
                                        return;
                                    }

                                    VideoStorageUtil.Node folder = delete.getStoragePath(DownloadListActivity.this, false);
                                    if (folder != null) folder.deleteRecursive();

                                    DownloadService.deleteSection(delete.id);

                                    refreshList(false);
                                    MsgUtil.showMsg("删除成功");
                                } catch (Exception e) {
                                    MsgUtil.err(e);
                                }
                            }
                        });
                    }
                });

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setAdapter(adapter);
                    }
                });
                firstRefresh = false;
            } else {
                adapter.downloadList = sections;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        adapter.notifyDataSetChanged();
                    }
                });
                Log.d("debug-adapter", String.valueOf(adapter.getItemCount()));
            }
        }

    }

    @Override
    protected void onDestroy() {
        if (timer != null)
            timer.cancel();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        weakRef = null;
        super.onDestroy();
    }
}
