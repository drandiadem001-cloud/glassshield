package com.example.vpn;

/**
 * Default configuration for local forwarding when no remote VPN endpoint is configured.
 * The {@link LocalTunForwarderEngine} forwards protected TCP/UDP sockets through Android's
 * active network. This configuration does not provide a remote proxy or encrypted VPN tunnel.
 */
public final class DefaultServerConfig implements ServerConfig {

    @Override
    public String getHost() {
        return "";
    }

    @Override
    public int getPort() {
        return 0;
    }

    @Override
    public String getUsername() {
        return "";
    }

    @Override
    public String getPassword() {
        return "";
    }

    @Override
    public String getProtocol() {
        return "LOCAL_FORWARD";
    }

    @Override
    public boolean isConfigured() {
        return false;
    }
}
