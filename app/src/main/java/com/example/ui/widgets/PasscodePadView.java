package com.example.ui.widgets;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.CycleInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.example.Ids;
import com.example.util.Strings;
import com.example.util.UiUtils;

/**
 * Custom glass 4–6 digit passcode pad with animated dot indicators, backspace, and OK key.
 *
 * <p>Purpose: Handles numeric passcode entry for both creation/confirmation and unlocking,
 * supporting 4, 5, or 6 digit passcodes smoothly with shake-error feedback.
 *
 * <p>How to modify: Attach a {@link Listener} to receive submitted passcodes.
 */
public final class PasscodePadView extends LinearLayout {

    public interface Listener {
        void onPasscodeSubmitted(String code);
    }

    private static final int MAX_DIGITS = 6;
    private static final int MIN_DIGITS = 4;

    private final DotsIndicatorView dotsView;
    private final GlassButton confirmKey;
    private final StringBuilder buffer = new StringBuilder(MAX_DIGITS);
    private Listener listener;
    private boolean inputEnabled = true;

    public PasscodePadView(Context context) {
        super(context);
        setId(Ids.LOCK_PAD);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        // Keep keypad digits 1-9 in standard LTR grid order even when Arabic RTL is active
        setLayoutDirection(LAYOUT_DIRECTION_LTR);

        dotsView = new DotsIndicatorView(context);
        dotsView.setId(Ids.LOCK_DOTS_ROW);
        LayoutParams dotsLp = new LayoutParams(
                LayoutParams.MATCH_PARENT, UiUtils.dp(context, 36));
        dotsLp.bottomMargin = UiUtils.dp(context, 20);
        addView(dotsView, dotsLp);

        int keySize = UiUtils.dp(context, 68);
        int keyGap = UiUtils.dp(context, 14);

        // Rows 1-3: digits 1..9
        int[] digitIds = new int[]{
                Ids.LOCK_KEY_1, Ids.LOCK_KEY_2, Ids.LOCK_KEY_3,
                Ids.LOCK_KEY_4, Ids.LOCK_KEY_5, Ids.LOCK_KEY_6,
                Ids.LOCK_KEY_7, Ids.LOCK_KEY_8, Ids.LOCK_KEY_9
        };
        for (int row = 0; row < 3; row++) {
            LinearLayout rowLayout = new LinearLayout(context);
            rowLayout.setOrientation(HORIZONTAL);
            rowLayout.setGravity(Gravity.CENTER);
            for (int col = 0; col < 3; col++) {
                final int digit = row * 3 + col + 1;
                GlassButton key = createDigitKey(context, digitIds[digit - 1], String.valueOf(digit));
                key.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        appendDigit(digit);
                    }
                });
                LayoutParams lp = new LayoutParams(keySize, keySize);
                if (col < 2) {
                    lp.rightMargin = keyGap;
                }
                rowLayout.addView(key, lp);
            }
            LayoutParams rowLp = new LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = keyGap;
            addView(rowLayout, rowLp);
        }

        // Bottom row: Backspace, 0, Confirm (OK)
        LinearLayout bottomRow = new LinearLayout(context);
        bottomRow.setOrientation(HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER);

        GlassButton backKey = createDigitKey(context, Ids.LOCK_KEY_BACKSPACE, "DEL");
        backKey.setTextSizeSp(13f);
        backKey.setContentDescription(Strings.get(context, Strings.Key.LOCK_BACKSPACE_DESC));
        backKey.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                backspace();
            }
        });
        LayoutParams backLp = new LayoutParams(keySize, keySize);
        backLp.rightMargin = keyGap;
        bottomRow.addView(backKey, backLp);

        GlassButton zeroKey = createDigitKey(context, Ids.LOCK_KEY_0, "0");
        zeroKey.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                appendDigit(0);
            }
        });
        LayoutParams zeroLp = new LayoutParams(keySize, keySize);
        zeroLp.rightMargin = keyGap;
        bottomRow.addView(zeroKey, zeroLp);

        confirmKey = createDigitKey(
                context, Ids.LOCK_KEY_CONFIRM, Strings.get(context, Strings.Key.LOCK_CONFIRM_KEY));
        confirmKey.setTextSizeSp(14f);
        confirmKey.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                submitIfReady();
            }
        });
        bottomRow.addView(confirmKey, new LayoutParams(keySize, keySize));

        addView(bottomRow, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        refreshVisualState();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setInputEnabled(boolean enabled) {
        this.inputEnabled = enabled;
        setAlpha(enabled ? 1.0f : 0.45f);
    }

    public void clear() {
        buffer.setLength(0);
        refreshVisualState();
    }

    /**
     * Plays a crisp horizontal shake animation and triggers haptic pulse on wrong passcode.
     */
    public void playErrorShake() {
        clear();
        UiUtils.triggerHaptic(getContext(), 75L);
        ObjectAnimator shake = ObjectAnimator.ofFloat(
                dotsView, "translationX", 0f, UiUtils.dpF(getContext(), 12));
        shake.setDuration(320L);
        shake.setInterpolator(new CycleInterpolator(3f));
        shake.start();
    }

    private GlassButton createDigitKey(Context context, int id, String label) {
        GlassButton btn = new GlassButton(context, id, label);
        btn.setCornerRadiusDp(34);
        btn.setTextSizeSp(22f);
        return btn;
    }

    private void appendDigit(int digit) {
        if (!inputEnabled || buffer.length() >= MAX_DIGITS) {
            return;
        }
        UiUtils.triggerHaptic(getContext(), 12L);
        buffer.append((char) ('0' + digit));
        refreshVisualState();
    }

    private void backspace() {
        if (!inputEnabled || buffer.length() == 0) {
            return;
        }
        UiUtils.triggerHaptic(getContext(), 10L);
        buffer.deleteCharAt(buffer.length() - 1);
        refreshVisualState();
    }

    private void submitIfReady() {
        if (!inputEnabled || buffer.length() < MIN_DIGITS) {
            return;
        }
        if (listener != null) {
            listener.onPasscodeSubmitted(buffer.toString());
        }
    }

    private void refreshVisualState() {
        dotsView.setFilledCount(buffer.length());
        boolean ready = buffer.length() >= MIN_DIGITS;
        confirmKey.setEnabled(ready);
        if (ready) {
            confirmKey.setStyle(
                    0x335AD2FF,
                    UiUtils.COLOR_ACCENT_FREEZE,
                    UiUtils.COLOR_TEXT_PRIMARY);
        } else {
            confirmKey.setStyle(
                    UiUtils.COLOR_GLASS_FILL,
                    UiUtils.COLOR_GLASS_BORDER,
                    UiUtils.COLOR_TEXT_SECONDARY);
        }
    }

    /**
     * Custom Canvas indicator row showing up to 6 passcode dot slots.
     */
    private static final class DotsIndicatorView extends View {

        private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint filledPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int filledCount = 0;

        DotsIndicatorView(Context context) {
            super(context);
            emptyPaint.setStyle(Paint.Style.STROKE);
            emptyPaint.setStrokeWidth(UiUtils.dpF(context, 1.5f));
            emptyPaint.setColor(UiUtils.COLOR_GLASS_BORDER);

            filledPaint.setStyle(Paint.Style.FILL);
            filledPaint.setColor(UiUtils.COLOR_ACCENT_FREEZE);
        }

        void setFilledCount(int count) {
            this.filledCount = Math.max(0, Math.min(MAX_DIGITS, count));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float r = UiUtils.dpF(getContext(), 7);
            float spacing = UiUtils.dpF(getContext(), 24);
            float totalW = (MAX_DIGITS - 1) * spacing;
            float startX = (w - totalW) * 0.5f;
            float cy = h * 0.5f;

            for (int i = 0; i < MAX_DIGITS; i++) {
                float cx = startX + i * spacing;
                if (i < filledCount) {
                    canvas.drawCircle(cx, cy, r, filledPaint);
                } else {
                    canvas.drawCircle(cx, cy, r, emptyPaint);
                }
            }
        }
    }
}
