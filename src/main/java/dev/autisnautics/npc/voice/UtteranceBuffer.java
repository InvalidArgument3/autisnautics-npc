package dev.autisnautics.npc.voice;

import java.util.Arrays;

/**
 * Adaptive RMS energy endpointer for 16 kHz mono PCM, modeled on prospero-invalid's
 * src/voice_input.cpp (noise floor tracking, 2-block onset, 300 ms pre-roll, 0.6x
 * silence hysteresis, minimum 200 ms utterance).
 */
final class UtteranceBuffer {
    static final int SAMPLE_RATE = Transcription.SAMPLE_RATE;
    static final int PRE_ROLL_SAMPLES = SAMPLE_RATE * 300 / 1000;
    static final int MIN_SAMPLES = SAMPLE_RATE * 200 / 1000;
    static final int END_SILENCE_SAMPLES = SAMPLE_RATE * 500 / 1000;
    static final int MAX_SAMPLES = SAMPLE_RATE * 8;
    static final int ONSET_BLOCKS = 2;

    private final short[] pre = new short[PRE_ROLL_SAMPLES];
    private int preLen;
    private short[] utt = new short[SAMPLE_RATE * 2];
    private int uttLen;
    private boolean speech;
    private int onsets;
    private int silence;
    private double noise = 0.0002;
    private long lastPacketNs;

    /** Feed a 16 kHz PCM block. Returns a finished utterance when a phrase completes, else null. */
    short[] push(short[] block, long nowNs) {
        if (block == null || block.length == 0) return null;
        lastPacketNs = nowNs;
        double rms = rms(block);
        double th = noise * 4.0 + 0.006;

        if (!speech) {
            if (rms < th) {
                noise = Math.max(0.0002, Math.min(0.05, noise * 0.98 + rms * 0.02));
                onsets = 0;
            } else if (++onsets >= ONSET_BLOCKS) {
                speech = true;
                onsets = 0;
                silence = 0;
                uttLen = 0;
                if (preLen > 0) append(pre, preLen);
            }
            if (!speech) {
                pushPre(block);
                return null;
            }
        }

        append(block, block.length);
        if (rms < th * 0.6) {
            silence += block.length;
        } else {
            silence = 0;
        }

        if (uttLen >= MAX_SAMPLES || (uttLen >= MIN_SAMPLES && silence >= END_SILENCE_SAMPLES)) {
            return take();
        }
        return null;
    }

    /** Flush an in-progress utterance (e.g. push-to-talk release or idle timeout). */
    short[] flush() {
        short[] out = speech && uttLen >= MIN_SAMPLES ? Arrays.copyOf(utt, uttLen) : null;
        resetSpeech();
        return out;
    }

    /** Flush if no packet has arrived within timeoutNs while speech is active. */
    short[] flushIfIdle(long nowNs, long timeoutNs) {
        if (lastPacketNs != 0 && nowNs - lastPacketNs >= timeoutNs) {
            lastPacketNs = 0;
            return flush();
        }
        return null;
    }

    boolean isSpeaking() {
        return speech;
    }

    private short[] take() {
        short[] out = Arrays.copyOf(utt, uttLen);
        resetSpeech();
        return out;
    }

    private void resetSpeech() {
        speech = false;
        onsets = 0;
        silence = 0;
        uttLen = 0;
        preLen = 0;
    }

    private void pushPre(short[] block) {
        if (block.length >= PRE_ROLL_SAMPLES) {
            System.arraycopy(block, block.length - PRE_ROLL_SAMPLES, pre, 0, PRE_ROLL_SAMPLES);
            preLen = PRE_ROLL_SAMPLES;
            return;
        }
        int keep = Math.min(preLen, PRE_ROLL_SAMPLES - block.length);
        if (keep > 0 && preLen > keep) {
            System.arraycopy(pre, preLen - keep, pre, 0, keep);
        }
        System.arraycopy(block, 0, pre, keep, block.length);
        preLen = keep + block.length;
    }

    private void append(short[] src, int len) {
        int needed = uttLen + len;
        if (needed > MAX_SAMPLES) {
            len = MAX_SAMPLES - uttLen;
            if (len <= 0) return;
            needed = MAX_SAMPLES;
        }
        if (needed > utt.length) {
            utt = Arrays.copyOf(utt, Math.min(MAX_SAMPLES, Math.max(utt.length * 2, needed)));
        }
        System.arraycopy(src, 0, utt, uttLen, len);
        uttLen += len;
    }

    static double rms(short[] block) {
        double sum = 0.0;
        for (short s : block) {
            double v = s / 32768.0;
            sum += v * v;
        }
        return Math.sqrt(sum / block.length);
    }
}
