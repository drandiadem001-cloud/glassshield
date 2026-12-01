package com.example.floating;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;
import com.example.settings.SettingsStore;
import com.example.util.Logger;
import com.example.util.UiUtils;
import com.example.vpn.FeatureController;

/**
 * Coordinates the lifecycle of the three independent floating overlay windows
 * (Freeze, Ghost, Teleport).
 *
 * <p>Purpose: Creates, displays, live-updates, repositions on rotation, dynamically attaches/detaches
 * per-button overlays toggled in Settings, and removes all overlay windows cleanly without memory
 * or WindowToken leaks. Uses {@link FeatureController} so button toggles immediately drive
 * {@link com.example.vpn.LocalTunForwarderEngine}.
 */
public final class FloatingOverlayManager {

    private static final String TAG = "FloatingOverlayManager";

    private final Context context;
    private final WindowManager windowManager;
    private final SettingsStore store;
    private final FeatureController featureController = FeatureController.getInstance();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final FloatingButtonView[] buttons = new FloatingButtonView[3];
    private boolean showing = false;

    public FloatingOverlayManager(Context context) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.store = SettingsStore.getInstance(this.context);
    }

    /**
     * Attaches enabled floating buttons to {@link WindowManager} if overlay permission
     * is granted and overlays are not already active.
     */
    public synchronized void showAll() {
        featureController.syncAllowedStates(store);
        if (showing || windowManager == null) {
            return;
        }
        if (!canDrawOverlays()) {
            Logger.w(TAG, "Cannot show overlays: SYSTEM_ALERT_WINDOW not granted");
            return;
        }

        int[] dims = getRealScreenDimensions();
        int screenW = dims[0];
        int screenH = dims[1];

        for (int i = 0; i < 3; i++) {
            if (store.isButtonEnabled(i)) {
                attachButton(i, screenW, screenH);
            }
        }
        showing = true;
    }

    /**
     * Immediately removes all floating button windows and disables active feature modules.
     */
    public synchronized void removeAll() {
        if (!showing) {
            featureController.disableAll();
            return;
        }
        for (int i = 0; i < 3; i++) {
            detachButton(i);
        }
        featureController.disableAll();
        showing = false;
    }

    /**
     * Applies live slider/switch setting updates and per-button enable/disable toggles
     * to all active floating buttons and feature modules.
     */
    public void refreshLiveSettings() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    refreshLiveSettingsOnMain();
                }
            });
            return;
        }
        refreshLiveSettingsOnMain();
    }

    private synchronized void refreshLiveSettingsOnMain() {
        featureController.syncAllowedStates(store);
        if (!showing || windowManager == null) {
            return;
        }
        int[] dims = getRealScreenDimensions();
        int screenW = dims[0];
        int screenH = dims[1];

        for (int i = 0; i < 3; i++) {
            boolean allowed = store.isButtonEnabled(i);
            if (allowed) {
                if (buttons[i] == null) {
                    if (canDrawOverlays()) {
                        attachButton(i, screenW, screenH);
                    }
                } else {
                    buttons[i].refreshFromSettings(true);
                }
            } else {
                detachButton(i);
            }
        }
    }

    private void attachButton(int buttonId, int screenW, int screenH) {
        if (buttons[buttonId] != null || windowManager == null) {
            return;
        }
        try {
            WindowManager.LayoutParams params = createLayoutParams();
            FloatingButtonView view = new FloatingButtonView(
                    context,
                    buttonId,
                    featureController.getModule(buttonId),
                    windowManager,
                    params);
            int totalSize = view.getTotalSizePx();

            int defaultX = Math.max(0, screenW - totalSize - UiUtils.dp(context, 12));
            int defaultY = Math.round(screenH * 0.25f) + buttonId * (totalSize + UiUtils.dp(context, 12));

            if (store.hasSavedPosition(buttonId)) {
                params.x = store.getButtonPosX(buttonId, defaultX);
                params.y = store.getButtonPosY(buttonId, defaultY);
            } else {
                params.x = defaultX;
                params.y = defaultY;
            }

            view.updateScreenBounds(screenW, screenH);
            windowManager.addView(view, params);
            buttons[buttonId] = view;
        } catch (Throwable tr) {
            Logger.e(TAG, "Failed to add floating button #" + buttonId, tr);
        }
    }

    private void detachButton(int buttonId) {
        FloatingButtonView view = buttons[buttonId];
        buttons[buttonId] = null;
        if (view != null) {
            try {
                view.cleanup();
            } catch (Throwable ignored) {
            }
            try {
                if (windowManager != null) {
                    windowManager.removeViewImmediate(view);
                }
            } catch (Throwable tr) {
                Logger.w(TAG, "removeViewImmediate ignored: " + tr.getMessage());
            }
        }
    }

    /**
     * Re-clamps all floating buttons inside new screen bounds after device rotation.
     */
    public synchronized void onConfigurationChanged() {
        if (!showing || windowManager == null) {
            return;
        }
        int[] dims = getRealScreenDimensions();
        for (int i = 0; i < 3; i++) {
            if (buttons[i] != null) {
                buttons[i].updateScreenBounds(dims[0], dims[1]);
            }
        }
    }

    public synchronized boolean isShowing() {
        return showing;
    }

    private boolean canDrawOverlays() {
        if (Build.VERSION.SDK_INT >= 23) {
            return Settings.canDrawOverlays(context);
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    private int[] getRealScreenDimensions() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            return new int[]{bounds.width(), bounds.height()};
        }
        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    @SuppressWarnings("deprecation")
    private WindowManager.LayoutParams createLayoutParams() {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        return params;
    }
}
