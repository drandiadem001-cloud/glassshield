package com.example.vpn;

import com.example.settings.SettingsStore;
import com.example.util.Logger;

/**
 * Ghost feature module wired to the Ghost floating button and {@link LocalTunForwarderEngine}.
 *
 * <p>The button remains visible for UI compatibility but does not activate an unsupported packet effect. Generic UDP packets cannot be
 * identified as movement from their length or port alone, so this module preserves all traffic.
 * A protocol-specific adapter is required before selective movement suppression is safe.
 */
public final class GhostModule implements FeatureModule {

    private static final String TAG = "GhostModule";
    private volatile boolean featureAllowed = true;
    private volatile boolean enabled = false;

    @Override
    public int getId() {
        return SettingsStore.BUTTON_GHOST;
    }

    @Override
    public void setFeatureAllowed(boolean allowed) {
        this.featureAllowed = allowed;
        if (!allowed) {
            onDisable();
        }
    }

    @Override
    public boolean isFeatureAllowed() {
        return featureAllowed;
    }

    @Override
    public void onEnable() {
        if (!featureAllowed) {
            enabled = false;
            return;
        }
        enabled = false;
        Logger.w(TAG, "Ghost was not activated: a game-specific packet decoder is required");
    }

    @Override
    public void onDisable() {
        enabled = false;
        Logger.d(TAG, "Ghost disabled");
    }

    @Override
    public boolean isEnabled() {
        return featureAllowed && enabled;
    }

    /**
     * Generic UDP payload size is not a reliable movement classifier. Games may encrypt or
     * multiplex movement, actions, acknowledgements and keepalives into same-sized datagrams.
     * Until a protocol-specific decoder is installed, preserve every packet to protect the
     * selected app's connection.
     */
    public boolean shouldForwardOutboundUdp(int dstPort, int payloadLen, long nowMs) {
        return true;
    }
}
