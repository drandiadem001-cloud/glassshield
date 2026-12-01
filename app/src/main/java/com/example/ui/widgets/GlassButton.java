package com.example.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.example.util.UiUtils;

/**
 * Custom glass button with translucent surface, crisp rounded clipping, subtle top highlight,
 * optional accent border, minimum 48dp touch target, and smooth 60fps press scale feedback.
 *
 * <p>Purpose: Standardized tactile button used across Main, Settings, and Lock screens.
 *
 * <p>How to modify: Call {@link #setStyle(int, int, int)} or {@link #setCornerRadiusDp(int)}
 * to adapt shape and accent glow dynamically.
 */
public final class GlassButton extends FrameLayout {

    private final TextView labelView;
    private ValueAnimator scaleAnim;
    private int cornerRadiusDp = UiUtils.RADIUS_CARD_DP;
    private int currentFill = UiUtils.COLOR_GLASS_FILL;
    private int currentBorder = UiUtils.COLOR_GLASS_BORDER;

    public GlassButton(Context context, int viewId, String text) {
        super(context);
        setId(viewId);
        setClickable(true);
        setFocusable(true);
        setMinimumHeight(UiUtils.dp(context, 52));
        setMinimumWidth(UiUtils.dp(context, UiUtils.MIN_TOUCH_DP));
        setElevation(UiUtils.dpF(context, 4));

        labelView = new TextView(context);
        labelView.setText(text);
        labelView.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        labelView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelView.setGravity(Gravity.CENTER);
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        int padH = UiUtils.dp(context, 18);
        int padV = UiUtils.dp(context, 12);
        labelView.setPadding(padH, padV, padH, padV);

        LayoutParams lp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        addView(labelView, lp);

        setStyle(UiUtils.COLOR_GLASS_FILL, UiUtils.COLOR_GLASS_BORDER, UiUtils.COLOR_TEXT_PRIMARY);
    }

    public void setText(String text) {
        labelView.setText(text);
    }

    public void setTextSizeSp(float sp) {
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    }

    /**
     * Updates the corner radius and refreshes background and outline clipping immediately.
     */
    public void setCornerRadiusDp(int radiusDp) {
        this.cornerRadiusDp = radiusDp;
        setStyle(currentFill, currentBorder, labelView.getCurrentTextColor());
    }

    /**
     * Updates the glass fill, 1dp border, outline radius, and label color.
     */
    public void setStyle(int fillColor, int borderColor, int textColor) {
        this.currentFill = fillColor;
        this.currentBorder = borderColor;
        setBackground(UiUtils.createGlassDrawable(getContext(), cornerRadiusDp, fillColor, borderColor));
        UiUtils.applyRoundedOutline(this, UiUtils.dpF(getContext(), cornerRadiusDp));
        labelView.setTextColor(textColor);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return super.onTouchEvent(event);
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animateScaleTo(0.96f, 110L);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animateScaleTo(1.0f, 180L);
                break;
        }
        return super.onTouchEvent(event);
    }

    private void animateScaleTo(float target, long durationMs) {
        if (scaleAnim != null) {
            scaleAnim.cancel();
        }
        scaleAnim = ValueAnimator.ofFloat(getScaleX(), target);
        scaleAnim.setDuration(durationMs);
        scaleAnim.setInterpolator(new DecelerateInterpolator());
        scaleAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float s = (Float) animation.getAnimatedValue();
                setScaleX(s);
                setScaleY(s);
            }
        });
        scaleAnim.start();
    }
}
