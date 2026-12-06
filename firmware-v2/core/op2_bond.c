/* open-pin v2 bonding and app-token gate (spec-v2 section 2.4). Pure C. */
#include "op2_bond.h"

#include <string.h>

void op2_bond_init(op2_bond_t *b, const char *default_name)
{
    if (!b) {
        return;
    }
    memset(b, 0, sizeof(*b));
    op2_bond_set_name(b, default_name ? default_name : "open-pin");
}

bool op2_bond_access_allowed(const op2_bond_t *b, bool connected, bool bonded, bool encrypted)
{
    if (!b) {
        return false;
    }
    return connected && bonded && encrypted;
}

bool op2_bond_pairing_active(const op2_bond_t *b, uint32_t now_ms)
{
    if (!b || !b->pairing_mode) {
        return false;
    }
    return (uint32_t)(now_ms - b->pairing_start_ms) < OP2_PAIRING_WINDOW_MS;
}

bool op2_bond_connection_allowed(const op2_bond_t *b, bool bonded, uint32_t now_ms)
{
    if (!b) {
        return false;
    }
    if (bonded) {
        return true;
    }
    return op2_bond_pairing_active(b, now_ms);
}

void op2_bond_enter_pairing(op2_bond_t *b, uint32_t now_ms)
{
    if (!b) {
        return;
    }
    b->pairing_mode = true;
    b->pairing_start_ms = now_ms;
}

void op2_bond_exit_pairing(op2_bond_t *b)
{
    if (b) {
        b->pairing_mode = false;
    }
}

bool op2_bond_set_token(op2_bond_t *b, const uint8_t *token, size_t len)
{
    if (!b || !token || len != OP2_TOKEN_BYTES) {
        return false;
    }
    memcpy(b->token, token, OP2_TOKEN_BYTES);
    b->has_token = true;
    return true;
}

bool op2_bond_token_matches(const op2_bond_t *b, const uint8_t *token, size_t len)
{
    if (!b || !b->has_token || !token || len != OP2_TOKEN_BYTES) {
        return false;
    }
    uint8_t diff = 0;
    for (size_t i = 0; i < OP2_TOKEN_BYTES; i++) {
        diff |= (uint8_t)(b->token[i] ^ token[i]);
    }
    return diff == 0;
}

bool op2_bond_hello_ok(const op2_bond_t *b, const uint8_t *token, size_t len,
                       bool *auth_pending)
{
    if (auth_pending) {
        *auth_pending = false;
    }
    if (!b) {
        return false;
    }
    if (!b->has_token) {
        /* Factory-fresh device: the phone must write a token on AA06 and
         * present it in a later hello before any capture is allowed. */
        if (auth_pending) {
            *auth_pending = true;
        }
        return true;
    }
    return op2_bond_token_matches(b, token, len);
}

bool op2_bond_set_name(op2_bond_t *b, const char *name)
{
    if (!b || !name || !*name) {
        return false;
    }
    size_t n = strlen(name);
    if (n >= OP2_NAME_MAX) {
        return false;
    }
    memcpy(b->device_name, name, n);
    b->device_name[n] = '\0';
    return true;
}

void op2_bond_factory_reset(op2_bond_t *b)
{
    if (!b) {
        return;
    }
    memset(b->token, 0, sizeof(b->token));
    b->has_token = false;
    b->pairing_mode = false;
    b->device_name[0] = '\0';
    b->reset_requested = true;
}
