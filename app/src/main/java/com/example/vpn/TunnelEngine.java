package com.example.vpn;

import android.net.VpnService;
import android.os.ParcelFileDescriptor;

/**
 * Packet-forwarding engine contract bound to a running {@link VpnService} TUN interface.
 *
 * <p>Purpose: Separates low-level packet I/O and server transport from Android's VPN lifecycle.
 *
 * <p>How to modify: Implement this interface to plug in a real tunneling protocol (e.g. SOCKS5,
 * custom UDP/TCP multiplexer, or WireGuard-compatible transport) and return it from
 * {@link GlassVpnService}.
 */
public interface TunnelEngine {

    /**
     * Starts packet processing on a dedicated background thread.
     *
     * @param config     Active server configuration.
     * @param tunFd      Established TUN interface file descriptor. Engine must NOT leak it;
     *                   {@link GlassVpnService} owns closing {@code tunFd} in its finally block.
     * @param vpnService Host {@link VpnService} used to call {@link VpnService#protect(int)}
     *                   on every outbound transport socket so traffic never loops into the TUN.
     */
    void start(ServerConfig config, ParcelFileDescriptor tunFd, VpnService vpnService);

    /**
     * Signals the packet loop to terminate and closes any engine-owned outbound sockets.
     */
    void stop();

    /**
     * @return True while the background packet thread is active.
     */
    boolean isRunning();
}
