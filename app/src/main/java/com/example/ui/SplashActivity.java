package com.example.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import com.example.Ids;
import com.example.R;
import com.example.ui.widgets.GlassBackgroundView;
import com.example.util.UiUtils;

/**
 * Animated splash screen displayed for exactly 3000 ms on launch.
 *
 * <p>Purpose: Renders a programmatic frosted-glass rounded square logo with an animated
 * glowing ring that fills over 3000 ms, then transitions smoothly (450 ms fade + scale +
 * upward slide) into {@link LockActivity}.
 *
 * <p>How to modify: Adjust {@link #SPLASH_DURATION_MS} or customize {@link SplashLogoView}.
 */
public final class SplashActivity extends Activity {

    private static final long SPLASH_DURATION_MS = 3000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SplashLogoView logoView;
    private boolean navigated = false;

    private final Runnable proceedRunnable = new Runnable() {
        @Override
        public void run() {
            navigateNext();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiUtils.applyLocaleAndRtl(this);
        UiUtils.setupEdgeToEdgeAndBlur(this);

        GlassBackgroundView root = new GlassBackgroundView(this);
        root.setId(Ids.SPLASH_ROOT);
        UiUtils.applySafeAreaPadding(root, UiUtils.dp(this, UiUtils.SCREEN_PADDING_DP));

        logoView = new SplashLogoView(this);
        logoView.setId(Ids.SPLASH_LOGO);
        int logoSize = UiUtils.dp(this, 148);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER);
        root.addView(logoView, lp);

        setContentView(root);
        logoView.startAnimation();
        handler.postDelayed(proceedRunnable, SPLASH_DURATION_MS);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(proceedRunnable);
        if (logoView != null) {
            logoView.stopAnimation();
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void navigateNext() {
        if (navigated || isFinishing()) {
            return;
        }
        navigated = true;
        Intent intent = new Intent(this, LockActivity.class);
        startActivity(intent);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.screen_enter, R.anim.screen_exit);
        } else {
            overridePendingTransition(R.anim.screen_enter, R.anim.screen_exit);
        }
        finish();
    }

    /**
     * Custom Canvas-drawn glass rounded square with an animated glowing ring that fills.
     */
    private static final class SplashLogoView extends View {

        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint coreShieldPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF ringRect = new RectF();
        private final Path shieldPath = new Path();
        private ValueAnimator progressAnim;
        private float progress = 0f;

        SplashLogoView(Context context) {
            super(context);
            setLayerType(LAYER_TYPE_SOFTWARE, null);

            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor(0x28FFFFFF);

            cardHighlightPaint.setStyle(Paint.Style.FILL);

            cardBorderPaint.setStyle(Paint.Style.STROKE);
            cardBorderPaint.setStrokeWidth(UiUtils.dpF(context, 1.5f));
            cardBorderPaint.setColor(0x55FFFFFF);

            trackRingPaint.setStyle(Paint.Style.STROKE);
            trackRingPaint.setStrokeWidth(UiUtils.dpF(context, 4.5f));
            trackRingPaint.setColor(0x26FFFFFF);

            glowRingPaint.setStyle(Paint.Style.STROKE);
            glowRingPaint.setStrokeCap(Paint.Cap.ROUND);
            glowRingPaint.setStrokeWidth(UiUtils.dpF(context, 5.0f));
            glowRingPaint.setColor(UiUtils.COLOR_ACCENT_FREEZE);
            glowRingPaint.setShadowLayer(
                    UiUtils.dpF(context, 10), 0f, 0f, UiUtils.COLOR_ACCENT_FREEZE);

            coreShieldPaint.setStyle(Paint.Style.STROKE);
            coreShieldPaint.setStrokeCap(Paint.Cap.ROUND);
            coreShieldPaint.setStrokeJoin(Paint.Join.ROUND);
            coreShieldPaint.setStrokeWidth(UiUtils.dpF(context, 2.5f));
            coreShieldPaint.setColor(0xE6FFFFFF);
        }

        void startAnimation() {
            stopAnimation();
            progressAnim = ValueAnimator.ofFloat(0f, 1f);
            progressAnim.setDuration(2900L);
            progressAnim.setInterpolator(new DecelerateInterpolator(1.3f));
            progressAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    progress = (Float) animation.getAnimatedValue();
                    invalidate();
                }
            });
            progressAnim.start();
        }

        void stopAnimation() {
            if (progressAnim != null) {
                progressAnim.cancel();
                progressAnim = null;
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float pad = UiUtils.dpF(getContext(), 12);
            cardRect.set(pad, pad, w - pad, h - pad);

            cardHighlightPaint.setShader(new LinearGradient(
                    cardRect.left, cardRect.top, cardRect.left, cardRect.centerY(),
                    0x36FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));

            float ringInset = UiUtils.dpF(getContext(), 22);
            ringRect.set(
                    cardRect.left + ringInset,
                    cardRect.top + ringInset,
                    cardRect.right - ringInset,
                    cardRect.bottom - ringInset);

            glowRingPaint.setShader(new LinearGradient(
                    ringRect.left, ringRect.top, ringRect.right, ringRect.bottom,
                    UiUtils.COLOR_ACCENT_FREEZE, UiUtils.COLOR_ACCENT_GHOST, Shader.TileMode.CLAMP));

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float sr = Math.min(w, h) * 0.12f;
            shieldPath.reset();
            shieldPath.moveTo(cx, cy - sr);
            shieldPath.lineTo(cx + sr * 0.85f, cy - sr * 0.55f);
            shieldPath.lineTo(cx + sr * 0.72f, cy + sr * 0.25f);
            shieldPath.quadTo(cx + sr * 0.45f, cy + sr * 0.78f, cx, cy + sr * 1.05f);
            shieldPath.quadTo(cx - sr * 0.45f, cy + sr * 0.78f, cx - sr * 0.72f, cy + sr * 0.25f);
            shieldPath.lineTo(cx - sr * 0.85f, cy - sr * 0.55f);
            shieldPath.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float radius = UiUtils.dpF(getContext(), 26);
            canvas.drawRoundRect(cardRect, radius, radius, cardPaint);
            canvas.drawRoundRect(cardRect, radius, radius, cardHighlightPaint);
            canvas.drawRoundRect(cardRect, radius, radius, cardBorderPaint);

            canvas.drawOval(ringRect, trackRingPaint);
            canvas.drawArc(ringRect, -90f, 360f * progress, false, glowRingPaint);
            canvas.drawPath(shieldPath, coreShieldPaint);
        }
    }
}
