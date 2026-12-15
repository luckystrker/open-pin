/* open-pin v2 status struct (spec-v2 section 2.3, characteristic AA04).
 *
 * Little-endian, 16 bytes total:
 *   off 0   state:u8          0 idle, 1 capturing, 2 waiting, 3 playing,
 *                             4 confirm_wait, 5 syncing, 6 error
 *   off 1   battery_mv:u16
 *   off 3   battery_pct:u8
 *   off 4   buffer_used_pct:u8
 *   off 5   flags:u8          bit0 bonded, bit1 charging, bit2 led_ok, bit3 link_2m, bit4 authenticated
 *   off 6   fw_major:u8
 *   off 7   fw_minor:u8
 *   off 8   uptime_s:u32
 *   off 12  reserved:u16
 *   off 14  pad:u16 (always 0)
 *
 * NOTE (erratum): the field list in the contract sums to 14 bytes while the
 * same line states 16 B. Every named field keeps the offset and width given
 * there; the two trailing bytes are zero padding so the struct is 16 B as
 * stated. The phone reads 16 bytes and may ignore the tail.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_STATUS_H
#define OPENPIN_V2_STATUS_H

#include <stdbool.h>
#include <stdint.h>

#define OP2_STATUS_BYTES 16

typedef enum {
    OP2_STATE_IDLE = 0,
    OP2_STATE_CAPTURING = 1,
    OP2_STATE_WAITING = 2,
    OP2_STATE_PLAYING = 3,
    OP2_STATE_CONFIRM_WAIT = 4,
    OP2_STATE_SYNCING = 5,
    OP2_STATE_ERROR = 6
} op2_state_t;

#define OP2_SFLAG_BONDED   0x01u
#define OP2_SFLAG_CHARGING 0x02u
#define OP2_SFLAG_LED_OK   0x04u
#define OP2_SFLAG_LINK_2M  0x08u
#define OP2_SFLAG_AUTHED   0x10u

typedef struct {
    uint8_t  state;
    uint16_t battery_mv;
    uint8_t  battery_pct;
    uint8_t  buffer_used_pct;
    uint8_t  flags;
    uint8_t  fw_major;
    uint8_t  fw_minor;
    uint32_t uptime_s;
    uint16_t reserved;
} op2_status_t;

void op2_status_pack(const op2_status_t *s, uint8_t out[OP2_STATUS_BYTES]);
void op2_status_unpack(const uint8_t in[OP2_STATUS_BYTES], op2_status_t *s);

/* Byte offsets, exposed so tests can assert the wire layout. */
#define OP2_STATUS_OFF_STATE       0
#define OP2_STATUS_OFF_BATTERY_MV  1
#define OP2_STATUS_OFF_BATTERY_PCT 3
#define OP2_STATUS_OFF_BUFFER_PCT  4
#define OP2_STATUS_OFF_FLAGS       5
#define OP2_STATUS_OFF_FW_MAJOR    6
#define OP2_STATUS_OFF_FW_MINOR    7
#define OP2_STATUS_OFF_UPTIME_S    8
#define OP2_STATUS_OFF_RESERVED    12
#define OP2_STATUS_OFF_PAD         14

const char *op2_state_name(op2_state_t s);

#endif /* OPENPIN_V2_STATUS_H */
