package com.example.floating;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Toast;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import com.example.Ids;
import com.example.audio.SynthAudioEngine;
import com.example.settings.SettingsStore;
import com.example.util.Logger;
import com.example.util.Strings;
import com.example.util.UiUtils;
import com.example.vpn.FeatureModule;

/**
 * Custom-drawn floating glass overlay button with continuous shape morphing, lag-free
 * center-anchored live resizing, exact rounded hit-testing, animated pulsing accent glow,
 * immediate touch-and-drag anywhere on screen (no forced edge snap, exact position auto-save),
 * tactile per-pixel drag micro-tremor, and synthesized ON/OFF audio feedback.
 *
 * <p>Purpose: Hosts one independent feature toggle ({@link SettingsStore#BUTTON_FREEZE},
 * {@code BUTTON_GHOST}, or {@code BUTTON_TELEPORT}) inside its own {@link WindowManager} overlay.
 */
public final class FloatingButtonView extends View implements Choreographer.FrameCallback {

    private static final String TAG = "FloatingButtonView";
    private static final int GLOW_PAD_DP = 10;

    private final int buttonId;
    private final int accentColor;
    private final FeatureModule featureModule;
    private final SettingsStore store;
    private final WindowManager windowManager;
    private final WindowManager.LayoutParams windowParams;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final int dragTouchSlopPx;

    // Pre-allocated drawing primitives (zero allocations inside onDraw / onTouchEvent)
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF buttonRect = new RectF();
    private final RectF eyeRectLeft = new RectF();
    private final RectF eyeRectRight = new RectF();
    private final RectF teleportArcRect = new RectF();
    private final Path iconPath = new Path();
    private final Path clipPath = new Path();

    // Dynamic metrics updated from SettingsStore
    private int glowPadPx;
    private int buttonSizePx = -1;
    private int totalSizePx = 0;
    private float cornerRadiusPx;
    private float glowIntensity = 0.75f;
    private float glowPulse = 1.0f;

    // Floating-point center anchor for smooth, drift-free center resizing
    private float anchorCenterX = Float.NaN;
    private float anchorCenterY = Float.NaN;

    // Screen bounds for clamping
    private int screenWidthPx;
    private int screenHeightPx;

    // State & animation
    private boolean isFeatureOn = false;
    private ValueAnimator pulseAnimator;
    private ValueAnimator scaleAnimator;

    // Touch & immediate-drag state
    private boolean trackingTouch = false;
    private boolean dragActive = false;
    private float downRawX;
    private float downRawY;
    private int startWinX;
    private int startWinY;
    private int pendingWinX;
    private int pendingWinY;
    private int lastAppliedWinX = Integer.MIN_VALUE;
    private int lastAppliedWinY = Integer.MIN_VALUE;
    private float jitterX = 0f;
    private float jitterY = 0f;
    private float jitterPhase = 0f;

    private final Runnable persistPosRunnable = new Runnable() {
        @Override
        public void run() {
            store.setButtonPosition(buttonId, windowParams.x, windowParams.y);
        }
    };

    public FloatingButtonView(
            Context context,
            int buttonId,
            FeatureModule module,
            WindowManager windowManager,
            WindowManager.LayoutParams params) {
        super(context);
        this.buttonId = buttonId;
        this.accentColor = UiUtils.getButtonAccentColor(buttonId);
        this.featureModule = module;
        this.store = SettingsStore.getInstance(context);
        this.windowManager = windowManager;
        this.windowParams = params;
        this.dragTouchSlopPx = Math.max(
                ViewConfiguration.get(context).getScaledTouchSlop(),
                UiUtils.dp(context, 7));

        setId(resolveViewId(buttonId));
        setClickable(true);
        setFocusable(false);
        setLayerType(LAYER_TYPE_SOFTWARE, null);

        initPaints();
        refreshFromSettings(false);
    }

    private static int resolveViewId(int id) {
        switch (id) {
            case SettingsStore.BUTTON_GHOST:
                return Ids.FLOAT_GHOST;
            case SettingsStore.BUTTON_TELEPORT:
                return Ids.FLOAT_TELEPORT;
            case SettingsStore.BUTTON_FREEZE:
            default:
                return Ids.FLOAT_FREEZE;
        }
    }

    private void initPaints() {
        bgPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.5f, UiUtils.dpF(getContext(), 1.2f)));

        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        iconFillPaint.setStyle(Paint.Style.FILL);
    }

    public void updateScreenBounds(int widthPx, int heightPx) {
        this.screenWidthPx = Math.max(totalSizePx, widthPx);
        this.screenHeightPx = Math.max(totalSizePx, heightPx);
        anchorCenterX = windowParams.x + totalSizePx * 0.5f;
        anchorCenterY = windowParams.y + totalSizePx * 0.5f;
        clampAndApplyPosition(isAttachedToWindow());
    }

    /**
     * Reloads button size, opacity, shape, and glow smoothly without lag or jitter.
     * WindowManager layout updates occur ONLY when size actually changes, preserving exact center.
     */
    public void refreshFromSettings(boolean relayoutWindow) {
        int prevButtonSize = buttonSizePx;
        int prevTotalSize = totalSizePx;

        glowPadPx = UiUtils.dp(getContext(), GLOW_PAD_DP);
        float sizeDp = SettingsStore.mapSizePercentToDp(store.getButtonSize(buttonId));
        int nextButtonSize = Math.max(
                UiUtils.dp(getContext(), 32),
                Math.round(UiUtils.dpF(getContext(), sizeDp)));
        int nextTotalSize = nextButtonSize + glowPadPx * 2;

        buttonSizePx = nextButtonSize;
        totalSizePx = nextTotalSize;
        cornerRadiusPx = SettingsStore.mapShapePercentToRadiusPx(
                store.getButtonShape(buttonId), buttonSizePx);
        glowIntensity = store.getGlowIntensity() / 100f;

        float alpha = SettingsStore.mapOpacityPercentToAlpha(store.getButtonOpacity(buttonId));
        if (Math.abs(getAlpha() - alpha) > 0.001f) {
            setAlpha(alpha);
        }

        boolean sizeChanged = (prevButtonSize != nextButtonSize);
        if (sizeChanged) {
            buttonRect.set(
                    glowPadPx,
                    glowPadPx,
                    glowPadPx + buttonSizePx,
                    glowPadPx + buttonSizePx);

            highlightPaint.setShader(new LinearGradient(
                    buttonRect.left,
                    buttonRect.top,
                    buttonRect.left,
                    buttonRect.top + buttonSizePx * 0.45f,
                    0x36FFFFFF,
                    0x00FFFFFF,
                    Shader.TileMode.CLAMP));

            iconPaint.setStrokeWidth(Math.max(2f, buttonSizePx * 0.068f));
            windowParams.width = totalSizePx;
            windowParams.height = totalSizePx;

            if (relayoutWindow && prevTotalSize > 0 && isAttachedToWindow()) {
                if (Float.isNaN(anchorCenterX) || Float.isNaN(anchorCenterY)) {
                    anchorCenterX = windowParams.x + prevTotalSize * 0.5f;
                    anchorCenterY = windowParams.y + prevTotalSize * 0.5f;
                }
                int nextX = clampX(Math.round(anchorCenterX - totalSizePx * 0.5f));
                int nextY = clampY(Math.round(anchorCenterY - totalSizePx * 0.5f));
                windowParams.x = nextX;
                windowParams.y = nextY;
                applyWindowLayoutSafe();
                mainHandler.removeCallbacks(persistPosRunnable);
                mainHandler.postDelayed(persistPosRunnable, 140L);
            }
        }
        invalidate();
    }

    public int getTotalSizePx() {
        return totalSizePx;
    }

    public void cleanup() {
        mainHandler.removeCallbacks(persistPosRunnable);
        Choreographer.getInstance().removeFrameCallback(this);
        stopPulseAnimator();
        cancelValueAnimator(scaleAnimator);
        if (isFeatureOn) {
            isFeatureOn = false;
            featureModule.onDisable();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        mainHandler.removeCallbacks(persistPosRunnable);
        Choreographer.getInstance().removeFrameCallback(this);
        stopPulseAnimator();
        cancelValueAnimator(scaleAnimator);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(totalSizePx, totalSizePx);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        if (dragActive && (jitterX != 0f || jitterY != 0f)) {
            canvas.translate(jitterX, jitterY);
        }

        if (isFeatureOn) {
            float shadowRadius = Math.max(1f, glowPadPx * 0.85f * glowIntensity * glowPulse);
            int shadowAlpha = Math.min(255, Math.round(210 * glowIntensity * glowPulse));
            int shadowColor = (accentColor & 0x00FFFFFF) | (shadowAlpha << 24);
            bgPaint.setColor(0x36FFFFFF);
            bgPaint.setShadowLayer(shadowRadius, 0f, 0f, shadowColor);

            borderPaint.setColor((accentColor & 0x00FFFFFF) | 0xCC000000);
            iconPaint.setColor(accentColor);
            iconPaint.setShadowLayer(shadowRadius * 0.55f, 0f, 0f, shadowColor);
            iconFillPaint.setColor(accentColor);
        } else {
            bgPaint.setColor(UiUtils.COLOR_GLASS_FILL_STRONG);
            bgPaint.clearShadowLayer();

            borderPaint.setColor(UiUtils.COLOR_GLASS_BORDER);
            iconPaint.setColor(0xE6FFFFFF);
            iconPaint.clearShadowLayer();
            iconFillPaint.setColor(0xE6FFFFFF);
        }

        canvas.drawRoundRect(buttonRect, cornerRadiusPx, cornerRadiusPx, bgPaint);

        clipPath.reset();
        clipPath.addRoundRect(buttonRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRoundRect(buttonRect, cornerRadiusPx, cornerRadiusPx, highlightPaint);
        canvas.restore();

        canvas.drawRoundRect(buttonRect, cornerRadiusPx, cornerRadiusPx, borderPaint);

        float cx = buttonRect.centerX();
        float cy = buttonRect.centerY();
        float iconRadius = buttonSizePx * 0.27f;

        if (buttonId == SettingsStore.BUTTON_FREEZE) {
            drawFreezeIcon(canvas, cx, cy, iconRadius);
        } else if (buttonId == SettingsStore.BUTTON_GHOST) {
            drawGhostIcon(canvas, cx, cy, iconRadius);
        } else {
            drawTeleportIcon(canvas, cx, cy, iconRadius);
        }

        canvas.restore();
    }

    private void drawFreezeIcon(Canvas canvas, float cx, float cy, float r) {
        iconPath.reset();
        for (int i = 0; i < 6; i++) {
            double angle = Math.toRadians(i * 60.0 - 90.0);
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float tipX = cx + r * cos;
            float tipY = cy + r * sin;

            iconPath.moveTo(cx, cy);
            iconPath.lineTo(tipX, tipY);

            float bx = cx + r * 0.62f * cos;
            float by = cy + r * 0.62f * sin;
            float branchLen = r * 0.34f;

            double leftA = angle - Math.toRadians(45.0);
            double rightA = angle + Math.toRadians(45.0);
            iconPath.moveTo(bx, by);
            iconPath.lineTo(
                    bx + branchLen * (float) Math.cos(leftA),
                    by + branchLen * (float) Math.sin(leftA));
            iconPath.moveTo(bx, by);
            iconPath.lineTo(
                    bx + branchLen * (float) Math.cos(rightA),
                    by + branchLen * (float) Math.sin(rightA));
        }
        canvas.drawPath(iconPath, iconPaint);
    }

    private void drawGhostIcon(Canvas canvas, float cx, float cy, float r) {
        iconPath.reset();
        float left = cx - r * 0.78f;
        float right = cx + r * 0.78f;
        float top = cy - r * 0.92f;
        float bottom = cy + r * 0.88f;
        float domeCenterY = top + (right - left) * 0.5f;

        iconPath.moveTo(left, bottom);
        iconPath.lineTo(left, domeCenterY);
        eyeRectLeft.set(left, top, right, top + (right - left));
        iconPath.arcTo(eyeRectLeft, 180f, 180f, false);
        iconPath.lineTo(right, bottom);

        float w = (right - left) / 3f;
        float waveH = r * 0.24f;
        iconPath.quadTo(right - w * 0.5f, bottom - waveH, right - w, bottom);
        iconPath.quadTo(right - w * 1.5f, bottom + waveH * 0.8f, right - w * 2f, bottom);
        iconPath.quadTo(left + w * 0.5f, bottom - waveH, left, bottom);
        iconPath.close();

        canvas.drawPath(iconPath, iconPaint);

        float eyeW = r * 0.20f;
        float eyeH = r * 0.27f;
        float eyeY = cy - r * 0.14f;
        float eyeOffsetX = r * 0.30f;
        eyeRectLeft.set(cx - eyeOffsetX - eyeW, eyeY - eyeH, cx - eyeOffsetX + eyeW, eyeY + eyeH);
        eyeRectRight.set(cx + eyeOffsetX - eyeW, eyeY - eyeH, cx + eyeOffsetX + eyeW, eyeY + eyeH);
        canvas.drawOval(eyeRectLeft, iconFillPaint);
        canvas.drawOval(eyeRectRight, iconFillPaint);
    }

    private void drawTeleportIcon(Canvas canvas, float cx, float cy, float r) {
        teleportArcRect.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(teleportArcRect, -125f, 290f, false, iconPaint);

        float innerCx = cx + r * 0.16f;
        float innerCy = cy + r * 0.14f;
        float innerR = r * 0.36f;
        canvas.drawCircle(innerCx, innerCy, innerR, iconPaint);

        float startX = cx - r * 0.92f;
        float startY = cy - r * 0.72f;
        float endX = innerCx - innerR * 0.35f;
        float endY = innerCy - innerR * 0.35f;

        iconPath.reset();
        iconPath.moveTo(startX, startY);
        iconPath.lineTo(endX, endY);

        double dir = Math.atan2(endY - startY, endX - startX);
        float headLen = r * 0.36f;
        double a1 = dir + Math.toRadians(145.0);
        double a2 = dir - Math.toRadians(145.0);
        iconPath.moveTo(endX, endY);
        iconPath.lineTo(endX + headLen * (float) Math.cos(a1), endY + headLen * (float) Math.sin(a1));
        iconPath.moveTo(endX, endY);
        iconPath.lineTo(endX + headLen * (float) Math.cos(a2), endY + headLen * (float) Math.sin(a2));
        canvas.drawPath(iconPath, iconPaint);
    }

    private boolean isPointInsideButton(float x, float y) {
        if (x < buttonRect.left || x > buttonRect.right
                || y < buttonRect.top || y > buttonRect.bottom) {
            return false;
        }
        float r = cornerRadiusPx;
        if (r <= 0.5f) {
            return true;
        }
        float cornerCx;
        float cornerCy;
        if (x < buttonRect.left + r && y < buttonRect.top + r) {
            cornerCx = buttonRect.left + r;
            cornerCy = buttonRect.top + r;
        } else if (x > buttonRect.right - r && y < buttonRect.top + r) {
            cornerCx = buttonRect.right - r;
            cornerCy = buttonRect.top + r;
        } else if (x < buttonRect.left + r && y > buttonRect.bottom - r) {
            cornerCx = buttonRect.left + r;
            cornerCy = buttonRect.bottom - r;
        } else if (x > buttonRect.right - r && y > buttonRect.bottom - r) {
            cornerCx = buttonRect.right - r;
            cornerCy = buttonRect.bottom - r;
        } else {
            return true;
        }
        float dx = x - cornerCx;
        float dy = y - cornerCy;
        return (dx * dx + dy * dy) <= (r * r);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (!isPointInsideButton(event.getX(), event.getY())) {
                    trackingTouch = false;
                    return false;
                }
                trackingTouch = true;
                dragActive = false;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startWinX = windowParams.x;
                startWinY = windowParams.y;
                pendingWinX = startWinX;
                pendingWinY = startWinY;
                animateScale(0.95f, 80L, false);
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!trackingTouch) {
                    return false;
                }
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragActive) {
                    if ((dx * dx + dy * dy) > (dragTouchSlopPx * dragTouchSlopPx)) {
                        // Immediate drag activation as soon as user drags beyond touch slop
                        beginDragMode();
                        pendingWinX = clampX(Math.round(startWinX + dx));
                        pendingWinY = clampY(Math.round(startWinY + dy));
                    }
                } else {
                    pendingWinX = clampX(Math.round(startWinX + dx));
                    pendingWinY = clampY(Math.round(startWinY + dy));
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!trackingTouch) {
                    return false;
                }
                trackingTouch = false;
                if (dragActive) {
                    endDragMode();
                } else {
                    animateScale(1.0f, 130L, false);
                    if (action == MotionEvent.ACTION_UP) {
                        performClick();
                        toggleFeature();
                    }
                }
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void beginDragMode() {
        if (!isAttachedToWindow() || dragActive) {
            return;
        }
        dragActive = true;
        lastAppliedWinX = windowParams.x;
        lastAppliedWinY = windowParams.y;
        UiUtils.triggerHaptic(getContext(), 18L);
        animateScale(1.08f, 120L, false);
        Choreographer.getInstance().removeFrameCallback(this);
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void endDragMode() {
        dragActive = false;
        Choreographer.getInstance().removeFrameCallback(this);
        jitterX = 0f;
        jitterY = 0f;
        animateScale(1.0f, 220L, true);

        int finalX = clampX(pendingWinX);
        int finalY = clampY(pendingWinY);
        windowParams.x = finalX;
        windowParams.y = finalY;
        anchorCenterX = finalX + totalSizePx * 0.5f;
        anchorCenterY = finalY + totalSizePx * 0.5f;
        applyWindowLayoutSafe();

        // Always stay at the exact dropped location (never snap to screen edges)
        store.setButtonPosition(buttonId, finalX, finalY);
        invalidate();
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!dragActive || !isAttachedToWindow()) {
            return;
        }
        if (pendingWinX != lastAppliedWinX || pendingWinY != lastAppliedWinY) {
            windowParams.x = pendingWinX;
            windowParams.y = pendingWinY;
            applyWindowLayoutSafe();
            lastAppliedWinX = pendingWinX;
            lastAppliedWinY = pendingWinY;
        }

        // Crisp 1-2 px high-frequency micro-tremor ONLY while dragging
        float jitterPx = (store.getJitterIntensity() / 100f) * 2.2f;
        if (jitterPx > 0.1f) {
            jitterPhase += 2.35f;
            jitterX = (float) Math.sin(jitterPhase * 1.9) * jitterPx;
            jitterY = (float) Math.cos(jitterPhase * 2.7) * jitterPx;
        } else {
            jitterX = 0f;
            jitterY = 0f;
        }
        invalidate();

        Choreographer.getInstance().postFrameCallback(this);
    }

    private void toggleFeature() {
        if (!featureModule.isFeatureAllowed()) {
            isFeatureOn = false;
            stopPulseAnimator();
            invalidate();
            return;
        }
        isFeatureOn = !isFeatureOn;
        if (isFeatureOn) {
            featureModule.onEnable();
            if (!featureModule.isEnabled()) {
                isFeatureOn = false;
                stopPulseAnimator();
                Toast.makeText(
                        getContext(),
                        Strings.get(getContext(), Strings.Key.FEATURE_REQUIRES_PROTOCOL_SUPPORT),
                        Toast.LENGTH_LONG).show();
                invalidate();
                return;
            }
            startPulseAnimator();
        } else {
            featureModule.onDisable();
            stopPulseAnimator();
        }
        if (store.isButtonHapticEnabled(buttonId)) {
            UiUtils.triggerHaptic(getContext(), 18L);
        }
        SynthAudioEngine.getInstance(getContext()).playToggleTone(buttonId, isFeatureOn);
        invalidate();
    }

    private void startPulseAnimator() {
        stopPulseAnimator();
        pulseAnimator = ValueAnimator.ofFloat(0.65f, 1.0f);
        pulseAnimator.setDuration(1200L);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        pulseAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                glowPulse = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        pulseAnimator.start();
    }

    private void stopPulseAnimator() {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        glowPulse = 1.0f;
    }

    private void animateScale(float targetScale, long durationMs, boolean spring) {
        cancelValueAnimator(scaleAnimator);
        scaleAnimator = ValueAnimator.ofFloat(getScaleX(), targetScale);
        scaleAnimator.setDuration(durationMs);
        scaleAnimator.setInterpolator(
                spring ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator());
        scaleAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float s = (Float) animation.getAnimatedValue();
                setScaleX(s);
                setScaleY(s);
            }
        });
        scaleAnimator.start();
    }

    private void clampAndApplyPosition(boolean updateLayout) {
        windowParams.x = clampX(windowParams.x);
        windowParams.y = clampY(windowParams.y);
        if (updateLayout) {
            applyWindowLayoutSafe();
        }
    }

    private int clampX(int x) {
        int minX = -glowPadPx;
        int maxX = Math.max(minX, screenWidthPx - totalSizePx + glowPadPx);
        return Math.max(minX, Math.min(maxX, x));
    }

    private int clampY(int y) {
        int minY = -glowPadPx;
        int maxY = Math.max(minY, screenHeightPx - totalSizePx + glowPadPx);
        return Math.max(minY, Math.min(maxY, y));
    }

    private void applyWindowLayoutSafe() {
        try {
            if (isAttachedToWindow()) {
                windowManager.updateViewLayout(this, windowParams);
            }
        } catch (Throwable tr) {
            Logger.w(TAG, "updateViewLayout ignored: " + tr.getMessage());
        }
    }

    private void cancelValueAnimator(ValueAnimator anim) {
        if (anim != null) {
            anim.cancel();
        }
    }
}
