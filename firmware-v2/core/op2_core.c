/* open-pin v2 transport-abstracted runtime core. Pure C + cJSON. */
#include "op2_core.h"

#include <stdio.h>
#include <string.h>

#include "cJSON.h"

#define MAX_ACTION_DEPTH 2

/* ---------------- small helpers ---------------- */

static void send_control(op2_core_t *c, char *json)
{
    if (!json) {
        return;
    }
    size_t n = strlen(json);
    /* A control envelope travels in one ATT notification. An envelope that
     * does not fit is counted and dropped rather than truncated into invalid
     * JSON; every envelope this firmware builds is sized to fit. */
    if (n > OP2_CTRL_MAX_BYTES) {
        c->stat_ctrl_oversize++;
        op2_json_free(json);
        return;
    }
    if (c->tp && c->tp->notify_control) {
        c->tp->notify_control(c->tp->ctx, json, n);
    }
    op2_json_free(json);
}

static void send_error(op2_core_t *c, const char *code, const char *message,
                       const char *session_id)
{
    send_control(c, op2_json_error(code, message, session_id));
}

static void say(op2_core_t *c, op2_prompt_t p)
{
    if (c->speech && c->speech->say) {
        c->speech->say(c->speech->ctx, p);
    }
}

static void set_led(op2_core_t *c, op2_led_pattern_t p)
{
    if (c->led && c->led->set_pattern) {
        c->led->set_pattern(c->led->ctx, p);
    }
}

bool op2_core_access_allowed(const op2_core_t *c)
{
    if (!c || !c->tp) {
        return false;
    }
    bool conn = c->tp->connected ? c->tp->connected(c->tp->ctx) : false;
    bool bonded = c->tp->bonded ? c->tp->bonded(c->tp->ctx) : false;
    bool enc = c->tp->encrypted ? c->tp->encrypted(c->tp->ctx) : false;
    return op2_bond_access_allowed(&c->bond, conn, bonded, enc);
}

const uint8_t *op2_core_status_bytes(const op2_core_t *c)
{
    return c ? c->status_buf : NULL;
}

/* ---------------- status ---------------- */

static void status_push(op2_core_t *c, uint32_t now_ms, bool force)
{
    op2_status_t s;
    memset(&s, 0, sizeof(s));
    s.state = (uint8_t)op2_sm_status_state(&c->sm);
    s.battery_mv = (uint16_t)(c->battery_mv > 0 ? c->battery_mv : 0);
    s.battery_pct = (uint8_t)op2_battery_pct_from_mv(c->battery_mv);
    s.buffer_used_pct = (uint8_t)(c->offline && c->offline->used_pct
                                      ? c->offline->used_pct(c->offline->ctx)
                                      : 0);
    if (c->tp && c->tp->bonded && c->tp->bonded(c->tp->ctx)) {
        s.flags |= OP2_SFLAG_BONDED;
    }
    if (c->authed && c->link_usable) {
        s.flags |= OP2_SFLAG_AUTHED;
    }
    if (c->charging) {
        s.flags |= OP2_SFLAG_CHARGING;
    }
    if (c->sm.led_ok) {
        s.flags |= OP2_SFLAG_LED_OK;
    }
    if (c->link.phy_2m) {
        s.flags |= OP2_SFLAG_LINK_2M;
    }
    s.fw_major = c->fw_major;
    s.fw_minor = c->fw_minor;
    s.uptime_s = (uint32_t)(now_ms - c->boot_ms) / 1000u;

    uint8_t buf[OP2_STATUS_BYTES];
    op2_status_pack(&s, buf);

    /* Change detection ignores uptime_s: otherwise the "notify on change"
     * rule would fire every second and drown the 30 s heartbeat. */
    uint8_t now_cmp[OP2_STATUS_BYTES];
    uint8_t prev_cmp[OP2_STATUS_BYTES];
    memcpy(now_cmp, buf, OP2_STATUS_BYTES);
    memcpy(prev_cmp, c->status_buf, OP2_STATUS_BYTES);
    memset(now_cmp + OP2_STATUS_OFF_UPTIME_S, 0, 4);
    memset(prev_cmp + OP2_STATUS_OFF_UPTIME_S, 0, 4);

    bool changed = !c->status_valid ||
                   memcmp(now_cmp, prev_cmp, OP2_STATUS_BYTES) != 0;
    bool periodic = !c->status_valid ||
                    (uint32_t)(now_ms - c->status_sent_ms) >= OP2_STATUS_PERIOD_MS;
    if (!force && !changed && !periodic) {
        return;
    }
    c->status = s;
    memcpy(c->status_buf, buf, OP2_STATUS_BYTES);
    c->status_valid = true;
    c->status_sent_ms = now_ms;

    if (c->tp && op2_core_access_allowed(c)) {
        if (c->tp->notify_status) {
            c->tp->notify_status(c->tp->ctx, buf, OP2_STATUS_BYTES);
        }
        if (c->tp->notify_battery &&
            (!c->battery_notified || c->last_battery_pct != s.battery_pct)) {
            c->tp->notify_battery(c->tp->ctx, s.battery_pct);
            c->last_battery_pct = s.battery_pct;
            c->battery_notified = true;
        }
    }
}

/* ---------------- offline path ---------------- */

static bool offline_ensure_session(op2_core_t *c, uint32_t now_ms)
{
    if (!c->offline || !c->offline->begin) {
        return false;
    }
    if (c->offline_session_open) {
        return true;
    }
    /* After live audio, a flash tail must not overwrite the phone's WAV. */
    uint8_t sid[sizeof(c->sid)];
    memcpy(sid, c->sid, sizeof(sid));
    if (c->pending_seq != 0 && c->audio_start_sent) {
        c->rnd.bytes(c->rnd.ctx, sid, sizeof(sid));
        sid[6] = (sid[6] & 15u) | 64u;
        sid[8] = (sid[8] & 63u) | 128u;
    }
    if (c->offline->begin(c->offline->ctx, sid, now_ms) != OP2_OFFLINE_OK) {
        return false;
    }
    c->offline_session_open = true;
    return true;
}

static bool offline_write(op2_core_t *c, const uint8_t *pcm, size_t len, uint32_t now_ms)
{
    if (!offline_ensure_session(c, now_ms)) {
        return false;
    }
    if (!c->offline->write) {
        return false;
    }
    int rc = c->offline->write(c->offline->ctx, pcm, len);
    if (rc == OP2_OFFLINE_FULL) {
        /* the ring ran out of sectors mid-session: report it as a full buffer
         * so the capture stops with a buffer_full notice instead of silently
         * dropping audio */
        c->offline_full_pending = true;
        return false;
    }
    if (rc != OP2_OFFLINE_OK) {
        return false;
    }
    c->flash_chunks++;
    c->stat_offline_chunks++;
    return true;
}

/* ---------------- capture ---------------- */

static void flush_pending(op2_core_t *c, bool last, uint32_t now_ms)
{
    if (!c->pending_valid) {
        return;
    }
    uint16_t flags = c->pending_flags | (last ? OP2_FLAG_LAST : 0u);
    uint8_t frame[OP2_NOTIFY_BYTES];
    op2_frame_build(frame, c->pending_seq, flags, c->pending_pcm, OP2_PCM_BYTES);
    c->pending_valid = false;

    if (c->capture_offline) {
        if (offline_write(c, c->pending_pcm, OP2_PCM_BYTES, now_ms)) {
            return;
        }
        c->stat_dropped_chunks++;
        op2_seq_add_flags(&c->tx_seq, OP2_FLAG_GAP);
        c->offline_full_pending = false;
        op2_core_event(c, OP2_EV_BUFFER_FULL, now_ms);
        return;
    }

    if (c->authed && c->tp && c->tp->notify_audio &&
        c->tp->notify_audio(c->tp->ctx, frame, sizeof(frame)) == 0) {
        return;
    }

    /* Live path failed. Salvage this chunk on the offline path when the hook
     * can take it, otherwise the state machine aborts with audio_end(error):
     * audio is never silently dropped. */
    c->stat_notify_fail++;
    if (c->offline && c->offline->can_fit && c->offline->can_fit(c->offline->ctx) &&
        offline_write(c, c->pending_pcm, OP2_PCM_BYTES, now_ms)) {
        c->capture_offline = true;
        op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
        return;
    }
    c->stat_dropped_chunks++;
    op2_seq_add_flags(&c->tx_seq, OP2_FLAG_GAP);
    op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
}

static void capture_start(op2_core_t *c, uint32_t now_ms)
{
    c->rnd.bytes(c->rnd.ctx, c->sid, sizeof(c->sid));
    c->sid[6] = (uint8_t)((c->sid[6] & 0x0Fu) | 0x40u);   /* uuid4 version */
    c->sid[8] = (uint8_t)((c->sid[8] & 0x3Fu) | 0x80u);   /* uuid4 variant */
    op2_uuid_to_str(c->sid, c->sid_str);

    op2_seq_init(&c->tx_seq);
    c->chunks = 0;
    c->flash_chunks = 0;
    c->pending_valid = false;
    c->capture_start_ms = now_ms;
    c->capture_offline = c->sm.capture_offline;
    c->offline_session_open = false;
    c->audio_start_sent = false;
    c->capturing = true;

    if (c->audio->start_capture(c->audio->ctx) != 0) {
        c->capturing = false;
        op2_core_event(c, OP2_EV_MIC_FAULT, now_ms);
        return;
    }
    if (c->tp && c->tp->set_audio_link_params) {
        c->tp->set_audio_link_params(c->tp->ctx, true);
    }
    if (c->capture_offline && !offline_ensure_session(c, now_ms)) {
        op2_core_event(c, OP2_EV_BUFFER_FULL, now_ms);
        return;
    }
    if (c->link_usable && c->authed) {
        send_control(c, op2_json_audio_start(c->sid_str, c->sm.capture_mode,
                                             c->sm.capture_trigger));
        c->audio_start_sent = true;
    }
}

static bool capture_stop(op2_core_t *c, uint32_t now_ms)
{
    if (!c->capturing) {
        return true;
    }
    flush_pending(c, true, now_ms);
    if (c->audio->stop_capture) {
        c->audio->stop_capture(c->audio->ctx);
    }
    c->capturing = false;
    if (c->tp && c->tp->set_audio_link_params) {
        c->tp->set_audio_link_params(c->tp->ctx, false);
    }
    int rc = OP2_OFFLINE_OK;
    if (c->offline_session_open && c->offline && c->offline->end) {
        rc = c->offline->end(c->offline->ctx, c->flash_chunks,
                        (uint32_t)((uint64_t)c->flash_chunks * OP2_CHUNK_US / 1000u));
    }
    c->offline_session_open = false;
    return rc == OP2_OFFLINE_OK;
}

static void send_audio_end(op2_core_t *c, const char *reason, uint32_t now_ms)
{
    uint32_t duration = (uint32_t)(now_ms - c->capture_start_ms);
    /* Review item M3: close the session whenever the phone was told it exists.
     * A capture that never announced itself (offline, no link) cannot leave a
     * dangling session; the phone finds it through offline_list instead. */
    if (c->audio_start_sent || (c->link_usable && c->authed) || c->tp == NULL) {
        send_control(c, op2_json_audio_end(c->sid_str, c->chunks, duration, reason,
                                           c->capture_offline));
    }
    c->audio_start_sent = false;
}

/* ---------------- action execution ---------------- */

static void run_actions(op2_core_t *c, uint32_t now_ms)
{
    if (c->action_depth >= MAX_ACTION_DEPTH) {
        return;
    }
    c->action_depth++;

    op2_sm_action_t acts[OP2_SM_MAX_ACTIONS];
    int n = c->sm.n_actions;
    memcpy(acts, c->sm.actions, sizeof(acts));
    c->sm.n_actions = 0;

    bool led_fault = false;
    for (int i = 0; i < n; i++) {
        switch (acts[i]) {
        case OP2_ACT_LED_SOLID:
            if (c->led && c->led->set_solid && !c->led->set_solid(c->led->ctx)) {
                /* privacy invariant: no capture without a solid LED */
                c->sm.led_ok = false;
                led_fault = true;
            }
            break;
        case OP2_ACT_LED_SLOW:   set_led(c, OP2_LED_SLOW); break;
        case OP2_ACT_LED_DOUBLE: set_led(c, OP2_LED_DOUBLE); break;
        case OP2_ACT_LED_FAST:   set_led(c, OP2_LED_FAST); break;
        case OP2_ACT_LED_TRIPLE: set_led(c, OP2_LED_TRIPLE); break;
        case OP2_ACT_LED_OFF:    set_led(c, OP2_LED_OFF); break;

        case OP2_ACT_START_CAPTURE:
            if (led_fault) {
                break;   /* never start the mic with a faulted LED */
            }
            capture_start(c, now_ms);
            break;
        case OP2_ACT_STOP_CAPTURE:
        case OP2_ACT_ABORT_CAPTURE:
            if (!capture_stop(c, now_ms)) {
                send_error(c, "OFFLINE_UNAVAILABLE", "recording commit failed", NULL);
                send_audio_end(c, "error", now_ms);
                op2_core_event(c, OP2_EV_STORAGE_FAULT, now_ms);
                i = n;  /* do not signal successful completion or clear the fault LED */
            }
            break;
        case OP2_ACT_SEND_AUDIO_END_BUTTON:
            send_audio_end(c, "button", now_ms);
            break;
        case OP2_ACT_SEND_AUDIO_END_TIMEOUT:
            send_audio_end(c, "timeout", now_ms);
            break;
        case OP2_ACT_SEND_AUDIO_END_ERROR:
            send_audio_end(c, "error", now_ms);
            break;

        case OP2_ACT_SEND_CONFIRM_ACCEPT:
            send_control(c, op2_json_command_confirm(c->sm.command_id, true));
            break;
        case OP2_ACT_SEND_CONFIRM_CANCEL:
            send_control(c, op2_json_command_confirm(c->sm.command_id, false));
            break;

        case OP2_ACT_START_PLAYBACK:
            c->playing = true;
            c->tts_bytes = 0;
            c->tts_start_ms = now_ms;
            c->tts_last_ms = now_ms;
            op2_seq_init(&c->rx_seq);
            if (c->audio->start_playback &&
                c->audio->start_playback(c->audio->ctx) != 0) {
                c->playing = false;
                send_error(c, "AMP_FAULT", "speaker path unavailable", NULL);
            }
            break;
        case OP2_ACT_STOP_PLAYBACK:
            if (c->playing && c->audio->stop_playback) {
                c->audio->stop_playback(c->audio->ctx);
            }
            c->playing = false;
            break;

        case OP2_ACT_START_SYNC:
        case OP2_ACT_STOP_SYNC:
            break;   /* frames are driven by sync_request */

        case OP2_ACT_SEND_LINK_DEGRADED: {
            char reason[OP2_SHORT_LEN];
            op2_link_reason_str(&c->link, c->degrade, reason, sizeof(reason));
            send_control(c, op2_json_link_degraded(reason, "offline_buffer"));
            break;
        }
        case OP2_ACT_SEND_BUFFER_FULL: {
            char oldest[OP2_ID_LEN];
            oldest[0] = '\0';
            int pct = 0;
            if (c->offline) {
                if (c->offline->used_pct) {
                    pct = c->offline->used_pct(c->offline->ctx);
                }
                if (c->offline->oldest) {
                    c->offline->oldest(c->offline->ctx, oldest, sizeof(oldest));
                }
            }
            send_control(c, op2_json_buffer_full(pct, oldest));
            break;
        }
        case OP2_ACT_SEND_ERROR:
            send_error(c, "BAD_STATE", "request not valid in this state", NULL);
            break;
        case OP2_ACT_SEND_PIPELINE_FAIL:
            send_error(c, "PIPELINE_FAILED",
                       "the pipeline reported a failure; returning to idle", c->sid_str);
            break;

        case OP2_ACT_SPOKEN_LOW_BAT:       say(c, OP2_PROMPT_LOW_BATTERY); break;
        case OP2_ACT_SPOKEN_ERROR:         say(c, OP2_PROMPT_ERROR); break;
        case OP2_ACT_SPOKEN_NO_LINK:       say(c, OP2_PROMPT_NO_LINK); break;
        case OP2_ACT_SPOKEN_BUFFER_FULL:   say(c, OP2_PROMPT_BUFFER_FULL); break;
        case OP2_ACT_SPOKEN_CONFIRM_PROMPT: say(c, OP2_PROMPT_CONFIRM); break;
        case OP2_ACT_SPOKEN_BUSY:          say(c, OP2_PROMPT_BUSY); break;

        case OP2_ACT_CANCEL_SESSION:
            send_error(c, "CANCELLED", "session cancelled by the user", c->sid_str);
            break;
        case OP2_ACT_WATCHDOG_RESET:
            send_error(c, "WATCHDOG", "state watchdog fired", NULL);
            break;
        case OP2_ACT_NONE:
        default:
            break;
        }
    }

    c->action_depth--;
    if (led_fault) {
        op2_core_event(c, OP2_EV_LED_FAULT, now_ms);
    }
    /* The state machine may have re-routed an in-flight capture (link drop or
     * degrade). Mirror that here so the next chunk goes to the right path. */
    if (c->capturing) {
        c->capture_offline = c->sm.capture_offline;
    }
    status_push(c, now_ms, false);
}

void op2_core_event(op2_core_t *c, op2_sm_event_t ev, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    op2_sm_handle(&c->sm, ev, now_ms);
    run_actions(c, now_ms);
}

/* ---------------- lifecycle ---------------- */

void op2_core_init(op2_core_t *c, const op2_transport_t *tp, const op2_audio_if_t *audio,
                   const op2_led_if_t *led, const op2_speech_t *speech,
                   const op2_offline_t *offline, const op2_store_t *store,
                   op2_random_t rnd, const char *device_name, const char *board,
                   uint8_t fw_major, uint8_t fw_minor, uint8_t fw_patch,
                   uint32_t now_ms)
{
    if (!c) {
        return;
    }
    memset(c, 0, sizeof(*c));
    c->tp = tp;
    c->audio = audio;
    c->led = led;
    c->speech = speech;
    c->offline = offline ? offline : op2_offline_stub();
    c->store = store;
    c->rnd = rnd;
    c->fw_major = fw_major;
    c->fw_minor = fw_minor;
    c->boot_ms = now_ms;
    c->battery_mv = 3900;
    op2_bond_init(&c->bond, device_name);
    op2_sm_init(&c->sm, 300000u, 15000u, OP2_WATCHDOG_MS);
    op2_seq_init(&c->tx_seq);
    op2_seq_init(&c->rx_seq);
    c->link.mtu = OP2_MTU_REQUIRED;
    c->link.phy_2m = true;
    c->link.dle_octets = OP2_DLE_OCTETS;
    snprintf(c->board, sizeof(c->board), "%s", board ? board : "xiao_s3");
    snprintf(c->fw_str, sizeof(c->fw_str), "%u.%u.%u", (unsigned)fw_major,
             (unsigned)fw_minor, (unsigned)fw_patch);
    if (c->offline && c->offline->can_fit) {
        c->sm.buffer_ok = c->offline->can_fit(c->offline->ctx);
    }
    status_push(c, now_ms, true);
}

/* ---------------- capture / housekeeping ---------------- */

void op2_core_poll(op2_core_t *c, uint32_t now_ms)
{
    if (!c || !c->capturing || !c->audio || !c->audio->read) {
        return;
    }
    /* privacy invariant, re-checked for every chunk */
    if (c->led && c->led->verify_solid && !c->led->verify_solid(c->led->ctx)) {
        c->sm.led_ok = false;
        op2_core_event(c, OP2_EV_LED_FAULT, now_ms);
        return;
    }
    uint8_t pcm[OP2_PCM_BYTES];
    if (c->audio->read(c->audio->ctx, pcm, sizeof(pcm), OP2_AUDIO_READ_TIMEOUT_MS) != 0) {
        return;   /* no chunk ready yet */
    }
    if (c->pending_valid) {
        flush_pending(c, false, now_ms);
    }
    if (!c->capturing) {
        return;   /* the flush aborted the session */
    }
    c->pending_seq = op2_seq_next(&c->tx_seq);
    c->pending_flags = (uint16_t)((c->chunks == 0 ? OP2_FLAG_FIRST : 0u) |
                                 op2_seq_take_flags(&c->tx_seq) |
                                 (c->capture_offline ? OP2_FLAG_OFFLINE : 0u));
    memcpy(c->pending_pcm, pcm, OP2_PCM_BYTES);
    c->pending_valid = true;
    c->chunks++;
}

void op2_core_tick(op2_core_t *c, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    if (c->bond.pairing_mode && !op2_bond_pairing_active(&c->bond, now_ms)) {
        op2_bond_exit_pairing(&c->bond);
        if (c->tp && c->tp->set_pairing_mode) {
            c->tp->set_pairing_mode(c->tp->ctx, false);
        }
    }
    if (c->offline && c->offline->can_fit) {
        bool fit = c->offline->can_fit(c->offline->ctx);
        if (!fit && c->sm.buffer_ok) {
            /* Only announce a full buffer when the buffer is what the capture
             * depends on. A live capture that is streaming fine must not be
             * interrupted by a storage notice. */
            if (!c->capturing || c->capture_offline) {
                op2_core_event(c, OP2_EV_BUFFER_FULL, now_ms);
            } else {
                c->sm.buffer_ok = false;
            }
        } else if (fit) {
            c->sm.buffer_ok = true;
            c->sm.buffer_full_reported = false;
        }
    }
    if (c->capturing && c->sm.max_session_ms &&
        (uint32_t)(now_ms - c->capture_start_ms) >= c->sm.max_session_ms) {
        op2_core_event(c, OP2_EV_SESSION_TIMEOUT, now_ms);
    }
    /* A speaker that was opened but never fed is a failed pipeline. */
    if (c->playing && OP2_TTS_START_TIMEOUT_MS &&
        (uint32_t)(now_ms - c->tts_last_ms) >= OP2_TTS_START_TIMEOUT_MS) {
        op2_core_event(c, OP2_EV_PIPELINE_FAIL, now_ms);
    }
    if (c->sm.state == OP2_SM_CONFIRM_WAIT && c->sm.confirm_timeout_ms &&
        (uint32_t)(now_ms - c->sm.confirm_start_ms) >= c->sm.confirm_timeout_ms) {
        op2_core_event(c, OP2_EV_CONFIRM_TIMEOUT, now_ms);
    }
    op2_core_event(c, OP2_EV_WATCHDOG, now_ms);
    status_push(c, now_ms, false);
}

/* ---------------- link ---------------- */

void op2_core_set_link_params(op2_core_t *c, uint16_t mtu, uint16_t dle_octets,
                              bool phy_2m, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    c->link.mtu = mtu;
    c->link.dle_octets = dle_octets;
    c->link.phy_2m = phy_2m;
    op2_degrade_reason_t next = op2_link_eval(&c->link);
    op2_degrade_reason_t prev = c->degrade;
    c->degrade = next;
    if (next != OP2_DEGRADE_NONE && prev == OP2_DEGRADE_NONE) {
        op2_core_event(c, OP2_EV_LINK_DEGRADED, now_ms);
    } else if (next == OP2_DEGRADE_NONE && prev != OP2_DEGRADE_NONE) {
        op2_core_event(c, OP2_EV_LINK_RESTORED, now_ms);
    }
    status_push(c, now_ms, false);
}

void op2_core_on_link(op2_core_t *c, bool connected, bool bonded, bool encrypted,
                      uint32_t now_ms)
{
    if (!c) {
        return;
    }
    bool usable = connected && bonded && encrypted;
    c->link_usable = usable;
    c->authed = false;         /* every link must re-present the app token */
    c->auth_pending = false;
    if (!usable) {
        op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
        return;
    }
    /* Bonding alone must never route microphone frames to a central. */
    op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
    if (c->tp) {
        op2_core_set_link_params(c,
                                 c->tp->mtu ? c->tp->mtu(c->tp->ctx) : OP2_MTU_REQUIRED,
                                 c->tp->dle_octets ? c->tp->dle_octets(c->tp->ctx) : 0,
                                 c->tp->phy_2m ? c->tp->phy_2m(c->tp->ctx) : false,
                                 now_ms);
    }
    /* pin -> phone hello (the phone answers with hello_ack and must send its
     * own hello carrying the app token). The low-battery boundary travels
     * with it so the phone does not keep a second copy of the numbers. */
    send_control(c, op2_json_hello(c->bond.device_name, c->fw_str, c->board,
                                   c->battery_mv,
                                   c->offline && c->offline->used_pct
                                       ? c->offline->used_pct(c->offline->ctx)
                                       : 0,
                                   "ble", NULL, 0,
                                   OP2_BAT_WARN_MV, OP2_BAT_REFUSE_MV));
    status_push(c, now_ms, true);
}

void op2_core_set_battery(op2_core_t *c, int mv, bool charging, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    c->battery_mv = mv;
    c->charging = charging;
    op2_bat_level_t prev = c->bat.level;
    op2_bat_level_t lvl = op2_battery_eval(&c->bat, mv);
    if (lvl == prev) {
        return;
    }
    if (prev == OP2_BAT_REFUSE) {
        op2_core_event(c, OP2_EV_BATTERY_OK, now_ms);
    }
    if (lvl == OP2_BAT_REFUSE) {
        op2_core_event(c, OP2_EV_BATTERY_REFUSE, now_ms);
    } else if (lvl == OP2_BAT_WARN) {
        op2_core_event(c, OP2_EV_BATTERY_WARN, now_ms);
    }
    status_push(c, now_ms, false);
}

/* ---------------- pairing / reset ---------------- */

void op2_core_enter_pairing(op2_core_t *c, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    if (c->sm.state != OP2_SM_IDLE) return;
    op2_bond_enter_pairing(&c->bond, now_ms);
    if (c->tp && c->tp->set_pairing_mode) {
        c->tp->set_pairing_mode(c->tp->ctx, true);
    }
}

void op2_core_factory_reset(op2_core_t *c, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    if (c->sm.state != OP2_SM_IDLE && c->sm.state != OP2_SM_ERROR) return;
    if (c->tp && c->tp->set_pairing_mode) c->tp->set_pairing_mode(c->tp->ctx, false);
    op2_bond_factory_reset(&c->bond);
    c->authed = false;
    c->auth_pending = false;
    if (c->store && c->store->factory_reset) {
        c->store->factory_reset(c->store->ctx);
    }
    if (c->tp && c->tp->clear_bonds) {
        c->tp->clear_bonds(c->tp->ctx);
    }
}

/* ---------------- inbound: control ---------------- */

static void sync_stream(op2_core_t *c, const uint8_t sid[OP2_SYNC_SID_BYTES],
                        uint32_t offset, uint32_t now_ms)
{
    if (!c->offline || !c->offline->frame) {
        send_error(c, "OFFLINE_UNAVAILABLE", "offline buffer not available", NULL);
        return;
    }
    if (c->sm.state != OP2_SM_SYNCING) {
        op2_core_event(c, OP2_EV_SYNC_START, now_ms);
    }
    if (c->sm.state != OP2_SM_SYNCING) return;
    uint8_t payload[OP2_SYNC_PAYLOAD_MAX];
    uint8_t frame[OP2_NOTIFY_BYTES];
    for (uint32_t i = 0; i < OP2_SYNC_MAX_FRAMES; i++) {
        size_t n = 0;
        int rc = c->offline->frame(c->offline->ctx, sid, offset, payload,
                                   sizeof(payload), &n);
        if (rc != OP2_OFFLINE_OK) {
            send_error(c, "OFFLINE_UNAVAILABLE", "offline frame unavailable", NULL);
            break;
        }
        if (n == 0) {
            op2_core_event(c, OP2_EV_SYNC_DONE, now_ms);
            return;
        }
        op2_sync_hdr_t h;
        memset(&h, 0, sizeof(h));
        memcpy(h.sid, sid, OP2_SYNC_SID_BYTES);
        h.offset = offset;
        size_t flen = op2_sync_frame_build(frame, sizeof(frame), &h, payload, n);
        if (flen == 0 || !op2_link_notify_fits(&c->link, (uint32_t)flen)) {
            send_error(c, "LINK_DEGRADED", "mtu too small for sync frames", NULL);
            break;
        }
        if (!c->tp || !c->tp->notify_sync ||
            c->tp->notify_sync(c->tp->ctx, frame, flen) != 0) {
            break;   /* the phone resumes from the last offset it stored */
        }
        offset += (uint32_t)n;
    }
    /* Every window is independent. A failed transfer must release the button. */
    op2_core_event(c, OP2_EV_SYNC_DONE, now_ms);
}

void op2_core_on_control(op2_core_t *c, const char *json, size_t len, uint32_t now_ms)
{
    if (!c) {
        return;
    }
    if (!op2_core_access_allowed(c)) {
        return;   /* unbonded / unencrypted: drop, never answer */
    }
    op2_msg_t m;
    op2_err_t err = op2_msg_parse(json, len, &m);
    if (err != OP2_OK) {
        send_error(c, op2_err_name(err), "malformed control envelope", NULL);
        return;
    }

    if (m.type == OP2_MSG_HELLO) {
        bool pending = false;
        bool ok = op2_bond_hello_ok(&c->bond,
                                    m.has_token ? m.token : NULL,
                                    m.has_token ? OP2_TOKEN_BYTES : 0u,
                                    &pending);
        if (!ok) {
            c->authed = false;
            c->auth_pending = false;
            op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
            send_error(c, "BAD_TOKEN", "app token mismatch", NULL);
            return;
        }
        c->authed = !pending;
        c->auth_pending = pending;
        op2_core_event(c, pending ? OP2_EV_LINK_DOWN : OP2_EV_LINK_UP, now_ms);
        if (pending) {
            send_error(c, "TOKEN_REQUIRED",
                       "write a 32-byte token to AA06, then send hello again", NULL);
        }
        status_push(c, now_ms, true);
        return;
    }

    if (!c->authed) {
        send_error(c, "NOT_AUTHED", "send hello with the app token first", NULL);
        return;
    }

    switch (m.type) {
    case OP2_MSG_HELLO_ACK:
        if (m.max_session_s > 0) {
            c->sm.max_session_ms = m.max_session_s * 1000u;
        }
        break;

    case OP2_MSG_CONFIRM_REQUEST:
        if (c->sm.state != OP2_SM_WAITING) {
            send_error(c, "BAD_STATE", "no session waiting for confirmation", NULL);
            break;
        }
        snprintf(c->sm.command_id, sizeof(c->sm.command_id), "%s", m.id);
        if (m.timeout_s > 0) {
            c->sm.confirm_timeout_ms = m.timeout_s * 1000u;
        }
        op2_core_event(c, OP2_EV_CONFIRM_REQUEST, now_ms);
        break;

    case OP2_MSG_TTS_START:
        snprintf(c->playback_id, sizeof(c->playback_id), "%s", m.id);
        /* A prompt for the pending confirmation is played without leaving
         * confirm_wait, so accept / cancel / timeout keep working. */
        if (strcmp(m.reason, "confirm_prompt") == 0) {
            op2_core_event(c, OP2_EV_TTS_CONFIRM_PROMPT, now_ms);
        } else {
            op2_core_event(c, OP2_EV_TTS_START, now_ms);
        }
        break;

    case OP2_MSG_TTS_END:
        if (m.has_ok && !m.ok) {
            /* "ok":false is a successful exchange that produced no audio */
            op2_core_event(c, OP2_EV_PIPELINE_FAIL, now_ms);
        } else {
            op2_core_event(c, OP2_EV_TTS_END, now_ms);
        }
        break;

    case OP2_MSG_OFFLINE_LIST: {
        /* One reply carries as many sessions as fit in a single notification;
         * "next" tells the phone where to ask again. */
        size_t budget = OP2_CTRL_MAX_BYTES - 64u;
        if (budget < 96u) {
            budget = 96u;
        }
        char buf[OP2_CTRL_MAX_BYTES];
        buf[0] = '\0';
        uint32_t next = 0;
        if (c->offline && c->offline->list) {
            c->offline->list(c->offline->ctx, m.offset, buf, budget, &next);
        }
        if (buf[0] == '\0') {
            snprintf(buf, sizeof(buf), "[]");
        }
        send_control(c, op2_json_offline_list(buf, next));
        break;
    }

    case OP2_MSG_SYNC_REQUEST: {
        uint8_t sid[OP2_SYNC_SID_BYTES];
        if (!op2_uuid_from_str(m.session_id, sid)) {
            send_error(c, "BAD_FIELD", "session_id is not a uuid4", NULL);
            break;
        }
        sync_stream(c, sid, m.offset, now_ms);
        break;
    }

    case OP2_MSG_SYNC_ACK: {
        uint8_t sid[OP2_SYNC_SID_BYTES];
        if (!op2_uuid_from_str(m.session_id, sid)) {
            send_error(c, "BAD_FIELD", "session_id is not a uuid4", NULL);
            break;
        }
        int rc = (c->offline && c->offline->mark_synced)
                     ? c->offline->mark_synced(c->offline->ctx, sid, m.crc_ok)
                     : OP2_OFFLINE_UNSUPPORTED;
        if (rc != OP2_OFFLINE_OK) {
            send_error(c, "OFFLINE_UNAVAILABLE", "session not available for ack", NULL);
        } else if (!m.crc_ok) {
            send_error(c, "CRC_MISMATCH", "re-request from the last good offset",
                       m.session_id);
        }
        break;
    }

    case OP2_MSG_DELETE_SESSION: {
        uint8_t sid[OP2_SYNC_SID_BYTES];
        if (!op2_uuid_from_str(m.session_id, sid)) {
            send_error(c, "BAD_FIELD", "session_id is not a uuid4", NULL);
            break;
        }
        int rc = (c->offline && c->offline->delete)
                     ? c->offline->delete(c->offline->ctx, sid)
                     : OP2_OFFLINE_UNSUPPORTED;
        if (rc == OP2_OFFLINE_NOT_SYNCED) {
            /* delete-after-ack, never before */
            send_error(c, "DELETE_BEFORE_ACK",
                       "session is not acknowledged yet", m.session_id);
        } else if (rc != OP2_OFFLINE_OK) {
            send_error(c, "OFFLINE_UNAVAILABLE", "session not found", m.session_id);
        }
        break;
    }

    case OP2_MSG_AUDIO_START:
    case OP2_MSG_AUDIO_END:
    case OP2_MSG_COMMAND_CONFIRM:
    case OP2_MSG_BUFFER_FULL:
    case OP2_MSG_LINK_DEGRADED:
        send_error(c, "NOT_ACCEPTED", "pin-owned envelope", NULL);
        break;

    case OP2_MSG_ERROR:
        /* The phone reporting a backend or TTS failure is actionable: the
         * device must not sit in a dead state waiting for audio that will
         * never arrive. */
        op2_core_event(c, OP2_EV_PIPELINE_FAIL, now_ms);
        break;

    default:
        send_error(c, "BAD_TYPE", "unsupported envelope", NULL);
        break;
    }
    status_push(c, now_ms, false);
}

/* ---------------- inbound: TTS / sync / token / provisioning ---------------- */

void op2_core_on_tts(op2_core_t *c, const uint8_t *data, size_t len, uint32_t now_ms)
{
    if (!c || !op2_core_access_allowed(c) || !c->authed) {
        return;
    }
    uint16_t seq = 0, flags = 0;
    const uint8_t *pcm = NULL;
    size_t pcm_len = 0;
    if (!op2_frame_parse(data, len, &seq, &flags, &pcm, &pcm_len)) {
        c->stat_dropped_chunks++;
        return;
    }
    if (!op2_seq_accept(&c->rx_seq, seq)) {
        c->stat_dropped_chunks++;   /* duplicate or reordered */
        return;
    }
    if (!c->playing || !c->audio || !c->audio->write) {
        return;   /* no tts_start yet */
    }
    /* Any accepted frame proves the speaker path is being fed; the stall
     * detector in op2_core_tick() uses this timestamp. */
    c->tts_last_ms = now_ms;
    if (c->audio->write(c->audio->ctx, pcm, pcm_len) == 0) {
        c->tts_bytes += (uint32_t)pcm_len;
    }
}

void op2_core_on_sync(op2_core_t *c, const uint8_t *data, size_t len, uint32_t now_ms)
{
    if (!c || !op2_core_access_allowed(c) || !c->authed) {
        return;
    }
    /* AA05 write = resume request [session_id:16][offset:u32] */
    if (!data || len < OP2_SYNC_SID_BYTES + 4u) {
        send_error(c, "BAD_FIELD", "sync write must be 20 bytes", NULL);
        return;
    }
    uint8_t sid[OP2_SYNC_SID_BYTES];
    memcpy(sid, data, OP2_SYNC_SID_BYTES);
    uint32_t offset = (uint32_t)data[16] | ((uint32_t)data[17] << 8) |
                      ((uint32_t)data[18] << 16) | ((uint32_t)data[19] << 24);
    sync_stream(c, sid, offset, now_ms);
}

void op2_core_on_token(op2_core_t *c, const uint8_t *token, size_t len, uint32_t now_ms)
{
    if (!c || !op2_core_access_allowed(c)) {
        return;
    }
    if (c->bond.has_token && !c->authed) {
        send_error(c, "NOT_AUTHED", "authenticate before changing the token", NULL);
        return;
    }
    if (!token || len != OP2_TOKEN_BYTES) {
        send_error(c, "BAD_FIELD", "token must be exactly 32 bytes", NULL);
        return;
    }
    if (c->store && c->store->save_token &&
        c->store->save_token(c->store->ctx, token, len) != 0) {
        send_error(c, "STORE_FAILED", "could not save token", NULL);
        return;
    }
    op2_bond_set_token(&c->bond, token, len);
    c->authed = false;
    op2_core_event(c, OP2_EV_LINK_DOWN, now_ms);
    status_push(c, now_ms, true);
}

void op2_core_on_provision(op2_core_t *c, const char *json, size_t len, uint32_t now_ms)
{
    if (!c || !op2_core_access_allowed(c)) {
        return;
    }
    if (!c->authed) {
        send_error(c, "NOT_AUTHED", "authenticate before provisioning", NULL);
        return;
    }
    if (!json || len == 0 || len > OP2_MAX_ENVELOPE) {
        send_error(c, "BAD_FIELD", "provisioning payload rejected", NULL);
        return;
    }
    char buf[OP2_MAX_ENVELOPE + 1];
    memcpy(buf, json, len);
    buf[len] = '\0';
    cJSON *root = cJSON_Parse(buf);
    if (!root || !cJSON_IsObject(root)) {
        if (root) {
            cJSON_Delete(root);
        }
        send_error(c, "BAD_JSON", "provisioning payload rejected", NULL);
        return;
    }

    bool ok = true;
    const cJSON *name = cJSON_GetObjectItemCaseSensitive(root, "device_name");
    if (name) {
        if (!cJSON_IsString(name) || !op2_bond_set_name(&c->bond, name->valuestring)) {
            ok = false;
        } else {
            if (c->store && c->store->save_name) {
                c->store->save_name(c->store->ctx, c->bond.device_name);
            }
            if (c->tp && c->tp->set_device_name) {
                c->tp->set_device_name(c->tp->ctx, c->bond.device_name);
            }
        }
    }
    const cJSON *tok = cJSON_GetObjectItemCaseSensitive(root, "token");
    if (ok && tok) {
        uint8_t raw[OP2_TOKEN_BYTES];
        if (!cJSON_IsString(tok) || !tok->valuestring ||
            strlen(tok->valuestring) != OP2_TOKEN_HEX_LEN ||
            !op2_hex_decode(tok->valuestring, raw, OP2_TOKEN_BYTES)) {
            ok = false;
        } else {
            op2_core_on_token(c, raw, sizeof(raw), now_ms);
        }
    }
    const cJSON *cfg = cJSON_GetObjectItemCaseSensitive(root, "config");
    if (ok && cfg) {
        if (!cJSON_IsObject(cfg)) {
            ok = false;
        } else {
            const cJSON *it = cJSON_GetObjectItemCaseSensitive(cfg, "max_session_s");
            if (it && cJSON_IsNumber(it) && it->valuedouble > 0) {
                c->sm.max_session_ms = (uint32_t)it->valuedouble * 1000u;
            }
            it = cJSON_GetObjectItemCaseSensitive(cfg, "confirm_timeout_s");
            if (it && cJSON_IsNumber(it) && it->valuedouble > 0) {
                c->sm.confirm_timeout_ms = (uint32_t)it->valuedouble * 1000u;
            }
        }
    }
    cJSON_Delete(root);

    if (!ok) {
        send_error(c, "BAD_FIELD", "provisioning payload rejected", NULL);
        return;
    }
    status_push(c, now_ms, true);
}
