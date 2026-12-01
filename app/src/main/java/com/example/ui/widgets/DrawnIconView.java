package com.example.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import com.example.util.UiUtils;

/**
 * Programmatic Canvas-drawn icon View for navigation, status indicators, and cards.
 *
 * <p>Purpose: Draws crisp vector icons purely in Java without PNG/XML vector dependencies,
 * automatically mirroring directional icons in RTL layouts.
 *
 * <p>How to modify: Add a new {@link IconType} enum value and draw branch in {@link #onDraw(Canvas)}.
 */
public final class DrawnIconView extends View {

    public enum IconType {
        BACK,
        CHECK,
        LOCK,
        SHIELD
    }

    private final IconType iconType;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private int iconColor = UiUtils.COLOR_TEXT_PRIMARY;

    public DrawnIconView(Context context, IconType type, int color) {
        super(context);
        this.iconType = type;
        this.iconColor = color;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setColor(color);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(color);
    }

    public void setIconColor(int color) {
        this.iconColor = color;
        strokePaint.setColor(color);
        fillPaint.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float size = Math.min(w, h);
        if (size <= 0f) {
            return;
        }
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float r = size * 0.28f;
        strokePaint.setStrokeWidth(Math.max(2f, size * 0.085f));
        strokePaint.setColor(iconColor);
        fillPaint.setColor(iconColor);

        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;

        path.reset();
        switch (iconType) {
            case BACK: {
                canvas.save();
                if (rtl) {
                    canvas.scale(-1f, 1f, cx, cy);
                }
                path.moveTo(cx + r * 0.65f, cy);
                path.lineTo(cx - r * 0.65f, cy);
                path.moveTo(cx - r * 0.1f, cy - r * 0.55f);
                path.lineTo(cx - r * 0.65f, cy);
                path.lineTo(cx - r * 0.1f, cy + r * 0.55f);
                canvas.drawPath(path, strokePaint);
                canvas.restore();
                break;
            }
            case CHECK: {
                path.moveTo(cx - r * 0.72f, cy + r * 0.04f);
                path.lineTo(cx - r * 0.18f, cy + r * 0.58f);
                path.lineTo(cx + r * 0.78f, cy - r * 0.48f);
                canvas.drawPath(path, strokePaint);
                break;
            }
            case LOCK: {
                float bodyW = r * 1.4f;
                float bodyH = r * 1.05f;
                float bodyTop = cy - r * 0.05f;
                rect.set(cx - bodyW * 0.5f, bodyTop, cx + bodyW * 0.5f, bodyTop + bodyH);
                canvas.drawRoundRect(rect, r * 0.28f, r * 0.28f, strokePaint);

                float shackleR = r * 0.44f;
                rect.set(cx - shackleR, bodyTop - shackleR * 1.55f,
                        cx + shackleR, bodyTop + shackleR * 0.45f);
                canvas.drawArc(rect, 180f, 180f, false, strokePaint);
                canvas.drawCircle(cx, bodyTop + bodyH * 0.48f, r * 0.14f, fillPaint);
                break;
            }
            case SHIELD: {
                path.moveTo(cx, cy - r * 0.95f);
                path.lineTo(cx + r * 0.82f, cy - r * 0.58f);
                path.lineTo(cx + r * 0.72f, cy + r * 0.25f);
                path.quadTo(cx + r * 0.48f, cy + r * 0.75f, cx, cy + r * 1.0f);
                path.quadTo(cx - r * 0.48f, cy + r * 0.75f, cx - r * 0.72f, cy + r * 0.25f);
                path.lineTo(cx - r * 0.82f, cy - r * 0.58f);
                path.close();
                canvas.drawPath(path, strokePaint);
                break;
            }
        }
    }
}
