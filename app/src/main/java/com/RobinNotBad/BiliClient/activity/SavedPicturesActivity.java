package com.RobinNotBad.BiliClient.activity;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SavedPictureFiles;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.bumptech.glide.signature.ObjectKey;

import java.io.File;
import java.util.Collections;
import java.util.List;

public final class SavedPicturesActivity extends RefreshListActivity {
    private static final int READ_PICTURES = 1;
    private final PictureAdapter adapter = new PictureAdapter();
    private RequestManager thumbnails;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        thumbnails = Glide.with(this);
        setPageName(getString(R.string.saved_pictures));
        boolean round = SharedPreferencesUtil.getBoolean("player_ui_round", false);
        int sidePadding = round ? window_width / 8 : MsgUtil.dp(this, 8);
        recyclerView.setPadding(sidePadding, MsgUtil.dp(this, 2), sidePadding, round ? sidePadding : 0);
        recyclerView.setClipToPadding(false);
        int columns = Math.max(2, Math.min(5, (window_width - 2 * sidePadding) / MsgUtil.dp(this, 96)));
        recyclerView.setLayoutManager(new GridLayoutManager(this, columns));
        setAdapter(adapter);
        setOnRefreshListener(this::refreshPictures);
        emptyView.setOnClickListener(view -> {
            if (hasReadPermission()) refreshPictures();
            else ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, READ_PICTURES);
        });
        if (savedInstanceState == null && !hasReadPermission()) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, READ_PICTURES);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPictures();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == READ_PICTURES) refreshPictures();
    }

    private boolean hasReadPermission() {
        return Build.VERSION.SDK_INT < 23 || ContextCompat.checkSelfPermission(this,
                Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshPictures() {
        if (loading) return;
        if (!hasReadPermission()) {
            emptyView.setText(R.string.saved_pictures_allow_access);
            showEmptyView();
            setRefreshing(false);
            return;
        }
        loading = true;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            List<File> files;
            try {
                files = SavedPictureFiles.list();
            } catch (SecurityException error) {
                files = null;
            }
            List<File> scanned = files;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                loading = false;
                setRefreshing(false);
                adapter.setPictures(scanned == null ? Collections.emptyList() : scanned);
                if (adapter.getItemCount() == 0) {
                    emptyView.setText(scanned == null ? R.string.saved_pictures_unreadable : R.string.saved_pictures_empty);
                    showEmptyView();
                } else {
                    hideEmptyView();
                }
            });
        });
    }

    private final class PictureAdapter extends RecyclerView.Adapter<PictureHolder> {
        private List<File> pictures = Collections.emptyList();

        void setPictures(List<File> pictures) {
            this.pictures = pictures;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public PictureHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new PictureHolder((ImageView) LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.cell_saved_picture, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull PictureHolder holder, int position) {
            File picture = pictures.get(position);
            holder.image.setContentDescription(picture.getName());
            thumbnails.asBitmap().load(picture)
                    .signature(new ObjectKey(picture.lastModified()))
                    .placeholder(R.mipmap.placeholder).error(R.mipmap.placeholder)
                    .fitCenter().downsample(DownsampleStrategy.AT_MOST).into(holder.image);
            holder.image.setOnClickListener(view -> startActivity(ImageViewerActivity.savedPictureIntent(
                    SavedPicturesActivity.this, picture)));
        }

        @Override
        public void onViewRecycled(@NonNull PictureHolder holder) {
            thumbnails.clear(holder.image);
            holder.image.setOnClickListener(null);
        }

        @Override
        public int getItemCount() {
            return pictures.size();
        }
    }

    private static final class PictureHolder extends RecyclerView.ViewHolder {
        final ImageView image;

        PictureHolder(ImageView image) {
            super(image);
            this.image = image;
        }
    }
}
