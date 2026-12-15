/* Hardware audio transport — INMP441 on I2S0 RX, MAX98357A on I2S1 TX.
 * ESP-IDF v5.3 i2s_std driver, 16 kHz / 16-bit / mono, Philips, left slot.
 * Compiled ONLY when CONFIG_OPENPIN_AUDIO_I2S. */
#include "sdkconfig.h"
#ifdef CONFIG_OPENPIN_AUDIO_I2S

#include <stdlib.h>
#include <string.h>

#include "audio.h"
#include "pinmap.h"
#include "op2_voice.h"

#include "driver/i2s_std.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

static const char *TAG = "audio_i2s";

struct audio_transport {
    i2s_chan_handle_t rx;
    i2s_chan_handle_t tx;
#ifdef CONFIG_OPENPIN_DUAL_SD
    op2_voice_t voice;
#endif
    bool capturing;
    bool playing;
};

static i2s_std_config_t std_cfg(void)
{
    i2s_std_config_t cfg = {
        .clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(OP2_SAMPLE_RATE_HZ),
        .slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_16BIT,
                                                        I2S_SLOT_MODE_MONO),
        .gpio_cfg = {
            .mclk = I2S_GPIO_UNUSED,
            .bclk = GPIO_NUM_NC,
            .ws = GPIO_NUM_NC,
            .dout = GPIO_NUM_NC,
            .din = GPIO_NUM_NC,
            .invert_flags = { .mclk_inv = false, .bclk_inv = false, .ws_inv = false },
        },
    };
    cfg.slot_cfg.slot_mask = I2S_STD_SLOT_LEFT;   /* mic L/R tied to GND */
    return cfg;
}

audio_transport_t *audio_create(void)
{
    audio_transport_t *a = calloc(1, sizeof(*a));
    if (!a) {
        return NULL;
    }

    i2s_chan_config_t rx_chan = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_0, I2S_ROLE_MASTER);
    rx_chan.dma_frame_num = OP2_PCM_BYTES / 2;  /* one 7.5 ms chunk */
    rx_chan.dma_desc_num = 12;
    rx_chan.auto_clear = false;
    ESP_ERROR_CHECK(i2s_new_channel(&rx_chan, NULL, &a->rx));
    i2s_std_config_t rx_cfg = std_cfg();
    /* INMP441 requires 64 SCK cycles per WS. Read both 32-bit slots
     * explicitly, including the optional right microphone. */
    rx_cfg.slot_cfg = (i2s_std_slot_config_t)I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(
        I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_STEREO);
    rx_cfg.gpio_cfg.bclk = (gpio_num_t)PIN_MIC_SCK;
    rx_cfg.gpio_cfg.ws = (gpio_num_t)PIN_MIC_WS;
    rx_cfg.gpio_cfg.din = (gpio_num_t)PIN_MIC_SD;
    ESP_ERROR_CHECK(i2s_channel_init_std_mode(a->rx, &rx_cfg));

    i2s_chan_config_t tx_chan = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_1, I2S_ROLE_MASTER);
    tx_chan.auto_clear = true;
    tx_chan.dma_desc_num = 3;
    tx_chan.dma_frame_num = OP2_PCM_BYTES / 2;
    ESP_ERROR_CHECK(i2s_new_channel(&tx_chan, &a->tx, NULL));
    i2s_std_config_t tx_cfg = std_cfg();
    tx_cfg.gpio_cfg.bclk = (gpio_num_t)PIN_AMP_BCLK;
    tx_cfg.gpio_cfg.ws = (gpio_num_t)PIN_AMP_LRC;
    tx_cfg.gpio_cfg.dout = (gpio_num_t)PIN_AMP_DIN;
    ESP_ERROR_CHECK(i2s_channel_init_std_mode(a->tx, &tx_cfg));

    ESP_LOGI(TAG, "audio transport: i2s (I2S0 RX GPIO%d/%d/%d, I2S1 TX GPIO%d/%d/%d)",
             PIN_MIC_SCK, PIN_MIC_WS, PIN_MIC_SD, PIN_AMP_BCLK, PIN_AMP_LRC,
             PIN_AMP_DIN);
    return a;
}

void audio_destroy(audio_transport_t *a)
{
    if (!a) {
        return;
    }
    if (a->rx) {
        i2s_channel_disable(a->rx);
        i2s_del_channel(a->rx);
    }
    if (a->tx) {
        /* At most three 7.5 ms DMA buffers plus the current frame. */
        vTaskDelay(pdMS_TO_TICKS(31));
        i2s_channel_disable(a->tx);
        i2s_del_channel(a->tx);
    }
    free(a);
}

int audio_start_capture(audio_transport_t *a)
{
    if (!a || a->playing) {
        return -1;   /* half-duplex guard */
    }
    if (i2s_channel_enable(a->rx) != ESP_OK) {
        return -1;
    }
#ifdef CONFIG_OPENPIN_DUAL_SD
    op2_voice_reset(&a->voice);
#endif
    a->capturing = true;
    return 0;
}

int audio_read_chunk(audio_transport_t *a, uint8_t *pcm, size_t len, uint32_t timeout_ms)
{
    if (!a || !a->capturing || !pcm) {
        return -1;
    }
    if (len != OP2_PCM_BYTES) return -1;
    uint32_t slots[OP2_PCM_BYTES / 2][2];
    size_t got = 0;
    esp_err_t err = i2s_channel_read(a->rx, slots, sizeof(slots), &got, timeout_ms);
    if (err != ESP_OK || got != sizeof(slots)) return -1;
#ifdef CONFIG_OPENPIN_DUAL_SD
    op2_voice_process(&a->voice, slots, pcm);
#else
    for (size_t i = 0; i < len / 2; ++i) {
        /* High 16 bits of the left-justified two's complement sample. */
        pcm[i * 2]     = (uint8_t)(slots[i][0] >> 16);
        pcm[i * 2 + 1] = (uint8_t)(slots[i][0] >> 24);
    }
#endif
    return 0;
}

void audio_stop_capture(audio_transport_t *a)
{
    if (a && a->capturing) {
        i2s_channel_disable(a->rx);
        a->capturing = false;
    }
}

int audio_start_playback(audio_transport_t *a)
{
    if (!a) {
        return -1;
    }
    audio_stop_capture(a);   /* mic muted while the speaker plays */
    if (i2s_channel_enable(a->tx) != ESP_OK) {
        return -1;
    }
    a->playing = true;
    return 0;
}

int audio_write_chunk(audio_transport_t *a, const uint8_t *pcm, size_t len)
{
    if (!a || !a->playing || !pcm) {
        return -1;
    }
    size_t written = 0;
    esp_err_t err = i2s_channel_write(a->tx, pcm, len, &written, pdMS_TO_TICKS(100));
    return (err == ESP_OK && written == len) ? 0 : -1;
}

void audio_stop_playback(audio_transport_t *a)
{
    if (a && a->playing) {
        /* At most three 7.5 ms DMA buffers plus the current frame. */
        vTaskDelay(pdMS_TO_TICKS(31));
        i2s_channel_disable(a->tx);
        a->playing = false;
    }
}

uint32_t audio_sink_bytes(audio_transport_t *a)
{
    (void)a;
    return 0;
}

#endif /* CONFIG_OPENPIN_AUDIO_I2S */
