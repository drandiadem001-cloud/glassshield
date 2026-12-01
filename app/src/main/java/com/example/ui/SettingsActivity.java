package com.example.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.example.BuildConfig;
import com.example.Ids;
import com.example.R;
import com.example.settings.SettingsStore;
import com.example.ui.widgets.DrawnIconView;
import com.example.ui.widgets.GlassBackgroundView;
import com.example.ui.widgets.GlassButton;
import com.example.ui.widgets.GlassSliderView;
import com.example.ui.widgets.GlassSwitchView;
import com.example.util.Strings;
import com.example.util.UiUtils;

/**
 * Full-page scrollable glass Settings screen with Language switcher, per-button live
 * customization (Freeze, Ghost, Teleport), Security controls, Server reserved slot,
 * and Advanced tuning sliders/switches.
 *
 * <p>Purpose: Fits 100% of available phone screen width cleanly inside safe-area padding
 * with zero horizontal clipping, persisting changes to {@link SettingsStore} and updating
 * active floating buttons in real time.
 *
 * <p>How to modify: Add new sections using {@link #createGlassSection(String, int)} and
 * wire controls directly to {@link SettingsStore}.
 */
public final class SettingsActivity extends Activity {

    public static final int RESULT_LANGUAGE_CHANGED = 7001;
    private static final String STATE_LANG_CHANGED = "state_lang_changed";

    private SettingsStore store;
    private boolean languageChanged = false;

    private final GlassSwitchView[] btnEnabledSwitches = new GlassSwitchView[3];
    private final GlassSliderView[] btnSizeSliders = new GlassSliderView[3];
    private final GlassSliderView[] btnOpacitySliders = new GlassSliderView[3];
    private final GlassSliderView[] btnShapeSliders = new GlassSliderView[3];
    private final GlassSwitchView[] btnSoundSwitches = new GlassSwitchView[3];
    private final GlassSwitchView[] btnHapticSwitches = new GlassSwitchView[3];

    private GlassSwitchView autoLockSwitch;
    private GlassSliderView jitterSlider;
    private GlassSliderView glowSlider;
    private GlassSliderView volumeSlider;
    private GlassSliderView hapticStrengthSlider;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            languageChanged = savedInstanceState.getBoolean(STATE_LANG_CHANGED, false);
        }
        if (languageChanged) {
            setResult(RESULT_LANGUAGE_CHANGED);
        }
        store = SettingsStore.getInstance(this);
        UiUtils.applyLocaleAndRtl(this);
        UiUtils.setupEdgeToEdgeAndBlur(this);
        buildUi();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_LANG_CHANGED, languageChanged);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        finishWithTransition();
    }

    private void buildUi() {
        GlassBackgroundView root = new GlassBackgroundView(this);
        root.setId(Ids.SETTINGS_ROOT);
        UiUtils.applySafeAreaPadding(root, UiUtils.dp(this, UiUtils.SCREEN_PADDING_DP));

        FrameLayout container = UiUtils.createResponsiveContainer(this, 600);

        LinearLayout outerColumn = new LinearLayout(this);
        outerColumn.setOrientation(LinearLayout.VERTICAL);
        outerColumn.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = UiUtils.dp(this, 14);

        DrawnIconView backBtn = new DrawnIconView(
                this, DrawnIconView.IconType.BACK, UiUtils.COLOR_TEXT_PRIMARY);
        backBtn.setId(Ids.SETTINGS_BACK_BTN);
        backBtn.setContentDescription(Strings.get(this, Strings.Key.SETTINGS_BACK_DESC));
        backBtn.setBackground(UiUtils.createGlassCardDrawable(this, 24, UiUtils.COLOR_GLASS_BORDER));
        UiUtils.applyRoundedOutline(backBtn, UiUtils.dpF(this, 24));
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishWithTransition();
            }
        });
        int backSize = UiUtils.dp(this, UiUtils.MIN_TOUCH_DP);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(backSize, backSize);
        backLp.setMarginEnd(UiUtils.dp(this, 12));
        topBar.addView(backBtn, backLp);

        TextView titleView = new TextView(this);
        titleView.setId(Ids.SETTINGS_TITLE);
        titleView.setText(Strings.get(this, Strings.Key.SETTINGS_TITLE));
        titleView.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topBar.addView(titleView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        outerColumn.addView(topBar, topLp);

        // Scrollable settings sections
        ScrollView scroll = new ScrollView(this);
        scroll.setId(Ids.SETTINGS_SCROLL);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, UiUtils.dp(this, 24));

        list.addView(buildLanguageSection(), createSectionLp());

        list.addView(buildButtonSection(
                SettingsStore.BUTTON_FREEZE,
                Strings.get(this, Strings.Key.SEC_FREEZE),
                UiUtils.COLOR_ACCENT_FREEZE,
                Ids.SWITCH_FREEZE_ENABLED,
                Ids.SLIDER_FREEZE_SIZE,
                Ids.SLIDER_FREEZE_OPACITY,
                Ids.SLIDER_FREEZE_SHAPE,
                Ids.SWITCH_FREEZE_SOUND,
                Ids.SWITCH_FREEZE_HAPTIC,
                Ids.BTN_FREEZE_RESET), createSectionLp());

        list.addView(buildButtonSection(
                SettingsStore.BUTTON_GHOST,
                Strings.get(this, Strings.Key.SEC_GHOST),
                UiUtils.COLOR_ACCENT_GHOST,
                Ids.SWITCH_GHOST_ENABLED,
                Ids.SLIDER_GHOST_SIZE,
                Ids.SLIDER_GHOST_OPACITY,
                Ids.SLIDER_GHOST_SHAPE,
                Ids.SWITCH_GHOST_SOUND,
                Ids.SWITCH_GHOST_HAPTIC,
                Ids.BTN_GHOST_RESET), createSectionLp());

        list.addView(buildButtonSection(
                SettingsStore.BUTTON_TELEPORT,
                Strings.get(this, Strings.Key.SEC_TELEPORT),
                UiUtils.COLOR_ACCENT_TELEPORT,
                Ids.SWITCH_TELEPORT_ENABLED,
                Ids.SLIDER_TELEPORT_SIZE,
                Ids.SLIDER_TELEPORT_OPACITY,
                Ids.SLIDER_TELEPORT_SHAPE,
                Ids.SWITCH_TELEPORT_SOUND,
                Ids.SWITCH_TELEPORT_HAPTIC,
                Ids.BTN_TELEPORT_RESET), createSectionLp());

        list.addView(buildSecuritySection(), createSectionLp());
        list.addView(buildServerSection(), createSectionLp());
        list.addView(buildAdvancedSection(), createSectionLp());

        scroll.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        outerColumn.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        container.addView(outerColumn);
        root.addView(container);
        setContentView(root);
    }

    private LinearLayout.LayoutParams createSectionLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiUtils.dp(this, 14);
        return lp;
    }

    private LinearLayout createGlassSection(String title, int accentColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = UiUtils.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(UiUtils.createGlassCardDrawable(
                this, UiUtils.RADIUS_CARD_DP, UiUtils.COLOR_GLASS_BORDER));
        UiUtils.applyRoundedOutline(card, UiUtils.dpF(this, UiUtils.RADIUS_CARD_DP));

        TextView header = new TextView(this);
        header.setText(title);
        header.setTextColor(accentColor);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = UiUtils.dp(this, 12);
        card.addView(header, hLp);
        return card;
    }

    private View buildLanguageSection() {
        LinearLayout card = createGlassSection(
                Strings.get(this, Strings.Key.SEC_LANGUAGE), UiUtils.COLOR_TEXT_PRIMARY);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        boolean arabic = Strings.isArabic(this);

        GlassButton btnEn = new GlassButton(
                this, Ids.BTN_LANG_EN, Strings.get(this, Strings.Key.LANG_ENGLISH));
        btnEn.setStyle(
                !arabic ? 0x335AD2FF : UiUtils.COLOR_GLASS_FILL,
                !arabic ? UiUtils.COLOR_ACCENT_FREEZE : UiUtils.COLOR_GLASS_BORDER,
                UiUtils.COLOR_TEXT_PRIMARY);
        btnEn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchLanguage(Strings.LANG_EN);
            }
        });
        LinearLayout.LayoutParams enLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        enLp.setMarginEnd(UiUtils.dp(this, 10));
        row.addView(btnEn, enLp);

        GlassButton btnAr = new GlassButton(
                this, Ids.BTN_LANG_AR, Strings.get(this, Strings.Key.LANG_ARABIC));
        btnAr.setStyle(
                arabic ? 0x335AD2FF : UiUtils.COLOR_GLASS_FILL,
                arabic ? UiUtils.COLOR_ACCENT_FREEZE : UiUtils.COLOR_GLASS_BORDER,
                UiUtils.COLOR_TEXT_PRIMARY);
        btnAr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchLanguage(Strings.LANG_AR);
            }
        });
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(btnAr, arLp);

        card.addView(row);
        return card;
    }

    private void switchLanguage(String lang) {
        if (lang.equals(store.getLanguage())) {
            return;
        }
        store.setLanguage(lang);
        languageChanged = true;
        setResult(RESULT_LANGUAGE_CHANGED);
        recreate();
    }

    private View buildButtonSection(
            final int buttonId,
            String sectionTitle,
            int accentColor,
            int enabledId,
            int sizeId,
            int opacityId,
            int shapeId,
            int soundId,
            int hapticId,
            int resetId) {
        LinearLayout card = createGlassSection(sectionTitle, accentColor);
        String pct = Strings.get(this, Strings.Key.UNIT_PERCENT);

        final GlassSwitchView enabledSwitch = new GlassSwitchView(
                this, enabledId, Strings.get(this, Strings.Key.OPT_BUTTON_ENABLED),
                store.isButtonEnabled(buttonId), accentColor);
        enabledSwitch.setOnCheckedChangeListener(new GlassSwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean checked) {
                store.setButtonEnabled(buttonId, checked);
            }
        });
        btnEnabledSwitches[buttonId] = enabledSwitch;
        card.addView(enabledSwitch, createControlLp());

        final GlassSliderView sizeSlider = new GlassSliderView(
                this, sizeId, Strings.get(this, Strings.Key.OPT_SIZE),
                0, 100, store.getButtonSize(buttonId), accentColor, pct);
        sizeSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setButtonSize(buttonId, value);
            }
        });
        btnSizeSliders[buttonId] = sizeSlider;
        card.addView(sizeSlider, createControlLp());

        final GlassSliderView opacitySlider = new GlassSliderView(
                this, opacityId, Strings.get(this, Strings.Key.OPT_OPACITY),
                0, 100, store.getButtonOpacity(buttonId), accentColor, pct);
        opacitySlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setButtonOpacity(buttonId, value);
            }
        });
        btnOpacitySliders[buttonId] = opacitySlider;
        card.addView(opacitySlider, createControlLp());

        final GlassSliderView shapeSlider = new GlassSliderView(
                this, shapeId, Strings.get(this, Strings.Key.OPT_SHAPE),
                0, 100, store.getButtonShape(buttonId), accentColor, pct);
        shapeSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setButtonShape(buttonId, value);
            }
        });
        btnShapeSliders[buttonId] = shapeSlider;
        card.addView(shapeSlider, createControlLp());

        final GlassSwitchView soundSwitch = new GlassSwitchView(
                this, soundId, Strings.get(this, Strings.Key.OPT_SOUND),
                store.isButtonSoundEnabled(buttonId), accentColor);
        soundSwitch.setOnCheckedChangeListener(new GlassSwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean checked) {
                store.setButtonSoundEnabled(buttonId, checked);
            }
        });
        btnSoundSwitches[buttonId] = soundSwitch;
        card.addView(soundSwitch, createControlLp());

        final GlassSwitchView hapticSwitch = new GlassSwitchView(
                this, hapticId, Strings.get(this, Strings.Key.OPT_HAPTICS),
                store.isButtonHapticEnabled(buttonId), accentColor);
        hapticSwitch.setOnCheckedChangeListener(new GlassSwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean checked) {
                store.setButtonHapticEnabled(buttonId, checked);
            }
        });
        btnHapticSwitches[buttonId] = hapticSwitch;
        card.addView(hapticSwitch, createControlLp());

        GlassButton resetBtn = new GlassButton(
                this, resetId, Strings.get(this, Strings.Key.OPT_RESET_BUTTON));
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UiUtils.triggerHaptic(SettingsActivity.this, 16L);
                store.resetButtonDefaults(buttonId);
                syncButtonSectionControls(buttonId);
            }
        });
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = UiUtils.dp(this, 6);
        card.addView(resetBtn, resetLp);

        return card;
    }

    private View buildSecuritySection() {
        LinearLayout card = createGlassSection(
                Strings.get(this, Strings.Key.SEC_SECURITY), UiUtils.COLOR_ACCENT_FREEZE);

        GlassButton changeBtn = new GlassButton(
                this, Ids.BTN_CHANGE_PASSCODE, Strings.get(this, Strings.Key.OPT_CHANGE_PASSCODE));
        changeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(SettingsActivity.this, LockActivity.class);
                intent.putExtra(LockActivity.EXTRA_MODE_CHANGE, true);
                startActivity(intent);
            }
        });
        card.addView(changeBtn, createControlLp());

        autoLockSwitch = new GlassSwitchView(
                this, Ids.SWITCH_AUTO_LOCK, Strings.get(this, Strings.Key.OPT_AUTO_LOCK),
                store.isAutoLockOnClose(), UiUtils.COLOR_ACCENT_FREEZE);
        autoLockSwitch.setOnCheckedChangeListener(new GlassSwitchView.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean checked) {
                store.setAutoLockOnClose(checked);
            }
        });
        card.addView(autoLockSwitch);
        return card;
    }

    private View buildServerSection() {
        LinearLayout card = createGlassSection(
                Strings.get(this, Strings.Key.SEC_SERVER), UiUtils.COLOR_ACCENT_TELEPORT);

        TextView status = new TextView(this);
        status.setId(Ids.TXT_SERVER_STATUS);
        status.setText(Strings.get(this, Strings.Key.SERVER_STATUS_LOCAL));
        status.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        status.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(status);
        return card;
    }

    private View buildAdvancedSection() {
        LinearLayout card = createGlassSection(
                Strings.get(this, Strings.Key.SEC_ADVANCED), UiUtils.COLOR_ACCENT_GHOST);
        String pct = Strings.get(this, Strings.Key.UNIT_PERCENT);

        jitterSlider = new GlassSliderView(
                this, Ids.SLIDER_JITTER_INTENSITY, Strings.get(this, Strings.Key.OPT_JITTER),
                0, 100, store.getJitterIntensity(), UiUtils.COLOR_ACCENT_GHOST, pct);
        jitterSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setJitterIntensity(value);
            }
        });
        card.addView(jitterSlider, createControlLp());

        glowSlider = new GlassSliderView(
                this, Ids.SLIDER_GLOW_INTENSITY, Strings.get(this, Strings.Key.OPT_GLOW),
                0, 100, store.getGlowIntensity(), UiUtils.COLOR_ACCENT_GHOST, pct);
        glowSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setGlowIntensity(value);
            }
        });
        card.addView(glowSlider, createControlLp());

        volumeSlider = new GlassSliderView(
                this, Ids.SLIDER_SOUND_VOLUME, Strings.get(this, Strings.Key.OPT_SOUND_VOL),
                0, 100, store.getSoundVolume(), UiUtils.COLOR_ACCENT_GHOST, pct);
        volumeSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setSoundVolume(value);
            }
        });
        card.addView(volumeSlider, createControlLp());

        hapticStrengthSlider = new GlassSliderView(
                this, Ids.SLIDER_HAPTIC_STRENGTH, Strings.get(this, Strings.Key.OPT_HAPTIC_STRENGTH),
                0, 100, store.getHapticStrength(), UiUtils.COLOR_ACCENT_GHOST, pct);
        hapticStrengthSlider.setOnValueChangeListener(new GlassSliderView.OnValueChangeListener() {
            @Override
            public void onValueChanged(int value) {
                store.setHapticStrength(value);
            }
        });
        card.addView(hapticStrengthSlider, createControlLp());

        GlassButton resetAllBtn = new GlassButton(
                this, Ids.BTN_RESET_ALL, Strings.get(this, Strings.Key.OPT_RESET_ALL));
        resetAllBtn.setStyle(
                0x29FF5A5F,
                UiUtils.COLOR_ACCENT_DANGER,
                UiUtils.COLOR_TEXT_PRIMARY);
        resetAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UiUtils.triggerHaptic(SettingsActivity.this, 24L);
                store.resetAllSettings();
                syncAllControls();
            }
        });
        card.addView(resetAllBtn, createControlLp());

        TextView versionView = new TextView(this);
        versionView.setId(Ids.TXT_APP_VERSION);
        versionView.setText(Strings.get(this, Strings.Key.OPT_VERSION_PREFIX)
                + BuildConfig.VERSION_NAME);
        versionView.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        versionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        versionView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        versionView.setGravity(Gravity.CENTER);
        card.addView(versionView);

        return card;
    }

    private LinearLayout.LayoutParams createControlLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiUtils.dp(this, 8);
        return lp;
    }

    private void syncButtonSectionControls(int buttonId) {
        btnEnabledSwitches[buttonId].setChecked(store.isButtonEnabled(buttonId), false);
        btnSizeSliders[buttonId].setValue(store.getButtonSize(buttonId));
        btnOpacitySliders[buttonId].setValue(store.getButtonOpacity(buttonId));
        btnShapeSliders[buttonId].setValue(store.getButtonShape(buttonId));
        btnSoundSwitches[buttonId].setChecked(store.isButtonSoundEnabled(buttonId), false);
        btnHapticSwitches[buttonId].setChecked(store.isButtonHapticEnabled(buttonId), false);
    }

    private void syncAllControls() {
        for (int i = 0; i <= 2; i++) {
            syncButtonSectionControls(i);
        }
        autoLockSwitch.setChecked(store.isAutoLockOnClose(), false);
        jitterSlider.setValue(store.getJitterIntensity());
        glowSlider.setValue(store.getGlowIntensity());
        volumeSlider.setValue(store.getSoundVolume());
        hapticStrengthSlider.setValue(store.getHapticStrength());
    }

    @SuppressWarnings("deprecation")
    private void finishWithTransition() {
        if (languageChanged) {
            setResult(RESULT_LANGUAGE_CHANGED);
        }
        finish();
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.fade_in, R.anim.fade_out);
        } else {
            overridePendingTransition(R.anim.fade_in, R.anim.fade_out);
        }
    }
}
