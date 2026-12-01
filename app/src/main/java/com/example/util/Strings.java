package com.example.util;

import android.content.Context;
import com.example.settings.SettingsStore;

/**
 * Single centralized string table providing English and Modern Standard Arabic UI copy.
 *
 * <p>Purpose: Eliminates hardcoded UI strings across Activities, Services, and custom Views,
 * enabling instant runtime language switching without Android XML resource recreation issues.
 *
 * <p>How to modify: Add a new {@link Key} enum constant and provide both English and Arabic
 * translations in {@link #get(Key, boolean)} or {@link #formatCooldown(int, boolean)}.
 */
public final class Strings {

    public static final String LANG_EN = "en";
    public static final String LANG_AR = "ar";

    /**
     * Enumeration of all UI text keys used in the application.
     */
    public enum Key {
        APP_NAME,

        // Lock screen
        LOCK_CREATE_TITLE,
        LOCK_CREATE_SUBTITLE,
        LOCK_CONFIRM_TITLE,
        LOCK_CONFIRM_SUBTITLE,
        LOCK_ENTER_TITLE,
        LOCK_ENTER_SUBTITLE,
        LOCK_CHANGE_OLD_TITLE,
        LOCK_MISMATCH_ERROR,
        LOCK_WRONG_ERROR,
        LOCK_LENGTH_HINT,
        LOCK_CONFIRM_KEY,
        LOCK_BACKSPACE_DESC,
        LOCK_BACK_DESC,

        // Main screen
        BTN_START,
        BTN_STOP,
        BTN_SELECT_APP,
        BTN_SETTINGS,
        STATUS_STOPPED,
        STATUS_CONNECTING,
        STATUS_CONNECTED,
        STATUS_ERROR,
        STATUS_NEED_OVERLAY,
        STATUS_NEED_VPN,
        STATUS_APP_MISSING,
        FEATURE_REQUIRES_PROTOCOL_SUPPORT,

        // Foreground notification
        NOTIF_CHANNEL_NAME,
        NOTIF_TITLE_ACTIVE,
        NOTIF_TEXT_ACTIVE,
        NOTIF_ACTION_STOP,

        // App Picker
        PICKER_TITLE,
        PICKER_EMPTY,
        PICKER_BACK_DESC,
        PICKER_SELECTED_DESC,

        // Settings Screen
        SETTINGS_TITLE,
        SETTINGS_BACK_DESC,
        SEC_LANGUAGE,
        LANG_ENGLISH,
        LANG_ARABIC,

        SEC_FREEZE,
        SEC_GHOST,
        SEC_TELEPORT,
        OPT_BUTTON_ENABLED,
        OPT_SIZE,
        OPT_OPACITY,
        OPT_SHAPE,
        OPT_SOUND,
        OPT_HAPTICS,
        OPT_RESET_BUTTON,

        SEC_SECURITY,
        OPT_CHANGE_PASSCODE,
        OPT_AUTO_LOCK,

        SEC_SERVER,
        SERVER_STATUS_LOCAL,

        SEC_ADVANCED,
        OPT_HOLD_DELAY,
        OPT_JITTER,
        OPT_GLOW,
        OPT_SOUND_VOL,
        OPT_EDGE_SNAP,
        OPT_HAPTIC_STRENGTH,
        OPT_RESET_ALL,
        OPT_VERSION_PREFIX,

        // Units
        UNIT_PERCENT,
        UNIT_MS,
        UNIT_DP
    }

    private Strings() {
        // Static lookup utility; do not instantiate.
    }

    /**
     * Resolves whether Arabic is currently active from {@link SettingsStore}.
     *
     * @param context Application or Activity context.
     * @return True if Arabic ("ar") is selected, false for English.
     */
    public static boolean isArabic(Context context) {
        if (context == null) {
            return false;
        }
        return LANG_AR.equals(SettingsStore.getInstance(context).getLanguage());
    }

    /**
     * Returns the localized string for the given key using the current context preference.
     *
     * @param context Application or Activity context.
     * @param key     String identifier.
     * @return Localized text string.
     */
    public static String get(Context context, Key key) {
        return get(key, isArabic(context));
    }

    /**
     * Returns the localized string for the given key.
     *
     * @param key    String identifier.
     * @param arabic True for Modern Standard Arabic, false for English.
     * @return Localized text string.
     */
    public static String get(Key key, boolean arabic) {
        switch (key) {
            case APP_NAME:
                return arabic ? "درع الزجاج" : "GlassShield";

            // Lock screen
            case LOCK_CREATE_TITLE:
                return arabic ? "إنشاء رمز المرور" : "Create Passcode";
            case LOCK_CREATE_SUBTITLE:
                return arabic ? "أدخل من 4 إلى 6 أرقام" : "Enter 4 to 6 digits";
            case LOCK_CONFIRM_TITLE:
                return arabic ? "تأكيد رمز المرور" : "Confirm Passcode";
            case LOCK_CONFIRM_SUBTITLE:
                return arabic ? "أعد إدخال رمز المرور" : "Re-enter your passcode";
            case LOCK_ENTER_TITLE:
                return arabic ? "أدخل رمز المرور" : "Enter Passcode";
            case LOCK_ENTER_SUBTITLE:
                return arabic ? "مطلوب لفتح التطبيق" : "Unlock to continue";
            case LOCK_CHANGE_OLD_TITLE:
                return arabic ? "رمز المرور الحالي" : "Current Passcode";
            case LOCK_MISMATCH_ERROR:
                return arabic ? "الرمزان غير متطابقين" : "Passcodes do not match";
            case LOCK_WRONG_ERROR:
                return arabic ? "رمز مرور غير صحيح" : "Incorrect passcode";
            case LOCK_LENGTH_HINT:
                return arabic ? "4–6 أرقام" : "4–6 digits";
            case LOCK_CONFIRM_KEY:
                return arabic ? "تم" : "OK";
            case LOCK_BACKSPACE_DESC:
                return arabic ? "حذف رقم" : "Delete digit";
            case LOCK_BACK_DESC:
                return arabic ? "رجوع" : "Back";

            // Main screen
            case BTN_START:
                return arabic ? "تشغيل" : "Start";
            case BTN_STOP:
                return arabic ? "إيقاف" : "Stop";
            case BTN_SELECT_APP:
                return arabic ? "اختر التطبيق" : "Select App";
            case BTN_SETTINGS:
                return arabic ? "الإعدادات" : "Settings";
            case STATUS_STOPPED:
                return arabic ? "الحالة: متوقف" : "Status: Stopped";
            case STATUS_CONNECTING:
                return arabic ? "الحالة: جارٍ الاتصال..." : "Status: Connecting...";
            case STATUS_CONNECTED:
                return arabic ? "الحالة: متصل" : "Status: Connected";
            case STATUS_ERROR:
                return arabic ? "الحالة: خطأ في الاتصال" : "Status: Error";
            case STATUS_NEED_OVERLAY:
                return arabic ? "مطلوب إذن الظهور فوق التطبيقات" : "Overlay permission required";
            case STATUS_NEED_VPN:
                return arabic ? "مطلوب الموافقة على اتصال VPN" : "VPN consent required";
            case FEATURE_REQUIRES_PROTOCOL_SUPPORT:
                return arabic
                        ? "هذه الميزة تحتاج إلى دعم بروتوكول اللعبة، ولم تُفعّل لحماية الاتصال."
                        : "This feature needs game-protocol support and was not enabled to protect the connection.";
            case STATUS_APP_MISSING:
                return arabic ? "تمت إزالة التطبيق المحدد" : "Selected app uninstalled";

            // Notification
            case NOTIF_CHANNEL_NAME:
                return arabic ? "خدمة التحكم والنفق" : "Tunnel Control";
            case NOTIF_TITLE_ACTIVE:
                return arabic ? "درع الزجاج نشط" : "GlassShield Active";
            case NOTIF_TEXT_ACTIVE:
                return arabic ? "الأزرار العائمة والنفق قيد التشغيل" : "Overlay controls and tunnel running";
            case NOTIF_ACTION_STOP:
                return arabic ? "إيقاف" : "Stop";

            // App Picker
            case PICKER_TITLE:
                return arabic ? "اختر التطبيق" : "Select App";
            case PICKER_EMPTY:
                return arabic ? "لا توجد تطبيقات مثبتة" : "No user apps found";
            case PICKER_BACK_DESC:
                return arabic ? "رجوع" : "Back";
            case PICKER_SELECTED_DESC:
                return arabic ? "محدد" : "Selected";

            // Settings
            case SETTINGS_TITLE:
                return arabic ? "الإعدادات" : "Settings";
            case SETTINGS_BACK_DESC:
                return arabic ? "رجوع" : "Back";
            case SEC_LANGUAGE:
                return arabic ? "اللغة" : "Language";
            case LANG_ENGLISH:
                return "English";
            case LANG_ARABIC:
                return "العربية";

            case SEC_FREEZE:
                return arabic ? "زر التجميد" : "Freeze Button";
            case SEC_GHOST:
                return arabic ? "زر الشبح" : "Ghost Button";
            case SEC_TELEPORT:
                return arabic ? "زر الانتقال" : "Teleport Button";
            case OPT_BUTTON_ENABLED:
                return arabic ? "تفعيل وإظهار الزر" : "Enable & Show Button";
            case OPT_SIZE:
                return arabic ? "الحجم" : "Size";
            case OPT_OPACITY:
                return arabic ? "الشفافية" : "Opacity";
            case OPT_SHAPE:
                return arabic ? "الشكل" : "Shape";
            case OPT_SOUND:
                return arabic ? "الصوت" : "Sound";
            case OPT_HAPTICS:
                return arabic ? "الاهتزاز" : "Haptics";
            case OPT_RESET_BUTTON:
                return arabic ? "إعادة للافتراضي" : "Reset to Defaults";

            case SEC_SECURITY:
                return arabic ? "الأمان" : "Security";
            case OPT_CHANGE_PASSCODE:
                return arabic ? "تغيير رمز المرور" : "Change Passcode";
            case OPT_AUTO_LOCK:
                return arabic ? "قفل تلقائي عند الإغلاق" : "Auto-lock on Close";

            case SEC_SERVER:
                return arabic ? "الخادم" : "Server";
            case SERVER_STATUS_LOCAL:
                return arabic
                        ? "تمرير محلي عبر شبكة الهاتف (بدون خادم VPN بعيد)"
                        : "Local forwarding through device network (no remote VPN server)";

            case SEC_ADVANCED:
                return arabic ? "إعدادات متقدمة" : "Advanced";
            case OPT_HOLD_DELAY:
                return arabic ? "مهلة السحب" : "Drag Hold Delay";
            case OPT_JITTER:
                return arabic ? "شدة الاهتزاز البصري" : "Jitter Intensity";
            case OPT_GLOW:
                return arabic ? "شدة التوهج" : "Glow Intensity";
            case OPT_SOUND_VOL:
                return arabic ? "مستوى الصوت" : "Sound Volume";
            case OPT_EDGE_SNAP:
                return arabic ? "الالتصاق بالحافة" : "Edge Snap";
            case OPT_HAPTIC_STRENGTH:
                return arabic ? "قوة اللمس" : "Haptic Strength";
            case OPT_RESET_ALL:
                return arabic ? "إعادة ضبط كل الإعدادات" : "Reset All Settings";
            case OPT_VERSION_PREFIX:
                return arabic ? "الإصدار " : "Version ";

            case UNIT_PERCENT:
                return "%";
            case UNIT_MS:
                return arabic ? " مللي ثانية" : " ms";
            case UNIT_DP:
                return " dp";
        }
        return "";
    }

    /**
     * Formats the lock screen cooldown countdown message.
     *
     * @param secondsRemaining Seconds left in the 30s lockout.
     * @param arabic           True for Arabic, false for English.
     * @return Formatted countdown text.
     */
    public static String formatCooldown(int secondsRemaining, boolean arabic) {
        int s = Math.max(0, secondsRemaining);
        if (arabic) {
            return "محاولات كثيرة. انتظر " + s + " ث";
        }
        return "Too many attempts. Wait " + s + "s";
    }
}
