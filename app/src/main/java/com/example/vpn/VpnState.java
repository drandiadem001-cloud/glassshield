package com.example.vpn;

/**
 * Explicit VPN lifecycle state machine values and broadcast contract.
 *
 * <p>Purpose: Provides a single source of truth for VPN connection state shared between
 * {@link GlassVpnService}, {@link com.example.service.ControlService}, and UI Activities.
 *
 * <p>How to modify: Add new states only if handled in {@link com.example.ui.MainActivity}
 * and {@link com.example.service.ControlService}.
 */
public enum VpnState {
    STOPPED,
    CONNECTING,
    CONNECTED,
    ERROR;

    public static final String ACTION_VPN_STATE_CHANGED =
            "com.example.action.VPN_STATE_CHANGED";
    public static final String EXTRA_STATE = "extra_vpn_state";
    public static final String EXTRA_ERROR_KEY = "extra_vpn_error_key";
}
