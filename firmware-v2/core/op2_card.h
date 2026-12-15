#pragma once
#include "op2_sync.h"

/* Mount externally. The directory must exist and be dedicated to this pin.
 * The caller serializes access like the flash ring. */
op2_offline_t *op2_card_open(const char *dir, const op2_offline_t *fallback,
                             uint64_t total, uint64_t available);
void op2_card_close(op2_offline_t *hook);
