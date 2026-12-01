package com.example.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import com.example.settings.SettingsStore;
import com.example.util.Logger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Programmatic PCM audio synthesizer for interactive floating button toggle sounds.
 *
 * <p>Purpose: Synthesizes crisp, zero-asset 16-bit PCM waveforms in memory and plays them
 * off the UI thread using {@link AudioTrack} on the media audio stream so toggles are always
 * clearly audible regardless of silent touch-sound settings.
 *
 * <p>How to modify: Adjust synthesis frequency sweeps or harmonic ratios in
 * {@link #buildToneBuffer(int, boolean, float)} to design new timbres.
 */
public final class SynthAudioEngine {

    private static final String TAG = "SynthAudioEngine";
    private static final int SAMPLE_RATE = 44100;

    private static volatile SynthAudioEngine instance;
    private final Context appContext;
    private final ExecutorService audioExecutor;

    private SynthAudioEngine(Context context) {
        this.appContext = context.getApplicationContext();
        this.audioExecutor = Executors.newFixedThreadPool(3);
    }

    /**
     * Returns the singleton {@link SynthAudioEngine} instance.
     */
    public static SynthAudioEngine getInstance(Context context) {
        if (instance == null) {
            synchronized (SynthAudioEngine.class) {
                if (instance == null) {
                    instance = new SynthAudioEngine(context);
                }
            }
        }
        return instance;
    }

    /**
     * Plays the synthesized toggle tone for the specified floating button asynchronously.
     * Respects both the per-button sound toggle and the global sound volume slider.
     *
     * @param buttonId  {@link SettingsStore#BUTTON_FREEZE}, {@code BUTTON_GHOST}, or {@code BUTTON_TELEPORT}.
     * @param turningOn True for rising ON tone, false for falling OFF tone.
     */
    public void playToggleTone(final int buttonId, final boolean turningOn) {
        final SettingsStore store = SettingsStore.getInstance(appContext);
        if (!store.isButtonSoundEnabled(buttonId)) {
            return;
        }
        final int volPercent = store.getSoundVolume();
        if (volPercent <= 0) {
            return;
        }
        final float volume = Math.max(0.05f, Math.min(1.0f, volPercent / 100f));

        try {
            audioExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    playInternal(buildToneBuffer(buttonId, turningOn), volume);
                }
            });
        } catch (Throwable tr) {
            Logger.w(TAG, "Audio playback scheduling failed: " + tr.getMessage());
        }
    }

    /**
     * Placeholder for lifecycle symmetry; each AudioTrack releases immediately after play completes.
     */
    public void release() {
        // Individual playback tasks always release their AudioTrack in finally blocks.
    }

    @SuppressWarnings("deprecation")
    private void playInternal(short[] pcm, float volume) {
        if (pcm == null || pcm.length == 0) {
            return;
        }
        AudioTrack track = null;
        try {
            int minBytes = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBytes <= 0) {
                minBytes = 4096;
            }
            int pcmBytes = pcm.length * 2;
            int bufferBytes = Math.max(minBytes * 2, Math.max(pcmBytes, 16384));

            if (Build.VERSION.SDK_INT >= 23) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                AudioFormat format = new AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build();
                track = new AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(bufferBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
            } else {
                track = new AudioTrack(
                        AudioManager.STREAM_MUSIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferBytes,
                        AudioTrack.MODE_STREAM);
            }

            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                return;
            }

            if (Build.VERSION.SDK_INT >= 21) {
                track.setVolume(volume);
            } else {
                track.setStereoVolume(volume, volume);
            }

            track.play();

            int offset = 0;
            while (offset < pcm.length) {
                int written;
                if (Build.VERSION.SDK_INT >= 23) {
                    written = track.write(
                            pcm, offset, pcm.length - offset, AudioTrack.WRITE_BLOCKING);
                } else {
                    written = track.write(pcm, offset, pcm.length - offset);
                }
                if (written <= 0) {
                    break;
                }
                offset += written;
            }

            // Wait until the audio hardware actually renders all frames so cold HAL start never clips playback
            long deadlineMs = System.currentTimeMillis() + 1200L;
            while (System.currentTimeMillis() < deadlineMs) {
                int head = track.getPlaybackHeadPosition();
                if (head >= pcm.length) {
                    break;
                }
                Thread.sleep(20L);
            }
        } catch (Throwable tr) {
            Logger.w(TAG, "AudioTrack synthesis playback error: " + tr.getMessage());
        } finally {
            if (track != null) {
                try {
                    track.stop();
                } catch (Throwable ignored) {
                }
                try {
                    track.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Synthesizes a 16-bit mono PCM buffer with 25ms lead-in silence, a crisp 220ms chime,
     * and 90ms tail silence so hardware mixer wake-up never truncates the attack.
     */
    private short[] buildToneBuffer(int buttonId, boolean turningOn) {
        int leadFrames = (SAMPLE_RATE * 25) / 1000;
        int toneFrames = (SAMPLE_RATE * 220) / 1000;
        int tailFrames = (SAMPLE_RATE * 90) / 1000;
        short[] samples = new short[leadFrames + toneFrames + tailFrames];

        double phase = 0.0;
        double modPhase = 0.0;

        for (int i = 0; i < toneFrames; i++) {
            double t = i / (double) (toneFrames - 1);
            double env = (t < 0.06 ? (t / 0.06) : Math.pow(1.0 - (t - 0.06) / 0.94, 1.35));

            double freq;
            double wave;

            if (buttonId == SettingsStore.BUTTON_FREEZE) {
                // Crystalline dual-step glass bell
                if (turningOn) {
                    freq = t < 0.45 ? 920.0 : 1380.0;
                } else {
                    freq = t < 0.45 ? 1180.0 : 690.0;
                }
                phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
                wave = 0.65 * Math.sin(phase)
                        + 0.25 * Math.sin(phase * 2.0)
                        + 0.10 * Math.sin(phase * 3.0);
            } else if (buttonId == SettingsStore.BUTTON_GHOST) {
                // Smooth harmonic ghost sweep
                freq = turningOn ? (480.0 + 420.0 * t) : (880.0 - 440.0 * t);
                double vibrato = 12.0 * Math.sin(2.0 * Math.PI * 18.0 * (i / (double) SAMPLE_RATE));
                phase += 2.0 * Math.PI * (freq + vibrato) / SAMPLE_RATE;
                wave = 0.78 * Math.sin(phase) + 0.22 * Math.sin(phase * 2.0);
            } else {
                // Teleport FM warp chirp
                freq = turningOn
                        ? (540.0 * Math.pow(2.35, t))
                        : (1240.0 * Math.pow(0.42, t));
                phase += 2.0 * Math.PI * freq / SAMPLE_RATE;
                modPhase += 2.0 * Math.PI * (freq * 1.5) / SAMPLE_RATE;
                wave = Math.sin(phase + 0.75 * Math.sin(modPhase));
            }

            double val = wave * env * 0.95;
            int pcmVal = (int) Math.round(val * Short.MAX_VALUE);
            if (pcmVal > Short.MAX_VALUE) {
                pcmVal = Short.MAX_VALUE;
            } else if (pcmVal < Short.MIN_VALUE) {
                pcmVal = Short.MIN_VALUE;
            }
            samples[leadFrames + i] = (short) pcmVal;
        }
        return samples;
    }
}
