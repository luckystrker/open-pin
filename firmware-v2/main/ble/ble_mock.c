/* Radio-less BLE stand-in for the QEMU / console build variant.
 *
 * This file exists so the whole device path (button -> state machine -> framing
 * -> transport -> offline hook) can be driven on a machine with no Bluetooth
 * controller. It is NOT a simulator of the radio: no advertising, no pairing,
 * no link-layer behaviour, no throughput. Notifications are printed to the
 * console, and inbound envelopes are injected as text lines.
 *
 * Console commands (one per line):
 *   help
 *   link up | link down
 *   bond on | bond off
 *   enc on | enc off
 *   mtu <n>            phy 2m | phy 1m            dle <n>
 *   pairing on | pairing off
 *   control <json>     provision <json>
 *   token <64 hex>     tts <hex>                  sync <hex>
 */
#include "sdkconfig.h"
#ifdef CONFIG_OPENPIN_BLE_MOCK

#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "ble.h"
#include "platform.h"

#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#if defined(CONFIG_ESP_CONSOLE_USB_SERIAL_JTAG) || defined(CONFIG_ESP_CONSOLE_USB_CDC)
#include "driver/usb_serial_jtag.h"
#include "driver/usb_serial_jtag_vfs.h"
#define OP2_MOCK_CONSOLE_USB 1
#else
#include <fcntl.h>
#include <unistd.h>
#endif

static const char *TAG = "ble_mock";

static op2_core_t *s_core = NULL;
static bool s_connected = false;
static bool s_bonded = false;
static bool s_encrypted = false;
static uint16_t s_mtu = 23;
static uint16_t s_dle = 27;
static bool s_phy_2m = false;
static bool s_pairing = false;
static bool s_audio_active = false;
static char s_name[OP2_NAME_MAX + 1] = "open-pin-mock";
static bool s_console_ok = false;

static uint32_t s_tx_audio = 0;
static uint32_t s_tx_ctrl = 0;
static uint32_t s_tx_status = 0;
static uint32_t s_tx_sync = 0;

static void push_link(void)
{
    if (s_core) {
        op2_core_on_link(s_core, s_connected, s_bonded, s_encrypted,
                         platform_now_ms());
        op2_core_set_link_params(s_core, s_mtu, s_dle, s_phy_2m,
                                 platform_now_ms());
    }
}

static void log_payload(const char *what, const uint8_t *data, size_t len)
{
    if (len <= 8) {
        ESP_LOGI(TAG, "NOTIFY %s (%u B): %02X %02X %02X %02X", what,
                 (unsigned)len, len > 0 ? data[0] : 0, len > 1 ? data[1] : 0,
                 len > 2 ? data[2] : 0, len > 3 ? data[3] : 0);
        return;
    }
    ESP_LOGI(TAG, "NOTIFY %s (%u B): %02X %02X %02X %02X ...", what,
             (unsigned)len, data[0], data[1], data[2], data[3]);
}

static int tp_notify_audio(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_connected) {
        return -1;
    }
    s_tx_audio++;
    if (s_tx_audio % 32 == 1) {
        log_payload("AA01 audio", data, len);
    }
    return 0;
}

static int tp_notify_control(void *ctx, const char *json, size_t len)
{
    (void)ctx;
    if (!s_connected) {
        return -1;
    }
    s_tx_ctrl++;
    ESP_LOGI(TAG, "NOTIFY AA02 control: %.*s", (int)len, json);
    return 0;
}

static int tp_notify_status(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_connected) {
        return -1;
    }
    s_tx_status++;
    log_payload("AA04 status", data, len);
    return 0;
}

static int tp_notify_sync(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_connected) {
        return -1;
    }
    s_tx_sync++;
    log_payload("AA05 sync", data, len);
    return 0;
}

static int tp_notify_battery(void *ctx, uint8_t pct)
{
    (void)ctx;
    ESP_LOGI(TAG, "NOTIFY BAS battery level: %u%%", pct);
    return s_connected ? 0 : -1;
}

static bool tp_connected(void *ctx) { (void)ctx; return s_connected; }
static bool tp_bonded(void *ctx) { (void)ctx; return s_bonded; }
static bool tp_encrypted(void *ctx) { (void)ctx; return s_encrypted; }
static uint16_t tp_mtu(void *ctx) { (void)ctx; return s_mtu; }
static uint16_t tp_dle(void *ctx) { (void)ctx; return s_dle; }
static bool tp_phy(void *ctx) { (void)ctx; return s_phy_2m; }

static void tp_set_audio_link_params(void *ctx, bool audio_active)
{
    (void)ctx;
    if (s_audio_active != audio_active) {
        s_audio_active = audio_active;
        ESP_LOGI(TAG, "link params: %s", audio_active ? "capture" : "idle");
    }
}

static void tp_set_pairing_mode(void *ctx, bool on)
{
    (void)ctx;
    s_pairing = on;
    ESP_LOGI(TAG, "pairing window %s (no radio: nothing becomes pairable)",
             on ? "OPEN" : "closed");
}

static void tp_set_device_name(void *ctx, const char *name)
{
    (void)ctx;
    if (name && *name) {
        snprintf(s_name, sizeof(s_name), "%s", name);
        ESP_LOGI(TAG, "device name -> '%s' (not advertised: no radio)", s_name);
    }
}

static void tp_clear_bonds(void *ctx)
{
    (void)ctx;
    s_bonded = false;
    s_encrypted = false;
    ESP_LOGW(TAG, "bonds cleared (mock state only)");
    push_link();
}

static const op2_transport_t s_transport = {
    .ctx = NULL,
    .notify_audio = tp_notify_audio,
    .notify_control = tp_notify_control,
    .notify_status = tp_notify_status,
    .notify_sync = tp_notify_sync,
    .notify_battery = tp_notify_battery,
    .connected = tp_connected,
    .bonded = tp_bonded,
    .encrypted = tp_encrypted,
    .mtu = tp_mtu,
    .dle_octets = tp_dle,
    .phy_2m = tp_phy,
    .set_audio_link_params = tp_set_audio_link_params,
    .set_pairing_mode = tp_set_pairing_mode,
    .set_device_name = tp_set_device_name,
    .clear_bonds = tp_clear_bonds,
};

const op2_transport_t *ble_transport(void)
{
    return &s_transport;
}

int ble_init(const char *device_name)
{
    if (device_name && *device_name) {
        snprintf(s_name, sizeof(s_name), "%s", device_name);
    }
#ifdef OP2_MOCK_CONSOLE_USB
    usb_serial_jtag_driver_config_t cfg = USB_SERIAL_JTAG_DRIVER_CONFIG_DEFAULT();
    cfg.rx_buffer_size = 2048;
    cfg.tx_buffer_size = 2048;
    if (usb_serial_jtag_driver_install(&cfg) == ESP_OK) {
        usb_serial_jtag_vfs_use_driver();
        s_console_ok = true;
    } else {
        ESP_LOGW(TAG, "usb serial jtag driver install failed; console injection disabled");
    }
#else
    int flags = fcntl(0, F_GETFL, 0);
    if (flags >= 0 && fcntl(0, F_SETFL, flags | O_NONBLOCK) == 0) {
        s_console_ok = true;
    }
#endif
    ESP_LOGW(TAG, "BLE mock active: there is no radio in this build. "
                  "Nothing is advertised, paired or transmitted; notifications "
                  "are printed and inbound envelopes come from the console.");
    return 0;
}

void ble_set_core(op2_core_t *core)
{
    s_core = core;
}

bool ble_is_mock(void)
{
    return true;
}

/* ---------------- console injection ---------------- */

#define OP2_MOCK_LINE_MAX 1024

static char s_line[OP2_MOCK_LINE_MAX];
static size_t s_len = 0;

static void handle_line(char *line)
{
    while (*line == ' ') {
        line++;
    }
    if (!*line || *line == '#') {
        return;
    }
    uint32_t now = platform_now_ms();

    if (strcmp(line, "help") == 0) {
        ESP_LOGI(TAG, "commands: link up|down, bond on|off, enc on|off, "
                      "mtu <n>, phy 2m|1m, dle <n>, pairing on|off, "
                      "control <json>, provision <json>, token <64 hex>, "
                      "tts <hex>, sync <hex>");
        return;
    }
    if (strcmp(line, "link up") == 0) {
        s_connected = true;
        s_bonded = true;
        s_encrypted = true;
        push_link();
        return;
    }
    if (strcmp(line, "link down") == 0) {
        s_connected = false;
        push_link();
        return;
    }
    if (strcmp(line, "bond on") == 0) { s_bonded = true; push_link(); return; }
    if (strcmp(line, "bond off") == 0) { s_bonded = false; push_link(); return; }
    if (strcmp(line, "enc on") == 0) { s_encrypted = true; push_link(); return; }
    if (strcmp(line, "enc off") == 0) { s_encrypted = false; push_link(); return; }
    if (strcmp(line, "phy 2m") == 0) { s_phy_2m = true; push_link(); return; }
    if (strcmp(line, "phy 1m") == 0) { s_phy_2m = false; push_link(); return; }
    if (strncmp(line, "mtu ", 4) == 0) {
        s_mtu = (uint16_t)atoi(line + 4);
        push_link();
        return;
    }
    if (strncmp(line, "dle ", 4) == 0) {
        s_dle = (uint16_t)atoi(line + 4);
        push_link();
        return;
    }
    if (strcmp(line, "pairing on") == 0) {
        tp_set_pairing_mode(NULL, true);
        return;
    }
    if (strcmp(line, "pairing off") == 0) {
        tp_set_pairing_mode(NULL, false);
        return;
    }
    if (!s_core) {
        ESP_LOGW(TAG, "no core attached");
        return;
    }
    if (strncmp(line, "control ", 8) == 0) {
        op2_core_on_control(s_core, line + 8, strlen(line + 8), now);
        return;
    }
    if (strncmp(line, "provision ", 10) == 0) {
        op2_core_on_provision(s_core, line + 10, strlen(line + 10), now);
        return;
    }
    if (strncmp(line, "token ", 6) == 0) {
        uint8_t tok[OP2_TOKEN_BYTES];
        if (!op2_hex_decode(line + 6, tok, sizeof(tok))) {
            ESP_LOGW(TAG, "token must be exactly %d hex bytes", OP2_TOKEN_BYTES);
            return;
        }
        op2_core_on_token(s_core, tok, sizeof(tok), now);
        return;
    }
    if (strncmp(line, "tts ", 4) == 0 || strncmp(line, "sync ", 5) == 0) {
        bool is_tts = (line[0] == 't');
        const char *hex = line + (is_tts ? 4 : 5);
        size_t hexlen = strlen(hex);
        if (hexlen == 0 || (hexlen % 2) != 0 || (hexlen / 2) > 512) {
            ESP_LOGW(TAG, "hex payload must be even and <= 512 bytes");
            return;
        }
        uint8_t buf[512];
        if (!op2_hex_decode(hex, buf, hexlen / 2)) {
            ESP_LOGW(TAG, "bad hex payload");
            return;
        }
        if (is_tts) {
            op2_core_on_tts(s_core, buf, hexlen / 2, now);
        } else {
            op2_core_on_sync(s_core, buf, hexlen / 2, now);
        }
        return;
    }
    ESP_LOGW(TAG, "unknown command: %s", line);
}

void ble_poll(uint32_t now_ms)
{
    (void)now_ms;
    if (!s_console_ok) {
        return;
    }
    uint8_t buf[128];
#ifdef OP2_MOCK_CONSOLE_USB
    int n = usb_serial_jtag_read_bytes(buf, sizeof(buf), 0);
#else
    int n = (int)read(0, buf, sizeof(buf));
#endif
    if (n <= 0) {
        return;
    }
    for (int i = 0; i < n; i++) {
        char c = (char)buf[i];
        if (c == '\n' || c == '\r') {
            s_line[s_len] = 0;
            if (s_len > 0) {
                handle_line(s_line);
            }
            s_len = 0;
        } else if (s_len + 1 < sizeof(s_line)) {
            s_line[s_len++] = c;
        }
    }
}

#endif /* CONFIG_OPENPIN_BLE_MOCK */
