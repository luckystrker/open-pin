/* open-pin v2 audio framing (spec-v2 section 2.2). Pure C. */
#include "op2_frame.h"

#include <string.h>

static void put_u16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static uint16_t get_u16(const uint8_t *p)
{
    return (uint16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}

void op2_frame_build(uint8_t out[OP2_NOTIFY_BYTES], uint16_t seq, uint16_t flags,
                     const uint8_t *pcm, size_t pcm_len)
{
    if (!out) {
        return;
    }
    put_u16(out, seq);
    put_u16(out + 2, flags);
    memset(out + OP2_FRAME_HDR_BYTES, 0, OP2_PCM_BYTES);
    if (pcm && pcm_len) {
        size_t n = pcm_len < OP2_PCM_BYTES ? pcm_len : OP2_PCM_BYTES;
        memcpy(out + OP2_FRAME_HDR_BYTES, pcm, n);
    }
}

bool op2_frame_parse(const uint8_t *data, size_t len, uint16_t *seq, uint16_t *flags,
                     const uint8_t **pcm, size_t *pcm_len)
{
    if (!data || len != OP2_NOTIFY_BYTES) {
        return false;
    }
    if (seq) {
        *seq = get_u16(data);
    }
    if (flags) {
        *flags = get_u16(data + 2);
    }
    if (pcm) {
        *pcm = data + OP2_FRAME_HDR_BYTES;
    }
    if (pcm_len) {
        *pcm_len = OP2_PCM_BYTES;
    }
    return true;
}

void op2_seq_init(op2_seq_t *s)
{
    if (s) {
        memset(s, 0, sizeof(*s));
    }
}

uint16_t op2_seq_next(op2_seq_t *s)
{
    uint16_t seq = s->next_seq;
    s->next_seq = (uint16_t)(s->next_seq + 1u); /* wraps at 65536 by type */
    s->started = true;
    s->frames++;
    return seq;
}

void op2_seq_add_flags(op2_seq_t *s, uint16_t flags)
{
    s->pending_flags |= flags;
}

uint16_t op2_seq_take_flags(op2_seq_t *s)
{
    uint16_t f = s->pending_flags;
    s->pending_flags = 0;
    return f;
}

bool op2_seq_accept(op2_seq_t *s, uint16_t seq)
{
    if (!s->started) {
        s->started = true;
        s->next_seq = (uint16_t)(seq + 1u);
        s->frames++;
        return true;
    }
    uint16_t delta = (uint16_t)(seq - s->next_seq); /* modular distance */
    if (delta == 0) {
        s->next_seq = (uint16_t)(seq + 1u);
        s->frames++;
        return true;
    }
    if (delta < 0x8000u) {
        /* forward jump: `delta` frames were lost */
        s->gap_events++;
        s->lost_frames += delta;
        s->next_seq = (uint16_t)(seq + 1u);
        s->frames++;
        return true;
    }
    /* backward jump: duplicate or reordered frame, reject it */
    s->duplicates++;
    return false;
}
