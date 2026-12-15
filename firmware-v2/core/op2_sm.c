/* open-pin v2 device state machine. Pure C. */
#include "op2_sm.h"

#include <string.h>

static void emit(op2_sm_t *sm, op2_sm_action_t a)
{
    if (sm->n_actions < OP2_SM_MAX_ACTIONS) {
        sm->actions[sm->n_actions++] = a;
    }
}

static void enter(op2_sm_t *sm, op2_sm_state_t s, uint32_t now_ms)
{
    sm->state = s;
    sm->state_enter_ms = now_ms;
    if (s != OP2_SM_CONFIRM_WAIT) {
        sm->confirm_prompt_playing = false;
    }
}

/* A TTS confirm prompt may be playing while the device waits for the button.
 * Anything that leaves confirm_wait must stop the speaker first. */
static void stop_prompt(op2_sm_t *sm)
{
    if (sm->confirm_prompt_playing) {
        sm->confirm_prompt_playing = false;
        emit(sm, OP2_ACT_STOP_PLAYBACK);
    }
}

void op2_sm_init(op2_sm_t *sm, uint32_t max_session_ms, uint32_t confirm_timeout_ms,
                 uint32_t watchdog_ms)
{
    if (!sm) {
        return;
    }
    memset(sm, 0, sizeof(*sm));
    sm->state = OP2_SM_IDLE;
    sm->battery_ok = true;
    sm->led_ok = true;
    sm->buffer_ok = true;
    sm->max_session_ms = max_session_ms;
    sm->confirm_timeout_ms = confirm_timeout_ms;
    sm->watchdog_ms = watchdog_ms;
}

op2_state_t op2_sm_status_state(const op2_sm_t *sm)
{
    if (!sm) {
        return OP2_STATE_ERROR;
    }
    switch (sm->state) {
    case OP2_SM_IDLE:          return OP2_STATE_IDLE;
    case OP2_SM_CAPTURING:     return OP2_STATE_CAPTURING;
    case OP2_SM_WAITING:       return OP2_STATE_WAITING;
    case OP2_SM_PLAYING:       return OP2_STATE_PLAYING;
    case OP2_SM_CONFIRM_WAIT:  return OP2_STATE_CONFIRM_WAIT;
    case OP2_SM_SYNCING:       return OP2_STATE_SYNCING;
    case OP2_SM_ERROR:
    default:                   return OP2_STATE_ERROR;
    }
}

bool op2_sm_is_capturing(const op2_sm_t *sm)
{
    return sm && sm->state == OP2_SM_CAPTURING;
}

const char *op2_sm_state_name(op2_sm_state_t s)
{
    op2_sm_t tmp;
    memset(&tmp, 0, sizeof(tmp));
    tmp.state = s;
    return op2_state_name(op2_sm_status_state(&tmp));
}

bool op2_sm_watchdog_expired(const op2_sm_t *sm, uint32_t now_ms)
{
    if (!sm || sm->watchdog_ms == 0 || sm->state == OP2_SM_IDLE ||
        sm->state == OP2_SM_ERROR) {
        return false;
    }
    return (uint32_t)(now_ms - sm->state_enter_ms) > sm->watchdog_ms;
}

static void enter_error(op2_sm_t *sm, uint32_t now_ms)
{
    enter(sm, OP2_SM_ERROR, now_ms);
    emit(sm, OP2_ACT_LED_FAST);
}

/* Abort an in-flight capture. Always paired with audio_end(reason=error) so
 * the phone never sees a session that just stops. The caller enters ERROR. */
static void abort_capture(op2_sm_t *sm)
{
    if (!op2_sm_is_capturing(sm)) {
        return;
    }
    emit(sm, OP2_ACT_ABORT_CAPTURE);
    emit(sm, OP2_ACT_SEND_AUDIO_END_ERROR);
    sm->audio_end_reason = "error";
}

/* Guards for starting a new capture (privacy invariant + battery + storage). */
static bool capture_allowed(op2_sm_t *sm, uint32_t now_ms, bool *offline)
{
    *offline = false;
    if (!sm->led_ok) {
        /* privacy invariant: never capture with a faulted LED */
        enter_error(sm, now_ms);
        emit(sm, OP2_ACT_SPOKEN_ERROR);
        return false;
    }
    if (!sm->battery_ok) {
        enter_error(sm, now_ms);
        emit(sm, OP2_ACT_SPOKEN_ERROR);
        return false;
    }
    bool live = sm->link_up && !sm->degraded;
    if (live) {
        return true;
    }
    if (sm->buffer_ok) {
        *offline = true;   /* record to flash, sync later */
        return true;
    }
    enter_error(sm, now_ms);
    if (!sm->buffer_full_reported) {
        sm->buffer_full_reported = true;
        emit(sm, OP2_ACT_SEND_BUFFER_FULL);
        emit(sm, OP2_ACT_SPOKEN_BUFFER_FULL);
    } else if (!sm->link_up) {
        emit(sm, OP2_ACT_SPOKEN_NO_LINK);
    } else {
        emit(sm, OP2_ACT_SPOKEN_ERROR);
    }
    return false;
}

static void start_capture(op2_sm_t *sm, bool command, uint32_t now_ms)
{
    bool offline = false;
    if (!capture_allowed(sm, now_ms, &offline)) {
        return;
    }
    enter(sm, OP2_SM_CAPTURING, now_ms);
    sm->capture_mode = command ? "command" : "dictation";
    sm->capture_trigger = command ? "button_long" : "button_short";
    sm->capture_start_ms = now_ms;
    sm->capture_offline = offline;
    emit(sm, OP2_ACT_LED_SOLID);      /* must precede START_CAPTURE */
    emit(sm, OP2_ACT_START_CAPTURE);
}

static void end_capture(op2_sm_t *sm, bool timeout, uint32_t now_ms)
{
    /* An offline session has no phone pipeline to wait for. */
    enter(sm, sm->capture_offline ? OP2_SM_IDLE : OP2_SM_WAITING, now_ms);
    sm->audio_end_reason = timeout ? "timeout" : "button";
    emit(sm, OP2_ACT_STOP_CAPTURE);
    emit(sm, timeout ? OP2_ACT_SEND_AUDIO_END_TIMEOUT : OP2_ACT_SEND_AUDIO_END_BUTTON);
    emit(sm, sm->capture_offline ? OP2_ACT_LED_OFF : OP2_ACT_LED_SLOW);
}

static void try_recover(op2_sm_t *sm, uint32_t now_ms)
{
    if (sm->state == OP2_SM_ERROR && sm->battery_ok && sm->led_ok) {
        enter(sm, OP2_SM_IDLE, now_ms);
        emit(sm, OP2_ACT_LED_OFF);
    }
}

static void cancel_activity(op2_sm_t *sm, uint32_t now_ms)
{
    switch (sm->state) {
    case OP2_SM_WAITING:
        emit(sm, OP2_ACT_CANCEL_SESSION);
        break;
    case OP2_SM_PLAYING:
        emit(sm, OP2_ACT_STOP_PLAYBACK);
        emit(sm, OP2_ACT_CANCEL_SESSION);
        break;
    case OP2_SM_SYNCING:
        emit(sm, OP2_ACT_STOP_SYNC);
        emit(sm, OP2_ACT_CANCEL_SESSION);
        break;
    case OP2_SM_CONFIRM_WAIT:
        stop_prompt(sm);
        emit(sm, OP2_ACT_SEND_CONFIRM_CANCEL);
        emit(sm, OP2_ACT_CANCEL_SESSION);
        break;
    default:
        break;
    }
    enter(sm, OP2_SM_IDLE, now_ms);
    emit(sm, OP2_ACT_LED_OFF);
}

void op2_sm_handle(op2_sm_t *sm, op2_sm_event_t ev, uint32_t now_ms)
{
    if (!sm) {
        return;
    }
    sm->n_actions = 0;
    sm->audio_end_reason = NULL;

    switch (ev) {
    case OP2_EV_BTN_SHORT:
        switch (sm->state) {
        case OP2_SM_IDLE:
            start_capture(sm, false, now_ms);
            break;
        case OP2_SM_CAPTURING:
            end_capture(sm, false, now_ms);
            break;
        case OP2_SM_CONFIRM_WAIT:
            stop_prompt(sm);
            enter(sm, OP2_SM_WAITING, now_ms);
            emit(sm, OP2_ACT_SEND_CONFIRM_ACCEPT);
            emit(sm, OP2_ACT_LED_SLOW);
            break;
        case OP2_SM_ERROR:
            try_recover(sm, now_ms);
            break;
        case OP2_SM_WAITING:
        case OP2_SM_PLAYING:
        case OP2_SM_SYNCING:
        default:
            /* no dead button: the user always gets feedback */
            emit(sm, OP2_ACT_SPOKEN_BUSY);
            break;
        }
        break;

    case OP2_EV_BTN_LONG:
        switch (sm->state) {
        case OP2_SM_IDLE:
            start_capture(sm, true, now_ms);
            break;
        case OP2_SM_CAPTURING:
            end_capture(sm, false, now_ms);
            break;
        case OP2_SM_CONFIRM_WAIT:
            stop_prompt(sm);
            enter(sm, OP2_SM_WAITING, now_ms);
            emit(sm, OP2_ACT_SEND_CONFIRM_CANCEL);
            emit(sm, OP2_ACT_LED_SLOW);
            break;
        case OP2_SM_ERROR:
            try_recover(sm, now_ms);
            break;
        case OP2_SM_WAITING:
        case OP2_SM_PLAYING:
        case OP2_SM_SYNCING:
        default:
            cancel_activity(sm, now_ms);
            break;
        }
        break;

    case OP2_EV_LINK_UP:
        sm->link_up = true;
        try_recover(sm, now_ms);
        break;

    case OP2_EV_LINK_DOWN:
        sm->link_up = false;
        if (sm->state == OP2_SM_WAITING || sm->state == OP2_SM_SYNCING) {
            cancel_activity(sm, now_ms);
            break;
        }
        if (op2_sm_is_capturing(sm)) {
            if (sm->buffer_ok) {
                sm->capture_offline = true;   /* keep recording, sync later */
            } else {
                abort_capture(sm);
                enter_error(sm, now_ms);
                emit(sm, OP2_ACT_SPOKEN_NO_LINK);
                break;
            }
        }
        if (sm->state == OP2_SM_PLAYING) {
            emit(sm, OP2_ACT_STOP_PLAYBACK);
            enter_error(sm, now_ms);
        } else if (sm->state == OP2_SM_CONFIRM_WAIT) {
            stop_prompt(sm);
            emit(sm, OP2_ACT_SEND_CONFIRM_CANCEL);
            enter_error(sm, now_ms);
        }
        break;

    case OP2_EV_SESSION_TIMEOUT:
        if (op2_sm_is_capturing(sm)) {
            end_capture(sm, true, now_ms);
        }
        break;

    case OP2_EV_TTS_START:
        if (sm->state == OP2_SM_WAITING || (sm->state == OP2_SM_IDLE && sm->battery_ok)) {
            enter(sm, OP2_SM_PLAYING, now_ms);
            emit(sm, OP2_ACT_START_PLAYBACK);
            emit(sm, OP2_ACT_LED_SLOW);   /* never solid while playing */
        } else {
            emit(sm, OP2_ACT_SEND_ERROR);
        }
        break;

    /* The spoken confirm prompt (review item M2): accepted in confirm_wait,
     * played on the speaker, and the accept / cancel / timeout semantics are
     * untouched — the device stays in confirm_wait while the prompt plays. */
    case OP2_EV_TTS_CONFIRM_PROMPT:
        if (sm->state == OP2_SM_CONFIRM_WAIT && !sm->confirm_prompt_playing) {
            sm->confirm_prompt_playing = true;
            emit(sm, OP2_ACT_START_PLAYBACK);
        } else {
            emit(sm, OP2_ACT_SEND_ERROR);
        }
        break;

    case OP2_EV_TTS_END:
    case OP2_EV_PLAYBACK_STOP:
        if (sm->state == OP2_SM_WAITING) {
            enter(sm, OP2_SM_IDLE, now_ms);
            emit(sm, OP2_ACT_LED_OFF);
        } else if (sm->state == OP2_SM_PLAYING) {
            enter(sm, OP2_SM_IDLE, now_ms);
            emit(sm, OP2_ACT_STOP_PLAYBACK);
            emit(sm, OP2_ACT_LED_OFF);
        } else if (sm->state == OP2_SM_CONFIRM_WAIT) {
            stop_prompt(sm);   /* still waiting for the button */
        }
        break;

    /* Review item M4: a backend or TTS failure must never leave the device in
     * a state where the button does nothing. Report it and go idle. */
    case OP2_EV_PIPELINE_FAIL:
        if (sm->state == OP2_SM_PLAYING) {
            emit(sm, OP2_ACT_STOP_PLAYBACK);
        }
        stop_prompt(sm);
        abort_capture(sm);
        emit(sm, OP2_ACT_SEND_PIPELINE_FAIL);
        enter(sm, OP2_SM_IDLE, now_ms);
        emit(sm, OP2_ACT_LED_OFF);
        break;

    case OP2_EV_CONFIRM_REQUEST:
        if (sm->state == OP2_SM_WAITING) {
            enter(sm, OP2_SM_CONFIRM_WAIT, now_ms);
            sm->confirm_start_ms = now_ms;
            emit(sm, OP2_ACT_LED_DOUBLE);
            emit(sm, OP2_ACT_SPOKEN_CONFIRM_PROMPT);
        } else {
            emit(sm, OP2_ACT_SEND_ERROR);
        }
        break;

    case OP2_EV_CONFIRM_TIMEOUT:
        if (sm->state == OP2_SM_CONFIRM_WAIT) {
            stop_prompt(sm);
            enter(sm, OP2_SM_WAITING, now_ms);
            emit(sm, OP2_ACT_SEND_CONFIRM_CANCEL);
            emit(sm, OP2_ACT_LED_SLOW);
        }
        break;

    case OP2_EV_SYNC_START:
        if (sm->state == OP2_SM_IDLE || sm->state == OP2_SM_WAITING) {
            enter(sm, OP2_SM_SYNCING, now_ms);
            emit(sm, OP2_ACT_START_SYNC);
            emit(sm, OP2_ACT_LED_SLOW);
        } else {
            emit(sm, OP2_ACT_SEND_ERROR);
        }
        break;

    case OP2_EV_SYNC_DONE:
        if (sm->state == OP2_SM_SYNCING) {
            enter(sm, OP2_SM_IDLE, now_ms);
            emit(sm, OP2_ACT_STOP_SYNC);
            emit(sm, OP2_ACT_LED_OFF);
        }
        break;

    case OP2_EV_STORAGE_FAULT:
    case OP2_EV_MIC_FAULT:
    case OP2_EV_LED_FAULT:
        if (ev == OP2_EV_LED_FAULT) {
            sm->led_ok = false;
        }
        if (sm->state == OP2_SM_PLAYING) {
            emit(sm, OP2_ACT_STOP_PLAYBACK);
        }
        stop_prompt(sm);
        abort_capture(sm);
        enter_error(sm, now_ms);
        emit(sm, OP2_ACT_SPOKEN_ERROR);
        break;

    case OP2_EV_BATTERY_WARN:
        emit(sm, OP2_ACT_SPOKEN_LOW_BAT);
        break;

    case OP2_EV_BATTERY_REFUSE:
        sm->battery_ok = false;
        if (sm->state == OP2_SM_PLAYING) emit(sm, OP2_ACT_STOP_PLAYBACK);
        stop_prompt(sm);
        abort_capture(sm);
        enter_error(sm, now_ms);
        emit(sm, OP2_ACT_SPOKEN_ERROR);
        break;

    case OP2_EV_BATTERY_OK:
        sm->battery_ok = true;
        try_recover(sm, now_ms);
        break;

    case OP2_EV_BUFFER_FULL:
        sm->buffer_ok = false;
        if (op2_sm_is_capturing(sm) && sm->capture_offline) {
            abort_capture(sm);
            enter_error(sm, now_ms);
        }
        if (!sm->buffer_full_reported) {
            sm->buffer_full_reported = true;
            emit(sm, OP2_ACT_SEND_BUFFER_FULL);
            emit(sm, OP2_ACT_SPOKEN_BUFFER_FULL);
            emit(sm, OP2_ACT_LED_FAST);
        }
        break;

    case OP2_EV_LINK_DEGRADED:
        sm->degraded = true;
        emit(sm, OP2_ACT_SEND_LINK_DEGRADED);
        if (op2_sm_is_capturing(sm)) {
            if (sm->buffer_ok) {
                sm->capture_offline = true;
            } else {
                abort_capture(sm);
                enter_error(sm, now_ms);
            }
        }
        break;

    case OP2_EV_LINK_RESTORED:
        sm->degraded = false;
        break;

    case OP2_EV_IDENTIFY:
        emit(sm, OP2_ACT_LED_TRIPLE);
        break;

    case OP2_EV_RECOVERED:
        sm->led_ok = true;
        try_recover(sm, now_ms);
        break;

    case OP2_EV_WATCHDOG:
        /* Review item M4: the watchdog reports the error and returns the
         * device to idle, so a stuck pipeline can never leave a dead button. */
        if (op2_sm_watchdog_expired(sm, now_ms)) {
            if (sm->state == OP2_SM_PLAYING) {
                emit(sm, OP2_ACT_STOP_PLAYBACK);
            }
            stop_prompt(sm);
            abort_capture(sm);
            emit(sm, OP2_ACT_WATCHDOG_RESET);
            emit(sm, OP2_ACT_SPOKEN_ERROR);
            enter(sm, OP2_SM_IDLE, now_ms);
            emit(sm, OP2_ACT_LED_OFF);
        }
        break;
    }
}
