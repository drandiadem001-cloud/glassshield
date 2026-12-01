package com.example.util;

import android.util.Log;

/**
 * Centralized, crash-safe logging utility for the application.
 *
 * <p>Purpose: Wraps {@link android.util.Log} calls in defensive guards so logging never throws
 * in constrained or unit-test environments, and enforces a consistent tag prefix.
 *
 * <p>How to modify: Adjust {@link #ENABLED} to disable verbose debug output in production builds.
 */
public final class Logger {

    private static final String TAG_PREFIX = "GlassShield/";
    private static final boolean ENABLED = true;

    private Logger() {
        // Utility class; do not instantiate.
    }

    /**
     * Logs a debug message.
     *
     * @param tag Short component tag (appended to prefix).
     * @param msg Message to record.
     */
    public static void d(String tag, String msg) {
        if (!ENABLED) {
            return;
        }
        try {
            Log.d(TAG_PREFIX + tag, msg != null ? msg : "null");
        } catch (Throwable ignored) {
            // Safe fallback for non-Android JVM unit tests
        }
    }

    /**
     * Logs a warning message.
     *
     * @param tag Short component tag.
     * @param msg Warning details.
     */
    public static void w(String tag, String msg) {
        if (!ENABLED) {
            return;
        }
        try {
            Log.w(TAG_PREFIX + tag, msg != null ? msg : "null");
        } catch (Throwable ignored) {
            // Safe fallback
        }
    }

    /**
     * Logs an error message with an optional throwable.
     *
     * @param tag Short component tag.
     * @param msg Error description.
     * @param tr  Optional exception cause (may be null).
     */
    public static void e(String tag, String msg, Throwable tr) {
        if (!ENABLED) {
            return;
        }
        try {
            if (tr != null) {
                Log.e(TAG_PREFIX + tag, msg != null ? msg : "error", tr);
            } else {
                Log.e(TAG_PREFIX + tag, msg != null ? msg : "error");
            }
        } catch (Throwable ignored) {
            // Safe fallback
        }
    }
}
