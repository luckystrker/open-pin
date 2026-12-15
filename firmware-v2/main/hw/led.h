/* D6 drives the LED through 330 ohms into an NPN base. D7 reads the
 * collector with a pull-up. Detects an open circuit, not actual light output.
 * USB Serial/JTAG console leaves UART0 pins available. */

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
