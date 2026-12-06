/* open-pin v2 bonding and app-token gate (spec-v2 section 2.4).
 *
 * The pin has no display and no keyboard: pairing is LE Secure Connections
 * with the Just Works association model, gated by a physical long-press that
 * opens a pairing window. Only a bonded central may reach the custom
 * characteristics, and the 32-byte app token must be presented in `hello`.
 * There is no MITM protection during pairing; that is a property of a no-IO
 * device and is not claimed anywhere in this firmware.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_BOND_H
#define OPENPIN_V2_BOND_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OP2_TOKEN_BYTES        32
#define OP2_PAIRING_WINDOW_MS  60000u  /* pairing mode auto-expires */
#define OP2_FACTORY_HOLD_MS    10000u  /* button hold that wipes bonds + NVS */
#define OP2_NAME_MAX           32

typedef struct {
    uint8_t  token[OP2_TOKEN_BYTES];
    bool     has_token;
    bool     pairing_mode;
    uint32_t pairing_start_ms;
    char     device_name[OP2_NAME_MAX];
    bool     reset_requested;
} op2_bond_t;

void op2_bond_init(op2_bond_t *b, const char *default_name);

/* Custom characteristics require a connected, bonded AND encrypted link.
 * Unbonded access is rejected (V2-FW-02). */
bool op2_bond_access_allowed(const op2_bond_t *b, bool connected, bool bonded, bool encrypted);

/* A connection from an unbonded central is only accepted while the pairing
 * window is open (button-gated). */
bool op2_bond_connection_allowed(const op2_bond_t *b, bool bonded, uint32_t now_ms);

void op2_bond_enter_pairing(op2_bond_t *b, uint32_t now_ms);
void op2_bond_exit_pairing(op2_bond_t *b);
bool op2_bond_pairing_active(const op2_bond_t *b, uint32_t now_ms);

/* Token write on AA06 (encrypted link only; the caller checks access first).
 * Exactly OP2_TOKEN_BYTES bytes are required. */
bool op2_bond_set_token(op2_bond_t *b, const uint8_t *token, size_t len);

/* Constant-time comparison against the stored token. */
bool op2_bond_token_matches(const op2_bond_t *b, const uint8_t *token, size_t len);

/* `hello` gate. Returns true when the session may start:
 *   - token provisioned: the presented token must match;
 *   - no token yet: accepted, but *auth_pending is set and capture stays
 *     locked until a token is written on AA06 and re-presented.
 * A NULL/short token on a provisioned device is a rejection. */
bool op2_bond_hello_ok(const op2_bond_t *b, const uint8_t *token, size_t len,
                       bool *auth_pending);

bool op2_bond_set_name(op2_bond_t *b, const char *name);

/* Factory reset: clears the token, the name and the pairing state and raises
 * reset_requested so the platform layer wipes bonds + NVS. */
void op2_bond_factory_reset(op2_bond_t *b);

#endif /* OPENPIN_V2_BOND_H */
