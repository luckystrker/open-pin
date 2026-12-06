/* open-pin v2 IMA-ADPCM codec. Pure C, integer only. */
#include "op2_adpcm.h"

#include <string.h>

/* Standard IMA step table. */
static const int32_t STEP[OP2_ADPCM_STEPS] = {
        7,     8,     9,    10,    11,    12,    13,    14,    16,    17,
       19,    21,    23,    25,    28,    31,    34,    37,    41,    45,
       50,    55,    60,    66,    73,    80,    88,    97,   107,   118,
      130,   143,   157,   173,   190,   209,   230,   253,   279,   307,
      337,   371,   408,   449,   494,   544,   598,   658,   724,   796,
      876,   963,  1060,  1166,  1282,  1411,  1552,  1707,  1878,  2066,
     2272,  2499,  2749,  3024,  3327,  3660,  4026,  4428,  4871,  5358,
     5894,  6484,  7132,  7845,  8630,  9493, 10442, 11487, 12635, 13899,
    15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
};

/* Index delta per nibble (sign in bit 3 selects the low/high half). */
static const int INDEX_DELTA[16] = {
    -1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8
};

static int32_t clamp_s16(int32_t v)
{
    if (v > 32767) {
        return 32767;
    }
    if (v < -32768) {
        return -32768;
    }
    return v;
}

static int clamp_index(int i)
{
    if (i < 0) {
        return 0;
    }
    if (i > OP2_ADPCM_STEPS - 1) {
        return OP2_ADPCM_STEPS - 1;
    }
    return i;
}

void op2_adpcm_reset(op2_adpcm_state_t *st)
{
    if (!st) {
        return;
    }
    st->predictor = 0;
    st->index = 0;
}

size_t op2_adpcm_encoded_bytes(size_t n_samples)
{
    return (n_samples + 1u) / 2u;
}

static uint8_t encode_one(op2_adpcm_state_t *st, int16_t sample)
{
    int32_t diff = (int32_t)sample - st->predictor;
    int32_t step = STEP[st->index];
    uint8_t nibble = 0;
    int32_t vpdiff = step >> 3;

    if (diff < 0) {
        nibble = 8;
        diff = -diff;
    }
    if (diff >= step) {
        nibble |= 4;
        diff -= step;
        vpdiff += step;
    }
    step >>= 1;
    if (diff >= step) {
        nibble |= 2;
        diff -= step;
        vpdiff += step;
    }
    step >>= 1;
    if (diff >= step) {
        nibble |= 1;
        vpdiff += step;
    }
    if (nibble & 8u) {
        vpdiff = -vpdiff;
    }

    st->predictor = clamp_s16(st->predictor + vpdiff);
    st->index = clamp_index(st->index + INDEX_DELTA[nibble]);
    return nibble;
}

static int16_t decode_one(op2_adpcm_state_t *st, uint8_t nibble)
{
    int32_t step = STEP[st->index];
    int32_t vpdiff = step >> 3;

    nibble &= 0x0Fu;
    if (nibble & 4u) {
        vpdiff += step;
    }
    if (nibble & 2u) {
        vpdiff += step >> 1;
    }
    if (nibble & 1u) {
        vpdiff += step >> 2;
    }
    if (nibble & 8u) {
        vpdiff = -vpdiff;
    }

    st->predictor = clamp_s16(st->predictor + vpdiff);
    st->index = clamp_index(st->index + INDEX_DELTA[nibble]);
    return (int16_t)st->predictor;
}

size_t op2_adpcm_encode(op2_adpcm_state_t *st, const int16_t *pcm, size_t n_samples,
                        uint8_t *out, size_t cap)
{
    if (!st || !pcm || !out || (n_samples & 1u) != 0) {
        return 0;
    }
    size_t need = op2_adpcm_encoded_bytes(n_samples);
    if (cap < need) {
        return 0;
    }
    for (size_t i = 0; i < n_samples; i += 2) {
        uint8_t lo = encode_one(st, pcm[i]);
        uint8_t hi = encode_one(st, pcm[i + 1]);
        out[i / 2] = (uint8_t)(lo | (uint8_t)(hi << 4));
    }
    return need;
}

size_t op2_adpcm_decode(op2_adpcm_state_t *st, const uint8_t *in, size_t in_len,
                        int16_t *pcm, size_t max_samples)
{
    if (!st || !in || !pcm) {
        return 0;
    }
    size_t n = 0;
    for (size_t b = 0; b < in_len && n < max_samples; b++) {
        pcm[n++] = decode_one(st, (uint8_t)(in[b] & 0x0Fu));
        if (n < max_samples) {
            pcm[n++] = decode_one(st, (uint8_t)((in[b] >> 4) & 0x0Fu));
        }
    }
    return n;
}
