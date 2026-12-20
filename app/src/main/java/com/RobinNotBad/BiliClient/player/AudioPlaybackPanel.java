package com.RobinNotBad.BiliClient.player;

import android.content.Context;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.bumptech.glide.Glide;

public final class AudioPlaybackPanel extends FrameLayout {
    public interface Actions {
        void play();
        void seek(long position);
        void skip(boolean next);
        void more();
        void subtitles();
        void controls();
        boolean hold(float x, float y);
        void holdTouch(MotionEvent event);
        void releaseHold();
    }

    private final TextView title, status, caption, time;
    private final ScrollView reader;
    private final SeekBar progress;
    private final ImageView cover;
    private final ImageButton play, cc;
    private Actions actions;
    private boolean dragging, locked, playing, subtitlesSelected;
    private String coverSource = "";
    private long position, duration;
    private float downX, downY;
    private boolean blankTap, holding;
    private int availableHeight;
    private int titleLines = 2;

    private final Runnable beginHold = () -> {
        if (locked || actions == null || !actions.hold(downX, downY)) return;
        holding = true;
        blankTap = false;
        long now = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    };

    public AudioPlaybackPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        LayoutInflater.from(context).inflate(R.layout.view_audio_player, this, true);
        reader = findViewById(R.id.audio_reader);
        title = findViewById(R.id.audio_title);
        status = findViewById(R.id.audio_subtitle);
        caption = findViewById(R.id.audio_caption);
        time = findViewById(R.id.audio_time);
        progress = findViewById(R.id.audio_progress);
        cover = findViewById(R.id.audio_cover);
        play = findViewById(R.id.audio_play);
        cc = findViewById(R.id.audio_cc);
        click(R.id.audio_play, () -> actions.play());
        click(R.id.audio_previous, () -> actions.skip(false));
        click(R.id.audio_next, () -> actions.skip(true));
        click(R.id.audio_more, () -> actions.more());
        click(R.id.audio_cc, () -> actions.subtitles());
        click(R.id.audio_rewind, () -> seekRelative(false));
        click(R.id.audio_forward, () -> seekRelative(true));
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }

            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) showTime(value);
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                if (!locked && actions != null && bar.isEnabled()) actions.seek(bar.getProgress());
            }
        });
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    private void click(int id, Runnable action) {
        findViewById(id).setOnClickListener(view -> {
            if (!locked && actions != null && view.isEnabled()) action.run();
        });
    }

    private int seekSeconds() {
        return PlaybackVolume.seekSeconds(SharedPreferencesUtil.getInt(PlaybackVolume.SEEK_SECONDS, 10));
    }

    private void seekRelative(boolean forward) {
        long target = position + (forward ? 1 : -1) * seekSeconds() * 1000L;
        actions.seek(Math.max(0, Math.min(duration, target)));
    }

    private void showTime(long value) {
        setText(time, StringUtil.toTime((int) (value / 1000)) + " / " + StringUtil.toTime((int) (duration / 1000)));
    }

    private void enabled(int id, boolean value) {
        View view = findViewById(id);
        if (view.isEnabled() == value && view.getAlpha() == (value ? 1f : .35f)) return;
        view.setEnabled(value);
        view.setAlpha(value ? 1f : .35f);
    }

    public void update(String name, String description, long value, long total, boolean isPlaying,
                       boolean ready, boolean isLocked, boolean previous, boolean next, boolean allowSubtitles) {
        locked = isLocked;
        if (locked) {
            removeCallbacks(beginHold);
            blankTap = false;
            if (holding && actions != null) actions.releaseHold();
            holding = false;
        }
        position = Math.max(0, value);
        duration = Math.max(0, total);
        setText(title, name);
        setText(status, description);
        if (playing != isPlaying || play.getTag() == null) {
            playing = isPlaying;
            play.setTag(isPlaying);
            play.setImageResource(playing ? R.drawable.btn_player_pause : R.drawable.btn_player_play);
            play.setContentDescription(getResources().getString(playing ? R.string.audio_pause : R.string.audio_play));
        }
        progress.setMax((int) Math.min(Integer.MAX_VALUE, duration));
        progress.setEnabled(ready && !locked && duration > 0);
        if (!dragging) {
            progress.setProgress((int) Math.min(Integer.MAX_VALUE, position));
            showTime(position);
        }
        enabled(R.id.audio_play, ready && !locked);
        enabled(R.id.audio_previous, ready && !locked && previous);
        enabled(R.id.audio_next, ready && !locked && next);
        enabled(R.id.audio_more, !locked);
        enabled(R.id.audio_cc, allowSubtitles && !locked);
        enabled(R.id.audio_volume_down, !locked);
        enabled(R.id.audio_volume_up, !locked);
        enabled(R.id.audio_rewind, ready && !locked && duration > 0);
        enabled(R.id.audio_forward, ready && !locked && duration > 0);
        setText(findViewById(R.id.audio_rewind), "−" + seekSeconds() + "s");
        setText(findViewById(R.id.audio_forward), "+" + seekSeconds() + "s");
    }

    private static void setText(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    public void setSubtitleSelected(boolean selected) {
        if (selected == subtitlesSelected) return;
        subtitlesSelected = selected;
        cc.setImageResource(selected ? R.mipmap.subtitle_on : R.mipmap.subtitle_off);
        cc.setSelected(selected);
        cc.setContentDescription(getResources().getString(
                selected ? R.string.audio_subtitles_on : R.string.audio_subtitles));
        fitReader();
    }

    public void setCaption(String text) {
        if (text.contentEquals(caption.getText())) return;
        setText(caption, text);
        caption.setVisibility(text.isEmpty() ? GONE : VISIBLE);
        fitReader();
        reader.scrollTo(0, 0);
    }

    public void setLoadingOverlayVisible(boolean visible) {
        reader.setVisibility(visible ? INVISIBLE : VISIBLE);
    }

    public void setCover(String source) {
        source = source == null ? "" : source;
        if (source.equals(coverSource)) return;
        coverSource = source;
        Glide.with(this).load(source.isEmpty() ? null : GlideUtil.url(source)).override(160, 90).centerCrop()
                .placeholder(R.drawable.icon_audio_only_on).error(R.drawable.icon_audio_only_on).into(cover);
        fitReader();
    }

    public void fit(int width, int height, int header, int left, int top, int right, int bottom, boolean round) {
        if (width <= 0 || height <= 0) return;
        int gap = dp(8);
        int safeSize = Math.round(Math.min(width, height) * .70f);
        int x = round ? (width - safeSize) / 2 : gap;
        int y = round ? (height - safeSize) / 2 : gap;
        int l = Math.max(x, left), r = Math.max(x, right);
        int t = Math.max(header + gap, Math.max(y, top)), b = Math.max(y, bottom + gap);
        if (l != getPaddingLeft() || r != getPaddingRight() || t != getPaddingTop() || b != getPaddingBottom()) {
            setPadding(l, t, r, b);
        }
        int heightInside = Math.max(0, height - t - b);
        if (heightInside == availableHeight) return;
        availableHeight = heightInside;
        boolean compact = heightInside < dp(190);
        setHeight(findViewById(R.id.audio_transport), dp(compact ? 34 : 42));
        setHeight(findViewById(R.id.audio_actions), dp(compact ? 34 : 40));
        setHeight(progress, dp(compact ? 20 : 24));
        fitReader();
    }

    private void fitReader() {
        cover.setVisibility(!coverSource.isEmpty() && availableHeight >= dp(subtitlesSelected ? 325 : 270)
                ? VISIBLE : GONE);
        boolean shortReader = availableHeight < dp(155);
        int lines = shortReader || subtitlesSelected && availableHeight < dp(225) ? 1 : 2;
        if (titleLines != lines) {
            titleLines = lines;
            title.setMaxLines(lines);
        }
        // On the shortest screens the caption has priority over secondary playback status.
        status.setVisibility(shortReader || subtitlesSelected && availableHeight < dp(170) ? GONE : VISIBLE);
        title.setVisibility(shortReader && caption.getVisibility() == VISIBLE ? GONE : VISIBLE);
    }

    private static void setHeight(View view, int height) {
        android.view.ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            view.setLayoutParams(params);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean touchesControl(float x, float y) {
        android.graphics.Rect bounds = new android.graphics.Rect();
        for (int id : new int[]{R.id.audio_progress, R.id.audio_transport, R.id.audio_actions}) {
            View view = findViewById(id);
            view.getDrawingRect(bounds);
            offsetDescendantRectToMyCoords(view, bounds);
            if (bounds.contains((int) x, (int) y)) return true;
        }
        return false;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (locked) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            holding = false;
            downX = event.getX();
            downY = event.getY();
            blankTap = !touchesControl(downX, downY);
            removeCallbacks(beginHold);
            if (blankTap) postDelayed(beginHold, ViewConfiguration.getLongPressTimeout());
        }
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        if (event.getPointerCount() != 1 || Math.abs(event.getX() - downX) > slop
                || Math.abs(event.getY() - downY) > slop || action == MotionEvent.ACTION_CANCEL) {
            blankTap = false;
            removeCallbacks(beginHold);
        }
        if (action == MotionEvent.ACTION_UP) removeCallbacks(beginHold);
        if (holding) {
            if (actions != null) actions.holdTouch(event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                holding = false;
                if (actions != null) actions.releaseHold();
            }
            return true;
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP && blankTap && actions != null) actions.controls();
        return handled;
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(beginHold);
        super.onDetachedFromWindow();
    }
}
