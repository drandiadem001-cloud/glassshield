package com.example.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.example.util.UiUtils;

/**
 * Custom-drawn glass toggle switch replacing stock Android Switch.
 *
 * <p>Purpose: Renders a labeled toggle row with a minimum 48dp touch height, animated
 * glass pill track, RTL support, and smooth 240ms thumb slide.
 *
 * <p>How to modify: Attach an {@link OnCheckedChangeListener} to observe user toggles.
 */
public final class GlassSwitchView extends LinearLayout {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(boolean checked);
    }

    private final TextView labelView;
    private final TogglePillView pillView;
    private boolean checked;
    private float thumbProgress; // 0f = OFF, 1f = ON
    private ValueAnimator anim;
    private OnCheckedChangeListener listener;

    public GlassSwitchView(
            Context context,
            int viewId,
            String label,
            boolean initialChecked,
            int accentColor) {
        super(context);
        setId(viewId);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClickable(true);
        setFocusable(true);
        setMinimumHeight(UiUtils.dp(context, UiUtils.MIN_TOUCH_DP));
        int padV = UiUtils.dp(context, 6);
        setPadding(0, padV, 0, padV);

        this.checked = initialChecked;
        this.thumbProgress = initialChecked ? 1f : 0f;

        labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        labelView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams labelLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        labelLp.setMarginEnd(UiUtils.dp(context, 12));
        addView(labelView, labelLp);

        pillView = new TogglePillView(context, accentColor);
        LayoutParams pillLp = new LayoutParams(
                UiUtils.dp(context, 54), UiUtils.dp(context, 32));
        addView(pillView, pillLp);

        setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                setChecked(!checked, true);
            }
        });
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
        this.listener = listener;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean newChecked, boolean notify) {
        if (this.checked == newChecked) {
            return;
        }
        this.checked = newChecked;
        animateThumb(newChecked ? 1f : 0f);
        if (notify && listener != null) {
            listener.onCheckedChanged(newChecked);
        }
    }

    private void animateThumb(float target) {
        if (anim != null) {
            anim.cancel();
        }
        anim = ValueAnimator.ofFloat(thumbProgress, target);
        anim.setDuration(240L);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                thumbProgress = (Float) animation.getAnimatedValue();
                pillView.invalidate();
            }
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        super.onDetachedFromWindow();
    }

    private final class TogglePillView extends View {

        private final int accentColor;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pillRect = new RectF();
        private final float padPx;

        TogglePillView(Context context, int accentColor) {
            super(context);
            this.accentColor = accentColor;
            this.padPx = UiUtils.dpF(context, 3);
            trackPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Math.max(1f, UiUtils.dpF(context, 1)));
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbPaint.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            float radius = h * 0.5f;
            pillRect.set(1f, 1f, w - 1f, h - 1f);

            int offFill = UiUtils.COLOR_GLASS_FILL;
            int onFill = (accentColor & 0x00FFFFFF) | 0x66000000;
            trackPaint.setColor(blendColor(offFill, onFill, thumbProgress));

            int offBorder = UiUtils.COLOR_GLASS_BORDER;
            int onBorder = (accentColor & 0x00FFFFFF) | 0xCC000000;
            borderPaint.setColor(blendColor(offBorder, onBorder, thumbProgress));

            canvas.drawRoundRect(pillRect, radius, radius, trackPaint);
            canvas.drawRoundRect(pillRect, radius, radius, borderPaint);

            float thumbR = (h - padPx * 2f) * 0.5f;
            float startX = padPx + thumbR;
            float endX = w - padPx - thumbR;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float effectiveProgress = rtl ? (1f - thumbProgress) : thumbProgress;
            float cx = startX + (endX - startX) * effectiveProgress;

            canvas.drawCircle(cx, h * 0.5f, thumbR, thumbPaint);
        }

        private int blendColor(int c1, int c2, float t) {
            int a1 = (c1 >>> 24) & 0xFF;
            int r1 = (c1 >>> 16) & 0xFF;
            int g1 = (c1 >>> 8) & 0xFF;
            int b1 = c1 & 0xFF;

            int a2 = (c2 >>> 24) & 0xFF;
            int r2 = (c2 >>> 16) & 0xFF;
            int g2 = (c2 >>> 8) & 0xFF;
            int b2 = c2 & 0xFF;

            int a = Math.round(a1 + (a2 - a1) * t);
            int r = Math.round(r1 + (r2 - r1) * t);
            int g = Math.round(g1 + (g2 - g1) * t);
            int b = Math.round(b1 + (b2 - b1) * t);
            return (a << 24) | (r << 16) | (g << 8) | b;
        }
    }
}
