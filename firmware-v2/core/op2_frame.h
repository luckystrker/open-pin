/* open-pin v2 audio framing (spec-v2 section 2.2).
 *
 * Uplink notify payload = 244 B = [seq:u16 LE][flags:u16 LE][240 B PCM].
 * 240 B = 120 samples = 7.5 ms at 16 kHz / 16-bit / mono -> 133.3 notifies/s.
 * The same framing is reused for the TTS downlink characteristic so the
 * speaker path gets identical sequence/gap semantics.
 *
 * Pure C, no ESP-IDF dependencies -> host-unit-testable.
 */
#ifndef OPENPIN_V2_FRAME_H
#define OPENPIN_V2_FRAME_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OP2_SAMPLE_RATE_HZ    16000
#define OP2_SAMPLE_BYTES      2
#define OP2_PCM_BYTES_PER_S   (OP2_SAMPLE_RATE_HZ * OP2_SAMPLE_BYTES) /* 32000 */

#define OP2_NOTIFY_BYTES      244   /* ATT MTU 247 - 3 */
#define OP2_FRAME_HDR_BYTES   4     /* seq u16 + flags u16 */
#define OP2_PCM_BYTES         240   /* OP2_NOTIFY_BYTES - OP2_FRAME_HDR_BYTES */
#define OP2_CHUNK_SAMPLES     120   /* OP2_PCM_BYTES / OP2_SAMPLE_BYTES */
#define OP2_CHUNK_US          7500  /* 120 samples at 16 kHz */
#define OP2_CHUNK_MS_X10      75    /* 7.5 ms, kept in tenths to stay integral */

/* Frame flags (u16, little-endian). Unknown bits must be zero on send and are
 * ignored on receive so the phone can add bits later. */
#define OP2_FLAG_FIRST        0x0001u /* first chunk of a session */
#define OP2_FLAG_LAST         0x0002u /* final chunk of a session */
#define OP2_FLAG_GAP          0x0004u /* one or more chunks were lost before this one */
#define OP2_FLAG_OVERRUN      0x0008u /* capture ring overran (samples dropped) */
#define OP2_FLAG_OFFLINE      0x0010u /* chunk was produced on the offline path */

/* Build a 244-byte notify payload. pcm_len must be OP2_PCM_BYTES. */
void op2_frame_build(uint8_t out[OP2_NOTIFY_BYTES], uint16_t seq, uint16_t flags,
                     const uint8_t *pcm, size_t pcm_len);

/* Parse and validate a frame. Returns false on a wrong size or a NULL buffer.
 * On success *pcm points into `data`. */
bool op2_frame_parse(const uint8_t *data, size_t len, uint16_t *seq, uint16_t *flags,
                     const uint8_t **pcm, size_t *pcm_len);

/* Sequence tracker: sender side (next seq + pending gap flag) and receiver
 * side (gap detection with u16 wrap-around). */
typedef struct {
    bool     started;
    uint16_t next_seq;      /* sender: seq to use next; receiver: expected seq */
    uint16_t pending_flags; /* sender: extra flags to OR into the next frame */
    uint32_t frames;        /* frames sent / accepted */
    uint32_t gap_events;    /* receiver: number of discontinuity events */
    uint32_t lost_frames;   /* receiver: total frames skipped */
    uint32_t duplicates;    /* receiver: repeated or reordered frames */
} op2_seq_t;

void op2_seq_init(op2_seq_t *s);

/* Sender: take the next sequence number and advance. */
uint16_t op2_seq_next(op2_seq_t *s);

/* Sender: OR extra flag bits into the next frame (GAP, OVERRUN, ...). */
void op2_seq_add_flags(op2_seq_t *s, uint16_t flags);

/* Sender: consume the pending flag bits (called after a frame is built). */
uint16_t op2_seq_take_flags(op2_seq_t *s);

/* Receiver: accept `seq`. Returns true when the frame is in order. A forward
 * jump counts as a gap (lost frames), a backward jump as a duplicate and is
 * rejected. */
bool op2_seq_accept(op2_seq_t *s, uint16_t seq);

#endif /* OPENPIN_V2_FRAME_H */
