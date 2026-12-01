package com.example.vpn;

import com.example.settings.SettingsStore;
import com.example.util.Logger;

/**
 * Teleport feature module wired to the Teleport floating button.
 *
 * <p>The button remains visible for UI compatibility but does not activate an unsupported packet effect. Generic UDP packets cannot be
 * identified as movement from their length or port alone, so this module does not delay or
 * replay packets. A protocol-specific adapter is required before teleport queuing is safe.
 */
public final class TeleportModule implements FeatureModule {

    private static final String TAG = "TeleportModule";
    private volatile boolean featureAllowed = true;
    private volatile boolean enabled = false;

    @Override
    public int getId() {
        return SettingsStore.BUTTON_TELEPORT;
    }

    @Override
    public void setFeatureAllowed(boolean allowed) {
        this.featureAllowed = allowed;
        if (!allowed) {
            enabled = false;
            Logger.d(TAG, "Teleport service disabled");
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
        Logger.w(TAG, "Teleport was not activated: a game-specific packet decoder is required");
    }

    @Override
    public void onDisable() {
        boolean wasEnabled = enabled;
        enabled = false;
        if (wasEnabled) {
            Logger.d(TAG, "Teleport disabled; no stale datagrams are replayed");
        }
    }

    @Override
    public boolean isEnabled() {
        return featureAllowed && enabled;
    }

    /**
     * Returns false for generic traffic. Delaying datagrams based only on packet length cannot
     * distinguish movement from gameplay actions and replaying stale movement snapshots can
     * cause burst loss, jitter and server timeouts. A game-specific protocol adapter is required
     * before any datagram can safely be queued.
     */
    public boolean shouldHoldOutboundUdp(int dstPort, int payloadLen, long nowMs) {
        return false;
    }
}
