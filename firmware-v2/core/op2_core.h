/* open-pin v2 transport-abstracted runtime core.
 *
 * Everything that is protocol, framing, state or privacy logic lives here and
 * talks to the outside world through three small interfaces:
 *
 *   op2_transport_t  BleTransport: notify audio / control / status / sync /
 *                    battery, plus link and bond state (spec-v2 section 8).
 *   op2_audio_if_t   mic + speaker (I2S on target, synthetic on host).
 *   op2_led_if_t     privacy LED with readback verification.
 *
 * The core enforces the privacy invariant (LED solid whenever the mic
 * captures; capture aborts on an LED fault) and the bonding gate, so both are
 * testable without a radio.
 *
 * Pure C (cJSON only) -> host-unit-testable.
 */
#ifndef OPENPIN_V2_CORE_H
#define OPENPIN_V2_CORE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "op2_battery.h"
#include "op2_bond.h"
#include "op2_frame.h"
#include "op2_json.h"
#include "op2_link.h"
#include "op2_sm.h"
#include "op2_status.h"
#include "op2_sync.h"

#define OP2_STATUS_PERIOD_MS      30000u
#define OP2_SYNC_MAX_FRAMES       8u     /* also SyncConsumer.WINDOW_FRAMES */
#define OP2_AUDIO_READ_TIMEOUT_MS 12u
#define OP2_WATCHDOG_MS           120000u
/* A tts_start that is followed by no audio is a failed pipeline, not a slow
 * one: the device reports it and returns to idle instead of waiting for the
 * state watchdog (review item M4). */
#define OP2_TTS_START_TIMEOUT_MS  5000u

/* ---------------- BleTransport ---------------- */

typedef struct op2_transport {
    void *ctx;
    int  (*notify_audio)(void *ctx, const uint8_t *data, size_t len);   /* AA01 */
    int  (*notify_control)(void *ctx, const char *json, size_t len);    /* AA02 */
    int  (*notify_status)(void *ctx, const uint8_t *data, size_t len);  /* AA04 */
    int  (*notify_sync)(void *ctx, const uint8_t *data, size_t len);    /* AA05 */
    int  (*notify_battery)(void *ctx, uint8_t pct);                     /* BAS */
    bool (*connected)(void *ctx);
    bool (*bonded)(void *ctx);
    bool (*encrypted)(void *ctx);
    uint16_t (*mtu)(void *ctx);
    uint16_t (*dle_octets)(void *ctx);
    bool (*phy_2m)(void *ctx);
    void (*set_audio_link_params)(void *ctx, bool audio_active);
    void (*set_pairing_mode)(void *ctx, bool on);
    void (*set_device_name)(void *ctx, const char *name);
    void (*clear_bonds)(void *ctx);
} op2_transport_t;

/* ---------------- audio / LED / speech / random ---------------- */

typedef struct op2_audio_if {
    void *ctx;
    int  (*start_capture)(void *ctx);
    int  (*read)(void *ctx, uint8_t *pcm, size_t len, uint32_t timeout_ms);
    void (*stop_capture)(void *ctx);
    int  (*start_playback)(void *ctx);
    int  (*write)(void *ctx, const uint8_t *pcm, size_t len);
    void (*stop_playback)(void *ctx);
} op2_audio_if_t;

typedef enum {
    OP2_LED_OFF = 0,
    OP2_LED_SOLID,     /* capturing (mandatory) */
    OP2_LED_SLOW,      /* 1 Hz */
    OP2_LED_DOUBLE,    /* confirm_wait */
    OP2_LED_FAST,      /* 4 Hz, error / buffer full */
    OP2_LED_TRIPLE     /* identify */
} op2_led_pattern_t;

typedef struct op2_led_if {
    void *ctx;
    /* Drive the LED solid and verify the readback. false = LED fault. */
    bool (*set_solid)(void *ctx);
    /* Re-verify that the LED is still solid (called for every chunk). */
    bool (*verify_solid)(void *ctx);
    void (*set_pattern)(void *ctx, op2_led_pattern_t p);
} op2_led_if_t;

/* Spoken notices. Confirmation prompts and answers are sent from the phone
 * over AA03; these short local notices sit behind a hook so the state machine
 * does not change when recorded assets are added at the bench stage. */
typedef enum {
    OP2_PROMPT_LOW_BATTERY = 0,
    OP2_PROMPT_ERROR,
    OP2_PROMPT_NO_LINK,
    OP2_PROMPT_BUFFER_FULL,
    OP2_PROMPT_CONFIRM,
    OP2_PROMPT_BUSY
} op2_prompt_t;

typedef struct op2_speech {
    void *ctx;
    void (*say)(void *ctx, op2_prompt_t prompt);
} op2_speech_t;

typedef struct op2_random {
    void *ctx;
    void (*bytes)(void *ctx, uint8_t *out, size_t n);
} op2_random_t;

/* Non-volatile store for the app token, the device name and factory reset. */
typedef struct op2_store {
    void *ctx;
    int (*save_token)(void *ctx, const uint8_t *token, size_t len);
    int (*save_name)(void *ctx, const char *name);
    int (*factory_reset)(void *ctx);
} op2_store_t;

/* ---------------- core ---------------- */

typedef struct op2_core {
    const op2_transport_t *tp;
    const op2_audio_if_t  *audio;
    const op2_led_if_t    *led;
    const op2_speech_t    *speech;
    const op2_offline_t   *offline;
    const op2_store_t     *store;
    op2_random_t           rnd;

    op2_bond_t        bond;
    op2_sm_t          sm;
    op2_link_params_t link;
    op2_degrade_reason_t degrade;
    op2_bat_state_t   bat;
    op2_seq_t         tx_seq;
    op2_seq_t         rx_seq;

    /* capture */
    bool     capturing;
    bool     capture_offline;
    bool     offline_session_open;
    bool     offline_full_pending;  /* ring refused a chunk mid-session */
    /* True once audio_start actually reached the phone. Review item M3: the
     * session is closed with audio_end whenever the phone was told it exists,
     * even if the link dropped in the meantime — never a dangling session. */
    bool     audio_start_sent;
    uint8_t  sid[OP2_SYNC_SID_BYTES];
    char     sid_str[OP2_ID_LEN];
    uint32_t chunks;
    uint32_t flash_chunks;
    uint32_t capture_start_ms;
    uint8_t  pending_pcm[OP2_PCM_BYTES];
    uint16_t pending_seq;
    uint16_t pending_flags;
    bool     pending_valid;

    /* playback */
    bool     playing;
    char     playback_id[OP2_ID_LEN];
    uint32_t tts_bytes;
    uint32_t tts_start_ms;      /* when the speaker was opened */
    uint32_t tts_last_ms;       /* last downlink frame accepted */

    /* auth */
    bool     authed;
    bool     auth_pending;

    /* link */
    bool     link_usable;

    /* status */
    op2_status_t status;
    uint8_t  status_buf[OP2_STATUS_BYTES];
    bool     status_valid;
    uint32_t status_sent_ms;
    uint8_t  last_battery_pct;
    bool     battery_notified;

    /* telemetry */
    uint32_t stat_notify_fail;
    uint32_t stat_offline_chunks;
    uint32_t stat_dropped_chunks;
    uint32_t stat_ctrl_oversize;   /* envelopes that did not fit one notify */

    int      battery_mv;
    bool     charging;
    uint8_t  fw_major;
    uint8_t  fw_minor;
    uint32_t boot_ms;
    uint8_t  action_depth;
    char     board[OP2_SHORT_LEN];
    char     fw_str[OP2_SHORT_LEN];
} op2_core_t;

void op2_core_init(op2_core_t *c, const op2_transport_t *tp, const op2_audio_if_t *audio,
                   const op2_led_if_t *led, const op2_speech_t *speech,
                   const op2_offline_t *offline, const op2_store_t *store,
                   op2_random_t rnd, const char *device_name, const char *board,
                   uint8_t fw_major, uint8_t fw_minor, uint8_t fw_patch,
                   uint32_t now_ms);

/* Feed a state-machine event (button, fault, link, ...) and run the actions. */
void op2_core_event(op2_core_t *c, op2_sm_event_t ev, uint32_t now_ms);

/* One capture step: read a chunk, frame it, notify or route it offline. */
void op2_core_poll(op2_core_t *c, uint32_t now_ms);

/* Housekeeping: timeouts, pairing window, watchdog, status notify. */
void op2_core_tick(op2_core_t *c, uint32_t now_ms);

/* Inbound from the transport. */
void op2_core_on_link(op2_core_t *c, bool connected, bool bonded, bool encrypted,
                      uint32_t now_ms);
void op2_core_on_control(op2_core_t *c, const char *json, size_t len, uint32_t now_ms);
void op2_core_on_tts(op2_core_t *c, const uint8_t *data, size_t len, uint32_t now_ms);
void op2_core_on_sync(op2_core_t *c, const uint8_t *data, size_t len, uint32_t now_ms);
void op2_core_on_token(op2_core_t *c, const uint8_t *token, size_t len, uint32_t now_ms);
void op2_core_on_provision(op2_core_t *c, const char *json, size_t len, uint32_t now_ms);

/* Link parameters reported by the transport; re-evaluates the degrade rule. */
void op2_core_set_link_params(op2_core_t *c, uint16_t mtu, uint16_t dle_octets,
                              bool phy_2m, uint32_t now_ms);

void op2_core_set_battery(op2_core_t *c, int mv, bool charging, uint32_t now_ms);

/* Button-gated pairing window and factory reset. */
void op2_core_enter_pairing(op2_core_t *c, uint32_t now_ms);
void op2_core_factory_reset(op2_core_t *c, uint32_t now_ms);

/* True when the transport link is usable for custom characteristics. */
bool op2_core_access_allowed(const op2_core_t *c);

/* Latest packed 16-byte status struct (served by AA04 reads). */
const uint8_t *op2_core_status_bytes(const op2_core_t *c);

#endif /* OPENPIN_V2_CORE_H */
