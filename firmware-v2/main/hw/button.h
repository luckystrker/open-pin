/* User button (GPIO2 on the XIAO ESP32-S3, active low, internal pull-up).
 *
 * One physical input drives four gestures, distinguished by hold duration:
 *
 *   release < 1500 ms                      -> BTN_EV_SHORT
 *   hold    >= 1500 ms                     -> BTN_EV_LONG    (fires once, at the
 *                                             threshold, so capture starts
 *                                             without waiting for the release)
 *   hold    >= 5000 ms                     -> BTN_EV_PAIR    (opens the pairing
 *                                             window; the caller ignores it when
 *                                             a bond already exists)
 *   hold    >= 10000 ms                    -> BTN_EV_FACTORY (wipes bonds + NVS)
 *
 * Debounced in software by sampling; no interrupt is used so that a noisy rail
 * cannot storm the state machine. */
#ifndef OPENPIN_V2_BUTTON_H
#define OPENPIN_V2_BUTTON_H

#include <stdbool.h>
#include <stdint.h>

#define OP2_BTN_DEBOUNCE_MS   30u
#define OP2_BTN_LONG_MS       1500u
#define OP2_BTN_PAIR_MS       5000u
#define OP2_BTN_FACTORY_MS    10000u   /* == OP2_FACTORY_HOLD_MS */

typedef enum {
    BTN_EV_NONE = 0,
    BTN_EV_SHORT,
    BTN_EV_LONG,
    BTN_EV_PAIR,
    BTN_EV_FACTORY
} button_event_t;

int button_init(void);

/* Call at >= 100 Hz. Returns at most one event per call. */
button_event_t button_poll(uint32_t now_ms);

/* True while the button is physically held (after debouncing). */
bool button_is_down(void);

#endif /* OPENPIN_V2_BUTTON_H */
