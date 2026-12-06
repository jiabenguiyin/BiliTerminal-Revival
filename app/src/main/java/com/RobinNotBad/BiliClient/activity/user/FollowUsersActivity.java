package com.RobinNotBad.BiliClient.activity.user;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.user.FollowGroupAdapter;
import com.RobinNotBad.BiliClient.adapter.user.UserListAdapter;
import com.RobinNotBad.BiliClient.api.FollowApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.event.FollowGroupsChangedEvent;
import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.model.FollowTag;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.ui.TerminalDialogStyle;
import com.RobinNotBad.BiliClient.ui.UserRelationActions;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;

//关注列表
//2023-07-22
//2024-05-01

public class FollowUsersActivity extends RefreshListActivity {
    private AlertDialog cancelFollowDialog;
    private AlertDialog groupEditDialog;
    private boolean groupRequestRunning;
    private View createGroupButton;

    private long mid;
    private ArrayList<UserInfo> userList;
    private UserListAdapter adapter;
    private int mode;
    private boolean groupMode;
    private EditText searchInput;
    private String searchKeyword = "";
    private volatile int listGeneration;
    private final Set<Integer> loadingGroups = new HashSet<>();

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mode = getIntent().getIntExtra("mode", 0);
        mid = getIntent().getLongExtra("mid", -1);

        if (mode < 0 || mode > 1 || mid == -1) {
            finish();
            return;
        }

        groupMode = canCancelFollow()
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLLOW_GROUP_MODE, false);

        if (mode == 0) setupFollowingSearch();

        recyclerView.setHasFixedSize(true);

        userList = new ArrayList<>();
        setOnRefreshListener(this::reloadList);
        setOnLoadMoreListener(this::continueLoading);

        reloadList();
    }

    @Override protected boolean eventBusEnabled() {
        return true;
    }

    @Override
    @Subscribe(threadMode = ThreadMode.MAIN, sticky = true)
    public void onEvent(SnackEvent event) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, true)) super.onEvent(event);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onFollowGroupsChanged(FollowGroupsChangedEvent event) {
        if (event.accountMid == mid && !isFinishing() && isShowingGroups()) reloadList();
    }

    @Override public void setRound() {
        super.setRound();
        if (mode != 0 || !SharedPreferencesUtil.getBoolean("player_ui_round", false)) return;
        TextView title = findViewById(R.id.pageName);
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) title.getLayoutParams();
        params.addRule(RelativeLayout.BELOW, R.id.timeText);
        params.topMargin = MsgUtil.dp(this, 1);
        title.setLayoutParams(params);
    }

    private void setupFollowingSearch() {
        RelativeLayout root = (RelativeLayout) swipeRefreshLayout.getParent();
        View controls = LayoutInflater.from(this).inflate(R.layout.view_follow_list_controls, root, false);
        RelativeLayout.LayoutParams barParams = new RelativeLayout.LayoutParams(-1, -2);
        barParams.addRule(RelativeLayout.BELOW, R.id.top);
        root.addView(controls, barParams);
        RelativeLayout.LayoutParams listParams = (RelativeLayout.LayoutParams) swipeRefreshLayout.getLayoutParams();
        listParams.addRule(RelativeLayout.BELOW, R.id.follow_list_controls);
        swipeRefreshLayout.setLayoutParams(listParams);
        RelativeLayout.LayoutParams emptyParams = (RelativeLayout.LayoutParams) emptyView.getLayoutParams();
        emptyParams.addRule(RelativeLayout.BELOW, R.id.follow_list_controls);
        emptyView.setLayoutParams(emptyParams);

        View bar = controls.findViewById(R.id.library_search_bar);
        createGroupButton = controls.findViewById(R.id.follow_create_group);
        createGroupButton.setOnClickListener(v -> {
            FollowApi.GroupSession session = captureGroupSession();
            if (session != null) showCreateGroup(session, null);
        });
        searchInput = bar.findViewById(R.id.library_keyword);
        searchInput.setHint(R.string.follow_search_hint);
        View clear = bar.findViewById(R.id.library_clear);
        clear.setVisibility(View.GONE);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        clear.setOnClickListener(v -> {
            searchInput.setText("");
            submitSearch();
        });
        View search = bar.findViewById(R.id.library_search);
        search.setBackgroundResource(R.drawable.background_button_compat);
        search.setOnClickListener(v -> submitSearch());
        searchInput.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || (event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_UP)) {
                submitSearch();
                return true;
            }
            return false;
        });
        if (canCancelFollow()) {
            ImageButton groups = bar.findViewById(R.id.library_sort);
            groups.setId(R.id.follow_group_toggle);
            groups.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int iconInset = MsgUtil.dp(this, 10);
            groups.setPadding(iconInset, groups.getPaddingTop(), iconInset, groups.getPaddingBottom());
            groups.setBackgroundResource(R.drawable.background_button_compat);
            groups.setImageResource(R.drawable.icon_followings);
            groups.setVisibility(View.VISIBLE);
            updateGroupButton(groups);
            groups.setOnClickListener(v -> {
                if (!canCancelFollow()) return;
                groupMode = !groupMode;
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.FOLLOW_GROUP_MODE, groupMode);
                updateGroupButton(groups);
                searchInput.setText("");
                submitSearch();
            });
        }
    }

    private void updateGroupButton(ImageButton button) {
        button.setSelected(groupMode);
        button.setColorFilter(ContextCompat.getColor(this, groupMode ? R.color.pink : R.color.textwhite));
        button.setContentDescription(getString(groupMode ? R.string.follow_show_all : R.string.follow_show_groups));
    }

    private void submitSearch() {
        searchKeyword = searchInput.getText().toString().trim();
        searchInput.clearFocus();
        InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        reloadList();
    }

    private void reloadList() {
        listGeneration++;
        loadingGroups.clear();
        page = 1;
        bottom = false;
        userList.clear();
        hideEmptyView();
        boolean showGroups = isShowingGroups();
        if (createGroupButton != null) createGroupButton.setVisibility(showGroups ? View.VISIBLE : View.GONE);
        if (showGroups) {
            setPageName(getString(R.string.follow_group_title));
            loadGroupMode();
            return;
        }
        setPageName(mode == 0 ? "关注列表" : "粉丝列表");
        adapter = new UserListAdapter(this, userList);
        if (canCancelFollow()) {
            int generation = listGeneration;
            adapter.setOnItemLongClickListener((position, user) -> showUserActions(user, () -> {
                if (generation == listGeneration && position >= 0 && position < userList.size()
                        && userList.get(position).mid == user.mid) {
                    userList.remove(position);
                    adapter.notifyItemRemoved(position);
                }
            }));
        }
        setAdapter(adapter);
        loadNormalPage(1, listGeneration, searchKeyword);
    }

    private boolean canCancelFollow() {
        return mode == 0 && mid > 0 && mid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    private boolean isShowingGroups() {
        return groupMode && searchKeyword.isEmpty() && canCancelFollow();
    }

    private boolean showUserActions(UserInfo user, Runnable onUnfollow) {
        if (!canCancelFollow() || user == null || user.mid <= 0) return false;
        if (groupEditDialog != null && groupEditDialog.isShowing()) return true;
        showGroupDialog(new AlertDialog.Builder(this)
                .setTitle(user.name)
                .setItems(new String[]{getString(R.string.follow_group_add),
                        getString(R.string.follow_group_move), getString(R.string.follow_special), "取消关注"}, (dialog, choice) -> {
                    if (choice == 3) confirmCancelFollow(user, onUnfollow);
                    else if (choice == 2) showSpecialFollow(user);
                    else chooseUserGroup(user.mid, choice == 1);
                }).setNegativeButton(android.R.string.cancel, null).create());
        return true;
    }

    private void showGroupDialog(AlertDialog dialog) {
        groupEditDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (groupEditDialog == dialog) groupEditDialog = null;
        });
        TerminalDialogStyle.prepare(dialog);
        dialog.show();
    }

    private FollowApi.GroupSession captureGroupSession() {
        if (!canCancelFollow() || isFinishing() || isDestroyed()) return null;
        if (groupRequestRunning) {
            MsgUtil.showMsg(getString(R.string.follow_group_working));
            return null;
        }
        try {
            return new FollowApi.GroupSession(mid);
        } catch (IOException e) {
            MsgUtil.showMsg(e.getMessage());
            return null;
        }
    }

    private void showCreateGroup(FollowApi.GroupSession session, Runnable onCreated) {
        AppCompatEditText input = new AppCompatEditText(this);
        input.setId(R.id.follow_group_name);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint(R.string.follow_group_name_hint);
        // Keep the field inside the dialog's scrolling content when the keyboard is open.
        ScrollView scroll = new ScrollView(this);
        scroll.addView(input);
        int inset = MsgUtil.dp(this, 12);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.follow_create_group)
                .setView(scroll, inset, 0, inset, 0)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        showGroupDialog(dialog);
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        input.post(() -> {
            if (!dialog.isShowing() || !input.hasFocus()) return;
            InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError(getString(R.string.follow_group_name_required));
                return;
            }
            dialog.dismiss();
            runGroupRequest(session, () -> {
                session.createTag(name);
                return () -> {
                    refreshAfterGroupChange(R.string.follow_group_created);
                    if (onCreated != null) onCreated.run();
                };
            });
        });
    }

    private void chooseUserGroup(long fid, boolean move) {
        FollowApi.GroupSession session = captureGroupSession();
        if (session == null) return;
        int generation = listGeneration;
        runGroupRequest(session, () -> {
            List<FollowTag> tags = session.getTags();
            List<FollowTag> membership = new ArrayList<>();
            for (FollowTag tag : session.getUserTags(fid)) {
                if (tag.tagid > 0) membership.add(tag);
            }
            return () -> {
                if (generation != listGeneration) return;
                if (!move) {
                    showAddTargets(session, fid, tags, membership);
                } else if (membership.size() > 1) {
                    pickGroup(R.string.follow_group_source, membership,
                            source -> showMoveTargets(session, fid, tags, source));
                } else {
                    int source = membership.isEmpty() ? 0 : membership.get(0).tagid;
                    showMoveTargets(session, fid, tags, source);
                }
            };
        });
    }

    private void showSpecialFollow(UserInfo user) {
        FollowApi.GroupSession session = captureGroupSession();
        if (session == null) return;
        int generation = listGeneration;
        runGroupRequest(session, () -> {
            boolean enable = !session.isSpecialFollow(user.mid);
            return () -> {
                if (generation != listGeneration) return;
                int success = enable ? R.string.follow_special_enabled : R.string.follow_special_disabled;
                showGroupDialog(UserRelationActions.specialFollowConfirmation(this, user.name, enable,
                        () -> changeGroup(session, success, () -> session.setSpecialFollow(user.mid, enable))));
            };
        });
    }

    private boolean confirmDeleteGroup(FollowTag tag) {
        if (groupEditDialog != null && groupEditDialog.isShowing()) return true;
        if (tag.tagid <= 0) {
            MsgUtil.showMsg(getString(R.string.follow_group_delete_builtin));
            return true;
        }
        FollowApi.GroupSession session = captureGroupSession();
        if (session == null) return true;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.follow_group_delete)
                .setMessage(getString(R.string.follow_group_delete_confirm, tag.name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.follow_group_delete, null)
                .create();
        showGroupDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            changeGroup(session, R.string.follow_group_deleted, () -> session.deleteTag(tag.tagid));
        });
        return true;
    }

    private void showAddTargets(FollowApi.GroupSession session, long fid,
                                List<FollowTag> tags, List<FollowTag> membership) {
        Set<Integer> joined = new HashSet<>();
        for (FollowTag tag : membership) joined.add(tag.tagid);
        List<FollowTag> targets = new ArrayList<>();
        boolean hasCustomGroup = false;
        for (FollowTag tag : tags) {
            if (tag.tagid <= 0) continue;
            hasCustomGroup = true;
            if (!joined.contains(tag.tagid)) targets.add(tag);
        }
        if (!hasCustomGroup) {
            showCreateGroup(session, () -> chooseUserGroup(fid, false));
        } else if (targets.isEmpty()) {
            MsgUtil.showMsg(getString(R.string.follow_group_already_joined));
        } else {
            pickGroup(R.string.follow_group_add, targets, target -> changeGroup(session,
                    R.string.follow_group_added, () -> session.addUser(fid, target)));
        }
    }

    private void showMoveTargets(FollowApi.GroupSession session, long fid, List<FollowTag> tags, int source) {
        List<FollowTag> targets = new ArrayList<>();
        if (source != 0) targets.add(new FollowTag(0, getString(R.string.follow_group_default), 0));
        for (FollowTag tag : tags) {
            if (tag.tagid > 0 && tag.tagid != source) targets.add(tag);
        }
        if (targets.isEmpty()) {
            MsgUtil.showMsg(getString(R.string.follow_group_no_destination));
            return;
        }
        pickGroup(R.string.follow_group_destination, targets, target -> changeGroup(session,
                R.string.follow_group_moved, () -> session.moveUser(fid, source, target)));
    }

    private void pickGroup(int title, List<FollowTag> options, GroupSelection selection) {
        String[] names = new String[options.size()];
        for (int i = 0; i < names.length; i++) names[i] = options.get(i).name;
        showGroupDialog(new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(names, (dialog, choice) -> selection.select(options.get(choice).tagid))
                .setNegativeButton(android.R.string.cancel, null)
                .create());
    }

    private void changeGroup(FollowApi.GroupSession session, int successMessage, GroupChange change) {
        runGroupRequest(session, () -> {
            change.submit();
            return () -> refreshAfterGroupChange(successMessage);
        });
    }

    private void refreshAfterGroupChange(int successMessage) {
        if (isShowingGroups()) reloadList();
        MsgUtil.showMsg(getString(successMessage));
    }

    private void runGroupRequest(FollowApi.GroupSession session, Callable<Runnable> request) {
        if (groupRequestRunning || isFinishing() || isDestroyed()) return;
        groupRequestRunning = true;
        CenterThreadPool.run(() -> {
            try {
                Runnable onSuccess = request.call();
                runOnUiThread(() -> {
                    groupRequestRunning = false;
                    if (!isDestroyed() && !isFinishing() && session.isCurrent()) onSuccess.run();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    groupRequestRunning = false;
                    if (!isDestroyed() && !isFinishing()) {
                        MsgUtil.err(getString(R.string.follow_group_operation_failed), error);
                    }
                });
            }
        });
    }

    private interface GroupSelection {
        void select(int tagId);
    }

    private interface GroupChange {
        void submit() throws Exception;
    }

    private boolean confirmCancelFollow(UserInfo user, Runnable onSuccess) {
        if (!canCancelFollow() || user == null) return false;
        if (cancelFollowDialog != null && cancelFollowDialog.isShowing()) return true;
        final long accountMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        final boolean[] submitted = {false};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("取消关注")
                .setMessage("确定取消关注「" + user.name + "」吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("取消关注", null)
                .create();
        cancelFollowDialog = dialog;
        dialog.setOnDismissListener(ignored -> { if (cancelFollowDialog == dialog) cancelFollowDialog = null; });
        TerminalDialogStyle.prepareSeparatedActions(dialog);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (submitted[0]) return;
            submitted[0] = true;
            dialog.dismiss();
            CenterThreadPool.run(() -> {
                try {
                    if (accountMid != SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) {
                        MsgUtil.showMsg("账号已切换，请重新操作");return;
                    }
                    int code = UserInfoApi.followUser(user.mid, false, user.relationAttribute);
                    if (code == 0) {
                        runOnUiThread(onSuccess);
                        MsgUtil.showMsg("已取消关注");
                    } else {
                        MsgUtil.showMsg("取消关注失败：" + code);
                    }
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            });
        });
        return true;
    }

    private void loadNormalPage(int requestedPage, int generation, String keyword) {
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            List<UserInfo> resultList = new ArrayList<>();
            try {
                int result = mode == 0 && !keyword.isEmpty()
                        ? FollowApi.searchFollowingList(mid, requestedPage, keyword, resultList)
                        : mode == 0 ? FollowApi.getFollowingList(mid, requestedPage, resultList)
                        : FollowApi.getFollowerList(mid, requestedPage, resultList);
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != listGeneration) return;
                    int first = userList.size();
                    userList.addAll(resultList);
                    adapter.notifyItemRangeInserted(first, resultList.size());
                    page = requestedPage;
                    bottom = result == 1 || (!keyword.isEmpty() && requestedPage >= 5);
                    setRefreshing(false);
                    if (userList.isEmpty()) {
                        emptyView.setText(keyword.isEmpty() ? "暂无内容" : "没有找到匹配的关注用户");
                        showEmptyView();
                    } else hideEmptyView();
                    if (bottom) Log.e("debug", "到底了");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != listGeneration) return;
                    if (e.getMessage() != null && (e.getMessage().startsWith("22115") || e.getMessage().startsWith("22118"))) {
                        finish();
                        MsgUtil.showMsg(e.getMessage());
                    } else {
                        loadFail(e);
                    }
                });
            }
        });
    }

    private void loadGroupMode() {
        final int generation = listGeneration;
        bottom = true;
        FollowGroupAdapter groups = new FollowGroupAdapter(this);
        groups.setOnGroupExpandListener(tagid -> loadGroupUsers(tagid, generation, groups));
        groups.setOnGroupLongClickListener(tag -> isCurrentGroupView(generation) && confirmDeleteGroup(tag));
        groups.setOnUserLongClickListener(user -> showUserActions(user, () -> {
            if (isCurrentGroupView(generation)) groups.removeUser(user.mid);
        }));
        setAdapter(groups);
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                if (generation != listGeneration || !canCancelFollow()) return;
                List<FollowTag> tagList = FollowApi.getFollowTags();
                runOnUiThread(() -> {
                    if (!isCurrentGroupView(generation)) return;
                    for (FollowTag tag : tagList) groups.addGroup(tag, new ArrayList<>());
                    groups.notifyDataSetChanged();
                    if (tagList.isEmpty()) {
                        emptyView.setText(R.string.follow_no_groups);
                        showEmptyView();
                    }
                    setRefreshing(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isCurrentGroupView(generation)) loadFail(e);
                });
            }
        });
    }

    private boolean isCurrentGroupView(int generation) {
        return generation == listGeneration && !isDestroyed() && !isFinishing() && canCancelFollow();
    }

    private void loadGroupUsers(int tagid, int generation, FollowGroupAdapter groups) {
        if (!isCurrentGroupView(generation) || !loadingGroups.add(tagid)) return;
        groups.setGroupLoading(tagid, true);
        CenterThreadPool.run(() -> {
            try {
                List<UserInfo> members = new ArrayList<>();
                Set<Long> seen = new HashSet<>();
                for (int groupPage = 1; generation == listGeneration && canCancelFollow(); groupPage++) {
                    List<UserInfo> rows = new ArrayList<>();
                    FollowApi.getFollowTagUsers(tagid, groupPage, rows);
                    int previous = members.size();
                    for (UserInfo user : rows) {
                        if (seen.add(user.mid)) members.add(user);
                    }
                    if (rows.size() < FollowApi.FOLLOW_TAG_PAGE_SIZE || members.size() == previous) break;
                }
                runOnUiThread(() -> {
                    if (!isCurrentGroupView(generation)) return;
                    loadingGroups.remove(tagid);
                    groups.updateGroupUsers(tagid, members);
                });
            } catch (Exception e) {
                Log.e("debug", "加载分组用户失败", e);
                runOnUiThread(() -> {
                    if (!isCurrentGroupView(generation)) return;
                    loadingGroups.remove(tagid);
                    groups.setGroupLoading(tagid, false);
                    MsgUtil.showMsg(getString(R.string.follow_group_load_error));
                });
            }
        });
    }

    private void continueLoading(int page) {
        loadNormalPage(page, listGeneration, searchKeyword);
    }

    @Override protected void onDestroy() {
        listGeneration++;
        if (cancelFollowDialog != null) cancelFollowDialog.dismiss();
        if (groupEditDialog != null) groupEditDialog.dismiss();
        super.onDestroy();
    }
}
