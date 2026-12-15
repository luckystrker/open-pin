#pragma once
#include "op2_frame.h"

/* One window of stereo Philips I²S, left-aligned signed samples. */
typedef struct {
    float history[2][4], dc[2];
    float floor, gain, blend;
    unsigned hold;
    int lag;
} op2_voice_t;

void op2_voice_reset(op2_voice_t *state);
void op2_voice_process(op2_voice_t *state, const uint32_t slots[][2], uint8_t *pcm);
