/* Adapter: op2_audio_if_t over the hardware audio transport. */
#include <stddef.h>

#include "audio.h"
#include "audio_if.h"

#include "esp_log.h"

static const char *TAG = "audio_if";

static audio_transport_t *s_audio = NULL;

static int if_start_capture(void *ctx)
{
    return audio_start_capture((audio_transport_t *)ctx);
}

static int if_read(void *ctx, uint8_t *pcm, size_t len, uint32_t timeout_ms)
{
    return audio_read_chunk((audio_transport_t *)ctx, pcm, len, timeout_ms);
}

static void if_stop_capture(void *ctx)
{
    audio_stop_capture((audio_transport_t *)ctx);
}

static int if_start_playback(void *ctx)
{
    return audio_start_playback((audio_transport_t *)ctx);
}

static int if_write(void *ctx, const uint8_t *pcm, size_t len)
{
    return audio_write_chunk((audio_transport_t *)ctx, pcm, len);
}

static void if_stop_playback(void *ctx)
{
    audio_stop_playback((audio_transport_t *)ctx);
}

static op2_audio_if_t s_if;

const op2_audio_if_t *audio_if_create(void)
{
    if (!s_audio) {
        s_audio = audio_create();
        if (!s_audio) {
            ESP_LOGE(TAG, "audio transport creation failed");
            return NULL;
        }
    }
    s_if.ctx = s_audio;
    s_if.start_capture = if_start_capture;
    s_if.read = if_read;
    s_if.stop_capture = if_stop_capture;
    s_if.start_playback = if_start_playback;
    s_if.write = if_write;
    s_if.stop_playback = if_stop_playback;
    return &s_if;
}
