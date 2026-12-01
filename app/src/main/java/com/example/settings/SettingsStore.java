package com.example.settings;

import android.content.Context;
import android.content.SharedPreferences;
import com.example.util.Strings;

/**
 * Single typed SharedPreferences persistence store for all application settings,
 * per-button customization, overlay positions, security hashes, and selected VPN app.
 *
 * <p>Purpose: Provides thread-safe typed getters/setters with clamped bounds and defaults,
 * and broadcasts live updates when floating-button or advanced settings change so overlays
 * reflect slider adjustments in real time.
 *
 * <p>How to modify: Add new key constants, default values, getters, setters, and include them
 * in {@link #resetAllSettings()} if they belong to resettable preferences.
 */
public final class SettingsStore {

    public static final String ACTION_SETTINGS_CHANGED = "com.example.action.SETTINGS_CHANGED";

    public static final int BUTTON_FREEZE = 0;
    public static final int BUTTON_GHOST = 1;
    public static final int BUTTON_TELEPORT = 2;

    // Defaults for per-button sliders (0..100)
    public static final boolean DEFAULT_BTN_ENABLED = true;
    public static final int DEFAULT_BTN_SIZE = 44;      // ~60dp
    public static final int DEFAULT_BTN_OPACITY = 85;
    public static final int DEFAULT_BTN_SHAPE = 22;     // rounded squircle
    public static final boolean DEFAULT_BTN_SOUND = true;
    public static final boolean DEFAULT_BTN_HAPTIC = true;

    // Defaults for advanced settings
    public static final int DEFAULT_HOLD_DELAY_MS = 1000;
    public static final int DEFAULT_JITTER_INTENSITY = 50;
    public static final int DEFAULT_GLOW_INTENSITY = 75;
    public static final int DEFAULT_SOUND_VOLUME = 75;
    public static final boolean DEFAULT_EDGE_SNAP = false;
    public static final int DEFAULT_HAPTIC_STRENGTH = 70;
    public static final boolean DEFAULT_AUTO_LOCK = true;

    private static final String PREFS_NAME = "glass_shield_prefs";

    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_SELECTED_APP = "selected_app_pkg";

    // Security keys
    private static final String KEY_PASSCODE_RECORD = "passcode_pbkdf2";
    private static final String KEY_PASSCODE_LEN = "passcode_len";
    private static final String KEY_FAILED_TRIES = "failed_tries";
    private static final String KEY_COOLDOWN_UNTIL = "cooldown_until_ms";
    private static final String KEY_AUTO_LOCK = "auto_lock_on_close";

    // Advanced keys
    private static final String KEY_HOLD_DELAY_MS = "adv_hold_delay_ms";
    private static final String KEY_JITTER = "adv_jitter";
    private static final String KEY_GLOW = "adv_glow";
    private static final String KEY_SOUND_VOL = "adv_sound_vol";
    private static final String KEY_EDGE_SNAP = "adv_edge_snap";
    private static final String KEY_HAPTIC_STRENGTH = "adv_haptic_strength";

    public interface LiveListener {
        void onSettingsChanged();
    }

    private static volatile SettingsStore instance;
    private final Context appContext;
    private final SharedPreferences prefs;
    private final java.util.concurrent.CopyOnWriteArrayList<LiveListener> liveListeners =
            new java.util.concurrent.CopyOnWriteArrayList<LiveListener>();

    private SettingsStore(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void addLiveListener(LiveListener listener) {
        if (listener != null && !liveListeners.contains(listener)) {
            liveListeners.add(listener);
        }
    }

    public void removeLiveListener(LiveListener listener) {
        if (listener != null) {
            liveListeners.remove(listener);
        }
    }

    /**
     * Returns the singleton {@link SettingsStore} instance.
     *
     * @param context Any valid Android Context.
     * @return Singleton store.
     */
    public static SettingsStore getInstance(Context context) {
        if (instance == null) {
            synchronized (SettingsStore.class) {
                if (instance == null) {
                    instance = new SettingsStore(context);
                }
            }
        }
        return instance;
    }

    // ---- Language ----

    public String getLanguage() {
        String lang = prefs.getString(KEY_LANGUAGE, Strings.LANG_EN);
        return Strings.LANG_AR.equals(lang) ? Strings.LANG_AR : Strings.LANG_EN;
    }

    public void setLanguage(String lang) {
        String safe = Strings.LANG_AR.equals(lang) ? Strings.LANG_AR : Strings.LANG_EN;
        prefs.edit().putString(KEY_LANGUAGE, safe).apply();
        notifyLiveSettingsChanged();
    }

    // ---- Selected App for Per-App VPN ----

    public String getSelectedAppPackage() {
        return prefs.getString(KEY_SELECTED_APP, "");
    }

    public void setSelectedAppPackage(String pkg) {
        prefs.edit().putString(KEY_SELECTED_APP, pkg != null ? pkg.trim() : "").apply();
    }

    // ---- Security ----

    public String getPasscodeRecord() {
        return prefs.getString(KEY_PASSCODE_RECORD, "");
    }

    public void setPasscodeRecord(String record, int length) {
        prefs.edit()
                .putString(KEY_PASSCODE_RECORD, record != null ? record : "")
                .putInt(KEY_PASSCODE_LEN, clamp(length, 4, 6))
                .apply();
    }

    public int getPasscodeLength() {
        return clamp(prefs.getInt(KEY_PASSCODE_LEN, 4), 4, 6);
    }

    public int getFailedTries() {
        return Math.max(0, prefs.getInt(KEY_FAILED_TRIES, 0));
    }

    public void setFailedTries(int tries) {
        prefs.edit().putInt(KEY_FAILED_TRIES, Math.max(0, tries)).apply();
    }

    public long getCooldownUntilMs() {
        return Math.max(0L, prefs.getLong(KEY_COOLDOWN_UNTIL, 0L));
    }

    public void setCooldownUntilMs(long timestampMs) {
        prefs.edit().putLong(KEY_COOLDOWN_UNTIL, Math.max(0L, timestampMs)).apply();
    }

    public boolean isAutoLockOnClose() {
        return prefs.getBoolean(KEY_AUTO_LOCK, DEFAULT_AUTO_LOCK);
    }

    public void setAutoLockOnClose(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_LOCK, enabled).apply();
    }

    // ---- Per-Button Settings ----

    private String btnPrefix(int buttonId) {
        switch (buttonId) {
            case BUTTON_GHOST:
                return "btn_ghost_";
            case BUTTON_TELEPORT:
                return "btn_teleport_";
            case BUTTON_FREEZE:
            default:
                return "btn_freeze_";
        }
    }

    public int getButtonSize(int buttonId) {
        return clamp(prefs.getInt(btnPrefix(buttonId) + "size", DEFAULT_BTN_SIZE), 0, 100);
    }

    public void setButtonSize(int buttonId, int percent) {
        prefs.edit().putInt(btnPrefix(buttonId) + "size", clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public int getButtonOpacity(int buttonId) {
        return clamp(prefs.getInt(btnPrefix(buttonId) + "opacity", DEFAULT_BTN_OPACITY), 0, 100);
    }

    public void setButtonOpacity(int buttonId, int percent) {
        prefs.edit().putInt(btnPrefix(buttonId) + "opacity", clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public int getButtonShape(int buttonId) {
        return clamp(prefs.getInt(btnPrefix(buttonId) + "shape", DEFAULT_BTN_SHAPE), 0, 100);
    }

    public void setButtonShape(int buttonId, int percent) {
        prefs.edit().putInt(btnPrefix(buttonId) + "shape", clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public boolean isButtonSoundEnabled(int buttonId) {
        return prefs.getBoolean(btnPrefix(buttonId) + "sound", DEFAULT_BTN_SOUND);
    }

    public void setButtonSoundEnabled(int buttonId, boolean enabled) {
        prefs.edit().putBoolean(btnPrefix(buttonId) + "sound", enabled).apply();
        notifyLiveSettingsChanged();
    }

    public boolean isButtonHapticEnabled(int buttonId) {
        return prefs.getBoolean(btnPrefix(buttonId) + "haptic", DEFAULT_BTN_HAPTIC);
    }

    public void setButtonHapticEnabled(int buttonId, boolean enabled) {
        prefs.edit().putBoolean(btnPrefix(buttonId) + "haptic", enabled).apply();
        notifyLiveSettingsChanged();
    }

    public boolean hasSavedPosition(int buttonId) {
        return prefs.contains(btnPrefix(buttonId) + "pos_x")
                && prefs.contains(btnPrefix(buttonId) + "pos_y");
    }

    public int getButtonPosX(int buttonId, int fallbackX) {
        return prefs.getInt(btnPrefix(buttonId) + "pos_x", fallbackX);
    }

    public int getButtonPosY(int buttonId, int fallbackY) {
        return prefs.getInt(btnPrefix(buttonId) + "pos_y", fallbackY);
    }

    public void setButtonPosition(int buttonId, int x, int y) {
        prefs.edit()
                .putInt(btnPrefix(buttonId) + "pos_x", x)
                .putInt(btnPrefix(buttonId) + "pos_y", y)
                .apply();
    }

    public boolean isButtonEnabled(int buttonId) {
        return prefs.getBoolean(btnPrefix(buttonId) + "enabled", DEFAULT_BTN_ENABLED);
    }

    public void setButtonEnabled(int buttonId, boolean enabled) {
        prefs.edit().putBoolean(btnPrefix(buttonId) + "enabled", enabled).apply();
        notifyLiveSettingsChanged();
    }

    public void resetButtonDefaults(int buttonId) {
        String p = btnPrefix(buttonId);
        prefs.edit()
                .putBoolean(p + "enabled", DEFAULT_BTN_ENABLED)
                .putInt(p + "size", DEFAULT_BTN_SIZE)
                .putInt(p + "opacity", DEFAULT_BTN_OPACITY)
                .putInt(p + "shape", DEFAULT_BTN_SHAPE)
                .putBoolean(p + "sound", DEFAULT_BTN_SOUND)
                .putBoolean(p + "haptic", DEFAULT_BTN_HAPTIC)
                .apply();
        notifyLiveSettingsChanged();
    }

    // ---- Advanced Settings ----

    public int getDragHoldDelayMs() {
        return clamp(prefs.getInt(KEY_HOLD_DELAY_MS, DEFAULT_HOLD_DELAY_MS), 300, 2000);
    }

    public void setDragHoldDelayMs(int delayMs) {
        prefs.edit().putInt(KEY_HOLD_DELAY_MS, clamp(delayMs, 300, 2000)).apply();
        notifyLiveSettingsChanged();
    }

    public int getJitterIntensity() {
        return clamp(prefs.getInt(KEY_JITTER, DEFAULT_JITTER_INTENSITY), 0, 100);
    }

    public void setJitterIntensity(int percent) {
        prefs.edit().putInt(KEY_JITTER, clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public int getGlowIntensity() {
        return clamp(prefs.getInt(KEY_GLOW, DEFAULT_GLOW_INTENSITY), 0, 100);
    }

    public void setGlowIntensity(int percent) {
        prefs.edit().putInt(KEY_GLOW, clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public int getSoundVolume() {
        return clamp(prefs.getInt(KEY_SOUND_VOL, DEFAULT_SOUND_VOLUME), 0, 100);
    }

    public void setSoundVolume(int percent) {
        prefs.edit().putInt(KEY_SOUND_VOL, clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    public boolean isEdgeSnapEnabled() {
        return prefs.getBoolean(KEY_EDGE_SNAP, DEFAULT_EDGE_SNAP);
    }

    public void setEdgeSnapEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_EDGE_SNAP, enabled).apply();
        notifyLiveSettingsChanged();
    }

    public int getHapticStrength() {
        return clamp(prefs.getInt(KEY_HAPTIC_STRENGTH, DEFAULT_HAPTIC_STRENGTH), 0, 100);
    }

    public void setHapticStrength(int percent) {
        prefs.edit().putInt(KEY_HAPTIC_STRENGTH, clamp(percent, 0, 100)).apply();
        notifyLiveSettingsChanged();
    }

    /**
     * Resets all button and advanced settings to defaults (preserving the user's passcode).
     */
    public void resetAllSettings() {
        SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i <= 2; i++) {
            String p = btnPrefix(i);
            editor.putBoolean(p + "enabled", DEFAULT_BTN_ENABLED);
            editor.putInt(p + "size", DEFAULT_BTN_SIZE);
            editor.putInt(p + "opacity", DEFAULT_BTN_OPACITY);
            editor.putInt(p + "shape", DEFAULT_BTN_SHAPE);
            editor.putBoolean(p + "sound", DEFAULT_BTN_SOUND);
            editor.putBoolean(p + "haptic", DEFAULT_BTN_HAPTIC);
            editor.remove(p + "pos_x");
            editor.remove(p + "pos_y");
        }
        editor.putInt(KEY_HOLD_DELAY_MS, DEFAULT_HOLD_DELAY_MS);
        editor.putInt(KEY_JITTER, DEFAULT_JITTER_INTENSITY);
        editor.putInt(KEY_GLOW, DEFAULT_GLOW_INTENSITY);
        editor.putInt(KEY_SOUND_VOL, DEFAULT_SOUND_VOLUME);
        editor.putBoolean(KEY_EDGE_SNAP, DEFAULT_EDGE_SNAP);
        editor.putInt(KEY_HAPTIC_STRENGTH, DEFAULT_HAPTIC_STRENGTH);
        editor.putBoolean(KEY_AUTO_LOCK, DEFAULT_AUTO_LOCK);
        editor.apply();
        notifyLiveSettingsChanged();
    }

    /**
     * Maps slider percentage (0..100) linearly to button size in dp (32dp..96dp).
     *
     * @param sizePercent Slider value 0..100.
     * @return Size in dp.
     */
    public static float mapSizePercentToDp(int sizePercent) {
        int clamped = clamp(sizePercent, 0, 100);
        return 32f + (clamped / 100f) * (96f - 32f);
    }

    /**
     * Maps slider percentage (0..100) linearly to opacity alpha (0.05f..1.0f).
     * Never returns zero so a floating button cannot become completely invisible.
     *
     * @param opacityPercent Slider value 0..100.
     * @return Alpha fraction in [0.05, 1.0].
     */
    public static float mapOpacityPercentToAlpha(int opacityPercent) {
        int clamped = clamp(opacityPercent, 0, 100);
        return 0.05f + (clamped / 100f) * 0.95f;
    }

    /**
     * Maps shape slider (0..100) to corner radius for a button of given pixel size.
     * 0% = perfect circle (size/2), 100% = square with sharp corners (0).
     *
     * @param shapePercent Slider value 0..100.
     * @param sizePx       Button width/height in pixels.
     * @return Corner radius in pixels.
     */
    public static float mapShapePercentToRadiusPx(int shapePercent, float sizePx) {
        int clamped = clamp(shapePercent, 0, 100);
        return (1f - (clamped / 100f)) * (sizePx * 0.5f);
    }

    private void notifyLiveSettingsChanged() {
        for (int i = 0; i < liveListeners.size(); i++) {
            try {
                liveListeners.get(i).onSettingsChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
