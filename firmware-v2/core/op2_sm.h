/* open-pin v2 device state machine (spec-v2 sections 2.3 / 3.5 / 5.1).
 *
 * States map 1:1 onto the status struct `state` field:
 *   0 idle, 1 capturing, 2 waiting, 3 playing, 4 confirm_wait, 5 syncing,
 *   6 error.
 *
 * Invariants enforced here (not in the transport):
 *   - capture requires the privacy LED to be healthy (led_ok);
 *   - an aborted capture ALWAYS produces an audio_end(reason=error) action,
 *     never a silent stop;
 *   - no dead button: every state reacts to a short press, and a long press
 *     cancels whatever is in flight;
 *   - no dead state: a pipeline failure, an empty TTS stream and the state
 *     watchdog all return the device to idle after reporting the error;
 *   - capture is never silently lost: when the link drops or degrades the
 *     capture continues on the offline path when the buffer can take it.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_SM_H
#define OPENPIN_V2_SM_H

#include <stdbool.h>
#include <stdint.h>

#include "op2_status.h"

typedef enum {
    OP2_SM_IDLE = 0,
    OP2_SM_CAPTURING,
    OP2_SM_WAITING,
    OP2_SM_PLAYING,
    OP2_SM_CONFIRM_WAIT,
    OP2_SM_SYNCING,
    OP2_SM_ERROR
} op2_sm_state_t;

typedef enum {
    OP2_EV_BTN_SHORT = 0,
    OP2_EV_BTN_LONG,
    OP2_EV_LINK_UP,
    OP2_EV_LINK_DOWN,
    OP2_EV_SESSION_TIMEOUT,
    OP2_EV_TTS_START,
    OP2_EV_TTS_CONFIRM_PROMPT,   /* tts_start with reason=confirm_prompt */
    OP2_EV_TTS_END,
    OP2_EV_PLAYBACK_STOP,
    OP2_EV_PIPELINE_FAIL,        /* backend/TTS failure reported by the phone */
    OP2_EV_CONFIRM_REQUEST,
    OP2_EV_CONFIRM_TIMEOUT,
    OP2_EV_SYNC_START,
    OP2_EV_SYNC_DONE,
    OP2_EV_MIC_FAULT,
    OP2_EV_LED_FAULT,
    OP2_EV_BATTERY_WARN,
    OP2_EV_BATTERY_REFUSE,
    OP2_EV_BATTERY_OK,
    OP2_EV_BUFFER_FULL,
    OP2_EV_LINK_DEGRADED,
    OP2_EV_LINK_RESTORED,
    OP2_EV_IDENTIFY,
    OP2_EV_RECOVERED,
    OP2_EV_WATCHDOG,
    OP2_EV_STORAGE_FAULT
} op2_sm_event_t;

typedef enum {
    OP2_ACT_NONE = 0,
    OP2_ACT_START_CAPTURE,
    OP2_ACT_STOP_CAPTURE,
    OP2_ACT_ABORT_CAPTURE,
    OP2_ACT_SEND_AUDIO_END_BUTTON,
    OP2_ACT_SEND_AUDIO_END_TIMEOUT,
    OP2_ACT_SEND_AUDIO_END_ERROR,
    OP2_ACT_LED_SOLID,
    OP2_ACT_LED_SLOW,
    OP2_ACT_LED_DOUBLE,
    OP2_ACT_LED_FAST,
    OP2_ACT_LED_TRIPLE,
    OP2_ACT_LED_OFF,
    OP2_ACT_SEND_CONFIRM_ACCEPT,
    OP2_ACT_SEND_CONFIRM_CANCEL,
    OP2_ACT_START_PLAYBACK,
    OP2_ACT_STOP_PLAYBACK,
    OP2_ACT_START_SYNC,
    OP2_ACT_STOP_SYNC,
    OP2_ACT_SEND_LINK_DEGRADED,
    OP2_ACT_SEND_BUFFER_FULL,
    OP2_ACT_SEND_ERROR,
    OP2_ACT_SEND_PIPELINE_FAIL,
    OP2_ACT_SPOKEN_LOW_BAT,
    OP2_ACT_SPOKEN_ERROR,
    OP2_ACT_SPOKEN_NO_LINK,
    OP2_ACT_SPOKEN_BUFFER_FULL,
    OP2_ACT_SPOKEN_CONFIRM_PROMPT,
    OP2_ACT_SPOKEN_BUSY,
    OP2_ACT_CANCEL_SESSION,
    OP2_ACT_WATCHDOG_RESET
} op2_sm_action_t;

#define OP2_SM_MAX_ACTIONS 8

typedef struct {
    op2_sm_state_t state;
    bool     link_up;        /* usable link: connected + bonded + encrypted */
    bool     degraded;       /* link cannot carry live audio */
    bool     battery_ok;     /* above the refuse threshold */
    bool     led_ok;         /* privacy LED healthy */
    bool     buffer_ok;      /* offline buffer can take a new session */
    bool     buffer_full_reported;
    bool     confirm_prompt_playing; /* TTS confirm prompt playing in confirm_wait */
    uint32_t max_session_ms;
    uint32_t confirm_timeout_ms;
    uint32_t watchdog_ms;
    uint32_t capture_start_ms;
    uint32_t confirm_start_ms;
    uint32_t state_enter_ms;
    char     command_id[40];
    /* outputs, valid after op2_sm_handle() */
    op2_sm_action_t actions[OP2_SM_MAX_ACTIONS];
    int      n_actions;
    const char *capture_mode;      /* "dictation" | "command" */
    const char *capture_trigger;   /* "button_short" | "button_long" */
    const char *audio_end_reason;  /* "button" | "timeout" | "error" */
    bool     capture_offline;      /* capture is routed to the offline path */
} op2_sm_t;

void op2_sm_init(op2_sm_t *sm, uint32_t max_session_ms, uint32_t confirm_timeout_ms,
                 uint32_t watchdog_ms);
void op2_sm_handle(op2_sm_t *sm, op2_sm_event_t ev, uint32_t now_ms);
op2_state_t op2_sm_status_state(const op2_sm_t *sm);
bool op2_sm_is_capturing(const op2_sm_t *sm);
const char *op2_sm_state_name(op2_sm_state_t s);
/* True when the state has outlived the watchdog budget. */
bool op2_sm_watchdog_expired(const op2_sm_t *sm, uint32_t now_ms);

#endif /* OPENPIN_V2_SM_H */
