/* open-pin v2 status struct packing (spec-v2 section 2.3). Pure C. */
#include "op2_status.h"

#include <string.h>

static void put_u16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static void put_u32(uint8_t *p, uint32_t v)
{
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
    p[2] = (uint8_t)((v >> 16) & 0xFFu);
    p[3] = (uint8_t)((v >> 24) & 0xFFu);
}

static uint16_t get_u16(const uint8_t *p)
{
    return (uint16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}

static uint32_t get_u32(const uint8_t *p)
{
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}

void op2_status_pack(const op2_status_t *s, uint8_t out[OP2_STATUS_BYTES])
{
    if (!out) {
        return;
    }
    memset(out, 0, OP2_STATUS_BYTES);
    if (!s) {
        return;
    }
    out[OP2_STATUS_OFF_STATE] = s->state;
    put_u16(out + OP2_STATUS_OFF_BATTERY_MV, s->battery_mv);
    out[OP2_STATUS_OFF_BATTERY_PCT] = s->battery_pct;
    out[OP2_STATUS_OFF_BUFFER_PCT] = s->buffer_used_pct;
    out[OP2_STATUS_OFF_FLAGS] = s->flags;
    out[OP2_STATUS_OFF_FW_MAJOR] = s->fw_major;
    out[OP2_STATUS_OFF_FW_MINOR] = s->fw_minor;
    put_u32(out + OP2_STATUS_OFF_UPTIME_S, s->uptime_s);
    put_u16(out + OP2_STATUS_OFF_RESERVED, s->reserved);
    /* bytes 14..15 stay zero (see the erratum note in op2_status.h) */
}

void op2_status_unpack(const uint8_t in[OP2_STATUS_BYTES], op2_status_t *s)
{
    if (!s) {
        return;
    }
    memset(s, 0, sizeof(*s));
    if (!in) {
        return;
    }
    s->state = in[OP2_STATUS_OFF_STATE];
    s->battery_mv = get_u16(in + OP2_STATUS_OFF_BATTERY_MV);
    s->battery_pct = in[OP2_STATUS_OFF_BATTERY_PCT];
    s->buffer_used_pct = in[OP2_STATUS_OFF_BUFFER_PCT];
    s->flags = in[OP2_STATUS_OFF_FLAGS];
    s->fw_major = in[OP2_STATUS_OFF_FW_MAJOR];
    s->fw_minor = in[OP2_STATUS_OFF_FW_MINOR];
    s->uptime_s = get_u32(in + OP2_STATUS_OFF_UPTIME_S);
    s->reserved = get_u16(in + OP2_STATUS_OFF_RESERVED);
}

const char *op2_state_name(op2_state_t s)
{
    switch (s) {
    case OP2_STATE_IDLE:          return "idle";
    case OP2_STATE_CAPTURING:     return "capturing";
    case OP2_STATE_WAITING:       return "waiting";
    case OP2_STATE_PLAYING:       return "playing";
    case OP2_STATE_CONFIRM_WAIT:  return "confirm_wait";
    case OP2_STATE_SYNCING:       return "syncing";
    case OP2_STATE_ERROR:         return "error";
    default:                      return "error";
    }
}
