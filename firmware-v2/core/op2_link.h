/* open-pin v2 BLE link parameters and degrade rule (spec-v2 section 2.2).
 *
 * Required for live 16 kHz PCM uplink: LE 2M PHY, DLE 251, ATT MTU 247
 * (notify payload 244), connection interval 15 ms, slave latency 0 during
 * capture, supervision timeout 4 s.
 *
 * Degrade rule: MTU < 247 or 1M-only PHY cannot sustain 32 kB/s -> the pin
 * routes capture to the offline path and signals link_degraded.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_LINK_H
#define OPENPIN_V2_LINK_H

#include <stdbool.h>
#include <stdint.h>

#define OP2_MTU_REQUIRED         247
#define OP2_NOTIFY_PAYLOAD_MAX   (OP2_MTU_REQUIRED - 3)  /* 244 */
#define OP2_DLE_OCTETS           251
#define OP2_DLE_TIME_US          2120
#define OP2_CONN_ITVL_UNITS      12    /* 15 ms / 1.25 ms */
#define OP2_CONN_LATENCY         0
#define OP2_SUPERVISION_UNITS    400   /* 4 s / 10 ms */

typedef enum {
    OP2_DEGRADE_NONE = 0,
    OP2_DEGRADE_MTU_SMALL,   /* negotiated ATT MTU below 247 */
    OP2_DEGRADE_PHY_1M       /* 2M PHY not available */
} op2_degrade_reason_t;

typedef struct {
    uint16_t mtu;         /* negotiated ATT MTU */
    uint16_t dle_octets;  /* negotiated LL payload length (0 = unknown) */
    bool     phy_2m;      /* LE 2M PHY active */
} op2_link_params_t;

/* Returns the reason the link cannot carry live audio, or OP2_DEGRADE_NONE. */
op2_degrade_reason_t op2_link_eval(const op2_link_params_t *p);

/* "mtu_23" / "phy_1m" / "" — matches the reason field of link_degraded. */
void op2_link_reason_str(const op2_link_params_t *p, op2_degrade_reason_t r,
                         char *out, uint32_t out_len);

/* True when the notify payload fits the negotiated MTU (MTU-3 >= 244). */
bool op2_link_notify_fits(const op2_link_params_t *p, uint32_t bytes);

#endif /* OPENPIN_V2_LINK_H */
