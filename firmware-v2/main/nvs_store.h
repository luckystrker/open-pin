/* Non-volatile store for the app token and the device name.
 *
 * The namespace is always opened create-or-open (NVS_READWRITE): opening a
 * namespace that does not exist yet in READONLY mode aborts the boot on a
 * factory-fresh device, which was a critical defect in the first-generation
 * firmware.
 */
#ifndef OPENPIN_V2_NVS_STORE_H
#define OPENPIN_V2_NVS_STORE_H

#include <stddef.h>
#include <stdint.h>

#include "op2_core.h"

#define OP2_NVS_NAMESPACE "openpin2"

/* Initialise the NVS partition and the namespace. 0 on success. */
int nvs_store_init(void);

/* Load a stored 32-byte token. Returns 0 when a token exists, -1 otherwise. */
int nvs_store_load_token(uint8_t out[OP2_TOKEN_BYTES]);

/* Load the stored device name. Returns 0 when a name exists, -1 otherwise. */
int nvs_store_load_name(char *out, size_t cap);

/* Core-facing store interface. */
const op2_store_t *nvs_store_if(void);

#endif /* OPENPIN_V2_NVS_STORE_H */
