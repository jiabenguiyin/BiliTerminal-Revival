package com.RobinNotBad.BiliClient.adapter.favorite;

import android.app.Activity;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;

//选择收藏夹
//2023-08-28

public class FolderChooseAdapter extends RecyclerView.Adapter<FolderChooseAdapter.FolderHolder> {

    final Context context;
    final ArrayList<String> folderList;
    final ArrayList<Boolean> chooseState;
    final ArrayList<Boolean> initialState;
    final ArrayList<Long> fidList;
    final long aid;
    private final Runnable onSaveFinished;
    private boolean saving;

    public FolderChooseAdapter(Context context, ArrayList<String> folderList, ArrayList<Long> fidList,
                               ArrayList<Boolean> chooseState, long aid, Runnable onSaveFinished) {
        this.context = context;
        this.folderList = folderList;
        this.fidList = fidList;
        this.chooseState = chooseState;
        this.initialState = new ArrayList<>(chooseState);
        this.aid = aid;
        this.onSaveFinished = onSaveFinished;
    }

    @NonNull
    @Override
    public FolderHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(this.context).inflate(R.layout.cell_choose, parent, false);
        return new FolderHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FolderHolder holder, int position) {
        if (position < 0 || position >= folderList.size())
            return;
        if (position >= chooseState.size() || position >= fidList.size())
            return;

        MaterialCardView cardView = (MaterialCardView) holder.itemView;

        holder.folder_name.setText(folderList.get(position));
        setCardView(cardView, chooseState.get(position));

        holder.itemView.setOnClickListener(view -> {
            int clickedPosition = holder.getAdapterPosition();
            if (saving || clickedPosition < 0 || clickedPosition >= chooseState.size()
                    || clickedPosition >= fidList.size()) return;
            Activity activity = (Activity) context;
            if (activity.isFinishing()) return;
            saving = true;
            long fid = fidList.get(clickedPosition);
            boolean adding = !chooseState.get(clickedPosition);
            cardView.setStrokeColor(context.getResources().getColor(R.color.low_pink));
            cardView.setStrokeWidth(ToolsUtil.dp2px(1f));
            CenterThreadPool.run(() -> {
                String error = null;
                String failure = adding ? "添加收藏失败" : "取消收藏失败";
                try {
                    int result = adding ? FavoriteApi.addFavorite(aid, fid) : FavoriteApi.deleteFavorite(aid, fid);
                    if (result != 0) error = failure + "（" + result + "）";
                } catch (IOException | JSONException e) {
                    error = failure + "，请重试";
                }
                String message = error;
                activity.runOnUiThread(() -> {
                    saving = false;
                    if (message == null) chooseState.set(clickedPosition, adding);
                    notifyItemChanged(clickedPosition);
                    if (activity.isFinishing()) return;
                    if (message != null) MsgUtil.showMsg(message);
                    if (message == null && adding && SharedPreferencesUtil.getBoolean("fav_single", false))
                        activity.finish();
                    onSaveFinished.run();
                });
            });
        });

    }

    @Override
    public int getItemCount() {
        return folderList != null ? folderList.size() : 0;
    }

    public static class FolderHolder extends RecyclerView.ViewHolder {
        final TextView folder_name;

        public FolderHolder(@NonNull View itemView) {
            super(itemView);
            folder_name = itemView.findViewById(R.id.text);
        }
    }

    private void setCardView(MaterialCardView cardView, boolean bool) {
        if (bool) {
            cardView.setStrokeColor(context.getResources().getColor(R.color.pink));
            cardView.setStrokeWidth(ToolsUtil.dp2px(1));
        } else {
            cardView.setStrokeColor(context.getResources().getColor(R.color.gray));
            cardView.setStrokeWidth(ToolsUtil.dp2px(0.1f));
        }
    }

    public boolean isSaving() { return saving; }

    public boolean hasChanges() { return !initialState.equals(chooseState); }

    public boolean wasFavorite() { return initialState.contains(true); }

    public boolean isFavorite() { return chooseState.contains(true); }
}
