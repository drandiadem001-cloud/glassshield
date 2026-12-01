package com.example.security;

import android.content.Context;
import android.util.Base64;
import com.example.settings.SettingsStore;
import com.example.util.Logger;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Manages passcode creation, salted PBKDF2 hashing/verification, cooldown enforcement,
 * and session lock state.
 *
 * <p>Purpose: Ensures user passcodes are never stored in plaintext. Uses 16-byte random salt
 * and 12,000 PBKDF2 iterations via {@code javax.crypto.SecretKeyFactory}, enforcing a 30-second
 * cooldown after 5 consecutive failed attempts.
 *
 * <p>How to modify: Adjust {@link #ITERATIONS}, {@link #MAX_FAILED_TRIES}, or
 * {@link #COOLDOWN_DURATION_MS} constants to tune security parameters.
 */
public final class PasscodeManager {

    private static final String TAG = "PasscodeManager";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    private static final int ITERATIONS = 12000;
    public static final int MAX_FAILED_TRIES = 5;
    public static final long COOLDOWN_DURATION_MS = 30_000L;

    private static volatile boolean sessionUnlocked = false;

    private PasscodeManager() {
        // Utility class
    }

    /**
     * Checks whether a passcode has already been configured on this installation.
     */
    public static boolean hasPasscode(Context context) {
        String rec = SettingsStore.getInstance(context).getPasscodeRecord();
        return rec != null && !rec.isEmpty();
    }

    /**
     * Validates that a candidate passcode contains 4 to 6 ASCII digits.
     */
    public static boolean isValidFormat(String passcode) {
        if (passcode == null || passcode.length() < 4 || passcode.length() > 6) {
            return false;
        }
        for (int i = 0; i < passcode.length(); i++) {
            char c = passcode.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Hashes and persists a new passcode with a fresh random salt.
     *
     * @param context  Android context.
     * @param passcode Plaintext 4–6 digit passcode.
     * @return True if saved successfully.
     */
    public static boolean savePasscode(Context context, String passcode) {
        if (!isValidFormat(passcode)) {
            return false;
        }
        try {
            byte[] salt = new byte[SALT_BYTES];
            new SecureRandom().nextBytes(salt);
            String algo = selectAlgorithm();
            byte[] hash = deriveKey(passcode.toCharArray(), salt, algo);
            String record = algo + ":"
                    + Base64.encodeToString(salt, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(hash, Base64.NO_WRAP);
            SettingsStore store = SettingsStore.getInstance(context);
            store.setPasscodeRecord(record, passcode.length());
            store.setFailedTries(0);
            store.setCooldownUntilMs(0L);
            sessionUnlocked = true;
            return true;
        } catch (Throwable tr) {
            Logger.e(TAG, "Failed to hash passcode", tr);
            return false;
        }
    }

    /**
     * Verifies a user-entered passcode against the stored PBKDF2 record, updating failure
     * counters and cooldown state automatically.
     *
     * @param context  Android context.
     * @param passcode Candidate passcode.
     * @return True if valid and not currently in cooldown.
     */
    public static boolean verifyPasscode(Context context, String passcode) {
        if (getRemainingCooldownSeconds(context) > 0 || !isValidFormat(passcode)) {
            return false;
        }
        SettingsStore store = SettingsStore.getInstance(context);
        String record = store.getPasscodeRecord();
        if (record == null || record.isEmpty()) {
            return false;
        }
        String[] parts = record.split(":");
        if (parts.length != 3) {
            return false;
        }
        try {
            String algo = parts[0];
            byte[] salt = Base64.decode(parts[1], Base64.NO_WRAP);
            byte[] expectedHash = Base64.decode(parts[2], Base64.NO_WRAP);
            byte[] actualHash = deriveKey(passcode.toCharArray(), salt, algo);

            boolean match = constantTimeEquals(expectedHash, actualHash);
            if (match) {
                store.setFailedTries(0);
                store.setCooldownUntilMs(0L);
                sessionUnlocked = true;
                return true;
            } else {
                int tries = store.getFailedTries() + 1;
                if (tries >= MAX_FAILED_TRIES) {
                    store.setFailedTries(0);
                    store.setCooldownUntilMs(System.currentTimeMillis() + COOLDOWN_DURATION_MS);
                } else {
                    store.setFailedTries(tries);
                }
                return false;
            }
        } catch (Throwable tr) {
            Logger.e(TAG, "Passcode verification failed", tr);
            return false;
        }
    }

    /**
     * Returns remaining cooldown seconds, or 0 if not locked out.
     */
    public static int getRemainingCooldownSeconds(Context context) {
        SettingsStore store = SettingsStore.getInstance(context);
        long until = store.getCooldownUntilMs();
        long now = System.currentTimeMillis();
        if (until <= now) {
            if (until != 0L) {
                store.setCooldownUntilMs(0L);
            }
            return 0;
        }
        return (int) Math.ceil((until - now) / 1000.0);
    }

    public static boolean isSessionUnlocked() {
        return sessionUnlocked;
    }

    public static void markSessionUnlocked(boolean unlocked) {
        sessionUnlocked = unlocked;
    }

    private static String selectAlgorithm() {
        try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return "PBKDF2WithHmacSHA256";
        } catch (Throwable ignored) {
            return "PBKDF2WithHmacSHA1";
        }
    }

    private static byte[] deriveKey(char[] chars, byte[] salt, String algo) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance(algo);
        KeySpec spec = new PBEKeySpec(chars, salt, ITERATIONS, HASH_BITS);
        return factory.generateSecret(spec).getEncoded();
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= (a[i] ^ b[i]);
        }
        return diff == 0;
    }
}
