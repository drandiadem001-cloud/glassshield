package com.example.util;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import com.example.settings.SettingsStore;
import java.util.Locale;

/**
 * UI design system tokens, glass surface drawable factories, responsive full-screen
 * container helpers, RTL locale helpers, Android 12+ background blur support, edge-to-edge
 * inset padding, and haptic utilities.
 *
 * <p>Purpose: Centralizes the iPhone-inspired dark glass visual language (#0B0E14 base,
 * #1B2A49 -> #3B2A5E gradient, 14% white glass fill, 25% border, 22dp radius, accent colors).
 *
 * <p>How to modify: Update color constants or {@link #createGlassCardDrawable(Context, int, int)}
 * to adjust card translucency, borders, or corner radii globally.
 */
public final class UiUtils {

    // Base & background gradient colors
    public static final int COLOR_BASE_DARK = 0xFF0B0E14;
    public static final int COLOR_BG_TOP = 0xFF1B2A49;
    public static final int COLOR_BG_BOTTOM = 0xFF3B2A5E;

    // Glass surface tokens
    public static final int COLOR_GLASS_FILL = 0x24FFFFFF;        // ~14% white
    public static final int COLOR_GLASS_FILL_STRONG = 0x33FFFFFF; // ~20% white
    public static final int COLOR_GLASS_HIGHLIGHT = 0x26FFFFFF;   // top highlight edge
    public static final int COLOR_GLASS_BORDER = 0x40FFFFFF;      // 25% white

    // Typography colors
    public static final int COLOR_TEXT_PRIMARY = 0xFFFFFFFF;
    public static final int COLOR_TEXT_SECONDARY = 0x99FFFFFF;    // 60% white

    // Accent colors
    public static final int COLOR_ACCENT_FREEZE = 0xFF5AD2FF;     // Ice cyan
    public static final int COLOR_ACCENT_GHOST = 0xFFB38CFF;      // Soft violet
    public static final int COLOR_ACCENT_TELEPORT = 0xFF4DFFB0;   // Mint green
    public static final int COLOR_ACCENT_DANGER = 0xFFFF5A5F;     // Error / Stop danger

    // Spacing & radius constants (dp)
    public static final int RADIUS_CARD_DP = 22;
    public static final int SCREEN_PADDING_DP = 16;
    public static final int GRID_DP = 8;
    public static final int MIN_TOUCH_DP = 48;

    private UiUtils() {
        // Utility class
    }

    /**
     * Converts density-independent pixels (dp) to raw screen pixels.
     */
    public static int dp(Context context, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
    }

    /**
     * Converts density-independent pixels (dp) to floating-point pixels.
     */
    public static float dpF(Context context, float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics());
    }

    /**
     * Creates a responsive full-width container that fills 100% of available width on phones
     * and gracefully caps width to {@code maxWidthDp} only on wide tablets/desktops.
     *
     * @param context    Android context.
     * @param maxWidthDp Maximum width in dp on large screens (e.g. 560).
     * @return Centered {@link FrameLayout} container that never overflows narrow phone screens.
     */
    public static FrameLayout createResponsiveContainer(final Context context, int maxWidthDp) {
        final int maxWidthPx = dp(context, maxWidthDp);
        FrameLayout container = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int availW = MeasureSpec.getSize(widthMeasureSpec);
                int mode = MeasureSpec.getMode(widthMeasureSpec);
                if (availW > maxWidthPx && mode != MeasureSpec.UNSPECIFIED) {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxWidthPx, MeasureSpec.EXACTLY);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL);
        container.setLayoutParams(lp);
        return container;
    }

    /**
     * Applies crisp rounded clipping and outline shadow to any glass card or button.
     */
    public static void applyRoundedOutline(final View view, final float radiusPx) {
        if (view == null) {
            return;
        }
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                if (v.getWidth() > 0 && v.getHeight() > 0) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radiusPx);
                }
            }
        });
        view.setClipToOutline(true);
    }

    /**
     * Applies the user's selected language (EN/AR) and RTL layout direction to an Activity.
     *
     * @param activity Target Activity before {@code setContentView}.
     */
    @SuppressWarnings("deprecation")
    public static void applyLocaleAndRtl(Activity activity) {
        if (activity == null) {
            return;
        }
        String lang = SettingsStore.getInstance(activity).getLanguage();
        Locale locale = new Locale(lang);
        Locale.setDefault(locale);

        Configuration config = new Configuration(activity.getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        activity.getResources().updateConfiguration(
                config, activity.getResources().getDisplayMetrics());

        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor != null) {
            decor.setLayoutDirection(
                    Strings.LANG_AR.equals(lang)
                            ? View.LAYOUT_DIRECTION_RTL
                            : View.LAYOUT_DIRECTION_LTR);
        }
    }

    /**
     * Enables edge-to-edge transparent system bars and applies Android 12+ background blur
     * where supported, falling back cleanly on Android 7–11.
     */
    @SuppressWarnings("deprecation")
    public static void setupEdgeToEdgeAndBlur(Activity activity) {
        if (activity == null || activity.getWindow() == null) {
            return;
        }
        Window window = activity.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);

        View decor = window.getDecorView();
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        decor.setSystemUiVisibility(flags);

        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attrs);
        }

        if (Build.VERSION.SDK_INT >= 31) {
            try {
                window.setBackgroundBlurRadius(dp(activity, 24));
            } catch (Throwable ignored) {
                // Devices without blur capability fall back to layered translucency
            }
        }
    }

    /**
     * Attaches an inset listener that preserves the view's base padding while adding
     * system status bar, navigation bar, and display cutout insets.
     */
    @SuppressWarnings("deprecation")
    public static void applySafeAreaPadding(final View rootView, final int basePaddingPx) {
        if (rootView == null) {
            return;
        }
        rootView.setPadding(basePaddingPx, basePaddingPx, basePaddingPx, basePaddingPx);
        rootView.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int left = basePaddingPx;
                int top = basePaddingPx;
                int right = basePaddingPx;
                int bottom = basePaddingPx;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    left += sys.left;
                    top += sys.top;
                    right += sys.right;
                    bottom += sys.bottom;
                } else {
                    left += insets.getSystemWindowInsetLeft();
                    top += insets.getSystemWindowInsetTop();
                    right += insets.getSystemWindowInsetRight();
                    bottom += insets.getSystemWindowInsetBottom();
                }
                v.setPadding(left, top, right, bottom);
                return insets;
            }
        });
        rootView.requestApplyInsets();
    }

    /**
     * Creates a layered iPhone-style glass drawable with translucent fill, subtle top-edge
     * highlight gradient, and 1dp crisp border.
     */
    public static LayerDrawable createGlassCardDrawable(
            Context context, int radiusDp, int borderColor) {
        return createGlassDrawable(context, radiusDp, COLOR_GLASS_FILL, borderColor);
    }

    /**
     * Creates a customizable layered glass drawable with custom fill and border colors.
     */
    public static LayerDrawable createGlassDrawable(
            Context context, int radiusDp, int fillColor, int borderColor) {
        float radiusPx = dpF(context, radiusDp);
        int borderPx = Math.max(1, dp(context, 1));

        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.RECTANGLE);
        base.setCornerRadius(radiusPx);
        base.setColor(fillColor);
        base.setStroke(borderPx, borderColor);

        GradientDrawable highlight = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{COLOR_GLASS_HIGHLIGHT, 0x05FFFFFF, 0x00FFFFFF});
        highlight.setShape(GradientDrawable.RECTANGLE);
        highlight.setCornerRadius(Math.max(0f, radiusPx - borderPx));

        LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{
                base, highlight
        });
        layers.setLayerInset(1, borderPx, borderPx, borderPx, borderPx);
        return layers;
    }

    /**
     * Returns the accent color associated with one of the three floating buttons.
     */
    public static int getButtonAccentColor(int buttonId) {
        switch (buttonId) {
            case SettingsStore.BUTTON_GHOST:
                return COLOR_ACCENT_GHOST;
            case SettingsStore.BUTTON_TELEPORT:
                return COLOR_ACCENT_TELEPORT;
            case SettingsStore.BUTTON_FREEZE:
            default:
                return COLOR_ACCENT_FREEZE;
        }
    }

    /**
     * Triggers a short haptic pulse scaled by the configured haptic strength.
     */
    @SuppressWarnings("deprecation")
    public static void triggerHaptic(Context context, long durationMs) {
        if (context == null) {
            return;
        }
        int strength = SettingsStore.getInstance(context).getHapticStrength();
        if (strength <= 0) {
            return;
        }
        try {
            Vibrator vibrator = null;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager)
                        context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) {
                    vibrator = vm.getDefaultVibrator();
                }
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                int amplitude = Math.max(20, Math.min(255, Math.round((strength / 100f) * 255f)));
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude));
            } else {
                long scaled = Math.max(10L, Math.round(durationMs * (strength / 100f)));
                vibrator.vibrate(scaled);
            }
        } catch (Throwable tr) {
            Logger.w("UiUtils", "Haptic feedback unavailable: " + tr.getMessage());
        }
    }
}
