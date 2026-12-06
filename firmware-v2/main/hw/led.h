/* Privacy LED (GPIO43 on the XIAO ESP32-S3, active high).
 *
 * The core treats the LED as part of the capture path: it must be solid before
 * the microphone starts and it is re-verified for every chunk. On this board the
 * only readback available is the GPIO output latch level, so the "verification"
 * is: drive the pin, then read the level back. A stuck-at / shorted driver shows
 * up as a level mismatch and the core aborts the capture.
 *
 * Note: GPIO43 is the UART0 TX pin. The console runs on USB-CDC
 * (CONFIG_ESP_CONSOLE_USB_CDC), so UART0 is free for this use. */
#ifndef OPENPIN_V2_LED_H
#define OPENPIN_V2_LED_H

#include <stdbool.h>
#include <stdint.h>

#include "op2_core.h"   /* op2_led_pattern_t */

/* Returns 0 on success, -1 when the GPIO cannot be configured. */
int led_init(void);

/* Drive the LED solid and verify the readback. false = fault. */
bool led_set_solid(void);

/* Re-verify that the LED is still solid. false = fault. */
bool led_verify_solid(void);

/* Patterns other than SOLID are driven by the background LED task. */
void led_set_pattern(op2_led_pattern_t p);

/* Called from the LED task / main loop to advance blink patterns. */
void led_poll(uint32_t now_ms);

/* Interface adapter handed to the core. */
const op2_led_if_t *led_if(void);

#endif /* OPENPIN_V2_LED_H */
