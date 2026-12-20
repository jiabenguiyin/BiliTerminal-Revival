package com.RobinNotBad.BiliClient.activity.video;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.AppRecommendApi;
import com.RobinNotBad.BiliClient.api.RecommendApi;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.TerminalDialogStyle;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.DiagnosticLogManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

//推荐页面
//2023-07-13

public class RecommendActivity extends RefreshMainActivity {

    private List<VideoCard> videoCardList;
    private VideoCardAdapter videoCardAdapter;
    private boolean firstRefresh = true;
    private int nextWebFreshIndex;
    private int refreshGeneration;
    private int requestSequence;
    private int inFlightRequestId;
    private long feedAccount;
    private TextView emptyTip;
    private AlertDialog feedbackDialog;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setMenuClick();
        Log.e("debug", "进入推荐页");

        setOnRefreshListener(this::refreshRecommend);
        setOnLoadMoreListener(page -> addRecommend());
        emptyTip = findViewById(R.id.emptyTip);

        setPageName("推荐");

        recyclerView.setHasFixedSize(true);

        TutorialHelper.showTutorialList(this, R.array.tutorial_recommend, 0);

        refreshRecommend();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (feedAccount != currentAccount()) refreshRecommend();
    }

    @SuppressLint("NotifyDataSetChanged")
    private void refreshRecommend() {
        Log.e("debug", "刷新");
        refreshGeneration++;
        feedAccount = currentAccount();
        emptyTip.setVisibility(View.GONE);
        inFlightRequestId = 0;
        if (firstRefresh) {
            videoCardList = new ArrayList<>();
        } else {
            int last = videoCardList.size();
            videoCardList.clear();
            if (last > 0) videoCardAdapter.notifyItemRangeRemoved(0, last);
        }

        nextWebFreshIndex = 0;
        bottom = false;
        AppRecommendApi.resetPaging(firstRefresh);

        addRecommend();
    }

    private void addRecommend() {
        addRecommend(2);
    }

    private void addRecommend(int remainingFilteredPages) {
        if (inFlightRequestId != 0) return;
        final int generation = refreshGeneration;
        final int requestId = ++requestSequence;
        final int webFreshIndex = nextWebFreshIndex;
        inFlightRequestId = requestId;
        Log.e("debug", "加载下一页");
        CenterThreadPool.run(() -> {
            try {
                boolean appMode = SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.APP_RECOMMEND_EXPERIMENT, false);
                boolean hasAppAccessKey = appMode && AppRecommendApi.hasAccessKey();
                long appPageIndex = appMode ? AppRecommendApi.reservePageIndex() : 0L;
                recordAppLoader("start", appMode, hasAppAccessKey, 0, false);
                RecommendationFeedLoader.Result feed = RecommendationFeedLoader.load(
                        appMode,
                        hasAppAccessKey,
                        AppRecommendApi::getRecommend,
                        AppRecommendApi::getPublicRecommend,
                        cards -> RecommendApi.getRecommend(cards, webFreshIndex),
                        appPageIndex,
                        this::recordAppFallback);
                final List<VideoCard> list = feed.cards;
                boolean usedWeb = feed.usedWeb;
                final boolean didUseWeb = usedWeb;
                recordAppLoader("result", appMode, hasAppAccessKey, list.size(), usedWeb);
                runOnUiThread(() -> {
                    if (requestId == inFlightRequestId) inFlightRequestId = 0;
                    if (generation != refreshGeneration || isFinishing() || isDestroyed()
                            || feedAccount != currentAccount()) return;
                    if (didUseWeb) nextWebFreshIndex = Math.max(nextWebFreshIndex, webFreshIndex + 1);
                    setRefreshing(false);
                    if (list.isEmpty()) {
                        loadFail(new IOException("推荐接口返回空列表"));
                        return;
                    }
                    Set<String> hidden = hiddenRecommendations(feedAccount);
                    List<VideoCard> newCards = filterAlreadyLoaded(list, hidden);
                    if (newCards.isEmpty()) {
                        if (remainingFilteredPages > 0 && !hidden.isEmpty()) {
                            setRefreshing(true);
                            addRecommend(remainingFilteredPages - 1);
                            return;
                        }
                        if (videoCardList.isEmpty()) {
                            emptyTip.setText(R.string.recommend_filtered_empty);
                            emptyTip.setVisibility(View.VISIBLE);
                        }
                        setBottom(true);
                        return;
                    }
                    int oldSize = videoCardList.size();
                    videoCardList.addAll(newCards);
                    recordAppLoader("ui_added", appMode, hasAppAccessKey,
                            newCards.size(), didUseWeb);
                    if (firstRefresh) {
                        firstRefresh = false;
                        videoCardAdapter = new VideoCardAdapter(this, videoCardList);
                        videoCardAdapter.setOnLongClickListener(this::showRecommendationActions);
                        setAdapter(videoCardAdapter);
                    } else {
                        videoCardAdapter.notifyItemRangeInserted(oldSize, newCards.size());
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (requestId == inFlightRequestId) inFlightRequestId = 0;
                    if (generation != refreshGeneration || isFinishing() || isDestroyed()
                            || feedAccount != currentAccount()) return;
                    setRefreshing(false);
                    loadFail(e);
                });
            }
        });
    }

    private List<VideoCard> filterAlreadyLoaded(List<VideoCard> candidates, Set<String> hidden) {
        Set<String> seen = new HashSet<>(hidden);
        for (VideoCard card : videoCardList) addIdentity(seen, card);

        List<VideoCard> newCards = new ArrayList<>();
        for (VideoCard card : candidates) {
            String bvidKey = card.bvid == null || card.bvid.isEmpty() ? "" : "b:" + card.bvid;
            String aidKey = card.aid > 0 ? "a:" + card.aid : "";
            if ((!bvidKey.isEmpty() && seen.contains(bvidKey))
                    || (!aidKey.isEmpty() && seen.contains(aidKey))) continue;
            if (!bvidKey.isEmpty()) seen.add(bvidKey);
            if (!aidKey.isEmpty()) seen.add(aidKey);
            newCards.add(card);
        }
        return newCards;
    }

    private void addIdentity(Set<String> identities, VideoCard card) {
        if (card.bvid != null && !card.bvid.isEmpty()) identities.add("b:" + card.bvid);
        if (card.aid > 0) identities.add("a:" + card.aid);
    }

    private void showRecommendationActions(int position) {
        if (position < 0 || position >= videoCardList.size() || feedAccount != currentAccount()
                || (feedbackDialog != null && feedbackDialog.isShowing())) return;
        VideoCard card = videoCardList.get(position);
        Set<String> identities = new HashSet<>();
        addIdentity(identities, card);
        if (identities.isEmpty()) return;
        long account = feedAccount;
        int generation = refreshGeneration;
        feedbackDialog = new AlertDialog.Builder(this)
                .setTitle(card.title)
                .setItems(new String[]{getString(R.string.recommend_not_interested)},
                        (dialog, which) -> hideRecommendation(card, identities, account, generation))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        TerminalDialogStyle.prepare(feedbackDialog);
        feedbackDialog.show();
    }

    private void hideRecommendation(VideoCard card, Set<String> identities, long account, int generation) {
        if (currentAccount() != account || generation != refreshGeneration) return;
        int position = videoCardList.indexOf(card);
        if (position < 0) return;
        Set<String> hidden = new HashSet<>(hiddenRecommendations(account));
        hidden.addAll(identities);
        saveHiddenRecommendations(account, hidden);
        videoCardList.remove(position);
        videoCardAdapter.notifyItemRemoved(position);
        if (videoCardList.isEmpty()) {
            setBottom(false);
            setRefreshing(true);
            addRecommend();
        }

        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)) {
            Snackbar.make(recyclerView, R.string.recommend_hidden, Snackbar.LENGTH_LONG)
                    .setAction(R.string.recommend_undo, v -> undoHide(card, identities, account, generation, position))
                    .show();
        } else {
            MsgUtil.showMsg(getString(R.string.recommend_hidden));
        }
    }

    private void undoHide(VideoCard card, Set<String> identities, long account, int generation, int position) {
        if (currentAccount() != account || isFinishing() || isDestroyed()) return;
        Set<String> hidden = new HashSet<>(hiddenRecommendations(account));
        if (!hidden.removeAll(identities)) return;
        saveHiddenRecommendations(account, hidden);
        if (generation == refreshGeneration && !filterAlreadyLoaded(Collections.singletonList(card), hidden).isEmpty()) {
            int insertAt = Math.min(position, videoCardList.size());
            videoCardList.add(insertAt, card);
            videoCardAdapter.notifyItemInserted(insertAt);
            emptyTip.setVisibility(View.GONE);
        }
    }

    private static long currentAccount() {
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    private static Set<String> hiddenRecommendations(long account) {
        return SharedPreferencesUtil.getSharedPreferences().getStringSet(
                SharedPreferencesUtil.RECOMMEND_HIDDEN_PREFIX + account, Collections.emptySet());
    }

    private static void saveHiddenRecommendations(long account, Set<String> identities) {
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putStringSet(SharedPreferencesUtil.RECOMMEND_HIDDEN_PREFIX + account, identities).apply();
    }

    @Override protected void onDestroy() {
        if (feedbackDialog != null) feedbackDialog.dismiss();
        super.onDestroy();
    }

    private void recordAppFallback(String reason, Exception error) {
        JSONObject details = new JSONObject();
        try {
            details.put("reason", reason);
            if (error != null) details.put("error_type", error.getClass().getSimpleName());
        } catch (JSONException ignored) {
        }
        DiagnosticLogManager.record("app_recommend_fallback", details);
    }

    private void recordAppLoader(String phase, boolean appMode, boolean hasAccessKey,
                                 int cardCount, boolean usedWeb) {
        JSONObject details = new JSONObject();
        try {
            details.put("phase", phase);
            details.put("app_mode", appMode);
            details.put("has_access_key", hasAccessKey);
            details.put("card_count", cardCount);
            details.put("used_web", usedWeb);
        } catch (JSONException ignored) {
        }
        DiagnosticLogManager.record("app_recommend_loader", details);
    }
}
