package com.example.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.example.Ids;
import com.example.R;
import com.example.security.PasscodeManager;
import com.example.ui.widgets.DrawnIconView;
import com.example.ui.widgets.GlassBackgroundView;
import com.example.ui.widgets.PasscodePadView;
import com.example.util.Strings;
import com.example.util.UiUtils;

/**
 * Glass passcode lock screen handling first-launch creation/confirmation, subsequent unlock,
 * 5-attempt 30-second cooldown lockout, and passcode change from Settings.
 *
 * <p>Purpose: Gates access to {@link MainActivity} using salted PBKDF2 passcode verification
 * with full-screen responsive layout and zero clipping on narrow phones.
 *
 * <p>How to modify: Pass {@link #EXTRA_MODE_CHANGE} = true when launching from Settings
 * to invoke the verify-old -> create-new -> confirm-new flow.
 */
public final class LockActivity extends Activity {

    public static final String EXTRA_MODE_CHANGE = "extra_mode_change_passcode";

    private enum Stage {
        VERIFY_UNLOCK,
        VERIFY_CURRENT_FOR_CHANGE,
        CREATE_NEW,
        CONFIRM_NEW
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView titleView;
    private TextView subtitleView;
    private TextView errorView;
    private PasscodePadView padView;

    private Stage stage;
    private String pendingNewCode;
    private boolean changeMode;

    private final Runnable cooldownTicker = new Runnable() {
        @Override
        public void run() {
            updateCooldownUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiUtils.applyLocaleAndRtl(this);
        UiUtils.setupEdgeToEdgeAndBlur(this);

        changeMode = getIntent().getBooleanExtra(EXTRA_MODE_CHANGE, false);
        if (changeMode && PasscodeManager.hasPasscode(this)) {
            stage = Stage.VERIFY_CURRENT_FOR_CHANGE;
        } else if (!PasscodeManager.hasPasscode(this)) {
            stage = Stage.CREATE_NEW;
        } else {
            stage = Stage.VERIFY_UNLOCK;
        }

        buildUi();
        refreshStageLabels();
        updateCooldownUi();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(cooldownTicker);
        super.onDestroy();
    }

    private void buildUi() {
        GlassBackgroundView root = new GlassBackgroundView(this);
        root.setId(Ids.LOCK_ROOT);
        UiUtils.applySafeAreaPadding(root, UiUtils.dp(this, UiUtils.SCREEN_PADDING_DP));

        FrameLayout container = UiUtils.createResponsiveContainer(this, 420);

        if (changeMode) {
            DrawnIconView backBtn = new DrawnIconView(
                    this, DrawnIconView.IconType.BACK, UiUtils.COLOR_TEXT_PRIMARY);
            backBtn.setId(Ids.LOCK_BACK_BTN);
            backBtn.setContentDescription(Strings.get(this, Strings.Key.LOCK_BACK_DESC));
            int backSize = UiUtils.dp(this, UiUtils.MIN_TOUCH_DP);
            backBtn.setBackground(UiUtils.createGlassCardDrawable(
                    this, 24, UiUtils.COLOR_GLASS_BORDER));
            UiUtils.applyRoundedOutline(backBtn, UiUtils.dpF(this, 24));
            backBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finishWithTransition();
                }
            });
            FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(
                    backSize, backSize, Gravity.TOP | Gravity.START);
            container.addView(backBtn, backLp);
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int cardPad = UiUtils.dp(this, 20);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);
        card.setBackground(UiUtils.createGlassCardDrawable(
                this, UiUtils.RADIUS_CARD_DP, UiUtils.COLOR_GLASS_BORDER));
        UiUtils.applyRoundedOutline(card, UiUtils.dpF(this, UiUtils.RADIUS_CARD_DP));

        DrawnIconView lockIcon = new DrawnIconView(
                this, DrawnIconView.IconType.LOCK, UiUtils.COLOR_ACCENT_FREEZE);
        lockIcon.setId(Ids.LOCK_ICON);
        int iconSize = UiUtils.dp(this, 44);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.bottomMargin = UiUtils.dp(this, 10);
        card.addView(lockIcon, iconLp);

        titleView = new TextView(this);
        titleView.setId(Ids.LOCK_TITLE);
        titleView.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setGravity(Gravity.CENTER);
        card.addView(titleView);

        subtitleView = new TextView(this);
        subtitleView.setId(Ids.LOCK_SUBTITLE);
        subtitleView.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        subtitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subtitleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiUtils.dp(this, 6);
        subLp.bottomMargin = UiUtils.dp(this, 8);
        card.addView(subtitleView, subLp);

        errorView = new TextView(this);
        errorView.setId(Ids.LOCK_ERROR_TEXT);
        errorView.setTextColor(UiUtils.COLOR_ACCENT_DANGER);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        errorView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        errorView.setGravity(Gravity.CENTER);
        errorView.setMinHeight(UiUtils.dp(this, 20));
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        errLp.bottomMargin = UiUtils.dp(this, 10);
        card.addView(errorView, errLp);

        padView = new PasscodePadView(this);
        padView.setListener(new PasscodePadView.Listener() {
            @Override
            public void onPasscodeSubmitted(String code) {
                handleSubmittedCode(code);
            }
        });
        card.addView(padView);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        container.addView(card, cardLp);
        root.addView(container);

        setContentView(root);
    }

    private void refreshStageLabels() {
        switch (stage) {
            case CREATE_NEW:
                titleView.setText(Strings.get(this, Strings.Key.LOCK_CREATE_TITLE));
                subtitleView.setText(Strings.get(this, Strings.Key.LOCK_CREATE_SUBTITLE));
                break;
            case CONFIRM_NEW:
                titleView.setText(Strings.get(this, Strings.Key.LOCK_CONFIRM_TITLE));
                subtitleView.setText(Strings.get(this, Strings.Key.LOCK_CONFIRM_SUBTITLE));
                break;
            case VERIFY_CURRENT_FOR_CHANGE:
                titleView.setText(Strings.get(this, Strings.Key.LOCK_CHANGE_OLD_TITLE));
                subtitleView.setText(Strings.get(this, Strings.Key.LOCK_ENTER_SUBTITLE));
                break;
            case VERIFY_UNLOCK:
            default:
                titleView.setText(Strings.get(this, Strings.Key.LOCK_ENTER_TITLE));
                subtitleView.setText(Strings.get(this, Strings.Key.LOCK_ENTER_SUBTITLE));
                break;
        }
    }

    private void handleSubmittedCode(String code) {
        if (PasscodeManager.getRemainingCooldownSeconds(this) > 0) {
            updateCooldownUi();
            return;
        }
        errorView.setText("");

        switch (stage) {
            case CREATE_NEW:
                pendingNewCode = code;
                stage = Stage.CONFIRM_NEW;
                padView.clear();
                refreshStageLabels();
                break;

            case CONFIRM_NEW:
                if (pendingNewCode != null && pendingNewCode.equals(code)) {
                    PasscodeManager.savePasscode(this, code);
                    onUnlockSuccess();
                } else {
                    pendingNewCode = null;
                    stage = Stage.CREATE_NEW;
                    refreshStageLabels();
                    errorView.setText(Strings.get(this, Strings.Key.LOCK_MISMATCH_ERROR));
                    padView.playErrorShake();
                }
                break;

            case VERIFY_CURRENT_FOR_CHANGE:
                if (PasscodeManager.verifyPasscode(this, code)) {
                    stage = Stage.CREATE_NEW;
                    padView.clear();
                    refreshStageLabels();
                } else {
                    errorView.setText(Strings.get(this, Strings.Key.LOCK_WRONG_ERROR));
                    padView.playErrorShake();
                    updateCooldownUi();
                }
                break;

            case VERIFY_UNLOCK:
                if (PasscodeManager.verifyPasscode(this, code)) {
                    onUnlockSuccess();
                } else {
                    errorView.setText(Strings.get(this, Strings.Key.LOCK_WRONG_ERROR));
                    padView.playErrorShake();
                    updateCooldownUi();
                }
                break;
        }
    }

    private void updateCooldownUi() {
        handler.removeCallbacks(cooldownTicker);
        int rem = PasscodeManager.getRemainingCooldownSeconds(this);
        if (rem > 0) {
            padView.setInputEnabled(false);
            errorView.setText(Strings.formatCooldown(rem, Strings.isArabic(this)));
            handler.postDelayed(cooldownTicker, 1000L);
        } else {
            padView.setInputEnabled(true);
            if (errorView.getText() != null && errorView.getText().length() > 0) {
                String txt = errorView.getText().toString();
                if (txt.contains("30") || txt.contains("Wait") || txt.contains("انتظر")) {
                    errorView.setText("");
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void onUnlockSuccess() {
        if (changeMode) {
            setResult(RESULT_OK);
            finishWithTransition();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        startActivity(intent);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.screen_enter, R.anim.screen_exit);
        } else {
            overridePendingTransition(R.anim.screen_enter, R.anim.screen_exit);
        }
        finish();
    }

    @SuppressWarnings("deprecation")
    private void finishWithTransition() {
        finish();
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.fade_in, R.anim.fade_out);
        } else {
            overridePendingTransition(R.anim.fade_in, R.anim.fade_out);
        }
    }
}
