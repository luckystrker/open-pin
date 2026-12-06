/* open-pin v2 offline sync framing (spec-v2 section 3.4, characteristic AA05)
 * and the offline-buffer hook interface.
 *
 * Bulk frame: [session_id:16 B][offset:u32][len:u16][crc32:u32][payload]
 *            = 26 B header + up to MTU-3-26 = 218 B payload at MTU 247.
 *
 * The buffer itself (the audio_buf flash ring, IMA-ADPCM, session headers,
 * wear management) is implemented in op2_ring.c and bound with
 * op2_ring_bind(); the interface below is the seam between the two.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_SYNC_H
#define OPENPIN_V2_SYNC_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OP2_SYNC_SID_BYTES     16
#define OP2_SYNC_HDR_BYTES     26
#define OP2_SYNC_PAYLOAD_MAX   218   /* 244 - 26 */
#define OP2_SYNC_SID_HEX_LEN   40

typedef struct {
    uint8_t  sid[OP2_SYNC_SID_BYTES];
    uint32_t offset;
    uint16_t len;
    uint32_t crc32;
} op2_sync_hdr_t;

/* Build a bulk frame into `out` (cap >= OP2_SYNC_HDR_BYTES + payload_len).
 * Returns the frame length, or 0 when it does not fit. */
size_t op2_sync_frame_build(uint8_t *out, size_t cap, const op2_sync_hdr_t *h,
                            const uint8_t *payload, size_t payload_len);

/* Parse a bulk frame; *payload points into `data`. Returns false on a short
 * frame, a length mismatch or a CRC mismatch. */
bool op2_sync_frame_parse(const uint8_t *data, size_t len, op2_sync_hdr_t *h,
                          const uint8_t **payload, bool verify_crc);

/* CRC-32 (IEEE 802.3, reflected, poly 0xEDB88320). */
uint32_t op2_crc32(const uint8_t *data, size_t len);
uint32_t op2_crc32_update(uint32_t crc, const uint8_t *data, size_t len);

/* ---------------- offline buffer hook ---------------- */

typedef enum {
    OP2_OFFLINE_OK = 0,
    OP2_OFFLINE_UNSUPPORTED = -1,  /* hook not implemented */
    OP2_OFFLINE_FULL = -2,         /* no room for a new session */
    OP2_OFFLINE_ERR = -3,
    OP2_OFFLINE_NOT_SYNCED = -4    /* delete refused: session not acked yet */
} op2_offline_rc_t;

typedef struct op2_offline {
    void *ctx;
    /* recording */
    int  (*begin)(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t ts_ms);
    /* `pcm` is raw s16le; the buffer encodes it (IMA-ADPCM, see op2_adpcm.h).
     * Returns OP2_OFFLINE_FULL when the ring has no sector left. */
    int  (*write)(void *ctx, const uint8_t *pcm, size_t len);
    int  (*end)(void *ctx, uint32_t chunks, uint32_t duration_ms);
    /* status */
    int  (*used_pct)(void *ctx);
    bool (*can_fit)(void *ctx);
    int  (*oldest)(void *ctx, char *sid_out, size_t cap);
    /* sync */
    /* Page of the session list starting at `start_index`, as a JSON array of
     * {session_id, codec, bytes, duration_ms, crc32, synced}. Corrupt sessions
     * are never listed. *next_index is the index of the first session that did
     * not fit, or 0 when the list is complete. The caller sizes `cap` to the
     * notification budget, so one reply may carry a single session. */
    int  (*list)(void *ctx, uint32_t start_index, char *json_array_out, size_t cap,
                 uint32_t *next_index);
    /* One payload chunk starting at `offset` (cap = OP2_SYNC_PAYLOAD_MAX).
     * *out_len == 0 means "end of session". The core wraps the payload in the
     * AA05 frame header and computes the CRC. */
    int  (*frame)(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t offset,
                  uint8_t *payload, size_t cap, size_t *out_len);
    /* Only `crc_ok` marks the session synced. A failed acknowledgement counts
     * towards the three-strike corrupt rule. */
    int  (*mark_synced)(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], bool crc_ok);
    /* Refuses with OP2_OFFLINE_NOT_SYNCED while the session is neither synced
     * nor corrupt: delete-after-ack, never before. */
    int  (*delete)(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES]);
} op2_offline_t;

/* Placeholder hook: everything reports OP2_OFFLINE_UNSUPPORTED, used_pct 0,
 * can_fit false. The device build never uses it — main/flash_ring.c refuses to
 * boot when the audio_buf partition is unusable, so a capture cannot silently
 * lose audio. It stays for host-side core tests that exercise the "no buffer"
 * path on purpose. */
const op2_offline_t *op2_offline_stub(void);

#endif /* OPENPIN_V2_SYNC_H */
