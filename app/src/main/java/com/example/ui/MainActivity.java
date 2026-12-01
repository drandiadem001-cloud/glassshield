package com.example.ui;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.example.Ids;
import com.example.R;
import com.example.security.PasscodeManager;
import com.example.service.ControlService;
import com.example.settings.SettingsStore;
import com.example.ui.widgets.GlassBackgroundView;
import com.example.ui.widgets.GlassButton;
import com.example.util.Logger;
import com.example.util.Strings;
import com.example.util.UiUtils;
import com.example.vpn.GlassVpnService;
import com.example.vpn.VpnState;

/**
 * Main control screen spanning the full phone screen with a centered circular glass
 * Start/Stop hero button, status line, full-width selected-app button, and Settings button.
 *
 * <p>Purpose: Coordinates the guided start permission sequence (App selection -> Overlay
 * permission -> Android 13+ Notification permission -> VPN consent -> {@link ControlService})
 * and reflects live VPN state updates.
 *
 * <p>How to modify: Update {@link #continueStartSequence()} to insert additional pre-flight
 * checks before starting {@link ControlService}.
 */
public final class MainActivity extends Activity {

    private static final String TAG = "MainActivity";
    private static final int REQ_SELECT_APP_FOR_START = 1001;
    private static final int REQ_SELECT_APP_MANUAL = 1002;
    private static final int REQ_OVERLAY_PERMISSION = 1003;
    private static final int REQ_NOTIFICATION_PERMISSION = 1004;
    private static final int REQ_VPN_CONSENT = 1005;
    private static final int REQ_SETTINGS = 1006;

    private GlassButton btnStartStop;
    private TextView txtStatus;
    private GlassButton btnSelectApp;
    private GlassButton btnSettings;

    private boolean receiverRegistered = false;
    private boolean pendingStartSequence = false;
    private boolean notifAskedInSequence = false;

    private final BroadcastReceiver vpnReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            if (VpnState.ACTION_VPN_STATE_CHANGED.equals(intent.getAction())) {
                String errorKey = intent.getStringExtra(VpnState.EXTRA_ERROR_KEY);
                syncUiState(errorKey);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiUtils.applyLocaleAndRtl(this);
        UiUtils.setupEdgeToEdgeAndBlur(this);

        if (!PasscodeManager.isSessionUnlocked()) {
            Intent lockIntent = new Intent(this, LockActivity.class);
            startActivity(lockIntent);
            finish();
            return;
        }

        buildUi();
        validateSelectedAppAtStartup();
        syncUiState(null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerVpnReceiver();
        refreshAppButtonLabel();
        syncUiState(null);
    }

    @Override
    protected void onPause() {
        unregisterVpnReceiver();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && SettingsStore.getInstance(this).isAutoLockOnClose()) {
            PasscodeManager.markSessionUnlocked(false);
        }
        super.onDestroy();
    }

    private void buildUi() {
        GlassBackgroundView root = new GlassBackgroundView(this);
        root.setId(Ids.MAIN_ROOT);
        UiUtils.applySafeAreaPadding(root, UiUtils.dp(this, UiUtils.SCREEN_PADDING_DP));

        FrameLayout container = UiUtils.createResponsiveContainer(this, 560);

        LinearLayout fullColumn = new LinearLayout(this);
        fullColumn.setOrientation(LinearLayout.VERTICAL);
        fullColumn.setGravity(Gravity.CENTER_HORIZONTAL);
        fullColumn.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Top flexible spacer to balance hero orb across the full screen
        View topSpacer = new View(this);
        fullColumn.addView(topSpacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        // 1) Centered large circular glass Start / Stop hero toggle button
        int orbSize = UiUtils.dp(this, 176);
        btnStartStop = new GlassButton(
                this, Ids.BTN_START, Strings.get(this, Strings.Key.BTN_START));
        btnStartStop.setCornerRadiusDp(88);
        btnStartStop.setTextSizeSp(26f);
        btnStartStop.setMinimumHeight(orbSize);
        btnStartStop.setMinimumWidth(orbSize);
        btnStartStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onStartStopClicked();
            }
        });
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(orbSize, orbSize);
        startLp.gravity = Gravity.CENTER_HORIZONTAL;
        fullColumn.addView(btnStartStop, startLp);

        // 2) Small status line directly beneath the Start/Stop orb
        txtStatus = new TextView(this);
        txtStatus.setId(Ids.TXT_STATUS);
        txtStatus.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        txtStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        txtStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        txtStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = UiUtils.dp(this, 18);
        fullColumn.addView(txtStatus, statusLp);

        // Bottom flexible spacer separating hero orb from bottom action buttons
        View bottomSpacer = new View(this);
        fullColumn.addView(bottomSpacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.15f));

        // 3) Single glass App Selector button between Start/Stop and Settings
        btnSelectApp = new GlassButton(
                this, Ids.BTN_SELECT_APP, Strings.get(this, Strings.Key.BTN_SELECT_APP));
        btnSelectApp.setCornerRadiusDp(UiUtils.RADIUS_CARD_DP);
        btnSelectApp.setMinimumHeight(UiUtils.dp(this, 58));
        btnSelectApp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppPicker(REQ_SELECT_APP_MANUAL);
            }
        });
        LinearLayout.LayoutParams appLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this, 58));
        appLp.bottomMargin = UiUtils.dp(this, 12);
        fullColumn.addView(btnSelectApp, appLp);

        // 4) Glass Settings button anchored cleanly above bottom safe inset
        btnSettings = new GlassButton(
                this, Ids.BTN_SETTINGS, Strings.get(this, Strings.Key.BTN_SETTINGS));
        btnSettings.setCornerRadiusDp(UiUtils.RADIUS_CARD_DP);
        btnSettings.setMinimumHeight(UiUtils.dp(this, 58));
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        });
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this, 58));
        settingsLp.bottomMargin = UiUtils.dp(this, 8);
        fullColumn.addView(btnSettings, settingsLp);

        container.addView(fullColumn);
        root.addView(container);
        setContentView(root);
    }

    private void onStartStopClicked() {
        UiUtils.triggerHaptic(this, 18L);
        VpnState state = GlassVpnService.getCurrentState();
        boolean active = ControlService.isRunning()
                || state == VpnState.CONNECTED
                || state == VpnState.CONNECTING;
        if (active) {
            pendingStartSequence = false;
            ControlService.stop(this);
        } else {
            notifAskedInSequence = false;
            pendingStartSequence = true;
            continueStartSequence();
        }
    }

    private void continueStartSequence() {
        if (!pendingStartSequence) {
            return;
        }

        // Step 1: Valid selected app
        if (!isSelectedAppValid()) {
            openAppPicker(REQ_SELECT_APP_FOR_START);
            return;
        }

        // Step 2: Overlay permission
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            txtStatus.setText(Strings.get(this, Strings.Key.STATUS_NEED_OVERLAY));
            try {
                Intent overlayIntent = new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivityForResult(overlayIntent, REQ_OVERLAY_PERMISSION);
            } catch (Throwable tr) {
                Logger.e(TAG, "Unable to open overlay settings", tr);
                pendingStartSequence = false;
            }
            return;
        }

        // Step 3: Notification permission on Android 13+
        if (Build.VERSION.SDK_INT >= 33 && !notifAskedInSequence) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notifAskedInSequence = true;
                requestPermissions(
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_NOTIFICATION_PERMISSION);
                return;
            }
        }

        // Step 4: VPN consent
        try {
            Intent vpnPrepare = VpnService.prepare(this);
            if (vpnPrepare != null) {
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_NEED_VPN));
                startActivityForResult(vpnPrepare, REQ_VPN_CONSENT);
                return;
            }
        } catch (Throwable tr) {
            Logger.e(TAG, "VpnService.prepare failed", tr);
            pendingStartSequence = false;
            syncUiState("vpn_error");
            return;
        }

        // Step 5: All prerequisites satisfied — start ControlService
        pendingStartSequence = false;
        ControlService.start(this);
        syncUiState(null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_SELECT_APP_FOR_START) {
            refreshAppButtonLabel();
            if (resultCode == RESULT_OK && isSelectedAppValid()) {
                continueStartSequence();
            } else {
                pendingStartSequence = false;
                syncUiState(null);
            }
        } else if (requestCode == REQ_SELECT_APP_MANUAL) {
            refreshAppButtonLabel();
        } else if (requestCode == REQ_OVERLAY_PERMISSION) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                continueStartSequence();
            } else {
                pendingStartSequence = false;
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_NEED_OVERLAY));
            }
        } else if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                continueStartSequence();
            } else {
                pendingStartSequence = false;
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_NEED_VPN));
            }
        } else if (requestCode == REQ_SETTINGS) {
            if (resultCode == SettingsActivity.RESULT_LANGUAGE_CHANGED) {
                recreate();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATION_PERMISSION) {
            continueStartSequence();
        }
    }

    @SuppressWarnings("deprecation")
    private void openAppPicker(int reqCode) {
        Intent intent = new Intent(this, AppPickerActivity.class);
        startActivityForResult(intent, reqCode);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.fade_in, R.anim.fade_out);
        } else {
            overridePendingTransition(R.anim.fade_in, R.anim.fade_out);
        }
    }

    @SuppressWarnings("deprecation")
    private void openSettings() {
        Intent intent = new Intent(this, SettingsActivity.class);
        startActivityForResult(intent, REQ_SETTINGS);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.screen_enter, R.anim.screen_exit);
        } else {
            overridePendingTransition(R.anim.screen_enter, R.anim.screen_exit);
        }
    }

    private void validateSelectedAppAtStartup() {
        SettingsStore store = SettingsStore.getInstance(this);
        String pkg = store.getSelectedAppPackage();
        if (pkg != null && !pkg.isEmpty() && !isPackageInstalled(pkg)) {
            store.setSelectedAppPackage("");
        }
        refreshAppButtonLabel();
    }

    private boolean isSelectedAppValid() {
        SettingsStore store = SettingsStore.getInstance(this);
        String pkg = store.getSelectedAppPackage();
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        if (!isPackageInstalled(pkg)) {
            store.setSelectedAppPackage("");
            refreshAppButtonLabel();
            return false;
        }
        return true;
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void refreshAppButtonLabel() {
        String pkg = SettingsStore.getInstance(this).getSelectedAppPackage();
        if (pkg == null || pkg.isEmpty()) {
            btnSelectApp.setText(Strings.get(this, Strings.Key.BTN_SELECT_APP));
            btnSelectApp.setStyle(
                    UiUtils.COLOR_GLASS_FILL,
                    UiUtils.COLOR_GLASS_BORDER,
                    UiUtils.COLOR_TEXT_PRIMARY);
            return;
        }
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            btnSelectApp.setText(label != null ? label.toString() : pkg);
            btnSelectApp.setStyle(
                    0x265AD2FF,
                    UiUtils.COLOR_ACCENT_FREEZE,
                    UiUtils.COLOR_TEXT_PRIMARY);
        } catch (PackageManager.NameNotFoundException e) {
            SettingsStore.getInstance(this).setSelectedAppPackage("");
            btnSelectApp.setText(Strings.get(this, Strings.Key.BTN_SELECT_APP));
            btnSelectApp.setStyle(
                    UiUtils.COLOR_GLASS_FILL,
                    UiUtils.COLOR_GLASS_BORDER,
                    UiUtils.COLOR_TEXT_PRIMARY);
        }
    }

    private void syncUiState(String errorKey) {
        VpnState state = GlassVpnService.getCurrentState();
        boolean active = ControlService.isRunning()
                || state == VpnState.CONNECTED
                || state == VpnState.CONNECTING;

        if (active) {
            btnStartStop.setText(Strings.get(this, Strings.Key.BTN_STOP));
            btnStartStop.setStyle(
                    0x36FF5A5F,
                    UiUtils.COLOR_ACCENT_DANGER,
                    UiUtils.COLOR_TEXT_PRIMARY);
        } else {
            btnStartStop.setText(Strings.get(this, Strings.Key.BTN_START));
            btnStartStop.setStyle(
                    0x2C5AD2FF,
                    UiUtils.COLOR_ACCENT_FREEZE,
                    UiUtils.COLOR_TEXT_PRIMARY);
        }

        if ("app_uninstalled".equals(errorKey)) {
            txtStatus.setText(Strings.get(this, Strings.Key.STATUS_APP_MISSING));
            txtStatus.setTextColor(UiUtils.COLOR_ACCENT_DANGER);
            refreshAppButtonLabel();
            return;
        }

        switch (state) {
            case CONNECTING:
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_CONNECTING));
                txtStatus.setTextColor(UiUtils.COLOR_ACCENT_FREEZE);
                break;
            case CONNECTED:
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_CONNECTED));
                txtStatus.setTextColor(UiUtils.COLOR_ACCENT_TELEPORT);
                break;
            case ERROR:
                txtStatus.setText(Strings.get(this, Strings.Key.STATUS_ERROR));
                txtStatus.setTextColor(UiUtils.COLOR_ACCENT_DANGER);
                break;
            case STOPPED:
            default:
                if (ControlService.isRunning()) {
                    txtStatus.setText(Strings.get(this, Strings.Key.STATUS_CONNECTING));
                    txtStatus.setTextColor(UiUtils.COLOR_ACCENT_FREEZE);
                } else {
                    txtStatus.setText(Strings.get(this, Strings.Key.STATUS_STOPPED));
                    txtStatus.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
                }
                break;
        }
    }

    @SuppressWarnings("UnspecifiedRegisterReceiverFlag")
    private void registerVpnReceiver() {
        if (receiverRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter(VpnState.ACTION_VPN_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(vpnReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(vpnReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void unregisterVpnReceiver() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(vpnReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
    }
}
