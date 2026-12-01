package com.example.vpn;

import com.example.settings.SettingsStore;

/**
 * Process-wide coordinator holding the active {@link FreezeModule}, {@link GhostModule},
 * and {@link TeleportModule} instances shared between {@link com.example.floating.FloatingOverlayManager}
 * and {@link LocalTunForwarderEngine}.
 *
 * <p>Purpose: Enables zero-overhead, lock-free state checks inside the VPN packet loop when
 * the user toggles floating buttons ON or OFF, and synchronizes per-button enable/disable
 * preferences from {@link SettingsStore}.
 */
public final class FeatureController {

    private static volatile FeatureController instance;

    private final FreezeModule freezeModule = new FreezeModule();
    private final GhostModule ghostModule = new GhostModule();
    private final TeleportModule teleportModule = new TeleportModule();

    private FeatureController() {
    }

    /**
     * Returns the singleton {@link FeatureController}.
     */
    public static FeatureController getInstance() {
        if (instance == null) {
            synchronized (FeatureController.class) {
                if (instance == null) {
                    instance = new FeatureController();
                }
            }
        }
        return instance;
    }

    /**
     * Returns the module bound to the given button ID.
     */
    public FeatureModule getModule(int buttonId) {
        switch (buttonId) {
            case SettingsStore.BUTTON_GHOST:
                return ghostModule;
            case SettingsStore.BUTTON_TELEPORT:
                return teleportModule;
            case SettingsStore.BUTTON_FREEZE:
            default:
                return freezeModule;
        }
    }

    public FreezeModule getFreeze() {
        return freezeModule;
    }

    public GhostModule getGhost() {
        return ghostModule;
    }

    public TeleportModule getTeleport() {
        return teleportModule;
    }

    /**
     * Synchronizes whether each button's service is allowed from Settings.
     * Any disabled button immediately stops its module completely.
     */
    public void syncAllowedStates(SettingsStore store) {
        if (store == null) {
            return;
        }
        freezeModule.setFeatureAllowed(store.isButtonEnabled(SettingsStore.BUTTON_FREEZE));
        ghostModule.setFeatureAllowed(store.isButtonEnabled(SettingsStore.BUTTON_GHOST));
        teleportModule.setFeatureAllowed(store.isButtonEnabled(SettingsStore.BUTTON_TELEPORT));
    }

    /**
     * Disables all modules cleanly when the VPN/overlay service shuts down.
     */
    public void disableAll() {
        freezeModule.onDisable();
        ghostModule.onDisable();
        teleportModule.onDisable();
    }
}
