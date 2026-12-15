/* open-pin v2 firmware entry point.
 *
 * Brings up the platform (NVS, LED, button, battery ADC, audio, BLE), wires the
 * transport-abstracted core to it, and runs the single device loop:
 *
 *   button -> core events
 *   core poll  (one 240-byte chunk per iteration while capturing)
 *   core tick  (timeouts, pairing window, status heartbeat, watchdog)
 *   LED / BLE housekeeping, battery sampling
 */
#include <stdbool.h>
#include <stdio.h>
#include <string.h>

#include "ble/ble.h"
#include "flash_ring.h"
#include "hw/audio_if.h"
#include "hw/battery_adc.h"
#include "hw/button.h"
#include "hw/led.h"
#include "nvs_store.h"
#include "pinmap.h"
#include "platform.h"
#include "speech.h"

#include "esp_log.h"
#include "esp_random.h"
#include "esp_system.h"
#include "esp_app_desc.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

static const char *TAG = "main";

#define OP2_BATTERY_PERIOD_MS 5000u
#define OP2_LOOP_IDLE_MS      5u

static op2_core_t s_core;

static void rnd_bytes(void *ctx, uint8_t *out, size_t n)
{
    (void)ctx;
    esp_fill_random(out, n);
}

static void battery_sample(uint32_t now_ms, bool force)
{
    static uint32_t last_ms = 0;
    if (!force && (now_ms - last_ms) < OP2_BATTERY_PERIOD_MS) {
        return;
    }
    last_ms = now_ms;
    int mv = battery_adc_read_mv();
    if (mv < 0) {
        ESP_LOGE(TAG, "battery measurement failed, blocking capture");
        mv = 0;
    }
    op2_core_set_battery(&s_core, mv, battery_adc_is_charging(), now_ms);
}

static void device_loop(void *arg)
{
    (void)arg;
    for (;;) {
        platform_lock();
        uint32_t now = platform_now_ms();

        switch (button_poll(now)) {
        case BTN_EV_SHORT:
            op2_core_event(&s_core, OP2_EV_BTN_SHORT, now);
            break;
        case BTN_EV_LONG:
            op2_core_event(&s_core, OP2_EV_BTN_LONG, now);
            break;
        case BTN_EV_PAIR:
            ESP_LOGI(TAG, "button hold: opening the pairing window");
            op2_core_enter_pairing(&s_core, now);
            break;
        case BTN_EV_FACTORY:
            ESP_LOGW(TAG, "button hold 10 s: factory reset");
            op2_core_factory_reset(&s_core, now);
            break;
        case BTN_EV_NONE:
        default:
            break;
        }

        op2_core_poll(&s_core, now);
        op2_core_tick(&s_core, now);
        if (s_core.sm.state == OP2_SM_IDLE) {
            led_set_pattern(button_pair_hint(now) || s_core.bond.pairing_mode
                            ? OP2_LED_TRIPLE : OP2_LED_OFF);
        }
        led_poll(now);
        ble_poll(now);
        battery_sample(now, false);

        uint32_t delay_ms = s_core.capturing ? 1 : OP2_LOOP_IDLE_MS;
        platform_unlock();
        vTaskDelay(pdMS_TO_TICKS(delay_ms));
    }
}

void app_main(void)
{
    if (nvs_store_init() != 0) {
        ESP_LOGE(TAG, "NVS unavailable: refusing to boot without persistent state");
        return;
    }

    if (led_init() != 0) {
        ESP_LOGE(TAG, "privacy LED unavailable: refusing to boot, capture would "
                      "be unobservable");
        return;
    }
    if (button_init() != 0) {
        ESP_LOGE(TAG, "button unavailable: refusing to boot");
        return;
    }
    if (battery_adc_init() != 0) return;

    /* The offline buffer is part of the capture path: with no link the device
     * records to flash instead of dropping the audio, so a missing or unusable
     * audio_buf partition must not be papered over with a stub. */
    if (flash_ring_init() != 0) {
        ESP_LOGE(TAG, "offline buffer unavailable: refusing to boot, a capture "
                      "without a link would silently lose audio");
        return;
    }

    const op2_audio_if_t *audio = audio_if_create();
    if (!audio) {
        ESP_LOGE(TAG, "audio transport unavailable");
        return;
    }

    char name[OP2_NAME_MAX + 1];
    if (nvs_store_load_name(name, sizeof(name)) != 0) {
        snprintf(name, sizeof(name), "open-pin");
    }

    op2_random_t rnd = { .ctx = NULL, .bytes = rnd_bytes };

    /* The status struct carries major.minor only; the full version comes from
     * the same app descriptor the DIS service publishes. */
    const char *fw_version = esp_app_get_description()->version;
    unsigned fw_major = 0, fw_minor = 0, fw_patch = 0;
    (void)sscanf(fw_version, "%u.%u.%u", &fw_major, &fw_minor, &fw_patch);

    const op2_offline_t *offline = flash_ring_offline();
#ifdef CONFIG_OPENPIN_DUAL_SD
    extern const op2_offline_t *card_mount(const op2_offline_t *flash);
    offline = card_mount(offline);
#endif
    op2_core_init(&s_core, ble_transport(), audio, led_if(), speech_if(),
                  offline, nvs_store_if(), rnd, name, BOARD_NAME,
                  (uint8_t)fw_major, (uint8_t)fw_minor, (uint8_t)fw_patch,
                  platform_now_ms());

    /* Build-time defaults; the app can override them over AA07 provisioning. */
    s_core.sm.max_session_ms = CONFIG_OPENPIN_MAX_SESSION_MS;
    s_core.sm.confirm_timeout_ms = CONFIG_OPENPIN_CONFIRM_TIMEOUT_MS;
    s_core.sm.watchdog_ms = CONFIG_OPENPIN_WATCHDOG_MS;

    uint8_t token[OP2_TOKEN_BYTES];
    if (nvs_store_load_token(token) == 0) {
        op2_bond_set_token(&s_core.bond, token, sizeof(token));
    }

    battery_sample(platform_now_ms(), true);
    platform_lock_init();
    ble_set_core(&s_core);
    if (ble_init(name) != 0) {
        ESP_LOGE(TAG, "BLE bring-up failed");
        return;
    }

    const char *audio_kind =
#ifdef CONFIG_OPENPIN_AUDIO_I2S
        "i2s";
#else
        "mock";
#endif
    ESP_LOGI(TAG, "open-pin v%s on %s (audio: %s, BLE: %s)", fw_version,
             BOARD_NAME, audio_kind,
             ble_is_mock() ? "mock (no radio)" : "nimble");

    xTaskCreate(device_loop, "op2_loop", 12288, NULL, 5, NULL);
}
