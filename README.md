# GlassShield Android Project

GlassShield is a Java-based Android per-app TUN traffic forwarder with floating controls and
settings. The project currently uses a local user-space NAT forwarder; it does **not** contain a
remote VPN server endpoint, a WireGuard implementation, or an encrypted VPN transport.

## Open and build

1. Open this folder in Android Studio with Android Gradle Plugin 9.1.1 and Gradle 9.3.1.
2. Install Android SDK Platform 36.1 and the matching Build Tools.
3. Allow Gradle sync to complete, then build the `app` debug variant.
4. The debug variant uses Android Gradle Plugin's standard debug signing key. A separately
   provisioned signing key is required for a distributable release build.

The archive snapshot did not include the Gradle wrapper scripts or `gradle-wrapper.jar`.
If Android Studio does not supply a compatible Gradle installation, regenerate the wrapper from
Gradle 9.3.1 in Android Studio or add the standard wrapper files before command-line builds.

## Network behavior and limits

- The VPN service routes only the selected application into the local TUN interface. The Settings screen explicitly reports that traffic is locally forwarded through the device network and that no remote VPN server is configured.
- Outbound TCP and UDP sockets are protected from re-entering the TUN interface.
- UDP sends that cannot be accepted immediately are queued for selector-driven retry, within a
  bounded memory limit.
- IPv6 routing is enabled only where the OS and the engine's explicit IPv6 socket support are
  available.
- Freeze, Ghost and Teleport packet effects do not activate yet; tapping one displays a message
  explaining that a game-specific protocol adapter is required. The previous implementation
  guessed packet purpose from UDP payload length and destination port.
  That is not a valid way to identify player movement: game actions, acknowledgements and
  movement may share packet sizes, and encrypted payloads cannot be reliably decoded generically.
  A real implementation requires a protocol adapter for the specific game, ideally using an
  official SDK or server-side support. Until then, all app traffic is preserved rather than
  intentionally dropped or delayed.

## Validation

The project includes JVM unit tests for settings, localization, passcode validation, feature
pass-through behavior and transport checksums. Test and device verification should be run from
Android Studio on the target Android versions and network types (Wi-Fi and mobile data).
