package com.RobinNotBad.BiliClient.activity.video.local;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.adapter.QualityChooseAdapter;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class OpenLocalVideoActivity extends BaseActivity {
    private static final int SELECT_VIDEO = 1;
    private static final int READ_STORAGE = 2;
    private static final String DIRECTORY = "directory";
    private static final List<String> EXTRA_VIDEO_EXTENSIONS = Arrays.asList("mkv", "flv", "ts", "m4v", "rmvb");

    private final File storageRoot = Environment.getExternalStorageDirectory();
    private RecyclerView recyclerView;
    private SwipeRefreshLayout refresh;
    private TextView location;
    private TextView status;
    private View statusPanel;
    private View grantAccess;
    private View up;
    private FileAdapter adapter;
    private File directory;
    private int directoryLoad;
    private boolean opening;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_open_local_video);
        setPageName(getString(R.string.local_video_open));
        setTopbarBackAction(this::goBack);
        recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(getLayoutManager());
        adapter = new FileAdapter();
        recyclerView.setAdapter(adapter);
        refresh = findViewById(R.id.swipeRefreshLayout);
        refresh.setOnRefreshListener(() -> showDirectory(directory));
        up = findViewById(R.id.local_video_up);
        up.setOnClickListener(view -> goBack());
        location = findViewById(R.id.local_video_location);
        status = findViewById(R.id.emptyTip);
        statusPanel = findViewById(R.id.local_video_status);
        grantAccess = findViewById(R.id.local_video_grant);
        grantAccess.setOnClickListener(view -> requestStorageAccess());
        View otherLocations = findViewById(R.id.local_video_other_locations);
        boolean hasPicker = (Build.VERSION.SDK_INT >= 19
                && pickerIntent(Intent.ACTION_OPEN_DOCUMENT).resolveActivity(getPackageManager()) != null)
                || pickerIntent(Intent.ACTION_GET_CONTENT).resolveActivity(getPackageManager()) != null;
        otherLocations.setVisibility(hasPicker ? View.VISIBLE : View.GONE);
        otherLocations.setOnClickListener(view -> {
            if (opening) return;
            if (Build.VERSION.SDK_INT >= 19 && openPicker(Intent.ACTION_OPEN_DOCUMENT)) return;
            if (!openPicker(Intent.ACTION_GET_CONTENT)) {
                MsgUtil.showMsg(getString(R.string.local_video_no_picker));
            }
        });

        String path = savedInstanceState == null ? null : savedInstanceState.getString(DIRECTORY);
        directory = path != null && path.startsWith(storageRoot.getAbsolutePath() + File.separator)
                ? new File(path) : storageRoot;
        if (hasStorageAccess()) {
            showDirectory(directory);
        } else {
            showStatus(R.string.local_video_read_permission, true);
            if (savedInstanceState == null) requestStorageAccess();
        }
    }

    private Intent pickerIntent(String action) {
        return new Intent(action).setType("video/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
    }

    private boolean openPicker(String action) {
        try {
            startActivityForResult(pickerIntent(action), SELECT_VIDEO);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    private boolean hasStorageAccess() {
        return Build.VERSION.SDK_INT < 23 || ContextCompat.checkSelfPermission(this,
                Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorageAccess() {
        if (!hasStorageAccess()) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, READ_STORAGE);
        } else {
            showDirectory(directory);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != READ_STORAGE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            showDirectory(directory);
        } else {
            showStatus(R.string.local_video_read_permission, true);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SELECT_VIDEO || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            opening = true;
            CenterThreadPool.run(() -> {
                String title = getDisplayName(uri);
                runOnUiThread(() -> openPlayer(uri.toString(), title, uri));
            });
        } else if (ContentResolver.SCHEME_FILE.equals(uri.getScheme()) && uri.getPath() != null) {
            openFile(new File(uri.getPath()));
        } else {
            MsgUtil.showMsg(getString(R.string.local_video_invalid));
        }
    }

    private String getDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getColumnCount() > 0) {
                String name = cursor.getString(0);
                if (!TextUtils.isEmpty(name)) return name;
            }
        } catch (RuntimeException ignored) {
            // Some media providers do not expose file names.
        }
        return getString(R.string.local_video_open);
    }

    private void showDirectory(File selected) {
        directory = selected;
        int load = ++directoryLoad;
        boolean root = storageRoot.equals(selected);
        String rootLabel = getString(R.string.local_video_storage);
        String relative = selected.getAbsolutePath().substring(storageRoot.getAbsolutePath().length());
        location.setText(rootLabel + relative);
        up.setVisibility(root ? View.GONE : View.VISIBLE);
        adapter.setFiles(Collections.emptyList());
        if (!hasStorageAccess()) {
            showStatus(R.string.local_video_read_permission, true);
            return;
        }
        statusPanel.setVisibility(View.GONE);
        refresh.setRefreshing(true);
        CenterThreadPool.run(() -> {
            File[] entries;
            try {
                entries = selected.listFiles(file -> file.canRead()
                        && (file.isDirectory() || isVideoFile(file)));
            } catch (SecurityException ignored) {
                entries = null;
            }
            if (entries != null) {
                Arrays.sort(entries, (left, right) -> {
                    if (left.isDirectory() != right.isDirectory()) return left.isDirectory() ? -1 : 1;
                    return left.getName().compareToIgnoreCase(right.getName());
                });
            }
            File[] files = entries;
            runOnUiThread(() -> showFiles(load, files));
        });
    }

    private void showFiles(int load, File[] files) {
        if (isFinishing() || isDestroyed() || load != directoryLoad) return;
        if (files == null || files.length == 0) {
            showStatus(files == null ? R.string.local_video_unreadable : R.string.local_video_empty, false);
            return;
        }
        refresh.setRefreshing(false);
        adapter.setFiles(Arrays.asList(files));
        recyclerView.scrollToPosition(0);
    }

    private void showStatus(int message, boolean requestPermission) {
        refresh.setRefreshing(false);
        status.setText(message);
        statusPanel.setVisibility(View.VISIBLE);
        grantAccess.setVisibility(requestPermission ? View.VISIBLE : View.GONE);
    }

    private void goBack() {
        File parent = directory.getParentFile();
        if (storageRoot.equals(directory) || parent == null) finish();
        else showDirectory(parent);
    }

    @Override public void onBackPressed() {
        if (!SharedPreferencesUtil.getBoolean("back_disable", false)) goBack();
    }

    private static boolean isVideoFile(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (!file.isFile() || dot < 0) return false;
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return (mime != null && mime.startsWith("video/"))
                || EXTRA_VIDEO_EXTENSIONS.contains(extension);
    }

    private void openFile(File file) {
        if (!file.isAbsolute() || !file.isFile() || !file.canRead()) {
            MsgUtil.showMsg(getString(R.string.local_video_unreadable));
            return;
        }
        openPlayer(file.getAbsolutePath(), file.getName(), null);
    }

    private void openPlayer(String source, String title, Uri contentUri) {
        opening = false;
        if (isFinishing() || isDestroyed()) return;
        Intent play = new Intent(this, PlayerActivity.class).putExtra("url", source).putExtra("title", title);
        if (contentUri != null) play.setData(contentUri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(play);
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (directory != null) outState.putString(DIRECTORY, directory.getAbsolutePath());
    }

    private final class FileAdapter extends RecyclerView.Adapter<QualityChooseAdapter.Holder> {
        private List<File> files = Collections.emptyList();

        @NonNull @Override public QualityChooseAdapter.Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View row = LayoutInflater.from(OpenLocalVideoActivity.this).inflate(R.layout.cell_choose, parent, false);
            QualityChooseAdapter.Holder holder = new QualityChooseAdapter.Holder(row);
            holder.folder_name.setCompoundDrawablePadding(MsgUtil.dp(OpenLocalVideoActivity.this, 8));
            holder.folder_name.setMinHeight(MsgUtil.dp(OpenLocalVideoActivity.this, 30));
            holder.folder_name.setGravity(Gravity.CENTER_VERTICAL);
            holder.folder_name.setMaxLines(2);
            holder.folder_name.setEllipsize(TextUtils.TruncateAt.END);
            return holder;
        }

        @Override public void onBindViewHolder(@NonNull QualityChooseAdapter.Holder holder, int position) {
            File file = files.get(position);
            holder.folder_name.setText(file.getName());
            Drawable icon = AppCompatResources.getDrawable(OpenLocalVideoActivity.this,
                    file.isDirectory() ? R.drawable.icon_folder : R.drawable.icon_play_16);
            if (icon != null) {
                int size = MsgUtil.dp(OpenLocalVideoActivity.this, 20);
                icon.setBounds(0, 0, size, size);
            }
            holder.folder_name.setCompoundDrawables(icon, null, null, null);
            holder.itemView.setOnClickListener(view -> {
                if (opening || holder.getAdapterPosition() == RecyclerView.NO_POSITION) return;
                if (file.isDirectory()) showDirectory(file);
                else openFile(file);
            });
        }

        @Override public int getItemCount() { return files.size(); }

        void setFiles(List<File> files) {
            this.files = files;
            notifyDataSetChanged();
        }
    }
}
