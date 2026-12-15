/* Two INMP441s, 48 mm apart, 16 kHz. No allocation, no lookahead beyond
 * the current DMA block. Output stays mono s16le for BLE and ADPCM. */
#include "op2_voice.h"
#include <string.h>

#define N OP2_CHUNK_SAMPLES
static float mag(float x) { return x < 0 ? -x : x; }
static float clamp(float x, float lo, float hi) { return x < lo ? lo : x > hi ? hi : x; }

void op2_voice_reset(op2_voice_t *s)
{
    memset(s, 0, sizeof(*s));
    s->floor = 32;
    s->gain = 1;
    s->blend = .5f;
}

void op2_voice_process(op2_voice_t *s, const uint32_t slots[][2], uint8_t *pcm)
{
    float x[2][N+4], mono[N], energy[2] = {0};
    for (int c=0; c<2; ++c) {
        memcpy(x[c], s->history[c], sizeof(s->history[c]));
        for (int i=0; i<N; ++i) {
            float sample = (int16_t)(slots[i][c] >> 16);
            s->dc[c] += .035f * (sample - s->dc[c]); /* ~90 Hz high-pass */
            float y = sample - s->dc[c];
            x[c][i+4] = y;
            energy[c] += y*y;
        }
        memcpy(s->history[c], x[c]+N, sizeof(s->history[c]));
    }

    /* Sound crosses the array in 2.24 samples. Follow a dominant correlated
     * source with hysteresis. Crossfade changes to avoid switching clicks. */
    float best = 0;
    int lag = 0;
    for (int d=-2; d<=2; ++d) {
        float dot = 0;
        for (int i=2; i<N+2; ++i) dot += x[0][i]*x[1][i+d];
        float score = dot * (d == s->lag ? 1.08f : 1);
        if (score > best) { best=score; lag=d; }
    }
    float coherence2 = clamp(best*best / ((energy[0]+1)*(energy[1]+1)), 0, 1);
    float mix = .5f;
    if (energy[1]*36 < energy[0]) mix = 0;
    else if (energy[0]*36 < energy[1]) mix = 1;
    else if (coherence2 < .12f) lag = 0;

    float peak=0, mean=0;
    for (int i=0; i<N; ++i) {
        float w = (float)(i+1)/N;
        float r = x[1][i+2+s->lag]*(1-w) + x[1][i+2+lag]*w;
        float a = s->blend + (mix-s->blend)*w;
        mono[i] = (1-a)*x[0][i+2] + a*r;
        float y = mag(mono[i]);
        mean += y;
        if (y > peak) peak = y;
    }
    s->lag = lag;
    s->blend = mix;
    mean /= N;
    /* Adapt faster to diffuse noise than to speech. Preserve a quiet tail
     * for 135 ms and use a soft floor instead of muting whole frames. */
    float rate = mean < s->floor ? .12f : coherence2 < .12f && mix == .5f ? .09f : .002f;
    s->floor = clamp(s->floor + rate*(mean-s->floor), 10, 800);
    if (mean > 2.6f*s->floor && (coherence2 > .12f || mix != .5f)) s->hold = 18;
    else if (s->hold) s->hold--;
    float expansion = clamp(.15f + (mean/s->floor-1)*.38f, .15f, 1);
    if (coherence2 < .12f && mix == .5f) expansion *= .6f;
    float target = s->hold ? clamp(3000/(mean+1), .5f, 5) : expansion;
    float gain = s->gain + (target-s->gain)*(target < s->gain ? .45f : .045f);
    float limit = 30000/(peak+1);
    if (gain > limit) gain = limit;
    for (int i=0; i<N; ++i) {
        float g = s->gain + (gain-s->gain)*(float)(i+1)/N;
        int16_t v = (int16_t)clamp(mono[i]*(g < limit ? g : limit), -30000, 30000);
        pcm[2*i] = (uint8_t)v;
        pcm[2*i+1] = (uint8_t)((uint16_t)v >> 8);
    }
    s->gain = gain;
}
