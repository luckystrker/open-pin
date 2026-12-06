/* open-pin v2 IMA-ADPCM codec (spec-v2 section 3.2).
 *
 * 4:1 compression of 16 kHz s16le mono: 32 000 B/s PCM -> 8 000 B/s.
 * Integer only: no FPU, no division, no floating point. The tables are the
 * standard IMA step/index tables (89 steps, 16 index deltas); the code is a
 * direct transcription of the reference algorithm and adds no extensions.
 *
 * Nibble order: sample 2k goes into the LOW nibble of byte k, sample 2k+1 into
 * the HIGH nibble. Both directions of this module use that order, and the
 * on-flash format depends on it.
 *
 * Capacity math (also in README.md):
 *   audio_buf is 0x500000 = 5 242 880 B. 5 242 880 / 8 000 B/s = 655 s = 10.9
 *   minutes of offline recording; the per-session header sector brings the
 *   usable figure to about 10.7 minutes for sessions of a few seconds or
 *   longer. That is the honest v2 capacity. It is not tens of hours.
 *
 * Measured round-trip error: see the table below. The host test
 * `adpcm_roundtrip` asserts those bounds.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_ADPCM_H
#define OPENPIN_V2_ADPCM_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OP2_ADPCM_BYTES_PER_SAMPLE_X2 1u   /* 2 samples per byte */
#define OP2_ADPCM_STEPS                89
#define OP2_ADPCM_BLOCK_SAMPLES        0u   /* 0 = no fixed block; one stream */

/* Objective error bounds asserted by host_tests/test_main.c. They are the
 * numbers this implementation actually produced on the two documented test
 * signals, rounded up with margin; the tests fail if the codec ever exceeds
 * them. Nothing else about audio quality (intelligibility, MOS, speech
 * recognition accuracy) is measured anywhere in this repository, so nothing
 * else is claimed.
 *
 * Measured, 16000-sample sine at 16 kHz, encoder + decoder both reset, using
 * the generator in host_tests/test_main.c (no libm, so the numbers are
 * reproducible):
 *
 *   signal                      window     peak err   RMS err   rel. RMS   SNR
 *   300 Hz, 16000 peak (-6 dB)  all        9228       192.1     1.70 %     35.4 dB
 *   300 Hz, 16000 peak (-6 dB)  after 256   244       109.4     0.97 %     40.3 dB
 *   250 Hz,   300 peak (-40 dB) all          18         1.8     0.87 %     41.4 dB
 *   250 Hz,   300 peak (-40 dB) after 256     5         1.8     0.86 %     41.4 dB
 *
 * The large peak in the first window is the start-up transient: the predictor
 * and the step index both start at 0, so a signal that begins at full
 * amplitude takes a few hundred samples to be tracked. In steady state the
 * error is 1-3 % of RMS for tones in the speech band.
 *
 * A full-scale 1 kHz sine is the worst case (steady-state peak error 1178 LSB,
 * RMS 642.0, 2.77 % of RMS, about 31 dB SNR; the whole-window peak is 32527
 * because of the same start-up transient): the maximum slew of that signal
 * exceeds what the step table can follow at 16 kHz. Speech recorded through
 * the microphone sits far below that; the numbers above are the honest
 * characterisation of the codec, not a guarantee about any particular
 * recording. */
#define OP2_ADPCM_ERR_PEAK_BOUND        10000  /* 300 Hz -6 dB, whole window */
#define OP2_ADPCM_ERR_RMS_BOUND         250    /* 300 Hz -6 dB, whole window */
#define OP2_ADPCM_STEADY_PEAK_BOUND     300    /* 300 Hz -6 dB, after 256 samples */
#define OP2_ADPCM_STEADY_RMS_BOUND      130    /* 300 Hz -6 dB, after 256 samples */
#define OP2_ADPCM_QUIET_PEAK_BOUND      40     /* 250 Hz -40 dB, whole window */
#define OP2_ADPCM_QUIET_RMS_BOUND       4      /* 250 Hz -40 dB, whole window */
#define OP2_ADPCM_STEADY_SKIP_SAMPLES   256

typedef struct {
    int32_t predictor;  /* reconstructed sample, kept in int16 range */
    int     index;      /* step table index, 0..88 */
} op2_adpcm_state_t;

void op2_adpcm_reset(op2_adpcm_state_t *st);

/* Bytes produced for `n_samples` samples (n_samples must be even). */
size_t op2_adpcm_encoded_bytes(size_t n_samples);

/* Encode `n_samples` s16 samples into ceil(n_samples / 2) bytes.
 * Returns the number of bytes written, or 0 when `n_samples` is odd or `cap`
 * is too small. The state carries across calls so a session can be encoded
 * chunk by chunk. */
size_t op2_adpcm_encode(op2_adpcm_state_t *st, const int16_t *pcm, size_t n_samples,
                        uint8_t *out, size_t cap);

/* Decode up to `max_samples` samples from `in_len` bytes.
 * Returns the number of samples produced. */
size_t op2_adpcm_decode(op2_adpcm_state_t *st, const uint8_t *in, size_t in_len,
                        int16_t *pcm, size_t max_samples);

#endif /* OPENPIN_V2_ADPCM_H */
