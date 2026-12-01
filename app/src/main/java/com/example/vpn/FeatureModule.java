package com.example.vpn;

/**
 * Contract for toggleable floating control modules (Freeze, Ghost, Teleport).
 *
 * <p>Purpose: Decouples floating button state from packet routing. Any packet-level effect must
 * be implemented by a protocol-aware adapter; generic port/length guesses are not safe.
 */
public interface FeatureModule {

    /**
     * @return Unique module identifier matching {@link com.example.settings.SettingsStore} button IDs.
     */
    int getId();

    /**
     * Enables or completely disables this feature module from Settings.
     * When set to {@code false}, any active effect stops immediately without triggering
     * replay or side effects, and the module becomes completely inactive.
     */
    void setFeatureAllowed(boolean allowed);

    /**
     * @return {@code true} if this feature is enabled in Settings, {@code false} if shut down.
     */
    boolean isFeatureAllowed();

    /**
     * Invoked when the user toggles the corresponding floating button ON.
     */
    void onEnable();

    /**
     * Invoked when the user toggles the corresponding floating button OFF or the service stops.
     */
    void onDisable();

    /**
     * @return Current active state of this module (always {@code false} if disallowed).
     */
    boolean isEnabled();
}
