package com.example.ui.widgets;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;
import com.example.util.UiUtils;

/**
 * Custom Canvas-drawn animated glass loading ring (no stock ProgressBar).
 *
 * <p>Purpose: Provides a smooth 60fps glowing spinner during background app-list loading.
 *
 * <p>How to modify: Adjust {@link #arcPaint} stroke or sweep angle.
 */
public final class GlassLoadingView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private ValueAnimator animator;
    private float angle = 0f;

    public GlassLoadingView(Context context, int viewId) {
        super(context);
        setId(viewId);

        float stroke = UiUtils.dpF(context, 4);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(UiUtils.COLOR_GLASS_BORDER);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setColor(UiUtils.COLOR_ACCENT_FREEZE);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startSpinner();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpinner();
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            startSpinner();
        } else {
            stopSpinner();
        }
    }

    private void startSpinner() {
        if (animator != null) {
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(1000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                angle = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    private void stopSpinner() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0f) {
            return;
        }
        float pad = UiUtils.dpF(getContext(), 6);
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float r = size * 0.5f - pad;
        arcRect.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawCircle(cx, cy, r, trackPaint);
        canvas.drawArc(arcRect, angle, 110f, false, arcPaint);
    }
}
