package com.example.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.example.util.UiUtils;

/**
 * Custom-drawn glass slider replacing stock Android SeekBar.
 *
 * <p>Purpose: Renders a labeled range control with translucent glass track, accent-colored
 * active progress bar, glowing glass thumb, RTL-aware directionality, and 48dp+ touch target.
 *
 * <p>How to modify: Attach an {@link OnValueChangeListener} to receive live integer updates
 * during drags and taps.
 */
public final class GlassSliderView extends LinearLayout {

    public interface OnValueChangeListener {
        void onValueChanged(int value);
    }

    private final TextView labelView;
    private final TextView valueView;
    private final SliderBarView barView;
    private final int minValue;
    private final int maxValue;
    private final String unitSuffix;
    private int currentValue;
    private OnValueChangeListener listener;

    public GlassSliderView(
            Context context,
            int viewId,
            String label,
            int minValue,
            int maxValue,
            int initialValue,
            int accentColor,
            String unitSuffix) {
        super(context);
        setId(viewId);
        setOrientation(VERTICAL);
        this.minValue = minValue;
        this.maxValue = Math.max(minValue + 1, maxValue);
        this.unitSuffix = unitSuffix != null ? unitSuffix : "";
        this.currentValue = clamp(initialValue);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        labelView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams labelLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        headerRow.addView(labelView, labelLp);

        valueView = new TextView(context);
        valueView.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        valueView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        valueView.setSingleLine(true);
        headerRow.addView(valueView);

        addView(headerRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        barView = new SliderBarView(context, accentColor);
        LayoutParams barLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, UiUtils.dp(context, 48));
        addView(barView, barLp);

        updateValueLabel();
    }

    public void setOnValueChangeListener(OnValueChangeListener listener) {
        this.listener = listener;
    }

    public void setValue(int value) {
        this.currentValue = clamp(value);
        updateValueLabel();
        barView.invalidate();
    }

    public int getValue() {
        return currentValue;
    }

    private int clamp(int v) {
        return Math.max(minValue, Math.min(maxValue, v));
    }

    private void updateValueLabel() {
        valueView.setText(currentValue + unitSuffix);
    }

    /**
     * Custom Canvas track & thumb view with zero allocations in onDraw.
     */
    private final class SliderBarView extends View {

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF fillRect = new RectF();
        private final float thumbRadius;
        private final float trackHeight;
        private final float padH;

        SliderBarView(Context context, int accentColor) {
            super(context);
            this.thumbRadius = UiUtils.dpF(context, 11);
            this.trackHeight = UiUtils.dpF(context, 8);
            this.padH = thumbRadius + UiUtils.dpF(context, 4);

            trackPaint.setColor(UiUtils.COLOR_GLASS_FILL);
            trackPaint.setStyle(Paint.Style.FILL);

            trackBorderPaint.setColor(UiUtils.COLOR_GLASS_BORDER);
            trackBorderPaint.setStyle(Paint.Style.STROKE);
            trackBorderPaint.setStrokeWidth(Math.max(1f, UiUtils.dpF(context, 1)));

            fillPaint.setColor(accentColor);
            fillPaint.setStyle(Paint.Style.FILL);

            thumbPaint.setColor(0xFFFFFFFF);
            thumbPaint.setStyle(Paint.Style.FILL);

            thumbBorderPaint.setColor(accentColor);
            thumbBorderPaint.setStyle(Paint.Style.STROKE);
            thumbBorderPaint.setStrokeWidth(UiUtils.dpF(context, 2.2f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= padH * 2f) {
                return;
            }
            float cy = h * 0.5f;
            float left = padH;
            float right = w - padH;
            float top = cy - trackHeight * 0.5f;
            float bottom = cy + trackHeight * 0.5f;
            float trackRadius = trackHeight * 0.5f;

            trackRect.set(left, top, right, bottom);
            canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint);
            canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackBorderPaint);

            float fraction = (currentValue - minValue) / (float) (maxValue - minValue);
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float thumbX = rtl
                    ? right - fraction * (right - left)
                    : left + fraction * (right - left);

            if (rtl) {
                fillRect.set(thumbX, top, right, bottom);
            } else {
                fillRect.set(left, top, thumbX, bottom);
            }
            canvas.drawRoundRect(fillRect, trackRadius, trackRadius, fillPaint);

            canvas.drawCircle(thumbX, cy, thumbRadius, thumbPaint);
            canvas.drawCircle(thumbX, cy, thumbRadius, thumbBorderPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN
                    || action == MotionEvent.ACTION_MOVE
                    || action == MotionEvent.ACTION_UP) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                updateFromTouchX(event.getX());
                return true;
            }
            return super.onTouchEvent(event);
        }

        private void updateFromTouchX(float x) {
            float left = padH;
            float right = getWidth() - padH;
            if (right <= left) {
                return;
            }
            float ratio = Math.max(0f, Math.min(1f, (x - left) / (right - left)));
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
                ratio = 1f - ratio;
            }
            int nextVal = clamp(Math.round(minValue + ratio * (maxValue - minValue)));
            if (nextVal != currentValue) {
                currentValue = nextVal;
                updateValueLabel();
                invalidate();
                if (listener != null) {
                    listener.onValueChanged(currentValue);
                }
            }
        }
    }
}
