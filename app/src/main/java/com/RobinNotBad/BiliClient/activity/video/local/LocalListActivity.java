package com.RobinNotBad.BiliClient.activity.video.local;

import android.os.Bundle;
import android.content.Intent;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.MainThread;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.player.CachedDanmaku;
import com.RobinNotBad.BiliClient.player.CachedPlaybackItem;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.ui.TerminalDialogStyle;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VideoStorageUtil;

import java.util.ArrayList;
import java.util.Locale;

public class LocalListActivity extends InstanceActivity {

    private SwipeRefreshLayout swipeRefreshLayout;
    private RecyclerView recyclerView;
    private final ArrayList<LocalVideo> allVideoList = new ArrayList<>(10);
    private final ArrayList<LocalVideo> videoList = new ArrayList<>(10);
    private LocalVideoAdapter adapter;
    private TextView emptyTip;
    private View searchPanel;
    private View searchButton;
    private EditText searchInput;
    private AlertDialog deleteDialog;
    private AlertDialog cacheActions;
    private boolean loading;
    private boolean deleting;
    private boolean updatingDanmaku;
    private boolean refreshRequested;
    private final Runnable cacheCompleted = this::refresh;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cache_videos);
        setMenuClick();

        recyclerView = findViewById(R.id.recyclerView);
        swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
        swipeRefreshLayout.setOnChildScrollUpCallback((layout, child) -> recyclerView.canScrollVertically(-1));
        swipeRefreshLayout.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int height = bottom - top;
            if (height > 0 && height != oldBottom - oldTop) {
                // SwipeRefreshLayout counts only half the finger travel toward this threshold.
                swipeRefreshLayout.setDistanceToTriggerSync(Math.min(MsgUtil.dp(this, 64), Math.max(1, height / 4)));
            }
        });
        swipeRefreshLayout.setOnRefreshListener(this::refresh);
        emptyTip = findViewById(R.id.emptyTip);
        setPageName("缓存");
        setupCacheControls();

        if (!FileUtil.checkStoragePermission()) FileUtil.requestStoragePermission(this);

        adapter = new LocalVideoAdapter(this, videoList);
        adapter.setOnLongClickListener(this::onVideoLongClick);
        recyclerView.setLayoutManager(getLayoutManager());
    }

    @Override
    protected void onStart() {
        super.onStart();
        DownloadService.addCacheCompletionListener(cacheCompleted);
        refresh();
    }

    @Override
    protected void onStop() {
        DownloadService.removeCacheCompletionListener(cacheCompleted);
        super.onStop();
    }

    @Override public void setRound() {
        super.setRound();
        if (!SharedPreferencesUtil.getBoolean("player_ui_round", false)) return;
        TextView title = findViewById(R.id.pageName);
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) title.getLayoutParams();
        params.addRule(RelativeLayout.BELOW, R.id.timeText);
        params.topMargin = 0;
        title.setLayoutParams(params);
    }

    private void setupCacheControls() {
        findViewById(R.id.cache_local_video).setOnClickListener(view -> {
            hideKeyboard();
            startActivity(new Intent(this, OpenLocalVideoActivity.class));
        });
        findViewById(R.id.cache_downloads).setOnClickListener(view -> {
            hideKeyboard();
            startActivity(new Intent(this, DownloadListActivity.class));
        });
        searchPanel = findViewById(R.id.cache_search_panel);
        searchButton = findViewById(R.id.cache_search_button);
        searchInput = findViewById(R.id.cache_search_field);
        searchButton.setOnClickListener(view -> showCacheSearch());
        findViewById(R.id.cache_search_close).setOnClickListener(view -> hideCacheSearch());
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { applyFilter(); }
            @Override public void afterTextChanged(Editable text) {}
        });
        searchInput.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard();
            return true;
        });
    }

    private void showCacheSearch() {
        if (allVideoList.isEmpty()) return;
        searchPanel.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
        searchInput.post(() -> {
            if (!searchInput.isShown() || !searchInput.hasFocus()) return;
            InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void hideCacheSearch() {
        hideKeyboard();
        searchPanel.setVisibility(View.GONE);
        searchInput.clearFocus();
        if (searchInput.length() > 0) searchInput.setText("");
    }

    private void hideKeyboard() {
        InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    }

    private void applyFilter() {
        videoList.clear();
        String needle = searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        for (LocalVideo video : allVideoList) {
            String title = video.title == null ? "" : video.title;
            if (needle.isEmpty() || title.toLowerCase(Locale.ROOT).contains(needle)) videoList.add(video);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        updateEmptyState();
    }

    private void updateEmptyState() {
        boolean hasCache = !allVideoList.isEmpty();
        searchButton.setVisibility(hasCache ? View.VISIBLE : View.GONE);
        if (!hasCache && searchPanel.getVisibility() == View.VISIBLE) hideCacheSearch();
        emptyTip.setText(hasCache ? R.string.cache_search_no_results : R.string.cache_empty);
        emptyTip.setVisibility(videoList.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void onVideoLongClick(int position) {
        if (loading || deleting || updatingDanmaku || (deleteDialog != null && deleteDialog.isShowing())
                || (cacheActions != null && cacheActions.isShowing())
                || position < 0 || position >= videoList.size()) return;
        LocalVideo selected = videoList.get(position);
        ArrayList<CachedPlaybackItem> parts = new ArrayList<>();
        for (CachedPlaybackItem item : selected.playbackItems) {
            if (!item.audioOnly) parts.add(item);
        }
        if (parts.isEmpty()) {
            showCacheDeletion(position);
            return;
        }
        hideKeyboard();
        cacheActions = new AlertDialog.Builder(this)
                .setTitle(selected.title)
                .setItems(new String[]{getString(R.string.cache_update_danmaku), getString(R.string.cache_select_to_delete)},
                        (dialog, choice) -> {
                            if (choice == 0) updateCachedDanmaku(parts);
                            else {
                                int index = videoList.indexOf(selected);
                                if (index >= 0) showCacheDeletion(index);
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        TerminalDialogStyle.prepare(cacheActions);
        cacheActions.show();
    }

    private void showCacheDeletion(int position) {
        ArrayList<LocalVideo> visible = new ArrayList<>(videoList);
        ArrayList<String> titles = new ArrayList<>(visible.size());
        for (LocalVideo video : visible) titles.add(video.title);
        hideKeyboard();
        deleteDialog = CacheDeleteDialog.show(this, titles, position, positions -> {
            deleting = true;
            swipeRefreshLayout.setEnabled(false);
            adapter.setPlaybackEnabled(false);
            swipeRefreshLayout.setRefreshing(true);
            CenterThreadPool.run(() -> {
                int count = 0;
                for (int index : positions) {
                    if (VideoStorageUtil.deleteCompletedCache(this, visible.get(index).folderLocator)) count++;
                }
                int removed = count;
                ArrayList<LocalVideo> scanned = scanCurrentStorage();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    showScannedVideos(scanned);
                    deleting = false;
                    adapter.setPlaybackEnabled(true);
                    swipeRefreshLayout.setEnabled(true);
                    finishRefresh();
                    MsgUtil.showMsg(removed == positions.size()
                            ? getString(R.string.cache_delete_success, removed)
                            : getString(R.string.cache_delete_result, removed, positions.size() - removed));
                });
            });
        });
    }

    private void updateCachedDanmaku(ArrayList<CachedPlaybackItem> parts) {
        if (updatingDanmaku || deleting || loading || isFinishing() || isDestroyed()) return;
        updatingDanmaku = true;
        adapter.setPlaybackEnabled(false);
        swipeRefreshLayout.setEnabled(false);
        swipeRefreshLayout.setRefreshing(true);
        MsgUtil.showMsg(getString(R.string.cache_updating_danmaku));
        CenterThreadPool.run(() -> {
            int updated = 0;
            int missingId = 0;
            for (CachedPlaybackItem part : parts) {
                try {
                    if (CachedDanmaku.update(this, part)) updated++;
                    else missingId++;
                } catch (Exception error) {
                    android.util.Log.w("cache-danmaku", "Update failed", error);
                }
            }
            int message = getDanmakuUpdateMessage(parts.size(), updated, missingId);
            String feedback = getString(message, updated, parts.size() - updated);
            ArrayList<LocalVideo> scanned = scanCurrentStorage();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                updatingDanmaku = false;
                showScannedVideos(scanned);
                adapter.setPlaybackEnabled(true);
                swipeRefreshLayout.setEnabled(true);
                finishRefresh();
                MsgUtil.showMsg(feedback);
            });
        });
    }

    private static int getDanmakuUpdateMessage(int total, int updated, int missingId) {
        if (updated == total) return R.string.cache_danmaku_updated;
        if (updated > 0) return R.string.cache_danmaku_partially_updated;
        if (missingId == total) return R.string.cache_danmaku_missing_id;
        return R.string.cache_danmaku_update_failed;
    }

    private ArrayList<LocalVideo> scanCurrentStorage() {
        ArrayList<LocalVideo> scanned = new ArrayList<>();
        try {
            VideoStorageUtil.Node root = VideoStorageUtil.currentRoot(this);
            VideoStorageUtil.ensureNoMedia(this, root);
            scan(root, scanned);
        } catch (Exception e) {
            runOnUiThread(() -> MsgUtil.showMsg("缓存目录不可访问，请重新授权"));
        }
        return scanned;
    }

    private void scan(VideoStorageUtil.Node folder, ArrayList<LocalVideo> scanned) {
        for (VideoStorageUtil.Node video : folder.listChildren()) {
            if (!video.isDirectory()) continue;
            LocalVideo localVideo = new LocalVideo();
            localVideo.title = video.getName();
            localVideo.folderLocator = video.getLocator();
            VideoStorageUtil.Node progressFile = video.find(".playback_progress");
            localVideo.progressFileLocator = progressFile == null ? "" : progressFile.getLocator();
            VideoStorageUtil.Node cover = video.find("cover.png");
            localVideo.cover = cover == null ? "" : cover.getUriString();
            localVideo.pageList = new ArrayList<>();
            localVideo.pageFolderLocators = new ArrayList<>();
            localVideo.danmakuFileList = new ArrayList<>();
            localVideo.videoFileList = new ArrayList<>();
            localVideo.subtitleFolderLocators = new ArrayList<>();
            localVideo.audioOnlyList = new ArrayList<>();
            localVideo.sizeList = new ArrayList<>();

            VideoStorageUtil.Node media = firstMedia(video);
            if (media != null) {
                if (video.find(".DOWNLOADING") != null) continue;
                localVideo.sizeList.add(media.length());
                localVideo.videoFileList.add(media.getUriString());
                localVideo.audioOnlyList.add("audio.m4a".equals(media.getName()));
                localVideo.pageFolderLocators.add(video.getLocator());
                addOptionalRefs(video, localVideo);
                localVideo.calcTotalSize();
                scanned.add(localVideo);
                continue;
            }

            for (VideoStorageUtil.Node page : video.listChildren()) {
                if (!page.isDirectory() || page.find(".DOWNLOADING") != null) continue;
                VideoStorageUtil.Node pageMedia = firstMedia(page);
                if (pageMedia == null) continue;
                localVideo.pageList.add(page.getName());
                localVideo.pageFolderLocators.add(page.getLocator());
                localVideo.sizeList.add(pageMedia.length());
                localVideo.videoFileList.add(pageMedia.getUriString());
                localVideo.audioOnlyList.add("audio.m4a".equals(pageMedia.getName()));
                addOptionalRefs(page, localVideo);
            }
            com.RobinNotBad.BiliClient.player.CachedPageOrder.sort(localVideo);
            localVideo.calcTotalSize();
            if (!localVideo.videoFileList.isEmpty()) scanned.add(localVideo);
        }
    }

    private static VideoStorageUtil.Node firstMedia(VideoStorageUtil.Node folder) {
        VideoStorageUtil.Node video = folder.find("video.mp4");
        return video != null ? video : folder.find("audio.m4a");
    }

    private static void addOptionalRefs(VideoStorageUtil.Node folder, LocalVideo localVideo) {
        VideoStorageUtil.Node danmaku = CachedDanmaku.find(folder);
        VideoStorageUtil.Node subtitles = folder.find("subtitles");
        localVideo.danmakuFileList.add(danmaku == null ? "" : danmaku.getUriString());
        localVideo.subtitleFolderLocators.add(subtitles == null ? "" : subtitles.getLocator());
        com.RobinNotBad.BiliClient.player.CachedPlaybackItem item = new com.RobinNotBad.BiliClient.player.CachedPlaybackItem();
        int index = localVideo.videoFileList.size() - 1;
        item.title = index < localVideo.pageList.size() ? localVideo.pageList.get(index) : localVideo.title;
        item.media = localVideo.videoFileList.get(index);
        item.cover = localVideo.cover;
        item.danmaku = localVideo.danmakuFileList.get(index);
        item.subtitles = localVideo.subtitleFolderLocators.get(index);
        item.folder = folder.getLocator();
        item.audioOnly = Boolean.TRUE.equals(localVideo.audioOnlyList.get(index));
        com.RobinNotBad.BiliClient.player.CachedCollectionMetadata.readInto(folder, item);
        localVideo.playbackItems.add(item);
    }

    @MainThread
    public void refresh() {
        if (adapter == null || isDestroyed() || isFinishing()) return;
        if (loading || deleting || updatingDanmaku) {
            refreshRequested = true;
            return;
        }
        refreshRequested = false;
        loading = true;
        swipeRefreshLayout.setRefreshing(true);
        CenterThreadPool.run(() -> {
            ArrayList<LocalVideo> scanned = scanCurrentStorage();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                loading = false;
                showScannedVideos(scanned);
                finishRefresh();
            });
        });
    }

    private void showScannedVideos(ArrayList<LocalVideo> scanned) {
        allVideoList.clear();
        allVideoList.addAll(scanned);
        if (recyclerView.getAdapter() == null) recyclerView.setAdapter(adapter);
        applyFilter();
    }

    private void finishRefresh() {
        if (refreshRequested) {
            refresh();
            return;
        }
        swipeRefreshLayout.setRefreshing(false);
    }

    @Override
    protected void onDestroy() {
        if (deleteDialog != null) deleteDialog.dismiss();
        if (cacheActions != null) cacheActions.dismiss();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (searchPanel.getVisibility() == View.VISIBLE) {
            hideCacheSearch();
            return;
        }
        super.onBackPressed();
    }
}
