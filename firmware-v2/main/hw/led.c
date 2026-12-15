/* Privacy LED driver — single GPIO, active high, with level readback. */
#include <stdbool.h>
#include <string.h>

#include "led.h"
#include "pinmap.h"

#include "driver/gpio.h"
#include "esp_rom_sys.h"
#include "esp_log.h"

static const char *TAG = "led";

static op2_led_pattern_t s_pattern = OP2_LED_OFF;
static bool s_solid = false;
static bool s_ready = false;
static uint32_t s_phase_ms = 0;

/* Blink patterns as (on_ms, off_ms) pairs; 0/0 = steady off. */
static void pattern_timing(op2_led_pattern_t p, uint32_t *on_ms, uint32_t *off_ms)
{
    switch (p) {
    case OP2_LED_SLOW:   *on_ms = 500; *off_ms = 500; break;   /* 1 Hz */
    case OP2_LED_DOUBLE: *on_ms = 120; *off_ms = 380; break;   /* double blink feel */
    case OP2_LED_FAST:   *on_ms = 125; *off_ms = 125; break;   /* 4 Hz */
    case OP2_LED_TRIPLE: *on_ms = 80;  *off_ms = 170; break;   /* identify */
    case OP2_LED_SOLID:  *on_ms = 0;   *off_ms = 0;   break;   /* steady on */
    case OP2_LED_OFF:
    default:             *on_ms = 0;   *off_ms = 1;   break;   /* steady off */
    }
}

static bool drive(bool on)
{
    if (!s_ready) {
        return false;
    }
    if (gpio_set_level((gpio_num_t)PIN_LED, on ? 1 : 0) != ESP_OK) {
        return false;
    }
    /* Allow the NPN collector and the pull-up to settle. */
    esp_rom_delay_us(50);
    return gpio_get_level((gpio_num_t)PIN_LED) == (on ? 1 : 0) &&
           gpio_get_level((gpio_num_t)PIN_LED_SENSE) == (on ? 0 : 1);
}

int led_init(void)
{
    gpio_config_t cfg = {
        .pin_bit_mask = 1ULL << PIN_LED,
        .mode = GPIO_MODE_INPUT_OUTPUT,   /* input enabled so the level reads back */
        .pull_up_en = GPIO_PULLUP_DISABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    esp_err_t err = gpio_config(&cfg);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "gpio_config failed: %s", esp_err_to_name(err));
        return -1;
    }
    cfg.pin_bit_mask = 1ULL << PIN_LED_SENSE;
    cfg.mode = GPIO_MODE_INPUT;
    cfg.pull_up_en = GPIO_PULLUP_ENABLE;
    if (gpio_config(&cfg) != ESP_OK) return -1;
    s_ready = true;
    s_pattern = OP2_LED_OFF;
    s_solid = false;
    if (!drive(false)) {
        ESP_LOGE(TAG, "LED readback mismatch at init");
        s_ready = false;
        return -1;
    }
    ESP_LOGI(TAG, "privacy LED on GPIO%d", PIN_LED);
    return 0;
}

bool led_set_solid(void)
{
    /* Check both levels to detect a sense wire stuck low. */
    if (!drive(false)) return false;
    s_pattern = OP2_LED_SOLID;
    s_solid = true;
    s_phase_ms = 0;
    return drive(true);
}

bool led_verify_solid(void)
{
    if (!s_solid) {
        return false;
    }
    return gpio_get_level((gpio_num_t)PIN_LED) == 1 &&
           gpio_get_level((gpio_num_t)PIN_LED_SENSE) == 0;
}

void led_set_pattern(op2_led_pattern_t p)
{
    if (p != OP2_LED_SOLID) {
        s_solid = false;
    }
    if (p != s_pattern) {
        s_pattern = p;
        s_phase_ms = 0;
    }
    if (p == OP2_LED_OFF) {
        drive(false);
    } else if (p == OP2_LED_SOLID) {
        s_solid = true;
        drive(true);
    }
}

void led_poll(uint32_t now_ms)
{
    if (!s_ready || s_solid) {
        return;   /* SOLID is owned by the capture path, never blinked */
    }
    uint32_t on_ms = 0;
    uint32_t off_ms = 0;
    pattern_timing(s_pattern, &on_ms, &off_ms);
    if (on_ms == 0 && off_ms == 0) {
        return;   /* steady on, already driven */
    }
    uint32_t period = on_ms + off_ms;
    if (period == 0) {
        return;
    }
    uint32_t ph = now_ms % period;
    drive(ph < on_ms);
}

/* ---------------- core adapter ---------------- */

static bool if_set_solid(void *ctx)
{
    (void)ctx;
    return led_set_solid();
}

static bool if_verify_solid(void *ctx)
{
    (void)ctx;
    return led_verify_solid();
}

static void if_set_pattern(void *ctx, op2_led_pattern_t p)
{
    (void)ctx;
    led_set_pattern(p);
}

static const op2_led_if_t s_if = {
    .ctx = NULL,
    .set_solid = if_set_solid,
    .verify_solid = if_verify_solid,
    .set_pattern = if_set_pattern,
};

const op2_led_if_t *led_if(void)
{
    return &s_if;
}
