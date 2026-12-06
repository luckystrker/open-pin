/* BLE transport for the pin (spec-v2 section 2).
 *
 * Two implementations exist behind the same API:
 *   ble_nimble.c  real NimBLE peripheral (default)
 *   ble_mock.c    console-driven stand-in for builds without a radio (QEMU).
 *                  It never claims to transmit anything.
 */
#ifndef OPENPIN_V2_BLE_H
#define OPENPIN_V2_BLE_H

#include <stdbool.h>
#include <stdint.h>

#include "op2_core.h"

/* Static transport descriptor. Valid before ble_init() so that the core can be
 * constructed first. */
const op2_transport_t *ble_transport(void);

/* Start the stack, register the GATT table and begin advertising.
 * Returns 0 on success. */
int ble_init(const char *device_name);

/* Attach the runtime core (must happen before the first connection). */
void ble_set_core(op2_core_t *core);

/* Housekeeping that needs a periodic call: advertising fallback, mock console
 * input, bond bookkeeping. */
void ble_poll(uint32_t now_ms);

/* True when the stack implementation is the radio-less mock. */
bool ble_is_mock(void);

#endif /* OPENPIN_V2_BLE_H */
