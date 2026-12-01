package com.example;

/**
 * Centralized registry of unique integer View IDs used across all programmatic screens
 * and custom overlay views.
 *
 * <p>Purpose: Ensures every interactive or meaningful View has a deterministic, collision-free
 * integer ID (outside Android's 0x7F... generated R.id namespace) for state restoration,
 * accessibility traversal, and automated UI testing.
 *
 * <p>How to modify: Append new constants with incremented hex values in the 0x10010000 range.
 * Never reuse an existing ID value.
 */
public final class Ids {

    private Ids() {
        // Utility constants holder; do not instantiate.
    }

    // ---- Splash Screen ----
    public static final int SPLASH_ROOT = 0x10010001;
    public static final int SPLASH_LOGO = 0x10010002;
    public static final int SPLASH_TITLE = 0x10010003;

    // ---- Lock Screen ----
    public static final int LOCK_ROOT = 0x10010010;
    public static final int LOCK_ICON = 0x10010011;
    public static final int LOCK_TITLE = 0x10010012;
    public static final int LOCK_SUBTITLE = 0x10010013;
    public static final int LOCK_DOTS_ROW = 0x10010014;
    public static final int LOCK_PAD = 0x10010015;
    public static final int LOCK_ERROR_TEXT = 0x10010016;
    public static final int LOCK_BACK_BTN = 0x10010017;
    public static final int LOCK_KEY_0 = 0x10010020;
    public static final int LOCK_KEY_1 = 0x10010021;
    public static final int LOCK_KEY_2 = 0x10010022;
    public static final int LOCK_KEY_3 = 0x10010023;
    public static final int LOCK_KEY_4 = 0x10010024;
    public static final int LOCK_KEY_5 = 0x10010025;
    public static final int LOCK_KEY_6 = 0x10010026;
    public static final int LOCK_KEY_7 = 0x10010027;
    public static final int LOCK_KEY_8 = 0x10010028;
    public static final int LOCK_KEY_9 = 0x10010029;
    public static final int LOCK_KEY_BACKSPACE = 0x1001002A;
    public static final int LOCK_KEY_CONFIRM = 0x1001002B;

    // ---- Main Screen ----
    public static final int MAIN_ROOT = 0x10010030;
    public static final int BTN_START = 0x10010031;
    public static final int TXT_STATUS = 0x10010032;
    public static final int BTN_SELECT_APP = 0x10010033;
    public static final int BTN_SETTINGS = 0x10010034;

    // ---- App Picker Screen ----
    public static final int PICKER_ROOT = 0x10010040;
    public static final int PICKER_BACK_BTN = 0x10010041;
    public static final int PICKER_TITLE = 0x10010042;
    public static final int PICKER_LOADING = 0x10010043;
    public static final int PICKER_LIST = 0x10010044;
    public static final int PICKER_EMPTY_TEXT = 0x10010045;
    public static final int PICKER_ROW_CARD = 0x10010046;
    public static final int PICKER_ROW_ICON = 0x10010047;
    public static final int PICKER_ROW_NAME = 0x10010048;
    public static final int PICKER_ROW_CHECK = 0x10010049;

    // ---- Floating Overlay Buttons ----
    public static final int FLOAT_FREEZE = 0x10010050;
    public static final int FLOAT_GHOST = 0x10010051;
    public static final int FLOAT_TELEPORT = 0x10010052;

    // ---- Settings Screen: General & Language ----
    public static final int SETTINGS_ROOT = 0x10010060;
    public static final int SETTINGS_SCROLL = 0x10010061;
    public static final int SETTINGS_BACK_BTN = 0x10010062;
    public static final int SETTINGS_TITLE = 0x10010063;
    public static final int BTN_LANG_EN = 0x10010064;
    public static final int BTN_LANG_AR = 0x10010065;

    // ---- Settings Screen: Freeze Button Section ----
    public static final int SLIDER_FREEZE_SIZE = 0x10010070;
    public static final int SLIDER_FREEZE_OPACITY = 0x10010071;
    public static final int SLIDER_FREEZE_SHAPE = 0x10010072;
    public static final int SWITCH_FREEZE_SOUND = 0x10010073;
    public static final int SWITCH_FREEZE_HAPTIC = 0x10010074;
    public static final int BTN_FREEZE_RESET = 0x10010075;
    public static final int SWITCH_FREEZE_ENABLED = 0x10010076;

    // ---- Settings Screen: Ghost Button Section ----
    public static final int SLIDER_GHOST_SIZE = 0x10010080;
    public static final int SLIDER_GHOST_OPACITY = 0x10010081;
    public static final int SLIDER_GHOST_SHAPE = 0x10010082;
    public static final int SWITCH_GHOST_SOUND = 0x10010083;
    public static final int SWITCH_GHOST_HAPTIC = 0x10010084;
    public static final int BTN_GHOST_RESET = 0x10010085;
    public static final int SWITCH_GHOST_ENABLED = 0x10010086;

    // ---- Settings Screen: Teleport Button Section ----
    public static final int SLIDER_TELEPORT_SIZE = 0x10010090;
    public static final int SLIDER_TELEPORT_OPACITY = 0x10010091;
    public static final int SLIDER_TELEPORT_SHAPE = 0x10010092;
    public static final int SWITCH_TELEPORT_SOUND = 0x10010093;
    public static final int SWITCH_TELEPORT_HAPTIC = 0x10010094;
    public static final int BTN_TELEPORT_RESET = 0x10010095;
    public static final int SWITCH_TELEPORT_ENABLED = 0x10010096;

    // ---- Settings Screen: Security & Server ----
    public static final int BTN_CHANGE_PASSCODE = 0x100100A0;
    public static final int SWITCH_AUTO_LOCK = 0x100100A1;
    public static final int TXT_SERVER_STATUS = 0x100100A2;

    // ---- Settings Screen: Advanced ----
    public static final int SLIDER_HOLD_DELAY = 0x100100B0;
    public static final int SLIDER_JITTER_INTENSITY = 0x100100B1;
    public static final int SLIDER_GLOW_INTENSITY = 0x100100B2;
    public static final int SLIDER_SOUND_VOLUME = 0x100100B3;
    public static final int SWITCH_EDGE_SNAP = 0x100100B4;
    public static final int SLIDER_HAPTIC_STRENGTH = 0x100100B5;
    public static final int BTN_RESET_ALL = 0x100100B6;
    public static final int TXT_APP_VERSION = 0x100100B7;
}
