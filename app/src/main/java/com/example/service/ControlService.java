package com.example.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.IBinder;
import com.example.audio.SynthAudioEngine;
import com.example.floating.FloatingOverlayManager;
import com.example.settings.SettingsStore;
import com.example.ui.MainActivity;
import com.example.util.Logger;
import com.example.util.Strings;
import com.example.vpn.GlassVpnService;
import com.example.vpn.VpnState;

/**
 * Single lifecycle owner foreground service coordinating {@link GlassVpnService}
 * and the three floating overlay buttons ({@link FloatingOverlayManager}).
 *
 * <p>Purpose: Guarantees that VPN tunnel and floating buttons start together, stop together,
 * tear down cleanly when the user swipes the app from Recents ({@link #onTaskRemoved(Intent)}),
 * tear down when VPN consent is revoked ({@link #ACTION_VPN_REVOKED}), and rebuild the tunnel
 * without flickering floating buttons when the target app changes.
 *
 * <p>How to modify: Add service-scoped controllers or broadcast actions here so UI activities
 * remain thin and decoupled.
 */
public final class ControlService extends Service {

    private static final String TAG = "ControlService";
    private static final String CHANNEL_ID = "glass_shield_control_channel";
    public static final int NOTIFICATION_ID = 4001;

    public static final String ACTION_START = "com.example.service.ACTION_START";
    public static final String ACTION_STOP = "com.example.service.ACTION_STOP";
    public static final String ACTION_REBUILD_VPN = "com.example.service.ACTION_REBUILD_VPN";
    public static final String ACTION_VPN_REVOKED = "com.example.service.ACTION_VPN_REVOKED";

    private static volatile boolean running = false;

    private FloatingOverlayManager overlayManager;
    private boolean receiversRegistered = false;

    private final SettingsStore.LiveListener liveSettingsListener = new SettingsStore.LiveListener() {
        @Override
        public void onSettingsChanged() {
            if (overlayManager != null) {
                overlayManager.refreshLiveSettings();
            }
        }
    };

    private final BroadcastReceiver internalReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (VpnState.ACTION_VPN_STATE_CHANGED.equals(action)) {
                String stateName = intent.getStringExtra(VpnState.EXTRA_STATE);
                if (stateName == null) {
                    return;
                }
                VpnState state;
                try {
                    state = VpnState.valueOf(stateName);
                } catch (IllegalArgumentException ignored) {
                    return;
                }
                if (state == VpnState.CONNECTED || state == VpnState.CONNECTING) {
                    if (overlayManager != null && !overlayManager.isShowing()) {
                        overlayManager.showAll();
                    }
                } else if (state == VpnState.STOPPED || state == VpnState.ERROR) {
                    // Floating buttons are strictly bound to active VPN state
                    if (overlayManager != null) {
                        overlayManager.removeAll();
                    }
                    stopEverythingAndSelf(false);
                }
            }
        }
    };

    /**
     * @return True while {@link ControlService} is active.
     */
    public static boolean isRunning() {
        return running;
    }

    /**
     * Convenience helper to start {@link ControlService} as a foreground service.
     */
    public static void start(Context context) {
        Intent intent = new Intent(context, ControlService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /**
     * Convenience helper to stop {@link ControlService}, VPN, and floating buttons together.
     */
    public static void stop(Context context) {
        Intent intent = new Intent(context, ControlService.class);
        intent.setAction(ACTION_STOP);
        context.startService(intent);
    }

    /**
     * Re-establishes the per-app VPN tunnel with a newly chosen target app while keeping the
     * existing floating overlay buttons intact.
     */
    public static void rebuildVpnForNewApp(Context context) {
        if (!running) {
            return;
        }
        Intent intent = new Intent(context, ControlService.class);
        intent.setAction(ACTION_REBUILD_VPN);
        context.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        overlayManager = new FloatingOverlayManager(this);
        ensureNotificationChannel();
        registerReceivers();
        SettingsStore.getInstance(this).addLiveListener(liveSettingsListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action) || ACTION_VPN_REVOKED.equals(action)) {
            boolean stopVpn = ACTION_STOP.equals(action);
            stopEverythingAndSelf(stopVpn);
            return START_NOT_STICKY;
        }

        if (ACTION_REBUILD_VPN.equals(action)) {
            if (running) {
                Intent vpnIntent = new Intent(this, GlassVpnService.class);
                vpnIntent.setAction(GlassVpnService.ACTION_REBUILD);
                startService(vpnIntent);
            }
            return START_NOT_STICKY;
        }

        // ACTION_START
        running = true;
        startAsForeground();
        if (overlayManager != null) {
            overlayManager.showAll();
        }
        Intent vpnIntent = new Intent(this, GlassVpnService.class);
        vpnIntent.setAction(GlassVpnService.ACTION_START);
        startService(vpnIntent);
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlayManager != null) {
            overlayManager.onConfigurationChanged();
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Logger.d(TAG, "Task removed from Recents; stopping VPN and overlays");
        stopEverythingAndSelf(true);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        SettingsStore.getInstance(this).removeLiveListener(liveSettingsListener);
        unregisterReceivers();
        if (overlayManager != null) {
            overlayManager.removeAll();
        }
        stopVpnService();
        SynthAudioEngine.getInstance(this).release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void stopEverythingAndSelf(boolean sendStopToVpn) {
        running = false;
        if (overlayManager != null) {
            overlayManager.removeAll();
        }
        if (sendStopToVpn) {
            stopVpnService();
        }
        stopForegroundCompat();
        stopSelf();
    }

    private void stopVpnService() {
        try {
            Intent vpnIntent = new Intent(this, GlassVpnService.class);
            vpnIntent.setAction(GlassVpnService.ACTION_STOP);
            startService(vpnIntent);
        } catch (Throwable tr) {
            Logger.w(TAG, "Failed sending stop to GlassVpnService: " + tr.getMessage());
        }
    }

    private void startAsForeground() {
        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable tr) {
            Logger.e(TAG, "startForeground failed", tr);
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private void ensureNotificationChannel() {
        ensureNotificationChannel(this);
    }

    public static void ensureNotificationChannel(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        Strings.get(context, Strings.Key.NOTIF_CHANNEL_NAME),
                        NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification() {
        return buildSharedNotification(this);
    }

    @SuppressWarnings("deprecation")
    public static Notification buildSharedNotification(Context context) {
        ensureNotificationChannel(context);
        int pendingFlags = Build.VERSION.SDK_INT >= 23
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(context, 10, openIntent, pendingFlags);

        Intent stopIntent = new Intent(context, ControlService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(context, 11, stopIntent, pendingFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);

        builder.setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle(Strings.get(context, Strings.Key.NOTIF_TITLE_ACTIVE))
                .setContentText(Strings.get(context, Strings.Key.NOTIF_TEXT_ACTIVE))
                .setContentIntent(contentPi)
                .setOngoing(true)
                .addAction(
                        android.R.drawable.ic_media_pause,
                        Strings.get(context, Strings.Key.NOTIF_ACTION_STOP),
                        stopPi);

        return builder.build();
    }

    @SuppressWarnings("UnspecifiedRegisterReceiverFlag")
    private void registerReceivers() {
        if (receiversRegistered) {
            return;
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(SettingsStore.ACTION_SETTINGS_CHANGED);
        filter.addAction(VpnState.ACTION_VPN_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(internalReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(internalReceiver, filter);
        }
        receiversRegistered = true;
    }

    private void unregisterReceivers() {
        if (receiversRegistered) {
            try {
                unregisterReceiver(internalReceiver);
            } catch (Throwable ignored) {
            }
            receiversRegistered = false;
        }
    }
}
