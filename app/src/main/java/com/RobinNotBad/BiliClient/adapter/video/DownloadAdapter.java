package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;
import java.util.Locale;

//下载列表Adapter
//2024-11-24

public class DownloadAdapter extends RecyclerView.Adapter<DownloadAdapter.DownloadHolder> {

    Context context;
    public ArrayList<DownloadSection> downloadList;
    OnItemLongClickListener longClickListener;
    OnItemClickListener clickListener;

    public DownloadAdapter(Context context, ArrayList<DownloadSection> downloadList) {
        this.context = context;
        this.downloadList = downloadList;
    }

    public void setOnLongClickListener(OnItemLongClickListener listener) {
        this.longClickListener = listener;
    }

    public void setOnClickListener(OnItemClickListener listener) {
        this.clickListener = listener;
    }

    @NonNull
    @Override
    public DownloadHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(this.context).inflate(R.layout.cell_video_local, parent, false);
        return new DownloadHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull DownloadHolder holder, int position) {
        if (downloadList == null || downloadList.isEmpty()) {
            holder.show(null, context);
            holder.showProgress(null, -1);
            holder.itemView.setOnClickListener(null);
            holder.itemView.setOnLongClickListener(null);
            return;
        }

        DownloadSection section = downloadList.get(position);
        holder.show(section, context);

        if (section.state.equals("downloading") && DownloadService.isCurrent(section.id)) {
            holder.showProgress(DownloadService.state, DownloadService.percent);
        } else {
            holder.showProgress(null, -1);
        }

        holder.itemView.setOnClickListener(view -> {
            if (clickListener != null) {
                clickListener.onItemClick(position);
            }
        });

        holder.itemView.setOnLongClickListener(view -> {
            if (longClickListener != null) {
                longClickListener.onItemLongClick(position);
                return true;
            }
            return false;
        });
    }

    @Override
    public int getItemCount() {
        return downloadList != null && !downloadList.isEmpty() ? downloadList.size() : 1;
    }

    public static class DownloadHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;
        final ImageView cover;
        final View progress;

        public DownloadHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text_title);
            cover = itemView.findViewById(R.id.img_cover);
            progress = itemView.findViewById(R.id.progress);
            extra = itemView.findViewById(R.id.text_extra);
        }

        public void show(DownloadSection section, Context context) {
            if (section == null) {
                title.setText("没有下载中的项");
                extra.setText("点击下面继续下载喵？");
                cover.setImageResource(R.mipmap.placeholder);
                return;
            }
            title.setText(section.name_short);
            switch (section.state) {
                case "error":
                    extra.setText(section.interruptedBySubtitles()
                            ? "上次字幕下载中断 · 点击继续缓存"
                            : (section.lastError.isEmpty() ? "下载失败" : section.lastError) + " · 点击重试");
                    break;
                case "none":
                    extra.setText("等待下载 · 点击继续");
                    break;
                case "downloading":
                    if (DownloadService.isCurrent(section.id))
                        extra.setText("下载中 · 点击暂停");
                    else
                        extra.setText("下载中断 · 点击继续");
                    break;
                default:
                    extra.setText("未知状态？");
            }

            if (!section.url_cover.isEmpty())
                Glide.with(BiliTerminal.context).asDrawable().load(section.url_cover)
                        .transition(GlideUtil.getTransitionOptions())
                        .apply(RequestOptions.bitmapTransform(new RoundedCorners(ToolsUtil.dp2px(5))))
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .into(cover);
        }

        @SuppressLint({"SetTextI18n"})
        public void showProgress(String state, float percent) {
            if (state == null) {
                progress.setVisibility(View.GONE);
                return;
            }
            if (percent < 0) {
                progress.setVisibility(View.GONE);
                extra.setText(DownloadService.started ? state + " · 点击暂停" : state);
                return;
            }
            progress.setVisibility(View.VISIBLE);
            extra.setVisibility(View.VISIBLE);
            extra.setText(state + "：" + String.format(Locale.CHINA, "%.2f", percent * 100) + "%");
            int width = itemView.getMeasuredWidth();
            if (width > 0) {
                ViewGroup.LayoutParams layoutParams = progress.getLayoutParams();
                layoutParams.width = (int) (width * percent);
                progress.setLayoutParams(layoutParams);
            } else {
                progress.post(new Runnable() {
                    @Override
                    public void run() {
                        int measuredWidth = itemView.getMeasuredWidth();
                        if (measuredWidth > 0) {
                            ViewGroup.LayoutParams layoutParams = progress.getLayoutParams();
                            layoutParams.width = (int) (measuredWidth * percent);
                            progress.setLayoutParams(layoutParams);
                        }
                    }
                });
            }
        }
    }
}
