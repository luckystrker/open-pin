/* open-pin v2 audio transport API.
 * Two implementations, exactly one compiled per build
 * (Kconfig OPENPIN_AUDIO_I2S / OPENPIN_AUDIO_MOCK):
 *   audio_i2s.c  — INMP441 on I2S0 RX, MAX98357A on I2S1 TX
 *   audio_mock.c — synthetic mic + ring-buffer speaker sink, NO I2S init
 * Chunk size is the v2 framing size (240 B = 120 samples = 7.5 ms).
 * Half-duplex: the mic is never read while the speaker plays. */
#ifndef OPENPIN_V2_AUDIO_H
#define OPENPIN_V2_AUDIO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "op2_frame.h"

typedef struct audio_transport audio_transport_t;

audio_transport_t *audio_create(void);
void audio_destroy(audio_transport_t *a);

int  audio_start_capture(audio_transport_t *a);
int  audio_read_chunk(audio_transport_t *a, uint8_t *pcm, size_t len, uint32_t timeout_ms);
void audio_stop_capture(audio_transport_t *a);

int  audio_start_playback(audio_transport_t *a);
int  audio_write_chunk(audio_transport_t *a, const uint8_t *pcm, size_t len);
void audio_stop_playback(audio_transport_t *a);

/* Bytes accepted by the speaker sink (mock path evidence; 0 on I2S). */
uint32_t audio_sink_bytes(audio_transport_t *a);

#endif /* OPENPIN_V2_AUDIO_H */
