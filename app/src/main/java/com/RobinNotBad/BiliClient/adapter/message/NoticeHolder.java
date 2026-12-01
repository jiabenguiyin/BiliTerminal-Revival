package com.RobinNotBad.BiliClient.adapter.message;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity;
import com.RobinNotBad.BiliClient.activity.message.PrivateMsgActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.MessageCard;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.MessageTarget;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

public class NoticeHolder extends RecyclerView.ViewHolder {
    private static final Pattern SOURCE_ARTICLE_PATH = Pattern.compile("^/read/cv([0-9]+)/?$");
    private static final Pattern SOURCE_OPUS_PATH = Pattern.compile("^/opus/([0-9]+)/?$");
    public final LinearLayout avaterList;
    public final LinearLayout senderRow;
    public final TextView action;
    public final TextView pubdate;
    public final TextView senderNames;
    public final ConstraintLayout extraCard;
    public final View likeThanks;
    public final com.google.android.material.card.MaterialCardView noticeCard;
    public final View itemView;
    private AlertDialog thanksDialog;

    public NoticeHolder(@NonNull View itemView) {
        super(itemView);
        this.itemView = itemView;
        avaterList = itemView.findViewById(R.id.avatar_list);
        senderRow = itemView.findViewById(R.id.sender_row);
        action = itemView.findViewById(R.id.action);
        pubdate = itemView.findViewById(R.id.pubdate);
        senderNames = itemView.findViewById(R.id.sender_names);
        extraCard = itemView.findViewById(R.id.extraCard);
        likeThanks = itemView.findViewById(R.id.like_thanks);
        noticeCard = itemView.findViewById(R.id.notice_card);
        itemView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { closeThanksDialog(); }
        });
    }

    public void closeThanksDialog() {
        if (thanksDialog != null) {
            thanksDialog.dismiss();
            thanksDialog = null;
        }
    }

    @SuppressLint("SetTextI18n")
    public void showMessage(MessageCard message, Context context) {
        noticeCard.setStrokeColor(0xffef6a7a);
        noticeCard.setStrokeWidth(message.readStateKnown&&message.isNew
                ?Math.max(1,Math.round(1.5f*context.getResources().getDisplayMetrics().density)):0);
        View.OnClickListener openNotice = null;
        if (message.getType == MessageCard.GET_TYPE_LIKE) openNotice = view -> openLikeTarget(context, message);
        else if (message.getType == MessageCard.GET_TYPE_REPLY) openNotice = view -> openReplyNotification(context, message);
        noticeCard.setOnClickListener(openNotice);
        action.setOnClickListener(openNotice);
        avaterList.removeAllViews();
        extraCard.removeAllViews();
        closeThanksDialog();

        boolean moveNamesBelowAvatars = message.getType == MessageCard.GET_TYPE_LIKE;
        senderRow.setOrientation(moveNamesBelowAvatars
                ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        senderRow.setGravity(moveNamesBelowAvatars ? Gravity.START : Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams senderRowParams =
                (LinearLayout.LayoutParams) senderRow.getLayoutParams();
        senderRowParams.height = moveNamesBelowAvatars
                ? ViewGroup.LayoutParams.WRAP_CONTENT : ToolsUtil.dp2px(32);
        senderRow.setLayoutParams(senderRowParams);
        LinearLayout.LayoutParams senderNamesParams =
                (LinearLayout.LayoutParams) senderNames.getLayoutParams();
        senderNamesParams.width = moveNamesBelowAvatars
                ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
        senderNamesParams.weight = moveNamesBelowAvatars ? 0 : 1;
        senderNamesParams.leftMargin = moveNamesBelowAvatars ? 0 : ToolsUtil.dp2px(6);
        senderNamesParams.rightMargin = 0;
        senderNamesParams.topMargin = moveNamesBelowAvatars ? ToolsUtil.dp2px(2) : 0;
        senderNamesParams.gravity = moveNamesBelowAvatars ? Gravity.START : Gravity.CENTER_VERTICAL;
        senderNames.setLayoutParams(senderNamesParams);
        List<UserInfo> users = new ArrayList<>();
        if (message.user != null) {
            for (UserInfo user : message.user) if (user != null) users.add(user);
        }
        if (users == null || users.isEmpty()) {
            senderRow.setVisibility(View.GONE);
            avaterList.setVisibility(View.GONE);
        } else {
            senderRow.setVisibility(View.VISIBLE);
            avaterList.setVisibility(View.VISIBLE);
        }
        if (users == null || users.isEmpty()) {
            senderNames.setVisibility(View.GONE);
        } else {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < users.size(); i++) {
                if (i > 0) names.append("、");
                String name = users.get(i).name;
                names.append(name == null || name.isEmpty() ? "未知用户" : name);
            }
            senderNames.setText(names.toString());
            senderNames.setVisibility(View.VISIBLE);
        }
        for (int i = 0; users != null && i < users.size(); i++) {
            ImageView imageView = new ImageView(context);
            Glide.with(BiliTerminal.context)
                    .asDrawable()
                    .load(GlideUtil.url(users.get(i).avatar))
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(R.mipmap.akari)
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .apply(RequestOptions.circleCropTransform())
                    .into(imageView);
            imageView.setLayoutParams(new ViewGroup.LayoutParams(ToolsUtil.dp2px(32), ToolsUtil.dp2px(32)));
            imageView.setLeft(ToolsUtil.dp2px(3));
            int finalI = i;
            imageView.setOnClickListener(view1 -> {
                Intent intent = new Intent();
                intent.setClass(context, UserInfoActivity.class);
                intent.putExtra("mid", users.get(finalI).mid);
                context.startActivity(intent);
            });
            avaterList.addView(imageView);

            //这个View什么都没有，用来当间隔的
            View view = new View(context);
            view.setLayoutParams(new ViewGroup.LayoutParams(ToolsUtil.dp2px(3), ToolsUtil.dp2px(32)));
            avaterList.addView(view);
        }

        if (message.timeStamp != 0) {
            @SuppressLint("SimpleDateFormat") SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.SIMPLIFIED_CHINESE);
            pubdate.setText(sdf.format(message.timeStamp * 1000));
        } else pubdate.setText(message.timeDesc);

        action.setText(message.content == null ? "" : message.content);
        StringUtil.setCopy(action);
        bindThanks(message, context);

        boolean openReplyPage = message.getType == MessageCard.GET_TYPE_REPLY
                || message.getType == MessageCard.GET_TYPE_AT && "reply".equals(message.itemType);
        if (message.videoCard != null) {
            VideoCard childVideoCard = message.videoCard;
            VideoCardHolder holder = new VideoCardHolder(View.inflate(context, R.layout.cell_dynamic_video, extraCard));
            holder.showVideoCard(childVideoCard, context);
            holder.itemView.findViewById(R.id.videoCardView).setOnClickListener(view -> {
                if(message.getType==MessageCard.GET_TYPE_LIKE){openLikeTarget(context,message);return;}
                if (openReplyPage) {
                    openReplyNotification(context, message);
                    return;
                }
                if (message.getType == MessageCard.GET_TYPE_AT) {
                    openVideoTarget(context, message, childVideoCard.bvid);
                } else {
                    TerminalContext.getInstance().enterVideoDetailPage(context, 0, childVideoCard.bvid);
                }
            });
        }
        if (message.replyInfo != null || message.dynamicInfo != null) {
            Reply childReply = message.replyInfo != null ? message.replyInfo : message.dynamicInfo;
            ReplyCardHolder holder = new ReplyCardHolder(View.inflate(context, R.layout.cell_message_reply, extraCard));
            holder.showReplyCard(childReply);
            if (message.getType == MessageCard.GET_TYPE_LIKE && MessageTarget.DANMAKU.equals(message.itemType)) {
                boolean hasVideo = message.subjectId > 0 || !childReply.ofBvid.isEmpty();
                holder.tiptext.setText(hasVideo ? "查看弹幕所在视频" : "缺少弹幕所在视频的链接");
            }
            holder.itemView.findViewById(R.id.cardView).setOnClickListener(view -> {
                if(message.getType==MessageCard.GET_TYPE_LIKE){openLikeTarget(context,message);return;}
                if (openReplyPage) {
                    openReplyNotification(context, message);
                    return;
                }
                try {
                    if ("reply".equals(message.itemType)) {
                        long rootReply = getRootReplyId(message);
                        long seekReply = getReplyTargetId(message);
                        switch (message.businessId) {
                            case ReplyApi.REPLY_TYPE_VIDEO_CHILD:
                                openVideoReply(context, message, rootReply, seekReply, childReply);
                                break;
                            case ReplyApi.REPLY_TYPE_VIDEO:
                                if (message.subjectId > 0 && rootReply > 0 && seekReply > 0) {
                                    openVideoReply(context, message, rootReply, seekReply, childReply);
                                } else if (childReply.ofBvid != null && !childReply.ofBvid.isEmpty()) {
                                    TerminalContext.getInstance().enterVideoDetailPage(
                                            context, 0, childReply.ofBvid, null, rootReply, seekReply);
                                } else {
                                    MsgUtil.showMsg("这条消息缺少视频定位信息");
                                }
                                break;
                            case ReplyApi.REPLY_TYPE_DYNAMIC_CHILD:
                                if (message.subjectId > 0 && rootReply > 0) {
                                    Intent intent = new Intent(context, ReplyInfoActivity.class);
                                    intent.putExtra("rpid", rootReply);
                                    intent.putExtra("seekReply", seekReply);
                                    intent.putExtra("oid", message.subjectId);
                                    intent.putExtra("type", ReplyApi.REPLY_TYPE_PHOTO);
                                    context.startActivity(intent);
                                } else if (message.subjectId > 0) {
                                    TerminalContext.getInstance().enterDynamicDetailPage(
                                            context, message.subjectId, 0, seekReply);
                                } else {
                                    MsgUtil.showMsg("这条消息缺少评论定位信息");
                                }
                                break;
                            case ReplyApi.REPLY_TYPE_DYNAMIC:
                                TerminalContext.getInstance().enterDynamicDetailPage(context, message.subjectId, 0, seekReply);
                                break;
                            case ReplyApi.REPLY_TYPE_ARTICLE:
                                TerminalContext.getInstance().enterArticleDetailPage(context, message.subjectId, seekReply);
                                break;
                            default:
                                MsgUtil.showMsg("不支持这个类型喵：" + message.businessId);
                        }
                    } else switch (message.getType) {
                        case MessageCard.GET_TYPE_LIKE:
                        case MessageCard.GET_TYPE_AT:
                            switch (message.itemType) {
                                case "video":
                                    openVideoTarget(context, message, childReply.ofBvid);
                                    break;
                                case "reply":
                                    if (message.businessId == ReplyApi.REPLY_TYPE_VIDEO
                                            || message.businessId == ReplyApi.REPLY_TYPE_VIDEO_CHILD) {
                                        openVideoTarget(context, message, childReply.ofBvid);
                                    } else if (message.businessId == ReplyApi.REPLY_TYPE_PHOTO
                                            || message.businessId == ReplyApi.REPLY_TYPE_DYNAMIC) {
                                        openDynamicTarget(context, message);
                                    } else if (message.businessId == ReplyApi.REPLY_TYPE_ARTICLE) {
                                        TerminalContext.getInstance().enterArticleDetailPage(
                                                context, message.subjectId, getReplyTargetId(message));
                                    } else {
                                        MsgUtil.showMsg("不支持这个评论类型喵：" + message.businessId);
                                    }
                                    break;
                                case "dynamic":
                                case "album":
                                case "opus":
                                    openDynamicTarget(context, message);
                                    break;
                                case "article":
                                    TerminalContext.getInstance().enterArticleDetailPage(
                                            context, message.subjectId, getReplyTargetId(message));
                                    break;
                                default:
                                    MsgUtil.showMsg("不支持这个类型喵：" + message.itemType);
                            }
                            break;
                    }

                } catch (Exception e) {
                    MsgUtil.err("跳转出错？", e);
                }
            });
        }
        if (openReplyPage) {
            noticeCard.setOnClickListener(view -> openReplyNotification(context, message));
            action.setOnClickListener(view -> openReplyNotification(context, message));
        }
    }

    public void bindThanks(MessageCard message, Context context) {
        final long account = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        List<UserInfo> recipients = new ArrayList<>();
        Set<Long> recipientIds = new HashSet<>();
        for (UserInfo user : message.user == null ? java.util.Collections.<UserInfo>emptyList() : message.user) {
            if (user != null && user.mid > 0 && user.mid != account && recipientIds.add(user.mid)) recipients.add(user);
        }
        boolean canThankVideoLiker = account > 0 && message.getType == MessageCard.GET_TYPE_LIKE
                && "video".equals(message.itemType) && !recipients.isEmpty();
        likeThanks.setVisibility(canThankVideoLiker ? View.VISIBLE : View.GONE);
        likeThanks.setOnClickListener(canThankVideoLiker
                ? view -> chooseThankRecipient(recipients, context, account, message.id)
                : null);
        int thanked=0;
        for(UserInfo recipient:recipients)if(com.RobinNotBad.BiliClient.util.MessageThanksState.sent(account,message.id,recipient.mid))thanked++;
        boolean allThanked=!recipients.isEmpty()&&thanked==recipients.size();
        ((TextView)likeThanks).setText(allThanked?context.getString(R.string.message_like_thanked)
                :thanked>0?context.getString(R.string.message_like_thanks_partial,thanked,recipients.size())
                :context.getString(R.string.message_like_thanks));
        likeThanks.setEnabled(canThankVideoLiker&&!allThanked);
    }


    private void chooseThankRecipient(List<UserInfo> recipients, Context context, long account, long notice) {
        if (account != SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) return;
        if (recipients.size() == 1) {
            openThankDraft(context, recipients.get(0).mid, account, notice);
            return;
        }
        if (thanksDialog != null && thanksDialog.isShowing()) return;
        String[] names = new String[recipients.size()];
        for (int i = 0; i < names.length; i++) {
            String name = recipients.get(i).name;
            names[i] = name == null || name.isEmpty() ? "未知用户" : name;
            if(com.RobinNotBad.BiliClient.util.MessageThanksState.sent(account,notice,recipients.get(i).mid))
                names[i]+=" · "+context.getString(R.string.message_like_thanked);
        }
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.message_like_thanks_pick_user)
                .setItems(names, (ignored, which) -> {
                    if (which >= 0 && which < recipients.size())
                        openThankDraft(context, recipients.get(which).mid, account, notice);
                })
                .create();
        MsgUtil.prepareAlertDialog(dialog);
        thanksDialog = dialog;
        dialog.show();
    }

    private static void openThankDraft(Context context, long uid, long account, long notice) {
        if (uid <= 0 || account != SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) return;
        if(com.RobinNotBad.BiliClient.util.MessageThanksState.sent(account,notice,uid)){
            MsgUtil.showMsg(context.getString(R.string.message_like_thanked));return;
        }
        Intent intent = new Intent(context, PrivateMsgActivity.class)
                .putExtra("uid", uid)
                .putExtra("thanks_notice_id",notice).putExtra("thanks_account",account)
                .putExtra("draft", context.getString(R.string.message_like_thanks_draft));
        context.startActivity(intent);
    }

    private static void openLikeTarget(Context context,MessageCard message){
        String bvid=message.replyInfo!=null?message.replyInfo.ofBvid:message.videoCard!=null?message.videoCard.bvid:"";
        if("reply".equals(message.itemType)){
            long target=message.targetId>0?message.targetId:message.replyInfo==null?0:message.replyInfo.rpid;
            if(message.rootId>0&&message.subjectId>0){
                openReplyNotification(context, message);
            }else if(message.businessId==ReplyApi.REPLY_TYPE_VIDEO){
                if(message.subjectId<=0&&(bvid==null||bvid.isEmpty())){MsgUtil.showMsg("这条消息缺少视频定位信息");return;}
                long aid = MessageTarget.aidForVideoNavigation(message.subjectId, bvid);
                TerminalContext.getInstance().enterVideoDetailPage(context,aid,bvid,null,
                        message.rootId>0?message.rootId:target,target);
            }else if(target<=0){
                MsgUtil.showMsg("这条消息缺少评论定位信息");
            }else if(message.businessId==ReplyApi.REPLY_TYPE_ARTICLE){
                TerminalContext.getInstance().enterArticleDetailPage(context,message.subjectId,target);
            }else{
                long content=message.contentId>0?message.contentId:message.subjectId;
                if(content>0)TerminalContext.getInstance().enterDynamicDetailPage(context,content,0,target);
                else MsgUtil.showMsg("这条消息缺少动态定位信息");
            }
        }else if("video".equals(message.itemType)||MessageTarget.DANMAKU.equals(message.itemType)){
            if(message.subjectId<=0&&(bvid==null||bvid.isEmpty())){MsgUtil.showMsg("这条消息缺少视频定位信息");return;}
            long aid=MessageTarget.aidForVideoNavigation(message.subjectId,bvid);
            TerminalContext.getInstance().enterVideoDetailPage(context,aid,bvid);
        }else if("article".equals(message.itemType)){
            TerminalContext.getInstance().enterArticleDetailPage(context,message.subjectId,0);
        }else if("dynamic".equals(message.itemType)||"album".equals(message.itemType)||"opus".equals(message.itemType)){
            long content=message.contentId>0?message.contentId:message.subjectId;
            if(content>0)TerminalContext.getInstance().enterDynamicDetailPage(context,content,0,0);
            else MsgUtil.showMsg("这条消息缺少内容定位信息");
        }else{
            MsgUtil.showMsg("这类点赞通知暂不支持跳转");
        }
    }

    private static long getRootReplyId(MessageCard message) {
        if (message.rootId > 0) return message.rootId;
        if (message.sourceId > 0) return message.sourceId;
        if (message.targetId > 0) return message.targetId;
        return -1;
    }

    private static long getReplyTargetId(MessageCard message) {
        if (message.sourceId > 0) return message.sourceId;
        if (message.targetId > 0) return message.targetId;
        return message.rootId > 0 ? message.rootId : -1;
    }

    private static void openReplyNotification(Context context, MessageCard message) {
        String sourceUrl = sourceWebUrl(message.itemUri);
        MessageTarget nativeTarget = MessageTarget.fromUri(message.nativeUri);
        MessageTarget webTarget = MessageTarget.fromUri(sourceUrl != null ? sourceUrl : message.itemUri);
        long articleId = sourceIdFromPath(sourceUrl, SOURCE_ARTICLE_PATH);
        long opusId = sourceIdFromPath(sourceUrl, SOURCE_OPUS_PATH);
        ContentType type = replyContentType(message, nativeTarget, webTarget, articleId, opusId);
        long oid = message.subjectId;
        if (oid <= 0 && type != null) {
            if (nativeTarget.type == type.getTypeCode()) oid = nativeTarget.oid;
            if (oid <= 0 && webTarget.type == type.getTypeCode()) oid = webTarget.oid;
        }
        long explicitRoot = firstPositive(message.rootId, nativeTarget.root, webTarget.root);
        boolean like = message.getType == MessageCard.GET_TYPE_LIKE;
        long target = like ? firstPositive(message.targetId, explicitRoot)
                : firstPositive(message.sourceId, nativeTarget.reply, webTarget.reply, message.targetId, explicitRoot);
        long root = firstPositive(explicitRoot, "reply".equals(message.itemType) ? message.targetId : -1,
                target, message.targetId);
        String bvid = !webTarget.bvid.isEmpty() ? webTarget.bvid : nativeTarget.bvid;
        long sourceId = oid;
        if (type == ContentType.Video) {
            sourceId = !bvid.isEmpty() ? 0 : firstPositive(webTarget.oid, nativeTarget.oid,
                    message.businessId == ReplyApi.REPLY_TYPE_VIDEO || "video".equals(message.itemType) ? oid : -1);
        } else if (type == ContentType.Photo || type == ContentType.Dynamic) {
            sourceId = firstPositive(webTarget.contentId, nativeTarget.contentId, opusId, message.contentId,
                    "dynamic".equals(message.itemType) ? oid : -1);
        } else if (type == ContentType.Article || type == ContentType.Opus) {
            sourceId = firstPositive(articleId, opusId, message.contentId, oid);
        } else if (type == null) {
            sourceId = firstPositive(webTarget.oid, nativeTarget.oid, webTarget.contentId,
                    nativeTarget.contentId, message.contentId);
        }

        String preview = message.content;
        if (like && message.replyInfo != null && message.replyInfo.message != null
                && message.replyInfo.message.length() > 0) {
            preview = message.replyInfo.message.toString();
        }
        context.startActivity(new Intent(context, ReplyInfoActivity.class)
                .putExtra("rpid", root)
                .putExtra("seekReply", target)
                .putExtra("oid", oid)
                .putExtra("type", type != null ? type.getTypeCode() : -1)
                .putExtra(ReplyInfoActivity.EXTRA_SHOW_SOURCE_PAGE, true)
                .putExtra(ReplyInfoActivity.EXTRA_SOURCE_ID, sourceId)
                .putExtra(ReplyInfoActivity.EXTRA_SOURCE_BVID, bvid)
                .putExtra(ReplyInfoActivity.EXTRA_SOURCE_URL, sourceUrl)
                .putExtra(ReplyInfoActivity.EXTRA_REPLY_PREVIEW, preview));
    }

    private static ContentType replyContentType(MessageCard message, MessageTarget nativeTarget,
                                                MessageTarget webTarget, long articleId, long opusId) {
        for (MessageTarget link : new MessageTarget[]{nativeTarget, webTarget}) {
            if ("reply".equals(link.kind) && link.root > 0 && link.oid > 0 && link.type > 0) {
                try {
                    return ContentType.getContentType(link.type);
                } catch (ContentType.TerminalIllegalTypeCodeException ignored) { }
            }
        }
        if (message.businessId > 0) {
            try {
                return ContentType.getContentType(message.businessId);
            } catch (ContentType.TerminalIllegalTypeCodeException ignored) { }
        }
        if ("article".equals(message.itemType) || articleId > 0) return ContentType.Article;
        if ("album".equals(message.itemType)) return ContentType.Photo;
        if ("dynamic".equals(message.itemType) || webTarget.contentId > 0 || nativeTarget.contentId > 0)
            return ContentType.Dynamic;
        if ("opus".equals(message.itemType) || opusId > 0) return ContentType.Opus;
        if (message.businessId == ReplyApi.REPLY_TYPE_VIDEO_CHILD || "video".equals(message.itemType)
                || "video".equals(webTarget.kind) || !webTarget.bvid.isEmpty() || !nativeTarget.bvid.isEmpty())
            return ContentType.Video;
        return null;
    }

    private static long firstPositive(long... ids) {
        for (long id : ids) if (id > 0) return id;
        return -1;
    }

    private static String sourceWebUrl(String value) {
        if (value == null || value.isEmpty()) return null;
        String url = value.trim();
        if (url.startsWith("//")) url = "https:" + url;
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || host == null)
            return null;
        host = host.toLowerCase(Locale.ROOT);
        return host.equals("bilibili.com") || host.endsWith(".bilibili.com") || host.equals("b23.tv") ? url : null;
    }

    private static long sourceIdFromPath(String url, Pattern pattern) {
        if (url == null) return -1;
        String path = Uri.parse(url).getPath();
        if (path == null) return -1;
        Matcher match = pattern.matcher(path);
        if (!match.matches()) return -1;
        try {
            return Long.parseLong(match.group(1));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static void openVideoReply(Context context, MessageCard message,
                                       long rootReply, long seekReply, Reply childReply) {
        openVideoTarget(context, message, childReply.ofBvid, rootReply, seekReply);
    }

    private static void openVideoTarget(Context context, MessageCard message, String bvid) {
        openVideoTarget(context, message, bvid,
                getRootReplyId(message), getReplyTargetId(message));
    }

    private static void openVideoTarget(Context context, MessageCard message, String bvid,
                                        long rootReply, long seekReply) {
        if (message.subjectId > 0 && rootReply > 0 && seekReply > 0) {
            Intent intent = new Intent(context, ReplyInfoActivity.class);
            intent.putExtra("rpid", rootReply);
            intent.putExtra("seekReply", seekReply);
            intent.putExtra("oid", message.subjectId);
            intent.putExtra("type", ReplyApi.REPLY_TYPE_VIDEO);
            context.startActivity(intent);
        } else if (bvid != null && !bvid.isEmpty()) {
            TerminalContext.getInstance().enterVideoDetailPage(
                    context, 0, bvid, null, rootReply, seekReply);
        } else {
            MsgUtil.showMsg("这条消息缺少视频定位信息");
        }
    }

    private static void openDynamicTarget(Context context, MessageCard message) {
        long rootReply = getRootReplyId(message);
        long seekReply = getReplyTargetId(message);
        long contentId = message.contentId > 0 ? message.contentId : message.subjectId;
        if (contentId <= 0) {
            MsgUtil.showMsg("这条消息缺少动态定位信息");
            return;
        }
        if (rootReply > 0 && seekReply > 0 && rootReply != seekReply
                && (message.businessId == ReplyApi.REPLY_TYPE_PHOTO
                || message.businessId == ReplyApi.REPLY_TYPE_DYNAMIC)) {
            Intent intent = new Intent(context, ReplyInfoActivity.class);
            intent.putExtra("rpid", rootReply);
            intent.putExtra("seekReply", seekReply);
            intent.putExtra("oid", message.subjectId);
            intent.putExtra("type", message.businessId);
            context.startActivity(intent);
        } else {
            TerminalContext.getInstance().enterDynamicDetailPage(
                    context, contentId, 0, seekReply);
        }
    }
}
