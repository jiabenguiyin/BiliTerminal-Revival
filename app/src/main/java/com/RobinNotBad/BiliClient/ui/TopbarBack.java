package com.RobinNotBad.BiliClient.ui;

import android.annotation.SuppressLint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/** Keeps the bar's click and long-click actions while filtering touches in the local range. */
public final class TopbarBack {
    private TopbarBack() {}

    @SuppressLint("ClickableViewAccessibility")
    public static void bind(View top, TextView title, Runnable back) {
        top.setOnClickListener(view -> {
            if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TOPBAR_BACK_DISABLED, false)) back.run();
        });
        if (!(top instanceof ViewGroup) || title == null) return;

        top.setOnTouchListener(new View.OnTouchListener() {
            private final Rect titleBounds = new Rect();
            private boolean startedOnTitle;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.TOPBAR_BACK_FULL_WIDTH, true)) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startedOnTitle = hitsTitle((ViewGroup) top, title, titleBounds, event);
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        startedOnTitle = false;
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!startedOnTitle || !hitsTitle((ViewGroup) top, title, titleBounds, event)) {
                            // Cancel the click while leaving the normal long-press handling intact.
                            MotionEvent cancel = MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            view.onTouchEvent(cancel);
                            cancel.recycle();
                            return true;
                        }
                        break;
                }
                return false;
            }
        });
    }

    private static boolean hitsTitle(ViewGroup top, TextView title, Rect bounds, MotionEvent event) {
        if (!title.isShown()) return false;
        title.getDrawingRect(bounds);
        top.offsetDescendantRectToMyCoords(title, bounds);
        float x = event.getX() - bounds.left;
        float y = event.getY() - bounds.top;
        if (x < 0 || x >= bounds.width() || y < 0 || y >= bounds.height()) return false;

        float padding = 4 * title.getResources().getDisplayMetrics().density;
        Drawable[] drawables = title.getCompoundDrawables();
        int left = title.getPaddingLeft();
        int right = title.getWidth() - title.getPaddingRight();
        if (drawables[0] != null && inRange(x, left, left + drawables[0].getBounds().width(), padding)) return true;
        if (drawables[2] != null && inRange(x, right - drawables[2].getBounds().width(), right, padding)) return true;

        Layout layout = title.getLayout();
        if (layout == null || layout.getLineCount() == 0) return false;
        int contentLeft = title.getCompoundPaddingLeft();
        int contentRight = title.getWidth() - title.getCompoundPaddingRight();
        float textY = y - title.getTotalPaddingTop() + title.getScrollY();
        int line = layout.getLineForVertical((int) textY);
        int textOrigin = contentLeft - title.getScrollX();
        float textLeft = Math.max(contentLeft, textOrigin + layout.getLineLeft(line));
        float textRight = Math.min(contentRight, textOrigin + layout.getLineRight(line));
        return inRange(x, textLeft, textRight, padding);
    }

    private static boolean inRange(float x, float left, float right, float padding) {
        return right > left && x >= left - padding && x <= right + padding;
    }
}
