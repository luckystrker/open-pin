/* open-pin v2 offline audio ring on the `audio_buf` flash partition
 * (spec-v2 section 3.3) and the real `op2_offline_t` implementation.
 *
 * Layout: the partition is a flat array of 4 kB erase sectors. A session owns
 *   [header sector][payload sector]...[payload sector]
 * so every header starts on a sector boundary and a session is contiguous.
 * The header sector holds only the 64-byte header; the payload follows in the
 * next sectors. One 4 kB sector per session is the price of that simplicity
 * (about 5 % of a 10 s session); it buys a header that can be erased and
 * rewritten without touching the audio, which is what makes the two-phase
 * commit below safe on NOR flash.
 *
 * Two-phase commit (header committed before payload):
 *   1. begin(): allocate the sectors, erase the header sector, write the
 *      header with OP2_SHDR_F_PARTIAL set and payload_bytes = 0.
 *   2. write(): append the IMA-ADPCM payload, sector by sector.
 *   3. end():   erase the header sector again and write the final header
 *      (payload_bytes, crc32, duration, chunk_count, PARTIAL cleared).
 * A power loss between 1 and 3 leaves a PARTIAL header, which the boot scan
 * discards; a power loss during step 3 leaves an erased or half-written
 * header, which fails the header CRC and is discarded the same way. Nothing
 * is ever offered for sync that was not fully committed.
 *
 * Boot scan: every sector start is read and checked for magic + header CRC.
 * The scan does not trust the superblock pointers, so a torn superblock cannot
 * hide a session. A session whose payload CRC does not match is marked corrupt
 * and stays in the table (occupying space, excluded from the list) until the
 * phone deletes it.
 *
 * Capacity and wear (also in README.md):
 *   IMA-ADPCM is 8 000 B/s, so 5 242 880 B / 8 000 B/s = 656 s = 10.9 min of
 *   audio; the per-session header sector brings the usable figure to about
 *   10.7 minutes for sessions of a few seconds or longer. That is the honest
 *   v2 capacity. It is not tens of hours.
 *   1280 sectors, one full ring cycle = 656 s of recording, so each sector is
 *   erased once per ~11 minutes of continuous recording. NOR endurance of
 *   100 k cycles/sector gives ~2 years of continuous recording and far longer
 *   at a few minutes a day. Sequential writes, no hot-spotting.
 *
 * Pure C (no ESP-IDF headers) -> host-unit-testable. The flash and the
 * superblock are injected, so the tests simulate power loss by handing the
 * ring a partially written flash image.
 */
#ifndef OPENPIN_V2_RING_H
#define OPENPIN_V2_RING_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "op2_adpcm.h"
#include "op2_sync.h"

#define OP2_RING_MAGIC            0x4F50494Eu  /* "OPIN" */
#define OP2_RING_HDR_VERSION      1u
#define OP2_RING_HDR_BYTES        64u
#define OP2_RING_SECTOR_BYTES     4096u
#define OP2_RING_MAX_SECTORS      2048u        /* 8 MB of 4 kB sectors */
#define OP2_RING_MAX_SESSIONS     128u
/* A new session needs a header sector plus enough payload for at least two
 * seconds of ADPCM, otherwise it is refused as "buffer full". */
#define OP2_RING_MIN_FREE_SECTORS 5u

#define OP2_RING_SB_MAGIC         0x4F505342u  /* "OPSB" */
#define OP2_RING_SB_VERSION       1u

/* codecs (spec-v2 section 3.3) */
#define OP2_CODEC_PCM   0u
#define OP2_CODEC_ADPCM 1u
#define OP2_CODEC_OPUS  2u

/* header flags: bit0 synced, bit1 partial (contract).
 * bit2 corrupt is an extension of this build: three consecutive failed sync
 * attempts mark the session corrupt so a reboot cannot resurrect it. It uses
 * one of the 15 unspecified padding bytes and no named field moves. */
#define OP2_SHDR_F_SYNCED  0x01u
#define OP2_SHDR_F_PARTIAL 0x02u
#define OP2_SHDR_F_CORRUPT 0x04u

/* Session header field offsets (64 bytes, little-endian).
 *   0  magic:u32      4  version:u8     5  codec:u8      6  sample_rate:u16
 *   8  session_id:16  24 start_ts:u64  32 duration_ms:u32
 *  36  chunk_count:u32  40 payload_bytes:u32  44 crc32:u32  48 flags:u8
 *  49..51 padding (zero)
 *  52  hdr_crc32:u32 over bytes 0..51 (extension; detects a torn header)
 *  56..63 padding (zero) */
#define OP2_SHDR_OFF_MAGIC        0
#define OP2_SHDR_OFF_VERSION      4
#define OP2_SHDR_OFF_CODEC        5
#define OP2_SHDR_OFF_SAMPLE_RATE  6
#define OP2_SHDR_OFF_SID          8
#define OP2_SHDR_OFF_START_TS     24
#define OP2_SHDR_OFF_DURATION     32
#define OP2_SHDR_OFF_CHUNKS       36
#define OP2_SHDR_OFF_PAYLOAD      40
#define OP2_SHDR_OFF_CRC32        44
#define OP2_SHDR_OFF_FLAGS        48
#define OP2_SHDR_OFF_HDR_CRC      52

/* ---------------- injected flash ---------------- */

typedef struct op2_flash_if {
    void *ctx;
    int  (*read)(void *ctx, uint32_t off, uint8_t *buf, size_t len);
    int  (*write)(void *ctx, uint32_t off, const uint8_t *data, size_t len);
    int  (*erase)(void *ctx, uint32_t off, size_t len);  /* whole sectors */
    uint32_t size;      /* partition size in bytes */
    uint32_t sector;    /* erase sector size in bytes */
} op2_flash_if_t;

/* ---------------- injected superblock store ---------------- */

typedef struct {
    uint32_t magic;
    uint32_t version;
    uint32_t write_sector;
    uint32_t read_sector;
    uint32_t generation;
    uint32_t crc32;
} op2_ring_sb_t;

typedef struct op2_sb_if {
    void *ctx;
    /* < 0 when nothing is stored yet: the ring then creates a fresh superblock
     * instead of failing. Opening a store that does not exist yet must never
     * abort the boot (first-generation review finding C1). */
    int (*load)(void *ctx, op2_ring_sb_t *out);
    int (*save)(void *ctx, const op2_ring_sb_t *sb);
} op2_sb_if_t;

/* ---------------- ring ---------------- */

typedef struct {
    uint8_t  sid[OP2_SYNC_SID_BYTES];
    uint32_t hdr_sector;
    uint32_t payload_sectors;
    uint32_t payload_bytes;
    uint32_t crc32;
    uint32_t duration_ms;
    uint32_t chunk_count;
    uint64_t start_ts;
    uint16_t sample_rate;
    uint8_t  codec;
    uint8_t  flags;
    uint8_t  failures;   /* consecutive failed sync attempts */
} op2_ring_slot_t;

typedef struct op2_ring {
    op2_flash_if_t flash;
    op2_sb_if_t    sb;
    uint32_t n_sectors;
    uint32_t write_sector;
    uint32_t read_sector;
    uint32_t generation;
    bool     overwrite_oldest_synced;   /* default OFF */
    uint8_t  used[OP2_RING_MAX_SECTORS / 8u];
    uint32_t used_sectors;
    uint32_t max_run;        /* longest contiguous run of free sectors */
    op2_ring_slot_t slots[OP2_RING_MAX_SESSIONS];
    int      n_slots;

    /* recorder */
    bool     rec_open;
    uint8_t  rec_sid[OP2_SYNC_SID_BYTES];
    uint32_t rec_hdr_sector;
    uint32_t rec_cur_sector;    /* payload sector being filled */
    uint32_t rec_sectors;       /* payload sectors allocated so far */
    uint32_t rec_sector_used;   /* bytes written into rec_cur_sector */
    uint32_t rec_payload_bytes;
    uint32_t rec_crc;
    uint32_t rec_chunks;
    uint64_t rec_start_ts;
    op2_adpcm_state_t rec_adpcm;
    uint8_t  rec_stage[512];    /* encoded bytes not yet on flash */

    /* statistics */
    uint32_t stat_discarded;     /* torn / partial sessions dropped at boot */
    uint32_t stat_corrupt;
    uint32_t stat_overflow;      /* sessions beyond the table at boot */
} op2_ring_t;

/* Scan the partition, rebuild the slot table and load (or create) the
 * superblock. Returns 0, or -1 when the flash geometry is unusable. */
int op2_ring_init(op2_ring_t *r, const op2_flash_if_t *flash, const op2_sb_if_t *sb);

/* Fill an `op2_offline_t` hook bound to this ring. The hook and the ring must
 * outlive the core that uses them. */
void op2_ring_bind(op2_ring_t *r, op2_offline_t *out);

uint32_t op2_ring_free_sectors(const op2_ring_t *r);
uint32_t op2_ring_largest_run(const op2_ring_t *r);
int      op2_ring_find(const op2_ring_t *r, const uint8_t sid[OP2_SYNC_SID_BYTES]);
const op2_ring_slot_t *op2_ring_slot(const op2_ring_t *r, int index);

/* Pack / unpack a 64-byte session header (exposed for the tests). */
void op2_ring_header_pack(const op2_ring_slot_t *s, uint8_t out[OP2_RING_HDR_BYTES]);
bool op2_ring_header_unpack(const uint8_t in[OP2_RING_HDR_BYTES], op2_ring_slot_t *s);

#endif /* OPENPIN_V2_RING_H */
