package com.example;

import com.example.security.PasscodeManager;
import com.example.settings.SettingsStore;
import com.example.util.Strings;
import com.example.vpn.FeatureController;
import com.example.vpn.FreezeModule;
import com.example.vpn.GhostModule;
import com.example.vpn.LocalTunForwarderEngine;
import com.example.vpn.TeleportModule;
import org.junit.Assert;
import org.junit.Test;

/**
 * Pure JVM unit tests for core mapping formulas, passcode validation, localization,
 * transport checksums, and Freeze/Ghost/Teleport packet-routing hooks.
 */
public class CoreLogicUnitTest {

    @Test
    public void sliderMappingsStayWithinSpecBounds() {
        Assert.assertEquals(32f, SettingsStore.mapSizePercentToDp(0), 0.01f);
        Assert.assertEquals(96f, SettingsStore.mapSizePercentToDp(100), 0.01f);

        Assert.assertEquals(0.05f, SettingsStore.mapOpacityPercentToAlpha(0), 0.001f);
        Assert.assertEquals(1.0f, SettingsStore.mapOpacityPercentToAlpha(100), 0.001f);

        Assert.assertEquals(50f, SettingsStore.mapShapePercentToRadiusPx(0, 100f), 0.01f);
        Assert.assertEquals(0f, SettingsStore.mapShapePercentToRadiusPx(100, 100f), 0.01f);
    }

    @Test
    public void passcodeFormatAccepts4To6DigitsOnly() {
        Assert.assertTrue(PasscodeManager.isValidFormat("1234"));
        Assert.assertTrue(PasscodeManager.isValidFormat("098765"));
        Assert.assertFalse(PasscodeManager.isValidFormat("123"));
        Assert.assertFalse(PasscodeManager.isValidFormat("1234567"));
        Assert.assertFalse(PasscodeManager.isValidFormat("12a4"));
    }

    @Test
    public void stringsTableProvidesBothLanguages() {
        for (Strings.Key key : Strings.Key.values()) {
            String en = Strings.get(key, false);
            String ar = Strings.get(key, true);
            Assert.assertNotNull(en);
            Assert.assertNotNull(ar);
            Assert.assertFalse("Missing EN string for " + key, en.isEmpty());
            Assert.assertFalse("Missing AR string for " + key, ar.isEmpty());
        }
    }

    @Test
    public void ghostModuleDoesNotDropUnknownGameTraffic() {
        GhostModule ghost = new GhostModule();
        ghost.onEnable();
        Assert.assertFalse(ghost.isEnabled());
        long t = 1000L;
        // Generic packet size and port cannot distinguish movement from actions.
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(53, 64, t));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(443, 1200, t));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(853, 512, t));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 14, t));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 72, t));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 74, t + 20L));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 72, t + 40L));
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 180, t + 60L));
        ghost.onDisable();
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 72, t + 310L));
    }

    @Test
    public void freezeModulePreservesUnknownUdpAndTcpTraffic() {
        FreezeModule freeze = new FreezeModule();
        freeze.onEnable();
        Assert.assertFalse(freeze.isEnabled());
        long t = System.currentTimeMillis();
        Assert.assertTrue(freeze.shouldForwardInboundUdp(443, 1200, t));
        Assert.assertTrue(freeze.shouldForwardInboundUdp(7777, 12, t));
        Assert.assertTrue(freeze.shouldForwardInboundUdp(7777, 18, t + 20L));
        Assert.assertTrue(freeze.shouldForwardInboundUdp(7777, 260, t + 1600L));
        // Generic port numbers cannot identify whether TCP carries game-state traffic.
        Assert.assertFalse(freeze.shouldFreezeTcpPort(39698));
        Assert.assertFalse(freeze.shouldFreezeTcpPort(443));
        Assert.assertFalse(freeze.shouldFreezeTcpPort(80));
        Assert.assertFalse(freeze.shouldFreezeTcpPort(5228));
        freeze.onDisable();
        Assert.assertFalse(freeze.shouldFreezeTcpPort(39698));
        Assert.assertTrue(freeze.shouldForwardInboundUdp(7777, 68, t + 1610L));
    }

    @Test
    public void teleportModuleNeverQueuesUnidentifiedTraffic() {
        TeleportModule teleport = new TeleportModule();
        teleport.setFeatureAllowed(true);
        teleport.onEnable();
        Assert.assertFalse(teleport.isEnabled());
        long t = System.currentTimeMillis();
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(443, 400, t));
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(7777, 16, t));
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(7777, 68, t + 20L));
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(7777, 70, t + 40L));
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(7777, 68, t + 170L));
        teleport.onDisable();
        Assert.assertFalse(teleport.shouldHoldOutboundUdp(7777, 68, t + 200L));
    }

    @Test
    public void disallowedModulesShutDownCompletelyAndRejectActivation() {
        FreezeModule freeze = new FreezeModule();
        GhostModule ghost = new GhostModule();
        TeleportModule teleport = new TeleportModule();
        freeze.onEnable();
        ghost.onEnable();
        teleport.onEnable();
        Assert.assertFalse(freeze.isEnabled());
        Assert.assertFalse(ghost.isEnabled());
        Assert.assertFalse(teleport.isEnabled());

        freeze.setFeatureAllowed(false);
        ghost.setFeatureAllowed(false);
        teleport.setFeatureAllowed(false);
        Assert.assertFalse(freeze.isEnabled());
        Assert.assertFalse(ghost.isEnabled());
        Assert.assertFalse(teleport.isEnabled());

        // Attempting to enable while disallowed stays completely off
        freeze.onEnable();
        ghost.onEnable();
        teleport.onEnable();
        Assert.assertFalse(freeze.isEnabled());
        Assert.assertFalse(ghost.isEnabled());
        Assert.assertFalse(teleport.isEnabled());
        Assert.assertTrue(ghost.shouldForwardOutboundUdp(7777, 80, 2000L));
    }

    @Test
    public void transportChecksumsVerifyIpv4AndIpv6Headers() {
        byte[] srcIp = new byte[]{10, 8, 0, 2};
        byte[] dstIp = new byte[]{8, 8, 8, 8};
        byte[] udp = new byte[]{
                0x30, 0x39, // srcPort 12345
                0x00, 0x35, // dstPort 53
                0x00, 0x0A, // len 10
                0x00, 0x00, // zero checksum placeholder
                0x41, 0x42  // payload "AB"
        };
        int csum = LocalTunForwarderEngine.computeTransportChecksum(srcIp, dstIp, 17, udp, 0, udp.length);
        Assert.assertTrue(csum > 0 && csum <= 0xFFFF);
        udp[6] = (byte) (csum >>> 8);
        udp[7] = (byte) csum;
        int verify = LocalTunForwarderEngine.computeTransportChecksum(srcIp, dstIp, 17, udp, 0, udp.length);
        Assert.assertEquals(0, verify);

        byte[] srcIp6 = new byte[16];
        srcIp6[0] = (byte) 0xFD;
        srcIp6[15] = 2;
        byte[] dstIp6 = new byte[16];
        dstIp6[0] = 0x20;
        dstIp6[15] = 1;
        udp[6] = 0;
        udp[7] = 0;
        int csum6 = LocalTunForwarderEngine.computeIpv6TransportChecksum(
                srcIp6, dstIp6, 17, udp, 0, udp.length);
        Assert.assertTrue(csum6 > 0 && csum6 <= 0xFFFF);
        udp[6] = (byte) (csum6 >>> 8);
        udp[7] = (byte) csum6;
        int verify6 = LocalTunForwarderEngine.computeIpv6TransportChecksum(
                srcIp6, dstIp6, 17, udp, 0, udp.length);
        Assert.assertEquals(0, verify6);
    }
}
