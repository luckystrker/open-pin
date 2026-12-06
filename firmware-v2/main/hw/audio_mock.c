/* Mock audio transport — synthetic signal instead of I2S.
 * Used by the mock / QEMU build variants so the capture path can be exercised
 * without a microphone attached. Produces a 440 Hz s16le tone in 240-byte
 * chunks (the exact uplink chunk size), and swallows TTS bytes.
 * Compiled ONLY when CONFIG_OPENPIN_AUDIO_MOCK. */
#include "sdkconfig.h"
#ifdef CONFIG_OPENPIN_AUDIO_MOCK

#include <stdlib.h>
#include <string.h>

#include "audio.h"

#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

static const char *TAG = "audio_mock";

struct audio_transport {
    bool capturing;
    bool playing;
    uint32_t phase;      /* sample index within the generated tone */
    uint32_t sink_bytes; /* bytes accepted by the playback sink */
};

audio_transport_t *audio_create(void)
{
    audio_transport_t *a = calloc(1, sizeof(*a));
    if (!a) {
        return NULL;
    }
    ESP_LOGI(TAG, "audio transport: mock (synthetic %d Hz tone, %d-bit mono)",
             OP2_SAMPLE_RATE_HZ, 16);
    return a;
}

void audio_destroy(audio_transport_t *a)
{
    free(a);
}

int audio_start_capture(audio_transport_t *a)
{
    if (!a || a->playing) {
        return -1;
    }
    a->capturing = true;
    a->phase = 0;
    return 0;
}

int audio_read_chunk(audio_transport_t *a, uint8_t *pcm, size_t len, uint32_t timeout_ms)
{
    if (!a || !a->capturing || !pcm) {
        return -1;
    }
    if (len % sizeof(int16_t) != 0) {
        return -1;
    }
    /* Real capture takes OP2_CHUNK_US for one chunk; pace the mock the same way
     * so the notify rate matches the real device. */
    vTaskDelay(pdMS_TO_TICKS(OP2_CHUNK_US / 1000 + (timeout_ms ? 0 : 0)));

    /* 440 Hz square-ish tone, low amplitude, so it is audible but harmless. */
    const uint32_t period = OP2_SAMPLE_RATE_HZ / 440;   /* ~36 samples */
    for (size_t i = 0; i < len; i += sizeof(int16_t)) {
        uint32_t ph = (a->phase + i / sizeof(int16_t)) % period;
        int16_t v = (ph < period / 2) ? 1200 : -1200;
        pcm[i] = (uint8_t)(v & 0xFF);
        pcm[i + 1] = (uint8_t)((v >> 8) & 0xFF);
    }
    a->phase += (uint32_t)(len / sizeof(int16_t));
    return 0;
}

void audio_stop_capture(audio_transport_t *a)
{
    if (a) {
        a->capturing = false;
    }
}

int audio_start_playback(audio_transport_t *a)
{
    if (!a) {
        return -1;
    }
    audio_stop_capture(a);
    a->playing = true;
    return 0;
}

int audio_write_chunk(audio_transport_t *a, const uint8_t *pcm, size_t len)
{
    if (!a || !a->playing || !pcm) {
        return -1;
    }
    a->sink_bytes += (uint32_t)len;
    return 0;
}

void audio_stop_playback(audio_transport_t *a)
{
    if (a) {
        a->playing = false;
    }
}

uint32_t audio_sink_bytes(audio_transport_t *a)
{
    return a ? a->sink_bytes : 0;
}

#endif /* CONFIG_OPENPIN_AUDIO_MOCK */
