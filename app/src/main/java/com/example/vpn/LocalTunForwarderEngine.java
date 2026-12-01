package com.example.vpn;

import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import com.example.util.Logger;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.SocketAddress;
import java.net.StandardProtocolFamily;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java user-space dual-stack (IPv4 + IPv6) NAT & TCP/UDP/ICMP forwarding {@link TunnelEngine}.
 *
 * <p>Purpose: Provides local IPv4/IPv6 TCP and UDP forwarding for the selected application.
 * This is a local TUN forwarder, not an encrypted remote VPN protocol. It preserves generic
 * application traffic rather than guessing which packets represent game movement or actions:
 * <ul>
 *   <li>MTU 1500 + gap-safe BitSet IPv4 fragment reassembly + inbound IPv4/IPv6 fragmentation.</li>
 *   <li>Dual-stack UDP forwarding with bounded pending-write retries, destination caching,
 *       and DNS-first session eviction (cap 512).</li>
 *   <li>Full-window TCP forwarder (65535 cap, {@code TCP_NODELAY}, Keep-Alive probe ACKs,
 *       window-update unpause handling, and safe half-close linger).</li>
 *   <li>ICMPv4 Echo forwarding via protected {@code SOCK_DGRAM/IPPROTO_ICMP} sockets so apps
 *       measuring ICMP RTT never experience artificial packet loss.</li>
 *   <li>Generic packet forwarding stays pass-through for Ghost, Freeze and Teleport until a
 *       supported protocol-specific adapter can classify packets safely.</li>
 * </ul>
 */
public final class LocalTunForwarderEngine implements TunnelEngine {

    private static final String TAG = "LocalTunForwarder";
    private static final int TUN_MTU = 1500;
    private static final int MAX_PACKET_SIZE = 32767;
    private static final int MAX_UDP_READ_SIZE = 65535;
    private static final int TCP_MSS_V4 = 1440;
    private static final int TCP_MSS_V6 = 1420;
    private static final int MAX_TCP_INFLIGHT = 65535;
    private static final int MAX_OUTBOUND_QUEUE_BYTES = 262144;
    private static final int MAX_UDP_SESSIONS = 512;
    private static final int MAX_PENDING_UDP_PACKETS = 256;
    private static final int MAX_PENDING_UDP_BYTES = 512 * 1024;
    private static final int MAX_TCP_SESSIONS = 512;
    private static final int MAX_FRAG_ASSEMBLIES = 48;
    private static final long FRAG_TIMEOUT_MS = 3000L;
    private static final long DNS_UDP_IDLE_TIMEOUT_MS = 20_000L;
    private static final long UDP_IDLE_TIMEOUT_MS = 300_000L;
    private static final long TCP_CONNECT_TIMEOUT_MS = 25_000L;
    private static final long TCP_IDLE_TIMEOUT_MS = 1_800_000L;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger ipIdGenerator = new AtomicInteger(1);
    private final FeatureController features = FeatureController.getInstance();
    private final Object tunWriteLock = new Object();

    private final Map<Integer, UdpSession> udpSessions = new ConcurrentHashMap<Integer, UdpSession>();
    private final Map<String, TcpSession> tcpSessions = new ConcurrentHashMap<String, TcpSession>();
    private final Map<String, FragmentBuffer> fragBuffers = new ConcurrentHashMap<String, FragmentBuffer>();
    private final ConcurrentLinkedQueue<Runnable> selectorTasks = new ConcurrentLinkedQueue<Runnable>();


    private Selector selector;
    private ParcelFileDescriptor tunFd;
    private FileOutputStream tunOut;
    private VpnService vpnService;
    private ExecutorService icmpExecutor;

    private Thread tunReaderThread;
    private Thread nioThread;

    private static final class FragmentBuffer {
        final byte[] header = new byte[20];
        final BitSet receivedBytes = new BitSet();
        byte[] payload = new byte[4096];
        int totalPayloadLen = -1;
        long createdMs = System.currentTimeMillis();

        boolean addFragment(byte[] pkt, int ihl, int offsetBytes, int partLen, boolean moreFrags) {
            if (offsetBytes == 0 && pkt.length >= 20) {
                System.arraycopy(pkt, 0, header, 0, 20);
                header[0] = 0x45; // Normalized 20-byte IPv4 header after reassembly
            }
            int end = offsetBytes + partLen;
            if (offsetBytes < 0 || end > MAX_UDP_READ_SIZE) {
                return false;
            }
            if (end > payload.length) {
                int newCap = Math.min(MAX_UDP_READ_SIZE, Math.max(end, payload.length * 2));
                payload = Arrays.copyOf(payload, newCap);
            }
            System.arraycopy(pkt, ihl, payload, offsetBytes, partLen);
            receivedBytes.set(offsetBytes, end);
            if (!moreFrags) {
                totalPayloadLen = end;
            }
            return totalPayloadLen > 0 && receivedBytes.nextClearBit(0) >= totalPayloadLen;
        }
    }

    private static final class UdpSession {
        final int sessionKey;
        final int clientPort;
        final boolean ipv6;
        final byte[] clientIp;
        final DatagramChannel channel;
        volatile SelectionKey selectionKey;
        volatile long lastActiveMs;
        volatile boolean dnsOnly;
        volatile boolean closed = false;
        volatile int consecutiveSendErrors = 0;
        final ArrayDeque<PendingUdp> pendingWrites = new ArrayDeque<PendingUdp>();
        int pendingWriteBytes = 0;

        byte[] cachedDstIp;
        int cachedDstPort = -1;
        InetSocketAddress cachedRemote;

        UdpSession(
                int sessionKey,
                int clientPort,
                boolean ipv6,
                byte[] clientIp,
                DatagramChannel channel,
                boolean dnsOnly) {
            this.sessionKey = sessionKey;
            this.clientPort = clientPort;
            this.ipv6 = ipv6;
            this.clientIp = clientIp;
            this.channel = channel;
            this.dnsOnly = dnsOnly;
            this.lastActiveMs = System.currentTimeMillis();
        }

        synchronized InetSocketAddress resolveDestination(byte[] dstIp, int dstPort) throws IOException {
            if (cachedRemote != null && cachedDstPort == dstPort
                    && cachedDstIp != null && Arrays.equals(cachedDstIp, dstIp)) {
                return cachedRemote;
            }
            InetAddress addr = InetAddress.getByAddress(dstIp);
            InetSocketAddress isa = new InetSocketAddress(addr, dstPort);
            cachedDstIp = Arrays.copyOf(dstIp, dstIp.length);
            cachedDstPort = dstPort;
            cachedRemote = isa;
            return isa;
        }
    }

    private static final class PendingUdp {
        final InetSocketAddress destination;
        final byte[] payload;

        PendingUdp(InetSocketAddress destination, byte[] payload) {
            this.destination = destination;
            this.payload = payload;
        }
    }

    private static final class SentTcpSegment {
        final int seq;
        final byte[] payload;
        long lastSentMs;
        int retries;

        SentTcpSegment(int seq, byte[] payload, long nowMs) {
            this.seq = seq;
            this.payload = payload;
            this.lastSentMs = nowMs;
            this.retries = 0;
        }

        int endSeq() {
            return seq + payload.length;
        }
    }

    private static final class TcpSession {
        final String key;
        final boolean ipv6;
        final byte[] clientIp;
        final int clientPort;
        final byte[] remoteIp;
        final int remotePort;
        final SocketChannel channel;
        final int clientInitialSeq;
        final long createdMs;
        final ArrayDeque<ByteBuffer> outboundQueue = new ArrayDeque<ByteBuffer>();
        final ArrayDeque<SentTcpSegment> unackedSegments = new ArrayDeque<SentTcpSegment>();

        volatile SelectionKey selectionKey;
        int outboundQueuedBytes = 0;
        int clientNextSeq;
        int serverSeq;
        int lastClientAck;
        int clientWindow;
        int dupAckCount = 0;
        boolean connected = false;
        boolean readPaused = false;
        boolean clientFinReceived = false;
        boolean outputShutdown = false;
        boolean serverFinSent = false;
        boolean closed = false;
        long serverFinSentAtMs = 0L;
        long finCloseDeadlineMs = 0L;
        volatile long lastActiveMs;

        TcpSession(
                String key,
                boolean ipv6,
                byte[] clientIp,
                int clientPort,
                byte[] remoteIp,
                int remotePort,
                SocketChannel channel,
                int clientInitialSeq,
                int clientNextSeq,
                int serverSeq,
                int initialClientWindow) {
            this.key = key;
            this.ipv6 = ipv6;
            this.clientIp = clientIp;
            this.clientPort = clientPort;
            this.remoteIp = remoteIp;
            this.remotePort = remotePort;
            this.channel = channel;
            this.clientInitialSeq = clientInitialSeq;
            this.clientNextSeq = clientNextSeq;
            this.serverSeq = serverSeq;
            this.lastClientAck = serverSeq;
            this.clientWindow = initialClientWindow > 0 ? initialClientWindow : 65535;
            long now = System.currentTimeMillis();
            this.createdMs = now;
            this.lastActiveMs = now;
        }

        int mss() {
            return ipv6 ? TCP_MSS_V6 : TCP_MSS_V4;
        }

        int inFlightBytes() {
            int diff = serverSeq - lastClientAck;
            return Math.max(0, diff);
        }

        int effectiveWindowCap() {
            if (clientWindow <= 0) {
                return 0;
            }
            return Math.min(MAX_TCP_INFLIGHT, clientWindow);
        }

        int advertisedReceiveWindow() {
            int avail = MAX_OUTBOUND_QUEUE_BYTES - outboundQueuedBytes;
            if (avail <= 0) {
                return 0;
            }
            return Math.min(65535, avail);
        }
    }

    @Override
    public synchronized void start(
            ServerConfig config,
            ParcelFileDescriptor tunFd,
            VpnService vpnService) {
        stop();
        if (tunFd == null || vpnService == null) {
            throw new IllegalArgumentException("TUN descriptor and VPN service are required");
        }
        this.tunFd = tunFd;
        this.vpnService = vpnService;

        try {
            this.tunOut = new FileOutputStream(tunFd.getFileDescriptor());
            this.selector = Selector.open();
            icmpExecutor = Executors.newFixedThreadPool(2);
            running.set(true);

            nioThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runNioLoop();
                }
            }, "GlassShield-NioIO");
            nioThread.setPriority(Thread.NORM_PRIORITY + 1);
            nioThread.start();

            tunReaderThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runTunReadLoop();
                }
            }, "GlassShield-TunReader");
            tunReaderThread.setPriority(Thread.NORM_PRIORITY + 1);
            tunReaderThread.start();
            Logger.d(TAG, "LocalTunForwarderEngine started");
        } catch (Throwable startError) {
            Logger.e(TAG, "Local TUN engine failed to start", startError);
            stop();
            throw new IllegalStateException("Local TUN engine failed to start", startError);
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);

        if (icmpExecutor != null) {
            icmpExecutor.shutdownNow();
            icmpExecutor = null;
        }

        if (selector != null) {
            selector.wakeup();
        }

        if (tunReaderThread != null) {
            tunReaderThread.interrupt();
            try {
                tunReaderThread.join(200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            tunReaderThread = null;
        }

        if (nioThread != null) {
            nioThread.interrupt();
            try {
                nioThread.join(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            nioThread = null;
        }

        closeAllSessions();
        fragBuffers.clear();
        selectorTasks.clear();

        if (selector != null) {
            try {
                selector.close();
            } catch (IOException ignored) {
            }
            selector = null;
        }
        tunOut = null;
        tunFd = null;
        vpnService = null;
        Logger.d(TAG, "LocalTunForwarderEngine stopped");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @SuppressWarnings("resource")
    private void runTunReadLoop() {
        byte[] buffer = new byte[MAX_PACKET_SIZE];
        try {
            // Do NOT close FileInputStream wrapping tunFd; GlassVpnService closes tunInterface cleanly.
            FileInputStream in = new FileInputStream(tunFd.getFileDescriptor());
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                int len = in.read(buffer);
                if (len > 0) {
                    try {
                        handleTunPacket(buffer, len);
                    } catch (Throwable pktErr) {
                        Logger.w(TAG, "Skipped malformed TUN packet: " + pktErr.getMessage());
                    }
                } else if (len < 0) {
                    break;
                } else {
                    Thread.sleep(4);
                }
            }
        } catch (IOException ioe) {
            if (running.get()) {
                Logger.w(TAG, "TUN read loop ended: " + ioe.getMessage());
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Throwable tr) {
            Logger.e(TAG, "TUN read loop error", tr);
        }
    }

    private void handleTunPacket(byte[] pkt, int len) {
        if (len < 20) {
            return;
        }
        int version = (pkt[0] >>> 4) & 0x0F;
        if (version == 6) {
            handleOutboundIpv6Packet(pkt, len);
            return;
        }
        if (version != 4) {
            return;
        }
        int ihl = (pkt[0] & 0x0F) * 4;
        if (ihl < 20 || len < ihl) {
            return;
        }
        int ipTotalLen = ((pkt[2] & 0xFF) << 8) | (pkt[3] & 0xFF);
        int effectiveLen = (ipTotalLen >= ihl && ipTotalLen <= len) ? ipTotalLen : len;

        int fragInfo = ((pkt[6] & 0xFF) << 8) | (pkt[7] & 0xFF);
        boolean moreFrags = (fragInfo & 0x2000) != 0;
        int fragOffsetBytes = (fragInfo & 0x1FFF) * 8;
        int protocol = pkt[9] & 0xFF;

        if (moreFrags || fragOffsetBytes != 0) {
            byte[] reassembled = reassembleOutboundFragment(
                    pkt, ihl, effectiveLen, protocol, fragOffsetBytes, moreFrags);
            if (reassembled == null) {
                return;
            }
            pkt = reassembled;
            ihl = 20;
            effectiveLen = reassembled.length;
        }

        byte[] srcIp = new byte[4];
        byte[] dstIp = new byte[4];
        System.arraycopy(pkt, 12, srcIp, 0, 4);
        System.arraycopy(pkt, 16, dstIp, 0, 4);

        if (protocol == 17) {
            handleOutboundUdp(false, pkt, ihl, effectiveLen, srcIp, dstIp);
        } else if (protocol == 6) {
            handleOutboundTcp(false, pkt, ihl, effectiveLen, srcIp, dstIp);
        } else if (protocol == 1) {
            handleOutboundIcmpv4(pkt, ihl, effectiveLen, srcIp, dstIp);
        }
    }

    private void handleOutboundIpv6Packet(byte[] pkt, int len) {
        if (len < 40) {
            return;
        }
        int payloadLen = ((pkt[4] & 0xFF) << 8) | (pkt[5] & 0xFF);
        int effectiveLen = Math.min(len, 40 + payloadLen);
        int nextHeader = pkt[6] & 0xFF;
        int offset = 40;

        // Walk standard IPv6 extension headers cleanly
        for (int hops = 0; hops < 8; hops++) {
            if (nextHeader == 0 || nextHeader == 43 || nextHeader == 60) {
                if (offset + 8 > effectiveLen) {
                    return;
                }
                int extNext = pkt[offset] & 0xFF;
                int extLen = ((pkt[offset + 1] & 0xFF) + 1) * 8;
                if (offset + extLen > effectiveLen) {
                    return;
                }
                nextHeader = extNext;
                offset += extLen;
            } else if (nextHeader == 51) { // Authentication Header
                if (offset + 8 > effectiveLen) {
                    return;
                }
                int extNext = pkt[offset] & 0xFF;
                int extLen = ((pkt[offset + 1] & 0xFF) + 2) * 4;
                if (offset + extLen > effectiveLen) {
                    return;
                }
                nextHeader = extNext;
                offset += extLen;
            } else {
                break;
            }
        }

        byte[] srcIp = new byte[16];
        byte[] dstIp = new byte[16];
        System.arraycopy(pkt, 8, srcIp, 0, 16);
        System.arraycopy(pkt, 24, dstIp, 0, 16);
        if (isNonRoutableIpv6(dstIp)) {
            return;
        }

        if (nextHeader == 17) {
            handleOutboundUdp(true, pkt, offset, effectiveLen, srcIp, dstIp);
        } else if (nextHeader == 6) {
            handleOutboundTcp(true, pkt, offset, effectiveLen, srcIp, dstIp);
        }
    }

    private static String formatIpv4Address(byte[] packet, int offset) {
        return (packet[offset] & 0xFF) + "." + (packet[offset + 1] & 0xFF) + "."
                + (packet[offset + 2] & 0xFF) + "." + (packet[offset + 3] & 0xFF);
    }

    private byte[] reassembleOutboundFragment(
            byte[] pkt, int ihl, int len, int protocol, int fragOffsetBytes, boolean moreFrags) {
        int partLen = len - ihl;
        if (partLen <= 0) {
            return null;
        }
        int ipId = ((pkt[4] & 0xFF) << 8) | (pkt[5] & 0xFF);
        String key = formatIpv4Address(pkt, 12) + "->"
                + formatIpv4Address(pkt, 16) + "#" + protocol + "#" + ipId;

        long now = System.currentTimeMillis();
        if (fragBuffers.size() >= MAX_FRAG_ASSEMBLIES) {
            for (Map.Entry<String, FragmentBuffer> e : fragBuffers.entrySet()) {
                if (now - e.getValue().createdMs > FRAG_TIMEOUT_MS) {
                    fragBuffers.remove(e.getKey(), e.getValue());
                }
            }
            if (fragBuffers.size() >= MAX_FRAG_ASSEMBLIES) {
                Iterator<String> it = fragBuffers.keySet().iterator();
                if (it.hasNext()) {
                    fragBuffers.remove(it.next());
                }
            }
        }

        FragmentBuffer fb = fragBuffers.get(key);
        if (fb == null) {
            fb = new FragmentBuffer();
            fragBuffers.put(key, fb);
        }
        if (fb.addFragment(pkt, ihl, fragOffsetBytes, partLen, moreFrags)) {
            fragBuffers.remove(key, fb);
            byte[] full = new byte[20 + fb.totalPayloadLen];
            System.arraycopy(fb.header, 0, full, 0, 20);
            full[2] = (byte) (full.length >>> 8);
            full[3] = (byte) full.length;
            full[6] = 0x40;
            full[7] = 0x00;
            System.arraycopy(fb.payload, 0, full, 20, fb.totalPayloadLen);
            return full;
        }
        return null;
    }

    // ---- ICMPv4 Ping Forwarding ----

    private void handleOutboundIcmpv4(
            byte[] pkt, int ihl, int len, final byte[] srcIp, final byte[] dstIp) {
        int icmpLen = len - ihl;
        if (icmpLen < 8 || isNonRoutableIpv4(dstIp)) {
            return;
        }
        int type = pkt[ihl] & 0xFF;
        int code = pkt[ihl + 1] & 0xFF;
        if (type != 8 || code != 0 || icmpLen > 1472) {
            return;
        }
        final byte[] icmpReq = new byte[icmpLen];
        System.arraycopy(pkt, ihl, icmpReq, 0, icmpLen);
        final ExecutorService exec = icmpExecutor;
        if (exec == null || exec.isShutdown()) {
            return;
        }
        try {
            exec.execute(new Runnable() {
                @Override
                public void run() {
                    forwardIcmpEchoRequest(srcIp, dstIp, icmpReq);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void forwardIcmpEchoRequest(byte[] clientIp, byte[] dstIp, byte[] icmpReq) {
        ParcelFileDescriptor pfd = null;
        try {
            FileDescriptor rawFd = Os.socket(
                    OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP);
            pfd = ParcelFileDescriptor.dup(rawFd);
            try {
                Os.close(rawFd);
            } catch (Throwable ignored) {
            }
            if (vpnService != null && !vpnService.protect(pfd.getFd())) {
                return;
            }
            InetAddress target = InetAddress.getByAddress(dstIp);
            Os.sendto(pfd.getFileDescriptor(), icmpReq, 0, icmpReq.length, 0, target, 0);

            StructPollfd pollfd = new StructPollfd();
            pollfd.fd = pfd.getFileDescriptor();
            pollfd.events = (short) OsConstants.POLLIN;
            int ready = Os.poll(new StructPollfd[]{pollfd}, 1500);
            if (ready <= 0 || !running.get()) {
                return;
            }

            byte[] replyIcmp = new byte[1500];
            InetSocketAddress sender = new InetSocketAddress(0);
            int recLen = Os.recvfrom(
                    pfd.getFileDescriptor(), replyIcmp, 0, replyIcmp.length, 0, sender);
            if (recLen < 8 || (replyIcmp[0] & 0xFF) != 0) {
                return;
            }

            // Preserve original client ICMP identifier & sequence
            replyIcmp[4] = icmpReq[4];
            replyIcmp[5] = icmpReq[5];
            replyIcmp[6] = icmpReq[6];
            replyIcmp[7] = icmpReq[7];
            replyIcmp[2] = 0;
            replyIcmp[3] = 0;
            int csum = (~onesComplementSum(0, replyIcmp, 0, recLen)) & 0xFFFF;
            replyIcmp[2] = (byte) (csum >>> 8);
            replyIcmp[3] = (byte) csum;

            byte[] ipPkt = new byte[20 + recLen];
            fillIpv4Header(
                    ipPkt, 20 + recLen, 1, dstIp, clientIp,
                    ipIdGenerator.getAndIncrement() & 0xFFFF, true, false, 0);
            System.arraycopy(replyIcmp, 0, ipPkt, 20, recLen);
            writePacketToTun(ipPkt, ipPkt.length);
        } catch (Throwable ignored) {
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    // ---- UDP Handling (Dual-Stack Cone NAT) ----

    private void handleOutboundUdp(
            boolean ipv6, byte[] pkt, int ihl, int len, byte[] srcIp, byte[] dstIp) {
        if (len < ihl + 8 || (!ipv6 && isNonRoutableIpv4(dstIp))) {
            return;
        }
        int srcPort = ((pkt[ihl] & 0xFF) << 8) | (pkt[ihl + 1] & 0xFF);
        int dstPort = ((pkt[ihl + 2] & 0xFF) << 8) | (pkt[ihl + 3] & 0xFF);
        int udpLen = ((pkt[ihl + 4] & 0xFF) << 8) | (pkt[ihl + 5] & 0xFF);
        if (udpLen < 8) {
            return;
        }
        int payloadOffset = ihl + 8;
        int payloadLen = Math.min(len - payloadOffset, udpLen - 8);
        if (payloadLen < 0) {
            return;
        }

        boolean isDns = (dstPort == 53);
        int sessionKey = (ipv6 ? 0x10000 : 0) | srcPort;
        UdpSession session = udpSessions.get(sessionKey);
        if (session == null || session.closed || !session.channel.isOpen()) {
            session = openUdpSession(sessionKey, srcPort, ipv6, srcIp, isDns);
            if (session == null) {
                return;
            }
        } else if (!isDns) {
            session.dnsOnly = false;
        }
        long now = System.currentTimeMillis();
        session.lastActiveMs = now;

        byte[] payload = new byte[payloadLen];
        if (payloadLen > 0) {
            System.arraycopy(pkt, payloadOffset, payload, 0, payloadLen);
        }

        if (!features.getGhost().shouldForwardOutboundUdp(dstPort, payloadLen, now)) {
            return;
        }

        sendUdpPayloadDirect(session, dstIp, dstPort, payload);
    }

    private static boolean isNonRoutableIpv4(byte[] ip) {
        if (ip == null || ip.length < 4) {
            return true;
        }
        int b0 = ip[0] & 0xFF;
        // Skip unspecified (0.x.x.x), loopback (127.x.x.x), and multicast/broadcast (224.0.0.0+)
        return b0 == 0 || b0 == 127 || b0 >= 224;
    }

    private static boolean isNonRoutableIpv6(byte[] ip) {
        if (ip == null || ip.length < 16) {
            return true;
        }
        // Multicast ff00::/8
        if ((ip[0] & 0xFF) == 0xFF) {
            return true;
        }
        // Unspecified :: or loopback ::1
        boolean allZeroPrefix = true;
        for (int i = 0; i < 15; i++) {
            if (ip[i] != 0) {
                allZeroPrefix = false;
                break;
            }
        }
        if (allZeroPrefix && ((ip[15] & 0xFF) == 0 || (ip[15] & 0xFF) == 1)) {
            return true;
        }
        return false;
    }

    private static DatagramChannel openUdpChannel(boolean ipv6) throws IOException {
        if (ipv6 && Build.VERSION.SDK_INT >= 26) {
            return DatagramChannel.open(StandardProtocolFamily.INET6);
        }
        return DatagramChannel.open();
    }

    private static SocketChannel openTcpChannel(boolean ipv6) throws IOException {
        if (ipv6 && Build.VERSION.SDK_INT >= 26) {
            return SocketChannel.open(StandardProtocolFamily.INET6);
        }
        return SocketChannel.open();
    }

    private UdpSession openUdpSession(
            int sessionKey, int srcPort, boolean ipv6, byte[] srcIp, boolean dnsOnly) {
        if (udpSessions.size() >= MAX_UDP_SESSIONS) {
            evictOldestUdpSession();
        }
        DatagramChannel ch = null;
        try {
            ch = openUdpChannel(ipv6);
            ch.configureBlocking(false);
            ch.socket().setReuseAddress(true);
            ch.socket().setReceiveBufferSize(262144);
            ch.socket().setSendBufferSize(262144);
            if (vpnService != null && !vpnService.protect(ch.socket())) {
                Logger.w(TAG, "Failed to protect UDP socket");
                ch.close();
                return null;
            }
            ch.bind(new InetSocketAddress(0));

            final UdpSession session = new UdpSession(sessionKey, srcPort, ipv6, srcIp, ch, dnsOnly);
            udpSessions.put(sessionKey, session);

            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (selector != null && selector.isOpen()
                                && !session.closed && session.channel.isOpen()) {
                            int interestOps = SelectionKey.OP_READ;
                            synchronized (session) {
                                if (!session.pendingWrites.isEmpty()) {
                                    interestOps |= SelectionKey.OP_WRITE;
                                }
                            }
                            session.selectionKey = session.channel.register(
                                    selector, interestOps, session);
                        }
                    } catch (Throwable tr) {
                        closeUdpSession(session);
                    }
                }
            });
            return session;
        } catch (Throwable tr) {
            Logger.w(TAG, "openUdpSession failed: " + tr.getMessage());
            if (ch != null) {
                try {
                    ch.close();
                } catch (IOException ignored) {
                }
            }
            return null;
        }
    }

    private void evictOldestUdpSession() {
        UdpSession oldestDns = null;
        UdpSession oldestAny = null;
        for (UdpSession s : udpSessions.values()) {
            if (s.dnsOnly && (oldestDns == null || s.lastActiveMs < oldestDns.lastActiveMs)) {
                oldestDns = s;
            }
            if (oldestAny == null || s.lastActiveMs < oldestAny.lastActiveMs) {
                oldestAny = s;
            }
        }
        UdpSession target = oldestDns != null ? oldestDns : oldestAny;
        if (target != null) {
            final UdpSession victim = target;
            victim.closed = true;
            udpSessions.remove(victim.sessionKey, victim);
            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    closeUdpSession(victim);
                }
            });
        }
    }

    private void sendUdpPayloadDirect(UdpSession session, byte[] dstIp, int dstPort, byte[] payload) {
        if (session == null || payload == null || session.closed || !session.channel.isOpen()) {
            return;
        }
        boolean needsWriteInterest = false;
        boolean closeSession = false;
        try {
            InetSocketAddress remote = session.resolveDestination(dstIp, dstPort);
            synchronized (session) {
                if (session.closed || !session.channel.isOpen()) {
                    return;
                }
                // Never let a newer datagram overtake one already waiting for socket capacity.
                if (!session.pendingWrites.isEmpty()) {
                    needsWriteInterest = enqueuePendingUdpLocked(session, remote, payload);
                } else {
                    int sent = session.channel.send(ByteBuffer.wrap(payload), remote);
                    if (payload.length == 0 || sent == payload.length) {
                        session.lastActiveMs = System.currentTimeMillis();
                        session.consecutiveSendErrors = 0;
                    } else if (sent == 0) {
                        needsWriteInterest = enqueuePendingUdpLocked(session, remote, payload);
                    } else {
                        Logger.w(TAG, "UDP datagram send returned an unexpected partial length");
                    }
                }
                if (!needsWriteInterest && session.pendingWrites.isEmpty()
                        && session.consecutiveSendErrors >= 3) {
                    closeSession = true;
                }
            }
        } catch (PortUnreachableException pue) {
            // An ICMP port-unreachable error refers to the destination, not a broken tunnel.
            session.lastActiveMs = System.currentTimeMillis();
        } catch (Throwable tr) {
            synchronized (session) {
                session.consecutiveSendErrors++;
                if (session.channel.isOpen() && session.consecutiveSendErrors < 3) {
                    try {
                        InetSocketAddress remote = session.resolveDestination(dstIp, dstPort);
                        needsWriteInterest = enqueuePendingUdpLocked(session, remote, payload);
                    } catch (Throwable ignored) {
                        closeSession = true;
                    }
                } else {
                    closeSession = true;
                }
            }
        }
        if (needsWriteInterest) {
            requestUdpWriteInterest(session);
        } else if (closeSession) {
            closeUdpSession(session);
        }
    }

    private boolean enqueuePendingUdpLocked(
            UdpSession session, InetSocketAddress destination, byte[] payload) {
        if (session.pendingWrites.size() >= MAX_PENDING_UDP_PACKETS
                || session.pendingWriteBytes + payload.length > MAX_PENDING_UDP_BYTES) {
            Logger.w(TAG, "UDP pending queue reached its safety limit; newest datagram was dropped");
            return false;
        }
        session.pendingWrites.addLast(new PendingUdp(destination, payload));
        session.pendingWriteBytes += payload.length;
        return true;
    }

    private void requestUdpWriteInterest(final UdpSession session) {
        enqueueSelectorTask(new Runnable() {
            @Override
            public void run() {
                SelectionKey key = session.selectionKey;
                if (session.closed || key == null || !key.isValid()) {
                    return;
                }
                synchronized (session) {
                    if (!session.pendingWrites.isEmpty() && key.isValid()) {
                        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
                    }
                }
            }
        });
    }

    private void drainPendingUdpWrites(SelectionKey key, UdpSession session) {
        boolean shouldClose = false;
        synchronized (session) {
            while (!session.pendingWrites.isEmpty() && !session.closed) {
                PendingUdp pending = session.pendingWrites.peekFirst();
                try {
                    int sent = session.channel.send(
                            ByteBuffer.wrap(pending.payload), pending.destination);
                    if (pending.payload.length != 0 && sent == 0) {
                        break;
                    }
                    session.pendingWrites.pollFirst();
                    session.pendingWriteBytes = Math.max(
                            0, session.pendingWriteBytes - pending.payload.length);
                    session.lastActiveMs = System.currentTimeMillis();
                    session.consecutiveSendErrors = 0;
                } catch (PortUnreachableException pue) {
                    session.pendingWrites.pollFirst();
                    session.pendingWriteBytes = Math.max(
                            0, session.pendingWriteBytes - pending.payload.length);
                    session.lastActiveMs = System.currentTimeMillis();
                } catch (Throwable tr) {
                    session.consecutiveSendErrors++;
                    if (session.consecutiveSendErrors >= 3 || !session.channel.isOpen()) {
                        shouldClose = true;
                    }
                    break;
                }
            }
            if (key.isValid() && session.pendingWrites.isEmpty()) {
                key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
            }
        }
        if (shouldClose) {
            closeUdpSession(session);
        }
    }

    private void closeUdpSession(UdpSession session) {
        if (session == null) {
            return;
        }
        synchronized (session) {
            if (session.closed && !session.channel.isOpen()) {
                return;
            }
            session.closed = true;
            session.pendingWrites.clear();
            session.pendingWriteBytes = 0;
        }
        udpSessions.remove(session.sessionKey, session);
        if (session.selectionKey != null) {
            try {
                session.selectionKey.cancel();
            } catch (Throwable ignored) {
            }
        }
        try {
            session.channel.close();
        } catch (IOException ignored) {
        }
    }

    // ---- TCP Handling (Dual-Stack IPv4 + IPv6) ----

    private void handleOutboundTcp(
            boolean ipv6, byte[] pkt, int ihl, int len, byte[] srcIp, byte[] dstIp) {
        if (len < ihl + 20 || (!ipv6 && isNonRoutableIpv4(dstIp))) {
            return;
        }
        int srcPort = ((pkt[ihl] & 0xFF) << 8) | (pkt[ihl + 1] & 0xFF);
        int dstPort = ((pkt[ihl + 2] & 0xFF) << 8) | (pkt[ihl + 3] & 0xFF);
        int seq = readInt(pkt, ihl + 4);
        int ackNum = readInt(pkt, ihl + 8);
        int dataOffset = ((pkt[ihl + 12] & 0xF0) >>> 4) * 4;
        if (dataOffset < 20 || len < ihl + dataOffset) {
            return;
        }
        int flags = pkt[ihl + 13] & 0x3F;
        int window = ((pkt[ihl + 14] & 0xFF) << 8) | (pkt[ihl + 15] & 0xFF);
        boolean syn = (flags & 0x02) != 0;
        boolean ack = (flags & 0x10) != 0;
        boolean fin = (flags & 0x01) != 0;
        boolean rst = (flags & 0x04) != 0;

        int payloadOffset = ihl + dataOffset;
        int payloadLen = Math.max(0, len - payloadOffset);
        String key = buildSessionKey(ipv6, srcPort, dstIp, dstPort);

        if (rst) {
            final TcpSession toClose = tcpSessions.get(key);
            if (toClose != null) {
                enqueueSelectorTask(new Runnable() {
                    @Override
                    public void run() {
                        closeTcpSession(toClose);
                    }
                });
            }
            return;
        }

        if (syn && !ack) {
            TcpSession existing = tcpSessions.get(key);
            if (existing != null && !existing.closed && !existing.connected
                    && existing.clientInitialSeq == seq) {
                return;
            }
            if (existing != null) {
                final TcpSession stale = existing;
                enqueueSelectorTask(new Runnable() {
                    @Override
                    public void run() {
                        closeTcpSession(stale);
                    }
                });
            }
            openTcpSession(key, ipv6, srcIp, srcPort, dstIp, dstPort, seq, seq + 1, window);
            return;
        }

        final TcpSession session = tcpSessions.get(key);
        if (session == null || session.closed) {
            if (!fin && payloadLen > 0) {
                writeTcpControlPacket(
                        ipv6, dstIp, dstPort, srcIp, srcPort,
                        ack ? ackNum : 0, seq + payloadLen, ack ? 0x04 : 0x14, 65535);
            }
            return;
        }

        SentTcpSegment fastRetransmit = null;
        boolean sendAck = false;
        boolean enableReadAfterAck = false;
        boolean needWrite = false;
        boolean shutdownOut = false;
        boolean closeImmediately = false;
        int ackClientNextSeq;
        int ackServerSeq;
        int advWindow;

        synchronized (session) {
            if (session.closed) {
                return;
            }
            session.lastActiveMs = System.currentTimeMillis();
            session.clientWindow = window;

            if (ack) {
                int adv = ackNum - session.lastClientAck;
                int unacked = session.serverSeq - session.lastClientAck;
                if (adv > 0 && adv <= unacked) {
                    session.lastClientAck = ackNum;
                    session.dupAckCount = 0;
                    while (!session.unackedSegments.isEmpty()) {
                        SentTcpSegment front = session.unackedSegments.peekFirst();
                        if ((ackNum - front.endSeq()) >= 0) {
                            session.unackedSegments.pollFirst();
                        } else {
                            break;
                        }
                    }
                } else if (adv == 0 && payloadLen == 0 && !fin && !syn
                        && !session.unackedSegments.isEmpty()) {
                    session.dupAckCount++;
                    if (session.dupAckCount == 3) {
                        SentTcpSegment head = session.unackedSegments.peekFirst();
                        if (head != null) {
                            head.lastSentMs = session.lastActiveMs;
                            fastRetransmit = head;
                        }
                    }
                }
            }

            // Re-enable OP_READ whenever either an ACK or a pure Window Update frees window room
            if (session.connected && !session.serverFinSent && session.readPaused
                    && session.inFlightBytes() < session.effectiveWindowCap()) {
                enableReadAfterAck = true;
            }

            if (payloadLen > 0 && !session.clientFinReceived) {
                int delta = seq - session.clientNextSeq;
                if (delta == 0) {
                    session.clientNextSeq += payloadLen;
                    byte[] data = new byte[payloadLen];
                    System.arraycopy(pkt, payloadOffset, data, 0, payloadLen);
                    session.outboundQueue.addLast(ByteBuffer.wrap(data));
                    session.outboundQueuedBytes += payloadLen;
                    sendAck = true;
                    needWrite = session.connected;
                } else if (delta < 0) {
                    int overlap = session.clientNextSeq - seq;
                    if (overlap > 0 && overlap < payloadLen) {
                        int freshLen = payloadLen - overlap;
                        byte[] data = new byte[freshLen];
                        System.arraycopy(pkt, payloadOffset + overlap, data, 0, freshLen);
                        session.clientNextSeq += freshLen;
                        session.outboundQueue.addLast(ByteBuffer.wrap(data));
                        session.outboundQueuedBytes += freshLen;
                        needWrite = session.connected;
                    }
                    sendAck = true;
                } else {
                    sendAck = true;
                }
            } else if (payloadLen == 0 && !syn && !fin && seq == session.clientNextSeq - 1) {
                // Answer TCP Keep-Alive probes promptly so idle long-lived sockets stay alive
                sendAck = true;
            }

            if (fin && !session.clientFinReceived) {
                int endOfFinSegment = seq + payloadLen;
                if (endOfFinSegment == session.clientNextSeq) {
                    session.clientNextSeq += 1;
                    session.clientFinReceived = true;
                    shutdownOut = true;
                    if (session.serverFinSent && session.finCloseDeadlineMs == 0L) {
                        session.finCloseDeadlineMs = System.currentTimeMillis() + 1500L;
                    }
                }
                sendAck = true;
            }

            if (session.clientFinReceived && session.serverFinSent
                    && session.unackedSegments.isEmpty()
                    && session.outboundQueue.isEmpty()
                    && session.lastClientAck == session.serverSeq) {
                closeImmediately = true;
            }

            ackClientNextSeq = session.clientNextSeq;
            ackServerSeq = session.serverSeq;
            advWindow = session.advertisedReceiveWindow();
        }

        if (fastRetransmit != null) {
            writeTcpDataPacket(
                    session.ipv6, session.remoteIp, session.remotePort,
                    session.clientIp, session.clientPort,
                    fastRetransmit.seq, ackClientNextSeq, fastRetransmit.payload, advWindow);
        }

        if (sendAck) {
            writeTcpControlPacket(
                    session.ipv6, session.remoteIp, session.remotePort,
                    session.clientIp, session.clientPort,
                    ackServerSeq, ackClientNextSeq, 0x10, advWindow);
        }

        if (closeImmediately) {
            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    closeTcpSession(session);
                }
            });
            return;
        }

        if (needWrite || enableReadAfterAck || shutdownOut) {
            final boolean doWrite = needWrite;
            final boolean doRead = enableReadAfterAck;
            final boolean doShutdown = shutdownOut;
            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    updateTcpInterestOnSelector(session, doWrite, doRead, doShutdown);
                }
            });
        }
    }

    private void openTcpSession(
            String key, boolean ipv6, byte[] srcIp, int srcPort, byte[] dstIp, int dstPort,
            int initialClientSeq, int clientNextSeq, int initialClientWindow) {
        if (tcpSessions.size() >= MAX_TCP_SESSIONS) {
            evictOldestTcpSession();
        }
        SocketChannel ch = null;
        try {
            ch = openTcpChannel(ipv6);
            ch.configureBlocking(false);
            ch.socket().setTcpNoDelay(true);
            ch.socket().setKeepAlive(true);
            ch.socket().setReceiveBufferSize(131072);
            ch.socket().setSendBufferSize(131072);
            if (vpnService != null && !vpnService.protect(ch.socket())) {
                Logger.w(TAG, "Failed to protect TCP socket");
                ch.close();
                return;
            }
            InetAddress remoteAddr = InetAddress.getByAddress(dstIp);
            final boolean immediateConnected = ch.connect(new InetSocketAddress(remoteAddr, dstPort));

            int initialServerSeq = (int) (System.nanoTime() & 0x3FFFFFFFL) + 10000;
            final TcpSession session = new TcpSession(
                    key, ipv6, srcIp, srcPort, dstIp, dstPort, ch,
                    initialClientSeq, clientNextSeq, initialServerSeq, initialClientWindow);
            tcpSessions.put(key, session);

            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (selector == null || !selector.isOpen() || !session.channel.isOpen()) {
                            closeTcpSession(session);
                            return;
                        }
                        if (immediateConnected) {
                            completeTcpHandshake(session);
                            int ops = SelectionKey.OP_READ;
                            synchronized (session) {
                                if (!session.outboundQueue.isEmpty()) {
                                    ops |= SelectionKey.OP_WRITE;
                                }
                            }
                            session.selectionKey = session.channel.register(selector, ops, session);
                        } else {
                            session.selectionKey = session.channel.register(
                                    selector, SelectionKey.OP_CONNECT, session);
                        }
                    } catch (Throwable tr) {
                        closeTcpSession(session);
                    }
                }
            });
        } catch (Throwable tr) {
            Logger.w(TAG, "openTcpSession failed: " + tr.getMessage());
            if (ch != null) {
                try {
                    ch.close();
                } catch (IOException ignored) {
                }
            }
            writeTcpControlPacket(
                    ipv6, dstIp, dstPort, srcIp, srcPort, 0, clientNextSeq, 0x14, 65535);
        }
    }

    private void evictOldestTcpSession() {
        TcpSession oldest = null;
        for (TcpSession s : tcpSessions.values()) {
            if (oldest == null || s.lastActiveMs < oldest.lastActiveMs) {
                oldest = s;
            }
        }
        if (oldest != null) {
            final TcpSession target = oldest;
            tcpSessions.remove(target.key, target);
            enqueueSelectorTask(new Runnable() {
                @Override
                public void run() {
                    closeTcpSession(target);
                }
            });
        }
    }

    private void completeTcpHandshake(TcpSession session) {
        int synSeq;
        int ackClient;
        synchronized (session) {
            if (session.connected || session.closed) {
                return;
            }
            session.connected = true;
            session.lastActiveMs = System.currentTimeMillis();
            synSeq = session.serverSeq;
            session.serverSeq += 1;
            session.lastClientAck = session.serverSeq;
            ackClient = session.clientNextSeq;
        }
        writeTcpSynAckPacket(
                session.ipv6, session.remoteIp, session.remotePort,
                session.clientIp, session.clientPort,
                synSeq, ackClient);
    }

    private void updateTcpInterestOnSelector(
            TcpSession session, boolean doWrite, boolean doRead, boolean doShutdown) {
        SelectionKey key = session.selectionKey;
        if (session.closed || key == null || !key.isValid()) {
            return;
        }
        try {
            synchronized (session) {
                if (!session.connected) {
                    return;
                }
                int ops = key.interestOps();
                if (doWrite && !session.outboundQueue.isEmpty()) {
                    ops |= SelectionKey.OP_WRITE;
                }
                if (doRead && !session.serverFinSent
                        && session.inFlightBytes() < session.effectiveWindowCap()) {
                    session.readPaused = false;
                    ops |= SelectionKey.OP_READ;
                }
                key.interestOps(ops);
                if (doShutdown && session.outboundQueue.isEmpty() && !session.outputShutdown) {
                    session.outputShutdown = true;
                    try {
                        session.channel.socket().shutdownOutput();
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void closeTcpSession(TcpSession session) {
        if (session == null) {
            return;
        }
        synchronized (session) {
            if (session.closed) {
                return;
            }
            session.closed = true;
            session.outboundQueuedBytes = 0;
            session.unackedSegments.clear();
            session.outboundQueue.clear();
        }
        tcpSessions.remove(session.key, session);
        if (session.selectionKey != null) {
            try {
                session.selectionKey.cancel();
            } catch (Throwable ignored) {
            }
        }
        try {
            session.channel.close();
        } catch (IOException ignored) {
        }
    }

    // ---- NIO Selector Event Loop ----

    private void runNioLoop() {
        ByteBuffer udpReadBuf = ByteBuffer.allocate(MAX_UDP_READ_SIZE);
        ByteBuffer tcpReadBuf = ByteBuffer.allocate(TCP_MSS_V4);
        long lastMaintenanceMs = System.currentTimeMillis();

        while (running.get() && selector != null && selector.isOpen()) {
            try {
                Runnable task;
                while ((task = selectorTasks.poll()) != null) {
                    task.run();
                }

                long selectTimeoutMs = hasPendingTcpTimers() ? 45L : 250L;
                int ready = selector.select(selectTimeoutMs);
                if (!running.get()) {
                    break;
                }

                if (ready > 0) {
                    Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                    while (it.hasNext()) {
                        SelectionKey key = it.next();
                        it.remove();
                        if (!key.isValid()) {
                            continue;
                        }
                        Object att = key.attachment();
                        if (att instanceof UdpSession) {
                            handleNioUdpKey(key, (UdpSession) att, udpReadBuf);
                        } else if (att instanceof TcpSession) {
                            handleNioTcpKey(key, (TcpSession) att, tcpReadBuf);
                        }
                    }
                }

                long now = System.currentTimeMillis();
                if (now - lastMaintenanceMs >= 50L) {
                    lastMaintenanceMs = now;
                    processTcpRetransmitsAndLingers(now);
                }
            } catch (Throwable tr) {
                if (running.get()) {
                    Logger.w(TAG, "NIO loop warning: " + tr.getMessage());
                }
            }
        }
    }

    private boolean hasPendingTcpTimers() {
        for (TcpSession s : tcpSessions.values()) {
            if (!s.connected || s.serverFinSent || !s.unackedSegments.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void processTcpRetransmitsAndLingers(long now) {
        for (UdpSession s : udpSessions.values()) {
            long timeout = s.dnsOnly ? DNS_UDP_IDLE_TIMEOUT_MS : UDP_IDLE_TIMEOUT_MS;
            if (now - s.lastActiveMs > timeout) {
                closeUdpSession(s);
            }
        }
        for (TcpSession s : tcpSessions.values()) {
            SentTcpSegment toRetransmit = null;
            int ackForClient = 0;
            int advWin = 65535;
            boolean abortSession = false;
            boolean idleExpired = false;

            synchronized (s) {
                if (s.closed) {
                    continue;
                }
                if (!s.connected && now - s.createdMs >= TCP_CONNECT_TIMEOUT_MS) {
                    abortSession = true;
                } else if (!s.unackedSegments.isEmpty()) {
                    if (s.clientWindow > 0) {
                        SentTcpSegment head = s.unackedSegments.peekFirst();
                        long rto = Math.min(4000L, 250L << Math.min(4, head.retries));
                        if (now - head.lastSentMs >= rto) {
                            if (head.retries >= 12) {
                                abortSession = true;
                            } else {
                                head.retries++;
                                head.lastSentMs = now;
                                toRetransmit = head;
                                ackForClient = s.clientNextSeq;
                                advWin = s.advertisedReceiveWindow();
                            }
                        }
                    }
                } else if (s.clientFinReceived && s.serverFinSent
                        && s.finCloseDeadlineMs > 0 && now >= s.finCloseDeadlineMs) {
                    idleExpired = true;
                } else if (s.serverFinSent && s.serverFinSentAtMs > 0
                        && now - s.serverFinSentAtMs >= 60_000L) {
                    idleExpired = true;
                } else if (now - s.lastActiveMs > TCP_IDLE_TIMEOUT_MS) {
                    idleExpired = true;
                }
            }

            if (abortSession) {
                writeTcpControlPacket(
                        s.ipv6, s.remoteIp, s.remotePort,
                        s.clientIp, s.clientPort,
                        s.serverSeq, s.clientNextSeq, 0x14, 65535);
                closeTcpSession(s);
            } else if (idleExpired) {
                closeTcpSession(s);
            } else if (toRetransmit != null) {
                writeTcpDataPacket(
                        s.ipv6, s.remoteIp, s.remotePort,
                        s.clientIp, s.clientPort,
                        toRetransmit.seq, ackForClient, toRetransmit.payload, advWin);
            }
        }
    }

    private void handleNioUdpKey(SelectionKey key, UdpSession session, ByteBuffer udpReadBuf) {
        try {
            if (key.isWritable()) {
                drainPendingUdpWrites(key, session);
            }
            if (!key.isValid() || !key.isReadable()) {
                return;
            }
            for (int count = 0; count < 64; count++) {
                udpReadBuf.clear();
                SocketAddress from = session.channel.receive(udpReadBuf);
                if (from == null) {
                    break;
                }
                udpReadBuf.flip();
                int n = udpReadBuf.remaining();
                if (n < 0 || !(from instanceof InetSocketAddress)) {
                    continue;
                }
                InetSocketAddress isa = (InetSocketAddress) from;
                int remotePort = isa.getPort();
                long now = System.currentTimeMillis();
                session.lastActiveMs = now;

                if (!features.getFreeze().shouldForwardInboundUdp(remotePort, n, now)) {
                    continue;
                }

                byte[] payload = new byte[n];
                udpReadBuf.get(payload);
                if (!session.ipv6) {
                    byte[] remoteIp = toIpv4Bytes(isa.getAddress());
                    if (remoteIp == null) {
                        continue;
                    }
                    writeInboundUdpPacket(session, remoteIp, remotePort, payload);
                } else {
                    byte[] remoteIp6 = toIpv6Bytes(isa.getAddress());
                    if (remoteIp6 == null) {
                        continue;
                    }
                    writeInboundIpv6UdpPacket(session, remoteIp6, remotePort, payload);
                }
            }
        } catch (Throwable tr) {
            if (!session.channel.isOpen()) {
                closeUdpSession(session);
            }
        }
    }

    private static byte[] toIpv4Bytes(InetAddress addr) {
        if (addr == null) {
            return null;
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            return raw;
        }
        if (raw.length == 16) {
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) {
                    return null;
                }
            }
            if ((raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                return new byte[]{raw[12], raw[13], raw[14], raw[15]};
            }
        }
        return null;
    }

    private static byte[] toIpv6Bytes(InetAddress addr) {
        if (addr == null) {
            return null;
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 16) {
            return raw;
        }
        if (raw.length == 4) {
            byte[] mapped = new byte[16];
            mapped[10] = (byte) 0xFF;
            mapped[11] = (byte) 0xFF;
            System.arraycopy(raw, 0, mapped, 12, 4);
            return mapped;
        }
        return null;
    }

    private void handleNioTcpKey(SelectionKey key, TcpSession session, ByteBuffer tcpReadBuf) {
        try {
            if (key.isConnectable()) {
                if (session.channel.finishConnect()) {
                    completeTcpHandshake(session);
                    int ops = SelectionKey.OP_READ;
                    synchronized (session) {
                        if (!session.outboundQueue.isEmpty()) {
                            ops |= SelectionKey.OP_WRITE;
                        }
                    }
                    key.interestOps(ops);
                }
            }

            if (key.isValid() && key.isWritable()) {
                boolean notifyWindowReopened = false;
                int ackClient = 0;
                int ackServer = 0;
                int advWin = 65535;
                synchronized (session) {
                    if (session.connected && !session.closed) {
                        int prevWin = session.advertisedReceiveWindow();
                        while (!session.outboundQueue.isEmpty()) {
                            ByteBuffer front = session.outboundQueue.peekFirst();
                            int written = session.channel.write(front);
                            if (written > 0) {
                                session.outboundQueuedBytes = Math.max(
                                        0, session.outboundQueuedBytes - written);
                            }
                            if (front.hasRemaining()) {
                                break;
                            }
                            session.outboundQueue.pollFirst();
                        }
                        if (session.outboundQueue.isEmpty()) {
                            session.outboundQueuedBytes = 0;
                            key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
                            if (session.clientFinReceived && !session.outputShutdown) {
                                session.outputShutdown = true;
                                try {
                                    session.channel.socket().shutdownOutput();
                                } catch (IOException ignored) {
                                }
                            }
                        }
                        int newWin = session.advertisedReceiveWindow();
                        if (prevWin == 0 && newWin > 0) {
                            notifyWindowReopened = true;
                            ackClient = session.clientNextSeq;
                            ackServer = session.serverSeq;
                            advWin = newWin;
                        }
                        session.lastActiveMs = System.currentTimeMillis();
                    }
                }
                if (notifyWindowReopened) {
                    writeTcpControlPacket(
                            session.ipv6, session.remoteIp, session.remotePort,
                            session.clientIp, session.clientPort,
                            ackServer, ackClient, 0x10, advWin);
                }
            }

            if (key.isValid() && key.isReadable()) {
                for (int chunk = 0; chunk < 24; chunk++) {
                    int maxBytesToRead;
                    synchronized (session) {
                        if (session.closed || session.serverFinSent) {
                            break;
                        }
                        int room = session.effectiveWindowCap() - session.inFlightBytes();
                        if (room <= 0) {
                            session.readPaused = true;
                            key.interestOps(key.interestOps() & ~SelectionKey.OP_READ);
                            break;
                        }
                        session.readPaused = false;
                        maxBytesToRead = Math.min(session.mss(), room);
                    }

                    tcpReadBuf.clear();
                    tcpReadBuf.limit(maxBytesToRead);
                    int n = session.channel.read(tcpReadBuf);
                    if (n > 0) {
                        long now = System.currentTimeMillis();
                        tcpReadBuf.flip();
                        byte[] payload = new byte[n];
                        tcpReadBuf.get(payload);

                        int pktSeq;
                        int pktAck;
                        int advWin;
                        synchronized (session) {
                            session.lastActiveMs = now;
                            pktSeq = session.serverSeq;
                            pktAck = session.clientNextSeq;
                            advWin = session.advertisedReceiveWindow();
                            session.serverSeq += n;
                            session.unackedSegments.addLast(new SentTcpSegment(pktSeq, payload, now));
                        }
                        writeTcpDataPacket(
                                session.ipv6, session.remoteIp, session.remotePort,
                                session.clientIp, session.clientPort,
                                pktSeq, pktAck, payload, advWin);
                    } else if (n == 0) {
                        break;
                    } else {
                        int finSeq;
                        int finAck;
                        int advWin;
                        boolean emitFin = false;
                        synchronized (session) {
                            if (!session.serverFinSent) {
                                long now = System.currentTimeMillis();
                                session.serverFinSent = true;
                                session.serverFinSentAtMs = now;
                                if (session.clientFinReceived) {
                                    session.finCloseDeadlineMs = now + 1500L;
                                }
                                finSeq = session.serverSeq;
                                session.serverSeq += 1;
                                finAck = session.clientNextSeq;
                                advWin = session.advertisedReceiveWindow();
                                emitFin = true;
                            } else {
                                finSeq = 0;
                                finAck = 0;
                                advWin = 65535;
                            }
                        }
                        key.interestOps(key.interestOps() & ~SelectionKey.OP_READ);
                        if (emitFin) {
                            writeTcpControlPacket(
                                    session.ipv6, session.remoteIp, session.remotePort,
                                    session.clientIp, session.clientPort,
                                    finSeq, finAck, 0x11, advWin);
                        }
                        break;
                    }
                }
            }
        } catch (Throwable tr) {
            writeTcpControlPacket(
                    session.ipv6, session.remoteIp, session.remotePort,
                    session.clientIp, session.clientPort,
                    session.serverSeq, session.clientNextSeq, 0x14, 65535);
            closeTcpSession(session);
        }
    }

    private void enqueueSelectorTask(Runnable r) {
        selectorTasks.add(r);
        if (selector != null) {
            selector.wakeup();
        }
    }

    private void closeAllSessions() {
        for (UdpSession s : udpSessions.values()) {
            closeUdpSession(s);
        }
        udpSessions.clear();
        for (TcpSession s : tcpSessions.values()) {
            closeTcpSession(s);
        }
        tcpSessions.clear();
    }

    // ---- IPv4 / IPv6 / UDP / TCP Packet Builders, Fragmentation & Checksums ----

    private void writeInboundUdpPacket(
            UdpSession session, byte[] remoteIp, int remotePort, byte[] payload) {
        int udpLen = 8 + payload.length;
        byte[] udpPkt = new byte[udpLen];
        udpPkt[0] = (byte) (remotePort >>> 8);
        udpPkt[1] = (byte) remotePort;
        udpPkt[2] = (byte) (session.clientPort >>> 8);
        udpPkt[3] = (byte) session.clientPort;
        udpPkt[4] = (byte) (udpLen >>> 8);
        udpPkt[5] = (byte) udpLen;
        udpPkt[6] = 0;
        udpPkt[7] = 0;
        if (payload.length > 0) {
            System.arraycopy(payload, 0, udpPkt, 8, payload.length);
        }

        int udpCsum = computeTransportChecksum(remoteIp, session.clientIp, 17, udpPkt, 0, udpLen);
        if (udpCsum == 0) {
            udpCsum = 0xFFFF;
        }
        udpPkt[6] = (byte) (udpCsum >>> 8);
        udpPkt[7] = (byte) udpCsum;

        int ipId = ipIdGenerator.getAndIncrement() & 0xFFFF;
        if (20 + udpLen <= TUN_MTU) {
            byte[] ipPkt = new byte[20 + udpLen];
            fillIpv4Header(ipPkt, 20 + udpLen, 17, remoteIp, session.clientIp, ipId, true, false, 0);
            System.arraycopy(udpPkt, 0, ipPkt, 20, udpLen);
            writePacketToTun(ipPkt, 20 + udpLen);
        } else {
            int maxFragPayload = ((TUN_MTU - 20) / 8) * 8; // 1480 bytes
            int offset = 0;
            while (offset < udpLen) {
                int remaining = udpLen - offset;
                boolean moreFrags = remaining > maxFragPayload;
                int fragLen = moreFrags ? maxFragPayload : remaining;
                byte[] fragPkt = new byte[20 + fragLen];
                fillIpv4Header(
                        fragPkt, 20 + fragLen, 17, remoteIp, session.clientIp,
                        ipId, false, moreFrags, offset / 8);
                System.arraycopy(udpPkt, offset, fragPkt, 20, fragLen);
                writePacketToTun(fragPkt, 20 + fragLen);
                offset += fragLen;
            }
        }
    }

    private void writeInboundIpv6UdpPacket(
            UdpSession session, byte[] remoteIp, int remotePort, byte[] payload) {
        int udpLen = 8 + payload.length;
        byte[] udpPkt = new byte[udpLen];
        udpPkt[0] = (byte) (remotePort >>> 8);
        udpPkt[1] = (byte) remotePort;
        udpPkt[2] = (byte) (session.clientPort >>> 8);
        udpPkt[3] = (byte) session.clientPort;
        udpPkt[4] = (byte) (udpLen >>> 8);
        udpPkt[5] = (byte) udpLen;
        udpPkt[6] = 0;
        udpPkt[7] = 0;
        if (payload.length > 0) {
            System.arraycopy(payload, 0, udpPkt, 8, payload.length);
        }

        int udpCsum = computeIpv6TransportChecksum(remoteIp, session.clientIp, 17, udpPkt, 0, udpLen);
        if (udpCsum == 0) {
            udpCsum = 0xFFFF;
        }
        udpPkt[6] = (byte) (udpCsum >>> 8);
        udpPkt[7] = (byte) udpCsum;

        if (40 + udpLen <= TUN_MTU) {
            byte[] ipPkt = new byte[40 + udpLen];
            fillIpv6Header(ipPkt, udpLen, 17, remoteIp, session.clientIp);
            System.arraycopy(udpPkt, 0, ipPkt, 40, udpLen);
            writePacketToTun(ipPkt, ipPkt.length);
        } else {
            // IPv6 Fragment Extension Header (8 bytes) after 40-byte base IPv6 header
            int fragId = ipIdGenerator.getAndIncrement();
            int maxFragPayload = ((TUN_MTU - 48) / 8) * 8; // 1448 bytes
            int offset = 0;
            while (offset < udpLen) {
                int remaining = udpLen - offset;
                boolean moreFrags = remaining > maxFragPayload;
                int fragLen = moreFrags ? maxFragPayload : remaining;
                byte[] fragPkt = new byte[48 + fragLen];
                fillIpv6Header(fragPkt, 8 + fragLen, 44, remoteIp, session.clientIp);
                fragPkt[40] = 17; // Next Header = UDP
                fragPkt[41] = 0;
                int offFlags = ((offset / 8) << 3) | (moreFrags ? 1 : 0);
                fragPkt[42] = (byte) (offFlags >>> 8);
                fragPkt[43] = (byte) offFlags;
                writeInt(fragPkt, 44, fragId);
                System.arraycopy(udpPkt, offset, fragPkt, 48, fragLen);
                writePacketToTun(fragPkt, fragPkt.length);
                offset += fragLen;
            }
        }
    }

    private void writeTcpSynAckPacket(
            boolean ipv6, byte[] srcIp, int srcPort, byte[] dstIp, int dstPort, int seq, int ack) {
        int ipHeaderLen = ipv6 ? 40 : 20;
        int tcpLen = 24;
        int totalLen = ipHeaderLen + tcpLen;
        byte[] pkt = new byte[totalLen];

        if (ipv6) {
            fillIpv6Header(pkt, tcpLen, 6, srcIp, dstIp);
        } else {
            fillIpv4Header(
                    pkt, totalLen, 6, srcIp, dstIp,
                    ipIdGenerator.getAndIncrement() & 0xFFFF, true, false, 0);
        }
        int mss = ipv6 ? TCP_MSS_V6 : TCP_MSS_V4;
        fillTcpBaseHeader(pkt, ipHeaderLen, srcPort, dstPort, seq, ack, 6, 0x12, 65535);
        pkt[ipHeaderLen + 20] = 2;
        pkt[ipHeaderLen + 21] = 4;
        pkt[ipHeaderLen + 22] = (byte) (mss >>> 8);
        pkt[ipHeaderLen + 23] = (byte) mss;

        int csum = ipv6
                ? computeIpv6TransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen)
                : computeTransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen);
        pkt[ipHeaderLen + 16] = (byte) (csum >>> 8);
        pkt[ipHeaderLen + 17] = (byte) csum;

        writePacketToTun(pkt, totalLen);
    }

    private void writeTcpControlPacket(
            boolean ipv6, byte[] srcIp, int srcPort, byte[] dstIp, int dstPort,
            int seq, int ack, int flags, int window) {
        int ipHeaderLen = ipv6 ? 40 : 20;
        int tcpLen = 20;
        int totalLen = ipHeaderLen + tcpLen;
        byte[] pkt = new byte[totalLen];

        if (ipv6) {
            fillIpv6Header(pkt, tcpLen, 6, srcIp, dstIp);
        } else {
            fillIpv4Header(
                    pkt, totalLen, 6, srcIp, dstIp,
                    ipIdGenerator.getAndIncrement() & 0xFFFF, true, false, 0);
        }
        fillTcpBaseHeader(pkt, ipHeaderLen, srcPort, dstPort, seq, ack, 5, flags, window);

        int csum = ipv6
                ? computeIpv6TransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen)
                : computeTransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen);
        pkt[ipHeaderLen + 16] = (byte) (csum >>> 8);
        pkt[ipHeaderLen + 17] = (byte) csum;

        writePacketToTun(pkt, totalLen);
    }

    private void writeTcpDataPacket(
            boolean ipv6, byte[] srcIp, int srcPort, byte[] dstIp, int dstPort,
            int seq, int ack, byte[] payload, int window) {
        int ipHeaderLen = ipv6 ? 40 : 20;
        int tcpLen = 20 + payload.length;
        int totalLen = ipHeaderLen + tcpLen;
        byte[] pkt = new byte[totalLen];

        if (ipv6) {
            fillIpv6Header(pkt, tcpLen, 6, srcIp, dstIp);
        } else {
            fillIpv4Header(
                    pkt, totalLen, 6, srcIp, dstIp,
                    ipIdGenerator.getAndIncrement() & 0xFFFF, true, false, 0);
        }
        fillTcpBaseHeader(pkt, ipHeaderLen, srcPort, dstPort, seq, ack, 5, 0x18, window);
        System.arraycopy(payload, 0, pkt, ipHeaderLen + 20, payload.length);

        int csum = ipv6
                ? computeIpv6TransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen)
                : computeTransportChecksum(srcIp, dstIp, 6, pkt, ipHeaderLen, tcpLen);
        pkt[ipHeaderLen + 16] = (byte) (csum >>> 8);
        pkt[ipHeaderLen + 17] = (byte) csum;

        writePacketToTun(pkt, totalLen);
    }

    private void writePacketToTun(byte[] pkt, int len) {
        if (!running.get() || tunOut == null) {
            return;
        }
        synchronized (tunWriteLock) {
            try {
                tunOut.write(pkt, 0, len);
            } catch (IOException ignored) {
            }
        }
    }

    private static void fillIpv4Header(
            byte[] pkt, int totalLen, int proto, byte[] srcIp, byte[] dstIp,
            int ipId, boolean dontFrag, boolean moreFrags, int fragOffsetUnits) {
        pkt[0] = 0x45;
        pkt[1] = 0;
        pkt[2] = (byte) (totalLen >>> 8);
        pkt[3] = (byte) totalLen;
        pkt[4] = (byte) (ipId >>> 8);
        pkt[5] = (byte) ipId;
        int flagsAndOffset = (fragOffsetUnits & 0x1FFF);
        if (dontFrag) {
            flagsAndOffset |= 0x4000;
        }
        if (moreFrags) {
            flagsAndOffset |= 0x2000;
        }
        pkt[6] = (byte) (flagsAndOffset >>> 8);
        pkt[7] = (byte) flagsAndOffset;
        pkt[8] = 64;
        pkt[9] = (byte) proto;
        pkt[10] = 0;
        pkt[11] = 0;
        System.arraycopy(srcIp, 0, pkt, 12, 4);
        System.arraycopy(dstIp, 0, pkt, 16, 4);

        int csum = onesComplementSum(0, pkt, 0, 20);
        int fin = (~csum) & 0xFFFF;
        pkt[10] = (byte) (fin >>> 8);
        pkt[11] = (byte) fin;
    }

    private static void fillTcpBaseHeader(
            byte[] pkt, int tcpOffset, int srcPort, int dstPort, int seq, int ack,
            int dataOffsetWords, int flags, int window) {
        int win = Math.max(0, Math.min(65535, window));
        pkt[tcpOffset] = (byte) (srcPort >>> 8);
        pkt[tcpOffset + 1] = (byte) srcPort;
        pkt[tcpOffset + 2] = (byte) (dstPort >>> 8);
        pkt[tcpOffset + 3] = (byte) dstPort;
        writeInt(pkt, tcpOffset + 4, seq);
        writeInt(pkt, tcpOffset + 8, ack);
        pkt[tcpOffset + 12] = (byte) (dataOffsetWords << 4);
        pkt[tcpOffset + 13] = (byte) flags;
        pkt[tcpOffset + 14] = (byte) (win >>> 8);
        pkt[tcpOffset + 15] = (byte) win;
        pkt[tcpOffset + 16] = 0;
        pkt[tcpOffset + 17] = 0;
        pkt[tcpOffset + 18] = 0;
        pkt[tcpOffset + 19] = 0;
    }

    public static int computeTransportChecksum(
            byte[] srcIp, byte[] dstIp, int proto, byte[] buf, int offset, int length) {
        int sum = 0;
        sum = onesComplementSum(sum, srcIp, 0, 4);
        sum = onesComplementSum(sum, dstIp, 0, 4);
        sum += proto;
        sum += length;
        sum = onesComplementSum(sum, buf, offset, length);
        while ((sum >>> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return (~sum) & 0xFFFF;
    }

    public static int onesComplementSum(int initialSum, byte[] data, int offset, int length) {
        int sum = initialSum;
        int i = offset;
        int end = offset + length;
        while (i + 1 < end) {
            int word = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            sum += word;
            i += 2;
        }
        if (i < end) {
            sum += (data[i] & 0xFF) << 8;
        }
        while ((sum >>> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return sum;
    }

    private static int readInt(byte[] buf, int offset) {
        return ((buf[offset] & 0xFF) << 24)
                | ((buf[offset + 1] & 0xFF) << 16)
                | ((buf[offset + 2] & 0xFF) << 8)
                | (buf[offset + 3] & 0xFF);
    }

    private static void writeInt(byte[] buf, int offset, int val) {
        buf[offset] = (byte) (val >>> 24);
        buf[offset + 1] = (byte) (val >>> 16);
        buf[offset + 2] = (byte) (val >>> 8);
        buf[offset + 3] = (byte) val;
    }

    private static void fillIpv6Header(
            byte[] pkt, int payloadLen, int nextHeader, byte[] srcIp, byte[] dstIp) {
        pkt[0] = 0x60;
        pkt[4] = (byte) (payloadLen >>> 8);
        pkt[5] = (byte) payloadLen;
        pkt[6] = (byte) nextHeader;
        pkt[7] = 64;
        System.arraycopy(srcIp, 0, pkt, 8, 16);
        System.arraycopy(dstIp, 0, pkt, 24, 16);
    }

    public static int computeIpv6TransportChecksum(
            byte[] srcIp, byte[] dstIp, int nextHeader, byte[] buf, int offset, int length) {
        int sum = 0;
        sum = onesComplementSum(sum, srcIp, 0, 16);
        sum = onesComplementSum(sum, dstIp, 0, 16);
        sum += (length >>> 16) & 0xFFFF;
        sum += length & 0xFFFF;
        sum += nextHeader;
        sum = onesComplementSum(sum, buf, offset, length);
        while ((sum >>> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return (~sum) & 0xFFFF;
    }

    private static String buildSessionKey(boolean ipv6, int srcPort, byte[] dstIp, int dstPort) {
        if (!ipv6) {
            return "4:" + srcPort + ":" + (dstIp[0] & 0xFF) + "." + (dstIp[1] & 0xFF) + "."
                    + (dstIp[2] & 0xFF) + "." + (dstIp[3] & 0xFF) + ":" + dstPort;
        }
        StringBuilder sb = new StringBuilder(52);
        sb.append("6:").append(srcPort).append(':');
        for (int i = 0; i < 16; i += 2) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(Integer.toHexString(((dstIp[i] & 0xFF) << 8) | (dstIp[i + 1] & 0xFF)));
        }
        sb.append(':').append(dstPort);
        return sb.toString();
    }
}
