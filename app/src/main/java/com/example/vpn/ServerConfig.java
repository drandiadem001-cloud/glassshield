package com.example.vpn;

/**
 * Configuration contract for a remote VPN/proxy server endpoint.
 *
 * <p>Purpose: Decouples {@link GlassVpnService} and {@link TunnelEngine} from concrete
 * credential storage so server settings can be plugged in next without modifying service code.
 *
 * <p>How to modify: Implement this interface backed by encrypted preferences or a server
 * selector screen, returning {@code true} from {@link #isConfigured()} once valid host/port
 * credentials are present.
 */
public interface ServerConfig {

    /**
     * @return Server hostname or IPv4/IPv6 address, or empty string if unconfigured.
     */
    String getHost();

    /**
     * @return Remote server port (1..65535).
     */
    int getPort();

    /**
     * @return Authentication username or token identifier.
     */
    String getUsername();

    /**
     * @return Authentication password or secret key.
     */
    String getPassword();

    /**
     * @return Protocol identifier (e.g., "LOCAL", "SOCKS5", "WIREGUARD", "TLS").
     */
    String getProtocol();

    /**
     * @return True only when a real remote VPN/proxy server is configured. The current default
     *         implementation returns false and uses local forwarding over the device network.
     */
    boolean isConfigured();
}
