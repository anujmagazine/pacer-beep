package com.pacerbeep.app;

import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;

/** The sounds, worked out once. The audio hardware is only on while one is playing. */
final class Chimes {
    private static final int RATE = 44100;
    private static final AudioAttributes ATTRS = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();

    // Each note: start second, pitch, length. Same melody as the web version.
    private final short[][] sounds = {
            render(1.7, 1, new double[][]{{0, 784, 1.0}, {0.17, 1047, 1.0}, {0.34, 1319, 1.3}}),
            render(1.95, 1, new double[][]{{0, 1047, 1.1}, {0.3, 659, 1.6}}),
            render(0.25, 0.5, new double[][]{{0, 1319, 0.2}}),
            // Finished: a longer climbing tune that can't be mistaken for "walk fast".
            render(2.9, 1, new double[][]{{0, 523, 0.7}, {0.22, 659, 0.7}, {0.44, 784, 0.7}, {0.66, 1047, 1.0}, {1.1, 784, 0.7}, {1.32, 1047, 1.5}}),
    };
    private final AudioManager audio;
    private final Handler handler;
    private final AudioFocusRequest focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(ATTRS).setOnAudioFocusChangeListener(c -> { }).build();
    private AudioTrack track;
    private final Runnable silence = this::stop;

    Chimes(AudioManager audio, Handler handler) { this.audio = audio; this.handler = handler; }

    /** Plays a sound over any music (which dips for a moment), then releases the audio hardware. */
    void play(int kind) {
        stop();
        short[] pcm = sounds[kind];
        audio.requestAudioFocus(focus);
        try {
            track = new AudioTrack.Builder().setAudioAttributes(ATTRS)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
            track.write(pcm, 0, pcm.length);
            track.play();
        } catch (RuntimeException e) {
            // One failed sound (say, earphones disconnecting) must not end the session.
            android.util.Log.w("PacerBeep", "sound failed", e);
        }
        handler.postDelayed(silence, pcm.length * 1000L / RATE + 400);
    }

    void stop() {
        handler.removeCallbacks(silence);
        if (track != null) { track.release(); track = null; }
        audio.abandonAudioFocusRequest(focus);
    }

    private static short[] render(double seconds, double volume, double[][] notes) {
        double[] mix = new double[(int) (seconds * RATE)];
        double[][] partials = {{1, 1}, {2, 0.6}, {3, 0.4}, {4, 0.2}};
        for (double[] n : notes) for (double[] p : partials) {
            double freq = n[1] * p[0], len = n[2] / Math.sqrt(p[0]), hold = 0.01 + Math.min(0.25, n[2] * 0.3);
            int from = (int) (n[0] * RATE);
            for (int i = from; i < mix.length; i++) {
                double t = (i - from) / (double) RATE;
                if (t > len) break;
                double env = t < 0.01 ? t / 0.01 : t < hold ? 1 : Math.pow(1e-4, (t - hold) / (len - hold));
                double wave = Math.sin(2 * Math.PI * freq * t);
                if (p[0] == 1) wave = 2 / Math.PI * Math.asin(wave);   // triangle for the main note
                mix[i] += wave * env * p[1];
            }
        }
        // Soft limiting raises the loudness without harsh clipping.
        double peak = 0;
        for (int i = 0; i < mix.length; i++) { mix[i] = Math.tanh(mix[i] * 1.6); peak = Math.max(peak, Math.abs(mix[i])); }
        short[] out = new short[mix.length];
        for (int i = 0; i < out.length; i++) out[i] = (short) (mix[i] / peak * volume * 0.98 * Short.MAX_VALUE);
        return out;
    }
}
