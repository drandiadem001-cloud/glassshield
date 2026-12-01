package com.example.vpn;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import com.example.service.ControlService;
import com.example.settings.SettingsStore;
import com.example.util.Logger;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Protected {@link VpnService} subclass managing the per-app TUN interface and packet loop.
 *
 * <p>Purpose: Establishes a per-app TUN interface (10.8.0.2/32, MTU 1500) restricted to the
 * selected application, obtains DNS resolvers from the active network where possible, and
 * delegates local packet forwarding to {@link LocalTunForwarderEngine}. This is not a remote,
 * encrypted VPN tunnel; transport sockets use the device's active underlying network.
 */
public final class GlassVpnService extends VpnService {

    private static final String TAG = "GlassVpnService";

    public static final String ACTION_START = "com.example.vpn.ACTION_START";
    public static final String ACTION_STOP = "com.example.vpn.ACTION_STOP";
    public static final String ACTION_REBUILD = "com.example.vpn.ACTION_REBUILD";

    private static volatile VpnState currentState = VpnState.STOPPED;

    private final Object lock = new Object();
    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor();

    private ParcelFileDescriptor tunInterface;
    private TunnelEngine tunnelEngine;
    private ServerConfig serverConfig;

    /**
     * Returns the latest VPN state for synchronous UI initialization.
     */
    public static VpnState getCurrentState() {
        return currentState;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        serverConfig = createServerConfig();
        tunnelEngine = createTunnelEngine();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String action = intent != null ? intent.getAction() : ACTION_START;
        workerExecutor.execute(new Runnable() {
            @Override
            public void run() {
                if (ACTION_STOP.equals(action)) {
                    stopTunnelAndBroadcast(VpnState.STOPPED, null);
                    stopSelf();
                    return;
                }
                if (ACTION_REBUILD.equals(action) || ACTION_START.equals(action) || action == null) {
                    establishOrRebuildTunnel();
                }
            }
        });
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        Logger.w(TAG, "VPN permission revoked by system or user");
        stopTunnelAndBroadcast(VpnState.STOPPED, null);
        notifyControlServiceVpnRevoked();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopTunnelInternal();
        workerExecutor.shutdownNow();
        if (currentState != VpnState.ERROR) {
            setStateAndBroadcast(VpnState.STOPPED, null);
        }
        super.onDestroy();
    }

    private ServerConfig createServerConfig() {
        return new DefaultServerConfig();
    }

    private TunnelEngine createTunnelEngine() {
        return new LocalTunForwarderEngine();
    }

    private void establishOrRebuildTunnel() {
        synchronized (lock) {
            try {
                if (VpnService.prepare(this) != null) {
                    Logger.w(TAG, "VPN consent missing; cannot establish interface");
                    stopTunnelAndBroadcast(VpnState.ERROR, "vpn_consent_missing");
                    notifyControlServiceVpnRevoked();
                    stopSelf();
                    return;
                }
            } catch (Throwable tr) {
                Logger.e(TAG, "VpnService.prepare check failed", tr);
            }

            setStateAndBroadcast(VpnState.CONNECTING, null);
            stopTunnelInternal();

            SettingsStore store = SettingsStore.getInstance(this);
            FeatureController.getInstance().syncAllowedStates(store);
            String selectedPkg = store.getSelectedAppPackage();
            if (selectedPkg == null || selectedPkg.isEmpty()) {
                Logger.w(TAG, "No target application selected for per-app VPN routing");
                stopTunnelAndBroadcast(VpnState.ERROR, "no_app_selected");
                notifyControlServiceVpnRevoked();
                stopSelf();
                return;
            }

            try {
                getPackageManager().getApplicationInfo(selectedPkg, 0);
            } catch (PackageManager.NameNotFoundException nnfe) {
                Logger.w(TAG, "Selected app uninstalled: " + selectedPkg);
                store.setSelectedAppPackage("");
                stopTunnelAndBroadcast(VpnState.ERROR, "app_uninstalled");
                notifyControlServiceVpnRevoked();
                stopSelf();
                return;
            }

            ParcelFileDescriptor newTun = null;
            try {
                Builder builder = new Builder();
                builder.setSession("GlassShield");
                builder.addAddress("10.8.0.2", 32);
                builder.setMtu(1500);
                builder.addRoute("0.0.0.0", 0);
                boolean ipv6Enabled = hasPhysicalGlobalIpv6();
                if (ipv6Enabled) {
                    builder.addAddress("fd00:1:fd00::2", 128);
                    builder.addRoute("::", 0);
                }
                addDnsServersSafely(builder, ipv6Enabled);

                if (Build.VERSION.SDK_INT >= 29) {
                    builder.setMetered(false);
                }

                try {
                    builder.addAllowedApplication(selectedPkg);
                } catch (PackageManager.NameNotFoundException e) {
                    Logger.w(TAG, "addAllowedApplication failed for " + selectedPkg);
                    store.setSelectedAppPackage("");
                    stopTunnelAndBroadcast(VpnState.ERROR, "app_uninstalled");
                    notifyControlServiceVpnRevoked();
                    stopSelf();
                    return;
                }

                newTun = builder.establish();
                if (newTun == null) {
                    Logger.e(TAG, "Builder.establish() returned null", null);
                    stopTunnelAndBroadcast(VpnState.ERROR, "establish_null");
                    notifyControlServiceVpnRevoked();
                    stopSelf();
                    return;
                }

                tunInterface = newTun;
                // Let Android system automatically route underlying sockets via the live default network
                // without pinning or churning single-network overrides.
                if (Build.VERSION.SDK_INT >= 22) {
                    try {
                        setUnderlyingNetworks(null);
                    } catch (Throwable ignored) {
                    }
                }

                if (tunnelEngine == null) {
                    tunnelEngine = createTunnelEngine();
                }
                tunnelEngine.start(serverConfig, tunInterface, this);
                if (!tunnelEngine.isRunning()) {
                    throw new IllegalStateException("Tunnel engine did not enter the running state");
                }
                setStateAndBroadcast(VpnState.CONNECTED, null);
                Logger.d(TAG, "VPN established cleanly for app=" + selectedPkg);
            } catch (Throwable tr) {
                Logger.e(TAG, "Failed to establish VPN interface", tr);
                if (newTun != null && newTun != tunInterface) {
                    try {
                        newTun.close();
                    } catch (IOException ignored) {
                    }
                }
                stopTunnelAndBroadcast(VpnState.ERROR, "establish_failed");
                notifyControlServiceVpnRevoked();
                stopSelf();
            }
        }
    }

    private void stopTunnelAndBroadcast(VpnState finalState, String errorKey) {
        stopTunnelInternal();
        setStateAndBroadcast(finalState, errorKey);
    }

    private void stopTunnelInternal() {
        synchronized (lock) {
            if (tunnelEngine != null) {
                try {
                    tunnelEngine.stop();
                } catch (Throwable tr) {
                    Logger.w(TAG, "Error stopping tunnelEngine: " + tr.getMessage());
                }
            }
            ParcelFileDescriptor fd = tunInterface;
            tunInterface = null;
            if (fd != null) {
                try {
                    fd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void setStateAndBroadcast(VpnState state, String errorKey) {
        currentState = state;
        try {
            Intent intent = new Intent(VpnState.ACTION_VPN_STATE_CHANGED);
            intent.setPackage(getPackageName());
            intent.putExtra(VpnState.EXTRA_STATE, state.name());
            if (errorKey != null) {
                intent.putExtra(VpnState.EXTRA_ERROR_KEY, errorKey);
            }
            sendBroadcast(intent);
        } catch (Throwable tr) {
            Logger.w(TAG, "Broadcast failed: " + tr.getMessage());
        }
    }

    private void notifyControlServiceVpnRevoked() {
        try {
            Intent intent = new Intent(this, ControlService.class);
            intent.setAction(ControlService.ACTION_VPN_REVOKED);
            startService(intent);
        } catch (Throwable tr) {
            Logger.w(TAG, "Could not notify ControlService of revocation: " + tr.getMessage());
        }
    }

    private void addDnsServersSafely(Builder builder, boolean includeIpv6) {
        List<String> dnsList = new ArrayList<String>();

        if (Build.VERSION.SDK_INT >= 23) {
            try {
                ConnectivityManager cm = (ConnectivityManager)
                        getSystemService(CONNECTIVITY_SERVICE);
                Network active = cm != null ? cm.getActiveNetwork() : null;
                LinkProperties lp = (cm != null && active != null)
                        ? cm.getLinkProperties(active)
                        : null;
                if (lp != null && lp.getDnsServers() != null) {
                    for (InetAddress addr : lp.getDnsServers()) {
                        if (addr == null || addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                                || addr.isMulticastAddress() || addr.isLinkLocalAddress()) {
                            continue;
                        }
                        if (!(addr instanceof Inet4Address)
                                && !(includeIpv6 && addr instanceof java.net.Inet6Address)) {
                            continue;
                        }
                        String host = addr.getHostAddress();
                        if (host != null && !host.isEmpty() && !dnsList.contains(host)) {
                            dnsList.add(host);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // Prefer the DNS resolvers supplied by the active Wi-Fi/mobile network. Public
        // resolvers are fallbacks because some carriers, private networks and captive portals
        // block or intercept external DNS services.
        if (dnsList.isEmpty()) {
            dnsList.add("1.1.1.1");
            dnsList.add("8.8.8.8");
            if (includeIpv6) {
                dnsList.add("2606:4700:4700::1111");
                dnsList.add("2001:4860:4860::8888");
            }
        }
        for (int i = 0; i < dnsList.size() && i < 4; i++) {
            try {
                builder.addDnsServer(dnsList.get(i));
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean hasPhysicalGlobalIpv6() {
        // The forwarding engine opens explicit INET6 NIO channels on API 26+ only.
        if (Build.VERSION.SDK_INT < 26) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network active = cm != null ? cm.getActiveNetwork() : null;
            LinkProperties lp = (cm != null && active != null) ? cm.getLinkProperties(active) : null;
            if (lp == null || lp.getLinkAddresses() == null) {
                return false;
            }
            for (LinkAddress la : lp.getLinkAddresses()) {
                if (la == null || la.getAddress() == null) {
                    continue;
                }
                InetAddress addr = la.getAddress();
                if (addr instanceof java.net.Inet6Address
                        && !addr.isLoopbackAddress()
                        && !addr.isLinkLocalAddress()
                        && !addr.isSiteLocalAddress()
                        && !addr.isAnyLocalAddress()) {
                    return true;
                }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
