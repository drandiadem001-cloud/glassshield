package com.example.ui.widgets;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.widget.FrameLayout;
import com.example.util.UiUtils;

/**
 * Root container providing the dark glass atmospheric backdrop (#0B0E14 base with soft
 * #1B2A49 -> #3B2A5E gradient and subtle ambient glow).
 *
 * <p>Purpose: Replaces flat solid backgrounds across all Activities with a pre-shaded,
 * allocation-free atmospheric canvas.
 *
 * <p>How to modify: Update gradient colors or ambient radial glow positions in
 * {@link #onSizeChanged(int, int, int, int)}.
 */
public final class GlassBackgroundView extends FrameLayout {

    private final Paint basePaint = new Paint();
    private final Paint gradientPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint glowTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowBottomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public GlassBackgroundView(Context context) {
        super(context);
        setWillNotDraw(false);
        basePaint.setColor(UiUtils.COLOR_BASE_DARK);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        gradientPaint.setShader(new LinearGradient(
                0f, 0f, w * 0.45f, h,
                new int[]{UiUtils.COLOR_BG_TOP, 0xFF141B30, UiUtils.COLOR_BG_BOTTOM},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));

        float r1 = Math.max(w, h) * 0.55f;
        glowTopPaint.setShader(new RadialGradient(
                w * 0.15f, h * 0.12f, r1,
                new int[]{0x225AD2FF, 0x005AD2FF},
                null,
                Shader.TileMode.CLAMP));

        float r2 = Math.max(w, h) * 0.50f;
        glowBottomPaint.setShader(new RadialGradient(
                w * 0.88f, h * 0.85f, r2,
                new int[]{0x22B38CFF, 0x00B38CFF},
                null,
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0f, 0f, w, h, basePaint);
        canvas.drawRect(0f, 0f, w, h, gradientPaint);
        canvas.drawRect(0f, 0f, w, h, glowTopPaint);
        canvas.drawRect(0f, 0f, w, h, glowBottomPaint);
        super.onDraw(canvas);
    }
}
