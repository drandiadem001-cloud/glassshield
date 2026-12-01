package com.example.vpn;

import com.example.settings.SettingsStore;
import com.example.util.Logger;

/**
 * Freeze feature module wired to the Freeze floating button.
 *
 * <p>The button remains visible for UI compatibility but does not activate an unsupported packet effect. Generic encrypted or multiplexed
 * packets cannot be classified reliably as world-state data from their port or length, so this
 * module never pauses generic TCP or UDP traffic.
 */
public final class FreezeModule implements FeatureModule {

    private static final String TAG = "FreezeModule";
    private volatile boolean featureAllowed = true;
    private volatile boolean enabled = false;

    @Override
    public int getId() {
        return SettingsStore.BUTTON_FREEZE;
    }

    @Override
    public void setFeatureAllowed(boolean allowed) {
        this.featureAllowed = allowed;
        if (!allowed && enabled) {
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
        Logger.w(TAG, "Freeze was not activated: a game-specific packet decoder is required");
    }

    @Override
    public void onDisable() {
        enabled = false;
    }

    @Override
    public boolean isEnabled() {
        return featureAllowed && enabled;
    }

    /**
     * No generic inbound UDP packet can safely be assumed to be a world-state update. Forward
     * everything unless a decoder for the selected application's protocol is installed.
     */
    public boolean shouldForwardInboundUdp(int remotePort, int payloadLen, long nowMs) {
        return true;
    }

    /** Generic TCP ports are not reliable indicators of game-state traffic. */
    public boolean shouldFreezeTcpPort(int remotePort) {
        return false;
    }

}
