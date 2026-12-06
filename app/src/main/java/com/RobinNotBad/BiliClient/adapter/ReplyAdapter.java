package com.RobinNotBad.BiliClient.adapter;

import static com.RobinNotBad.BiliClient.util.StringUtil.toWan;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.CommentTranslationApi;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.event.ReplyTopEvent;
import com.RobinNotBad.BiliClient.event.ReplyStateEvent;
import com.RobinNotBad.BiliClient.listener.OnItemClickListener;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.ui.widget.RadiusBackgroundSpan;
import com.RobinNotBad.BiliClient.ui.ReplyReportDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ReplyStateStore;
import com.RobinNotBad.BiliClient.util.ReplyStateSync;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.button.MaterialButton;

import org.json.JSONException;
import org.greenrobot.eventbus.EventBus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

//评论Adapter
//2023-07-22

@SuppressLint("ClickableViewAccessibility")
public class ReplyAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public boolean isDetail = false;
    public boolean isManager = false;
    public long count = -1;
    final Context context;
    final ArrayList<Reply> replyList;
    private long oid;
    final long up_mid;
    final long root;
    final int type;
    public int sort;
    public final int replyType;
    private long highlightRpid = -1;
    private final int highlightColor = Color.argb(110, 254, 103, 154);
    private final Set<Long> pendingTopRequests = new HashSet<>();
    private final Set<Long> pendingReportRequests = new HashSet<>();
    private ReplyReportDialog activeReportDialog;
    private final Set<Long> appliedDeletions = new HashSet<>();
    private final Map<Long, String> translatedReplies = new HashMap<>();
    private final Set<Long> showingTranslations = new HashSet<>();
    private final Set<Long> pendingTranslations = new HashSet<>();
    private final Set<Long> unavailableTranslations = new HashSet<>();
    private final long accountMid;
    OnItemClickListener listener;

    public ReplyAdapter(Context context, ArrayList<Reply> replyList, long oid, long root, int type, int sort,
                        long up_mid) {
        this.context = context;
        this.replyList = replyList;
        this.oid = oid;
        this.root = root;
        this.type = type;
        this.sort = sort;
        this.replyType = type;
        this.up_mid = up_mid;
        accountMid = ReplyStateSync.account();
        ReplyStateSync.applyLatest(replyList, type, oid);
    }

    public void setOnSortSwitchListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    public void setOid(long oid) {
        this.oid = oid;
    }

    public void setHighlightRpid(long rpid) {
        highlightRpid = rpid > 0 ? rpid : -1;
        notifyDataSetChanged();
    }

    public void clearHighlight() {
        if (highlightRpid == -1) return;
        highlightRpid = -1;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 0) {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_reply_action, parent, false);
            return new WriteReply(view);
        } else {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_reply_list, parent, false);
            return new ReplyHolder(view);
        }
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, @SuppressLint("RecyclerView") int position) {
        if (holder instanceof WriteReply) {
            WriteReply writeReply = (WriteReply) holder;
            writeReply.write_reply.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(context, WriteReplyActivity.class);
                intent.putExtra("oid", oid);
                intent.putExtra("rpid", root);
                intent.putExtra("parent", root);
                intent.putExtra("parentSender", "");
                intent.putExtra("replyType", replyType);
                context.startActivity(intent);
            });
            String[] sorts = {"未知排序", "未知排序", "时间排序", "热度排序"};
            if (isDetail) {
                writeReply.sort.setVisibility(View.GONE);
                writeReply.count_label.setVisibility(View.GONE);
            } else {
                writeReply.sort.setText(sorts[sort]);
                writeReply.sort.setOnClickListener(view -> {
                    if (this.listener != null)
                        listener.onItemClick(0);
                    writeReply.sort.setText(sorts[sort]);
                });
                // Bangumi details can omit the total. A missing/stale zero is not
                // evidence of an empty list once actual replies have been loaded.
                writeReply.count_label.setText(replyList.isEmpty() && count == 0
                        ? "暂无评论，来发第一条吧"
                        : count > 0 ? "共" + count + "条评论" : "评论");
            }
        }
        if (holder instanceof ReplyHolder) {
            int realPosition;
            if (isDetail) {
                realPosition = position != 0 ? position - 1 : 0;
            } else {
                realPosition = position - 1;
            }
            if (realPosition < 0 || realPosition >= replyList.size())
                return;

            ReplyHolder replyHolder = (ReplyHolder) holder;
            Reply reply = replyList.get(realPosition);
            if (reply == null || reply.sender == null)
                return;

            if (reply.rpid == highlightRpid) {
                replyHolder.itemView.setBackgroundColor(highlightColor);
            } else {
                replyHolder.itemView.setBackgroundColor(Color.TRANSPARENT);
            }

            if (!GlideUtil.url(reply.sender.avatar).equals(replyHolder.lastAvatarUrl)) {
                replyHolder.lastAvatarUrl = GlideUtil.url(reply.sender.avatar);
                Glide.with(BiliTerminal.context).asDrawable().load(GlideUtil.url(reply.sender.avatar))
                        .transition(GlideUtil.getTransitionOptions())
                        .placeholder(R.mipmap.akari)
                        .apply(RequestOptions.circleCropTransform())
                        .diskCacheStrategy(DiskCacheStrategy.NONE)
                        .into(replyHolder.replyAvatar);
            }

            UserInfo sender = reply.sender;
            SpannableStringBuilder name_str = new SpannableStringBuilder();

            // 大会员红字
            if (!TextUtils.isEmpty(sender.vip_nickname_color)
                    && !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NO_VIP_COLOR, false))
                replyHolder.userName.setTextColor(Color.parseColor(sender.vip_nickname_color));

            // up主标识
            if (sender.mid == up_mid) {
                name_str.append(" UP ");
                name_str.append(reply.sender.name);
                name_str.setSpan(
                        new RadiusBackgroundSpan(2, (int) context.getResources().getDimension(R.dimen.round_small),
                                Color.WHITE, Color.rgb(207, 75, 95)),
                        0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                name_str.setSpan(new RelativeSizeSpan(0.8f), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else
                name_str.append(sender.name);
            int last_length = name_str.length();
            name_str.append(" ").append(String.valueOf(sender.level));
            if (sender.is_senior_member == 1)
                name_str.append("+");
            name_str.setSpan(StringUtil.getLevelBadge(context, sender), last_length + 1, name_str.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            // 等级
            if (!TextUtils.isEmpty(sender.medal_name)) {
                last_length = name_str.length();
                name_str.append("  ").append(sender.medal_name).append("Lv").append(String.valueOf(sender.medal_level))
                        .append(" ");
                name_str.setSpan(
                        new RadiusBackgroundSpan(2, (int) context.getResources().getDimension(R.dimen.round_small),
                                Color.WHITE, Color.argb(140, 158, 186, 232)),
                        last_length + 1, name_str.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                name_str.setSpan(new RelativeSizeSpan(0.8f), last_length + 1, name_str.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            replyHolder.userName.setText(name_str);

            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_MARQUEE_NAME, true)) {
                replyHolder.userName.setSingleLine(true);
                replyHolder.userName.setMaxLines(1);
            } else {
                replyHolder.userName.setSingleLine(false);
                replyHolder.userName.setMaxLines(3);
            }

            bindTranslation(replyHolder, reply);
            StringUtil.setCopy(replyHolder.message);
            replyHolder.message.setOnTouchListener(new StringUtil.ClickableSpanTouchListener());

            boolean canPin = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_TOP_ENABLED, true)
                    && oid > 0 && reply.rpid > 0 && ReplyApi.canManageReplyTop(
                    SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0), up_mid, reply.root);
            replyHolder.pinBtn.setVisibility(canPin ? View.VISIBLE : View.GONE);
            replyHolder.pinBtn.setEnabled(!pendingTopRequests.contains(reply.rpid));
            String pinLabel = context.getString(reply.isTop ? R.string.reply_unpin : R.string.reply_pin);
            replyHolder.pinBtn.setContentDescription(pinLabel);
            TooltipCompat.setTooltipText(replyHolder.pinBtn, pinLabel);
            replyHolder.pinBtn.setColorFilter(reply.isTop ? Color.rgb(0xfe, 0x67, 0x9a) : Color.WHITE);
            replyHolder.pinBtn.setOnClickListener(canPin ? view -> createReplyTopDialog(reply).show() : null);

            boolean canReport = isReplyReportEnabled();
            replyHolder.reportBtn.setVisibility(canReport ? View.VISIBLE : View.GONE);
            replyHolder.reportBtn.setEnabled(canReport && !pendingReportRequests.contains(reply.rpid));
            TooltipCompat.setTooltipText(replyHolder.reportBtn,
                    canReport ? context.getString(R.string.reply_report_description) : null);
            replyHolder.reportBtn.setOnClickListener(canReport ? view -> openReplyReportDialog(reply) : null);

            replyHolder.likeCount.setText(toWan(reply.likeCount));

            if (reply.liked) {
                replyHolder.likeCount.setTextColor(Color.rgb(0xfe, 0x67, 0x9a));
                replyHolder.likeCount.setCompoundDrawablesWithIntrinsicBounds(
                        ContextCompat.getDrawable(context, R.drawable.icon_reply_like1), null, null, null);
            } else {
                replyHolder.likeCount.setTextColor(Color.rgb(0xff, 0xff, 0xff));
                replyHolder.likeCount.setCompoundDrawablesWithIntrinsicBounds(
                        ContextCompat.getDrawable(context, R.drawable.icon_reply_like0), null, null, null);
            }

            if (reply.hated) {
                replyHolder.dislikeBtn.setColorFilter(Color.rgb(0xfe, 0x67, 0x9a));
            } else {
                replyHolder.dislikeBtn.clearColorFilter();
            }

            if (reply.childCount != 0 && !(realPosition == 0 && isDetail)) {
                replyHolder.childReplyCard.setVisibility(View.VISIBLE);

                if (reply.upReplied)
                    replyHolder.childCount.setText("UP主在内 共" + reply.childCount + "条回复");
                else
                    replyHolder.childCount.setText("共" + reply.childCount + "条回复");

                if (reply.childMsgList != null && replyHolder.childReplies != null) {
                    // This is a nested, dynamically-sized list inside a recycled
                    // root-comment holder. Rebuild it on every bind so a holder
                    // previously used by another root cannot show stale children.
                    replyHolder.childReplies.removeAllViews();
                    for (Reply child : reply.childMsgList) {
                        if (child == null || child.sender == null)
                            continue;

                        SpannableStringBuilder childMsg = new SpannableStringBuilder();
                        if (child.sender.mid == up_mid) {
                            childMsg.append(" UP ");
                            childMsg.append(child.sender.name);
                            childMsg.setSpan(new RadiusBackgroundSpan(2,
                                    (int) context.getResources().getDimension(R.dimen.round_small), Color.WHITE,
                                    Color.rgb(207, 75, 95)), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            childMsg.setSpan(new RelativeSizeSpan(0.8f), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        } else
                            childMsg.append(child.sender.name);

                        childMsg.append("：").append(child.message);

                        @SuppressLint("InflateParams")
                        TextView textView = (TextView) LayoutInflater.from(context)
                                .inflate(R.layout.cell_reply_child, null);
                        replyHolder.childReplies.addView(textView);
                        textView.setText(childMsg);
                        if (child.rpid == highlightRpid) {
                            textView.setBackgroundColor(highlightColor);
                        } else {
                            // Child TextViews are reused when a root card is rebound.
                            textView.setBackgroundColor(Color.TRANSPARENT);
                        }
                    }

                }
            } else {
                replyHolder.childReplyCard.setVisibility(View.GONE);
                if (replyHolder.childReplies != null) replyHolder.childReplies.removeAllViews();
            }

            if (reply.upLiked)
                replyHolder.upLiked.setVisibility(View.VISIBLE);
            else
                replyHolder.upLiked.setVisibility(View.GONE);

            replyHolder.pubDate.setText(reply.pubTime);

            if (reply.pictureList != null && !reply.pictureList.isEmpty()) {
                replyHolder.imageCard.setVisibility(View.VISIBLE);
                replyHolder.imageCount.setVisibility(View.VISIBLE);

                String firstImageUrl = GlideUtil.url_original(reply.pictureList.get(0));
                if (!firstImageUrl.equals(replyHolder.lastImageUrl)) {
                    replyHolder.lastImageUrl = firstImageUrl;
                    // Reply rows can finish binding after their Activity has
                    // been destroyed. Use the application lifecycle here so
                    // Glide never tries to start a request from a dead Activity.
                    Glide.with(BiliTerminal.context).asDrawable().load(firstImageUrl)
                            .transition(GlideUtil.getTransitionOptions())
                            .placeholder(R.mipmap.placeholder)
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .into(replyHolder.imageCard);
                }

                replyHolder.imageCount.setText("共" + reply.pictureList.size() + "张图片");
                replyHolder.imageCard.setOnClickListener(view -> {
                    Intent intent = new Intent();
                    intent.setClass(context, ImageViewerActivity.class);
                    intent.putExtra("imageList", reply.pictureList);
                    intent.putExtra("loadOriginal", true);
                    context.startActivity(intent);
                });
            } else {
                replyHolder.lastImageUrl = "";
                Glide.with(BiliTerminal.context).clear(replyHolder.imageCard);
                replyHolder.imageCard.setImageResource(R.mipmap.placeholder);
                replyHolder.imageCount.setVisibility(View.GONE);
                replyHolder.imageCard.setVisibility(View.GONE);
            }

            replyHolder.childReplyCard.setOnClickListener(view -> startReplyInfoActivity(reply));
            if (!isDetail) {
                replyHolder.itemView.setOnClickListener((view) -> startReplyInfoActivity(reply));
                replyHolder.message.setOnClickListener((view) -> startReplyInfoActivity(reply));
            }

            replyHolder.replyAvatar.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(context, UserInfoActivity.class);
                intent.putExtra("mid", reply.sender.mid);
                context.startActivity(intent);
            });

            replyHolder.likeCount.setOnClickListener(view -> changeReaction(reply, true));
            replyHolder.dislikeBtn.setOnClickListener(view -> changeReaction(reply, false));

            // 删除按钮
            if (isManager || reply.sender.mid == SharedPreferencesUtil.getLong("mid", 0)) {
                View.OnClickListener onDeleteClick = view -> MsgUtil.showMsg("长按删除");
                replyHolder.item_reply_delete.setOnClickListener(onDeleteClick);
                View.OnLongClickListener onDeleteLongClick = new View.OnLongClickListener() {
                    private int longClickPosition = -1;
                    private long longClickTime = -1;

                    @Override
                    public boolean onLongClick(View view) {
                        long currentTime = System.currentTimeMillis();
                        if (longClickPosition == realPosition && currentTime - longClickTime < 6000) {
                            long account = ReplyStateSync.account();
                            long requestOid = oid;
                            CenterThreadPool.run(() -> {
                                try {
                                    if (account != ReplyStateSync.account()) return;
                                    int result = ReplyApi.deleteReply(requestOid, reply.rpid, replyType);
                                    if (result == 0) {
                                        CenterThreadPool.runOnUiThread(() -> {
                                            if (account != ReplyStateSync.account()) return;
                                            ReplyStateStore.State state = ReplyStateSync.STORE.delete(
                                                    account, replyType, requestOid, reply.rpid, reply.root);
                                            applyReplyState(new ReplyStateEvent(state));
                                            ReplyStateSync.publish(state);
                                            longClickPosition = -1;
                                            MsgUtil.showMsg("删除成功~");
                                            if (reply.root == 0 && isDetail) ((Activity) context).finish();
                                        });
                                    } else {
                                        String msg = "操作失败：" + result;
                                        switch (result) {
                                            case -404:
                                                msg = "没有这条评论！";
                                                break;
                                            case -403:
                                                msg = "权限不足！";
                                                break;
                                        }
                                        String finalMsg = msg;
                                        ((Activity) context).runOnUiThread(() -> MsgUtil.showMsg(finalMsg));
                                    }
                                } catch (Exception e) {
                                    ((Activity) context).runOnUiThread(() -> MsgUtil.err(e));
                                }
                            });
                        } else {
                            longClickPosition = realPosition;
                            longClickTime = currentTime;
                            MsgUtil.showMsg("再次长按删除");
                        }
                        return true;
                    }
                };
                replyHolder.item_reply_delete.setOnLongClickListener(onDeleteLongClick);
                replyHolder.item_reply_delete.setVisibility(View.VISIBLE);
            } else
                replyHolder.item_reply_delete.setVisibility(View.GONE);

            // 回复按钮
            replyHolder.replyBtn.setOnClickListener(view -> {
                boolean noParent = isDetail && realPosition == 0;
                Intent intent = new Intent();
                intent.setClass(context, WriteReplyActivity.class);
                intent.putExtra("oid", oid);
                intent.putExtra("rpid", noParent ? root : reply.rpid);
                intent.putExtra("parent", noParent ? root : reply.rpid);
                intent.putExtra("replyType", replyType);
                intent.putExtra("pos", realPosition);
                if (root != 0 && !noParent)
                    intent.putExtra("parentSender", reply.sender.name);
                else
                    intent.putExtra("parentSender", "");
                context.startActivity(intent);
            });
        }
    }

    private void bindTranslation(ReplyHolder holder, Reply reply) {
        long rpid = reply.rpid;
        boolean sameAccount = accountMid == ReplyStateSync.account();
        String translated = sameAccount ? translatedReplies.get(rpid) : null;
        boolean showingTranslation = translated != null && showingTranslations.contains(rpid);
        holder.message.setText(showingTranslation ? translated : reply.message);

        // Always clear recycled actions, including rows whose eligibility is unknown.
        holder.translate.setOnClickListener(null);
        holder.translate.setEnabled(false);
        holder.translate.setVisibility(View.GONE);
        holder.translate.setText(R.string.reply_translate);
        boolean hasCachedTranslation = translated != null && !translated.trim().isEmpty();
        if (!sameAccount || (!hasCachedTranslation && !canOfferTranslation(reply))) return;
        holder.translate.setVisibility(View.VISIBLE);

        boolean pending = pendingTranslations.contains(rpid);
        holder.translate.setText(pending ? R.string.reply_translate_loading
                : translated == null ? R.string.reply_translate
                : showingTranslation ? R.string.reply_show_original : R.string.reply_translate);
        holder.translate.setEnabled(!pending);
        holder.translate.setOnClickListener(view -> {
            if (accountMid != ReplyStateSync.account()) return;
            if (pendingTranslations.contains(rpid)) return;
            if (translatedReplies.containsKey(rpid)) {
                if (showingTranslations.contains(rpid)) showingTranslations.remove(rpid);
                else showingTranslations.add(rpid);
                notifyReplyTranslationChanged(rpid);
                return;
            }
            requestTranslation(reply);
        });
    }

    private void requestTranslation(Reply reply) {
        if (accountMid != ReplyStateSync.account()) {
            MsgUtil.showMsg("账号已切换，请重新打开评论区");
            return;
        }
        if (!canOfferTranslation(reply)) return;
        final long requestOid = oid;
        final long rpid = reply.rpid;
        if (requestOid <= 0 || rpid <= 0 || !pendingTranslations.add(rpid)) return;
        notifyReplyTranslationChanged(rpid);

        CenterThreadPool.run(() -> {
            String translation = null;
            String failure = null;
            try {
                translation = CommentTranslationApi.translate(requestOid, type, rpid);
            } catch (Exception error) {
                failure = error.getMessage() == null ? "评论翻译失败" : error.getMessage();
            }
            final String result = translation;
            final String errorMessage = failure;
            CenterThreadPool.runOnUiThread(() -> {
                pendingTranslations.remove(rpid);
                if (accountMid != ReplyStateSync.account()) return;
                if (result != null && !result.trim().isEmpty()) {
                    translatedReplies.put(rpid, result.trim());
                    showingTranslations.add(rpid);
                } else {
                    unavailableTranslations.add(rpid);
                }
                if (errorMessage != null) unavailableTranslations.add(rpid);
                notifyReplyTranslationChanged(rpid);
                if (errorMessage != null) MsgUtil.showMsg(errorMessage);
            });
        });
    }

    private boolean canOfferTranslation(Reply reply) {
        if (!reply.canTranslate() || reply.rpid <= 0 || oid <= 0 || type <= 0
                || unavailableTranslations.contains(reply.rpid)) return false;
        long currentMid = ReplyStateSync.account();
        long boundMid = SharedPreferencesUtil.getLong(
                SharedPreferencesUtil.APP_RECOMMEND_BOUND_MID, 0L);
        long expiresAt = SharedPreferencesUtil.getLong(
                SharedPreferencesUtil.APP_RECOMMEND_ACCESS_KEY_EXPIRES_AT, 0L);
        String accessKey = SharedPreferencesUtil.getString(
                SharedPreferencesUtil.APP_RECOMMEND_ACCESS_KEY, "").trim();
        return accountMid == currentMid && currentMid > 0 && currentMid == boundMid && !accessKey.isEmpty()
                && (expiresAt <= 0 || System.currentTimeMillis() < expiresAt);
    }

    private void notifyReplyTranslationChanged(long rpid) {
        for (int i = 0; i < replyList.size(); i++) {
            Reply reply = replyList.get(i);
            if (reply == null || reply.rpid != rpid) continue;
            int position = isDetail ? (i == 0 ? 0 : i + 1) : i + 1;
            notifyItemChanged(position);
            return;
        }
    }

    private static boolean isReplyReportEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_REPORT_ENABLED, true);
    }

    private void openReplyReportDialog(Reply reply) {
        if (!isReplyReportEnabled()) return;
        if (activeReportDialog != null && activeReportDialog.isShowing()) return;
        if (!isReportHostAlive()) return;
        if (accountMid != ReplyStateSync.account()) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_account_changed));
            return;
        }
        if (!isCurrentReportTarget(reply, oid, reply == null ? 0 : reply.rpid)) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_invalid_target));
            return;
        }
        if (pendingReportRequests.contains(reply.rpid)) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_pending));
            return;
        }
        try {
            ReplyReportDialog dialog = createReplyReportDialog(reply);
            activeReportDialog = dialog;
            dialog.setOnDismissListener(ignored -> {
                if (activeReportDialog == dialog) activeReportDialog = null;
            });
            dialog.show();
        } catch (IllegalStateException invalidAccount) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_login));
        }
    }

    ReplyReportDialog createReplyReportDialog(Reply reply) {
        long requestOid = oid, requestRpid = reply.rpid;
        ReplyApi.ReportAccount account = ReplyApi.captureReportAccount();
        return new ReplyReportDialog(context, (reason, note) ->
                reportReply(reply, requestOid, requestRpid, account, reason, note));
    }

    private boolean isCurrentReportTarget(Reply reply, long requestOid, long requestRpid) {
        if (reply == null || oid != requestOid || reply.oid != requestOid || reply.rpid != requestRpid
                || !replyList.contains(reply) || !ReplyApi.isValidReportTarget(requestOid, requestRpid, replyType))
            return false;
        ReplyStateStore.State state = ReplyStateSync.STORE.get(accountMid, replyType, requestOid, requestRpid);
        return state == null || !state.deleted;
    }

    private void reportReply(Reply reply, long requestOid, long requestRpid, ReplyApi.ReportAccount account,
                             int reason, String note) {
        if (!isReplyReportEnabled()) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_setting_disabled));
            return;
        }
        if (accountMid != ReplyStateSync.account() || !account.isCurrent()) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_account_changed));
            return;
        }
        if (!isCurrentReportTarget(reply, requestOid, requestRpid)) {
            MsgUtil.showMsg(context.getString(R.string.reply_report_invalid_target));
            return;
        }
        if (!pendingReportRequests.add(requestRpid)) return;
        notifyDataSetChanged();
        CenterThreadPool.run(() -> {
            String feedback;
            try {
                if (!isReplyReportEnabled()) return;
                int code = ReplyApi.reportReply(requestOid, requestRpid, replyType, reason, note, account);
                switch (code) {
                    case 0: feedback = context.getString(R.string.reply_report_success); break;
                    case ReplyApi.REPORT_ALREADY_REPORTED:
                        feedback = context.getString(R.string.reply_report_already); break;
                    case -101:
                    case -111: feedback = context.getString(R.string.reply_report_auth_failed); break;
                    case -509:
                    case 12019: feedback = context.getString(R.string.reply_report_rate_limited); break;
                    case 12077: feedback = context.getString(R.string.reply_report_note_rejected); break;
                    default: feedback = context.getString(R.string.reply_report_failed, code);
                }
            } catch (IOException error) {
                feedback = context.getString(R.string.reply_report_network_failed);
            } catch (JSONException error) {
                feedback = context.getString(R.string.reply_report_response_failed);
            } catch (IllegalStateException error) {
                feedback = context.getString(account.isCurrent()
                        ? R.string.reply_report_pending : R.string.reply_report_account_changed);
            } finally {
                CenterThreadPool.runOnUiThread(() -> {
                    pendingReportRequests.remove(requestRpid);
                    notifyDataSetChanged();
                });
            }
            String result = feedback;
            CenterThreadPool.runOnUiThread(() -> {
                if (accountMid == ReplyStateSync.account() && account.isCurrent() && isReportHostAlive())
                    MsgUtil.showMsgLong(result);
            });
        });
    }

    private boolean isReportHostAlive() {
        Context candidate = context;
        while (candidate instanceof ContextWrapper) {
            if (candidate instanceof Activity) {
                Activity activity = (Activity) candidate;
                return !activity.isFinishing() && (android.os.Build.VERSION.SDK_INT < 17 || !activity.isDestroyed());
            }
            Context next = ((ContextWrapper) candidate).getBaseContext();
            if (next == candidate) break;
            candidate = next;
        }
        return false;
    }

    AlertDialog createReplyTopDialog(Reply reply) {
        boolean pin = !reply.isTop;
        return new com.RobinNotBad.BiliClient.ui.ReplyTopDialog(context, pin,
                () -> changeReplyTop(reply, pin));
    }

    private void changeReplyTop(Reply reply, boolean pinned) {
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_TOP_ENABLED, true)) {
            MsgUtil.showMsg(context.getString(R.string.reply_top_setting_disabled));
            return;
        }
        long accountMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (!ReplyApi.canManageReplyTop(accountMid, up_mid, reply.root)
                || !replyList.contains(reply) || !pendingTopRequests.add(reply.rpid)) return;
        long requestOid = oid;
        notifyDataSetChanged();
        CenterThreadPool.run(() -> {
            try {
                if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != accountMid) return;
                if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_TOP_ENABLED, true)) return;
                int code = ReplyApi.setReplyTop(requestOid, reply.rpid, replyType, pinned);
                CenterThreadPool.runOnUiThread(() -> {
                    if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != accountMid) return;
                    if (code == 0) {
                        ReplyTopEvent event = new ReplyTopEvent(requestOid, replyType, reply.rpid, pinned);
                        applyReplyTop(event);
                        EventBus.getDefault().post(event);
                        MsgUtil.showMsg(context.getString(pinned ? R.string.reply_pin_success : R.string.reply_unpin_success));
                    } else {
                        String error;
                        switch (code) {
                            case -101: error = "登录已失效，请重新登录后重试"; break;
                            case -111: error = "登录校验失败，请重新登录后重试"; break;
                            case -403: error = "没有管理这个评论区的权限"; break;
                            case 12029: error = "已有置顶评论，请先取消原置顶"; break;
                            case 12030: error = "只能置顶一级评论"; break;
                            default: error = "置顶操作失败：" + code;
                        }
                        MsgUtil.showMsgLong(error);
                    }
                });
            } catch (IOException | JSONException error) {
                CenterThreadPool.runOnUiThread(() -> MsgUtil.err(error));
            } finally {
                CenterThreadPool.runOnUiThread(() -> {
                    pendingTopRequests.remove(reply.rpid);
                    notifyDataSetChanged();
                });
            }
        });
    }

    private void changeReaction(Reply reply, boolean likeAction) {
        long account = ReplyStateSync.account(), requestOid = oid;
        if (account != accountMid) { MsgUtil.showMsg("账号已切换，请重新打开评论区"); return; }
        if (account == 0) { MsgUtil.showMsg("还没有登录喵~"); return; }
        if (!ReplyStateSync.STORE.beginMutation(account, replyType, requestOid, reply.rpid)) return;
        ReplyStateStore.State latest = ReplyStateSync.STORE.get(account, replyType, requestOid, reply.rpid);
        if (latest != null) ReplyStateSync.copy(reply, latest);
        boolean target = !(likeAction ? reply.liked : reply.hated);
        CenterThreadPool.run(() -> {
            try {
                if (account != ReplyStateSync.account()) return;
                int code = likeAction ? ReplyApi.likeReply(requestOid, reply.rpid, replyType, target)
                        : ReplyApi.hateReply(requestOid, reply.rpid, replyType, target);
                CenterThreadPool.runOnUiThread(() -> {
                    if (account != ReplyStateSync.account()) return;
                    if (code == 0) {
                        ReplyStateStore.State state = ReplyStateSync.STORE.react(account, replyType,
                                requestOid, reply.rpid, reply.root, reply.likeCount, reply.liked,
                                reply.hated, reply.childCount, likeAction, target);
                        applyReplyState(new ReplyStateEvent(state));
                        ReplyStateSync.publish(state);
                        MsgUtil.showMsg(likeAction ? (target ? "点赞成功" : "取消成功")
                                : (target ? "点踩成功" : "取消点踩成功"));
                    } else MsgUtil.showMsg("操作失败：" + code);
                });
            } catch (IOException | JSONException error) {
                CenterThreadPool.runOnUiThread(() -> {
                    if (account == ReplyStateSync.account()) MsgUtil.err(error);
                });
            } finally {
                CenterThreadPool.runOnUiThread(() -> ReplyStateSync.STORE.endMutation(
                        account, replyType, requestOid, reply.rpid));
            }
        });
    }

    public void applyLatestReplyStates() {
        if (ReplyStateSync.account() != accountMid) return;
        ReplyStateSync.applyLatest(replyList, replyType, oid);
        notifyDataSetChanged();
    }

    public void applyReplyState(ReplyStateEvent event) {
        ReplyStateStore.State incoming = event.state;
        if (incoming.account != accountMid || incoming.account != ReplyStateSync.account()
                || incoming.type != replyType || incoming.oid != oid) return;
        ReplyStateStore.State state = ReplyStateSync.STORE.get(incoming.account, replyType, oid, incoming.rpid);
        if (state == null) state = incoming;
        if (state.deleted) {
            if (!appliedDeletions.add(state.rpid)) return;
            for (int i = replyList.size() - 1; i >= 0; i--) {
                Reply reply = replyList.get(i);
                if (reply.rpid == state.rpid) {
                    replyList.remove(i);
                    if (reply.root == 0 && count > 0) count--;
                }
                else if (reply.rpid == state.root) {
                    reply.childCount = Math.max(0, reply.childCount - 1);
                    if (reply.childMsgList != null)
                        for (int j = reply.childMsgList.size() - 1; j >= 0; j--)
                            if (reply.childMsgList.get(j).rpid == state.rpid) reply.childMsgList.remove(j);
                }
            }
        }
        ReplyStateSync.applyLatest(replyList, replyType, oid);
        notifyDataSetChanged();
    }

    public void applyReplyTop(ReplyTopEvent event) {
        if (event.oid != oid || event.type != replyType) return;
        Reply target = null;
        for (Reply reply : replyList) {
            if (reply.root != 0) continue;
            if (reply.rpid == event.rpid) {
                reply.setTop(event.pinned);
                target = reply;
            } else if (event.pinned && reply.isTop) {
                reply.setTop(false);
            }
        }
        if (target != null && event.pinned && !isDetail) {
            replyList.remove(target);
            replyList.add(0, target);
        }
        notifyDataSetChanged();
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof ReplyHolder) {
            ReplyHolder replyHolder = (ReplyHolder) holder;
            replyHolder.lastAvatarUrl = null;
            replyHolder.lastImageUrl = null;
            if (replyHolder.childReplies != null) replyHolder.childReplies.removeAllViews();
        }
        super.onViewRecycled(holder);
    }

    public void startReplyInfoActivity(Reply reply) {
        if (reply == null)
            return;
        long rpid = reply.rpid;
        long oid = reply.oid;
        Intent intent = new Intent();
        intent.setClass(context, ReplyInfoActivity.class);
        intent.putExtra("rpid", rpid);
        intent.putExtra("oid", oid);
        intent.putExtra("type", replyType);
        intent.putExtra("up_mid", up_mid);
        intent.putExtra("is_manager", isManager);
        context.startActivity(intent);
    }

    @Override
    public int getItemCount() {
        return replyList != null ? replyList.size() + 1 : 1;
    }

    @Override
    public int getItemViewType(int position) {
        if (isDetail && position == 1) {
            return 0;
        } else if (!isDetail && position == 0) {
            return 0;
        }
        return 1;
    }

    public static class ReplyHolder extends RecyclerView.ViewHolder {
        final ImageView replyAvatar;
        final ImageView dislikeBtn;
        final ImageView pinBtn;
        final android.widget.ImageButton reportBtn;
        final LinearLayout childReplies;
        final TextView message;
        final TextView translate;
        final TextView userName;
        final TextView pubDate;
        final TextView childCount;
        final TextView likeCount;
        final TextView replyBtn;
        final TextView upLiked;
        final TextView imageCount;
        final TextView item_reply_delete;
        final LinearLayout childReplyCard;
        final ImageView imageCard;
        String lastAvatarUrl;
        String lastImageUrl;

        public ReplyHolder(@NonNull View itemView) {
            super(itemView);

            replyAvatar = itemView.findViewById(R.id.replyAvatar);
            dislikeBtn = itemView.findViewById(R.id.dislikeBtn);
            pinBtn = itemView.findViewById(R.id.item_reply_top);
            reportBtn = itemView.findViewById(R.id.reportbutton);
            childReplies = itemView.findViewById(R.id.repliesList);
            message = itemView.findViewById(R.id.replyText);
            translate = itemView.findViewById(R.id.translateReply);
            userName = itemView.findViewById(R.id.replyUsername);
            pubDate = itemView.findViewById(R.id.replyPubDate);
            childCount = itemView.findViewById(R.id.repliesControl);
            likeCount = itemView.findViewById(R.id.likes);
            replyBtn = itemView.findViewById(R.id.replyBtn);
            upLiked = itemView.findViewById(R.id.upLiked);
            childReplyCard = itemView.findViewById(R.id.repliesCard);
            imageCount = itemView.findViewById(R.id.imageCount);
            imageCard = itemView.findViewById(R.id.imageCard);
            item_reply_delete = itemView.findViewById(R.id.item_reply_delete);
        }
    }

    public static class WriteReply extends RecyclerView.ViewHolder {
        final MaterialButton write_reply;
        final MaterialButton sort;
        final TextView count_label;

        public WriteReply(@NonNull View itemView) {
            super(itemView);

            write_reply = itemView.findViewById(R.id.write_reply);
            sort = itemView.findViewById(R.id.sort);
            count_label = itemView.findViewById(R.id.count_label);
        }
    }
}
