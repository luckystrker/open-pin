/* Debounced button driver with short / long / pairing / factory-reset holds. */
#include <stdbool.h>

#include "button.h"
#include "pinmap.h"

#include "driver/gpio.h"
#include "esp_log.h"

static const char *TAG = "button";

static bool s_ready = false;
static bool s_down = false;          /* debounced state */
static bool s_raw = false;
static uint32_t s_change_ms = 0;
static uint32_t s_down_ms = 0;
static bool s_long_fired = false;
static bool s_pair_fired = false;
static bool s_factory_fired = false;

int button_init(void)
{
    gpio_config_t cfg = {
        .pin_bit_mask = 1ULL << PIN_BUTTON,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    esp_err_t err = gpio_config(&cfg);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "gpio_config failed: %s", esp_err_to_name(err));
        return -1;
    }
    s_ready = true;
    s_down = false;
    s_raw = false;
    ESP_LOGI(TAG, "button on GPIO%d (active low, pull-up)", PIN_BUTTON);
    return 0;
}

bool button_is_down(void)
{
    return s_down;
}

button_event_t button_poll(uint32_t now_ms)
{
    if (!s_ready) {
        return BTN_EV_NONE;
    }
    bool raw = gpio_get_level((gpio_num_t)PIN_BUTTON) == 0;   /* active low */

    if (raw != s_raw) {
        s_raw = raw;
        s_change_ms = now_ms;
        return BTN_EV_NONE;
    }
    if ((now_ms - s_change_ms) < OP2_BTN_DEBOUNCE_MS) {
        return BTN_EV_NONE;
    }
    if (raw != s_down) {
        /* debounced transition */
        s_down = raw;
        if (s_down) {
            s_down_ms = now_ms;
            s_long_fired = false;
            s_pair_fired = false;
            s_factory_fired = false;
            return BTN_EV_NONE;
        }
        /* released */
        if (!s_long_fired) {
            return BTN_EV_SHORT;
        }
        return BTN_EV_NONE;
    }

    if (!s_down) {
        return BTN_EV_NONE;
    }

    uint32_t held = now_ms - s_down_ms;
    if (!s_factory_fired && held >= OP2_BTN_FACTORY_MS) {
        s_factory_fired = true;
        ESP_LOGW(TAG, "factory-reset hold reached");
        return BTN_EV_FACTORY;
    }
    if (!s_pair_fired && held >= OP2_BTN_PAIR_MS) {
        s_pair_fired = true;
        return BTN_EV_PAIR;
    }
    if (!s_long_fired && held >= OP2_BTN_LONG_MS) {
        s_long_fired = true;
        return BTN_EV_LONG;
    }
    return BTN_EV_NONE;
}
