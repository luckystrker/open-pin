/* open-pin v2 offline audio ring. Pure C, no ESP-IDF headers. */
#include "op2_ring.h"

#include <stdio.h>
#include <string.h>

#include "op2_frame.h"
#include "op2_json.h"

/* ---------------- little-endian helpers ---------------- */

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

static void put_u64(uint8_t *p, uint64_t v)
{
    put_u32(p, (uint32_t)(v & 0xFFFFFFFFu));
    put_u32(p + 4, (uint32_t)((v >> 32) & 0xFFFFFFFFu));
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

static uint64_t get_u64(const uint8_t *p)
{
    return (uint64_t)get_u32(p) | ((uint64_t)get_u32(p + 4) << 32);
}

/* ---------------- header ---------------- */

void op2_ring_header_pack(const op2_ring_slot_t *s, uint8_t out[OP2_RING_HDR_BYTES])
{
    memset(out, 0, OP2_RING_HDR_BYTES);
    put_u32(out + OP2_SHDR_OFF_MAGIC, OP2_RING_MAGIC);
    out[OP2_SHDR_OFF_VERSION] = (uint8_t)OP2_RING_HDR_VERSION;
    out[OP2_SHDR_OFF_CODEC] = s->codec;
    put_u16(out + OP2_SHDR_OFF_SAMPLE_RATE, s->sample_rate);
    memcpy(out + OP2_SHDR_OFF_SID, s->sid, OP2_SYNC_SID_BYTES);
    put_u64(out + OP2_SHDR_OFF_START_TS, s->start_ts);
    put_u32(out + OP2_SHDR_OFF_DURATION, s->duration_ms);
    put_u32(out + OP2_SHDR_OFF_CHUNKS, s->chunk_count);
    put_u32(out + OP2_SHDR_OFF_PAYLOAD, s->payload_bytes);
    put_u32(out + OP2_SHDR_OFF_CRC32, s->crc32);
    out[OP2_SHDR_OFF_FLAGS] = s->flags;
    put_u32(out + OP2_SHDR_OFF_HDR_CRC, op2_crc32(out, OP2_SHDR_OFF_HDR_CRC));
}

bool op2_ring_header_unpack(const uint8_t in[OP2_RING_HDR_BYTES], op2_ring_slot_t *s)
{
    if (!in || !s) {
        return false;
    }
    if (get_u32(in + OP2_SHDR_OFF_MAGIC) != OP2_RING_MAGIC) {
        return false;
    }
    if (in[OP2_SHDR_OFF_VERSION] != OP2_RING_HDR_VERSION) {
        return false;
    }
    if (get_u32(in + OP2_SHDR_OFF_HDR_CRC) != op2_crc32(in, OP2_SHDR_OFF_HDR_CRC)) {
        return false;
    }
    memset(s, 0, sizeof(*s));
    s->codec = in[OP2_SHDR_OFF_CODEC];
    s->sample_rate = get_u16(in + OP2_SHDR_OFF_SAMPLE_RATE);
    memcpy(s->sid, in + OP2_SHDR_OFF_SID, OP2_SYNC_SID_BYTES);
    s->start_ts = get_u64(in + OP2_SHDR_OFF_START_TS);
    s->duration_ms = get_u32(in + OP2_SHDR_OFF_DURATION);
    s->chunk_count = get_u32(in + OP2_SHDR_OFF_CHUNKS);
    s->payload_bytes = get_u32(in + OP2_SHDR_OFF_PAYLOAD);
    s->crc32 = get_u32(in + OP2_SHDR_OFF_CRC32);
    s->flags = in[OP2_SHDR_OFF_FLAGS];
    return true;
}

/* ---------------- sector bitmap ---------------- */

static bool bit_get(const op2_ring_t *r, uint32_t s)
{
    return ((r->used[s >> 3] >> (s & 7u)) & 1u) != 0;
}

static void bit_set(op2_ring_t *r, uint32_t s)
{
    r->used[s >> 3] |= (uint8_t)(1u << (s & 7u));
}

static void bit_clr(op2_ring_t *r, uint32_t s)
{
    r->used[s >> 3] &= (uint8_t)~(1u << (s & 7u));
}

static bool run_free(const op2_ring_t *r, uint32_t first, uint32_t n)
{
    if (first + n > r->n_sectors) {
        return false;
    }
    for (uint32_t i = 0; i < n; i++) {
        if (bit_get(r, first + i)) {
            return false;
        }
    }
    return true;
}

static bool find_run(const op2_ring_t *r, uint32_t n, uint32_t *out)
{
    if (n == 0 || n > r->n_sectors) {
        return false;
    }
    for (uint32_t s = 0; s + n <= r->n_sectors; s++) {
        if (run_free(r, s, n)) {
            *out = s;
            return true;
        }
    }
    return false;
}

static void recount(op2_ring_t *r)
{
    uint32_t used = 0;
    uint32_t best = 0, cur = 0;
    for (uint32_t s = 0; s < r->n_sectors; s++) {
        if (bit_get(r, s)) {
            used++;
            cur = 0;
        } else {
            cur++;
            if (cur > best) {
                best = cur;
            }
        }
    }
    r->used_sectors = used;
    r->max_run = best;
}

uint32_t op2_ring_free_sectors(const op2_ring_t *r)
{
    return r ? (r->n_sectors - r->used_sectors) : 0;
}

uint32_t op2_ring_largest_run(const op2_ring_t *r)
{
    return r ? r->max_run : 0;
}

/* ---------------- superblock ---------------- */

static void save_sb(op2_ring_t *r)
{
    if (!r->sb.save) {
        return;
    }
    op2_ring_sb_t sb;
    memset(&sb, 0, sizeof(sb));
    sb.magic = OP2_RING_SB_MAGIC;
    sb.version = OP2_RING_SB_VERSION;
    sb.write_sector = r->write_sector;
    sb.read_sector = r->read_sector;
    sb.generation = ++r->generation;
    sb.crc32 = op2_crc32((const uint8_t *)&sb, sizeof(sb));
    (void)r->sb.save(r->sb.ctx, &sb);
}

static void load_sb(op2_ring_t *r)
{
    op2_ring_sb_t sb;
    bool ok = false;
    if (r->sb.load && r->sb.load(r->sb.ctx, &sb) == 0 && sb.magic == OP2_RING_SB_MAGIC &&
        sb.version == OP2_RING_SB_VERSION) {
        op2_ring_sb_t chk = sb;
        chk.crc32 = 0;
        ok = op2_crc32((const uint8_t *)&chk, sizeof(chk)) == sb.crc32 &&
             sb.write_sector <= r->n_sectors && sb.read_sector <= r->n_sectors;
    }
    if (ok) {
        r->write_sector = sb.write_sector;
        r->read_sector = sb.read_sector;
        r->generation = sb.generation;
        return;
    }
    /* Create-or-open: nothing stored yet (or an unreadable record). A fresh
     * superblock is written instead of failing the boot. */
    r->write_sector = 0;
    r->read_sector = 0;
    r->generation = 0;
    save_sb(r);
}

/* ---------------- slot table ---------------- */

int op2_ring_find(const op2_ring_t *r, const uint8_t sid[OP2_SYNC_SID_BYTES])
{
    if (!r || !sid) {
        return -1;
    }
    for (int i = 0; i < r->n_slots; i++) {
        if (memcmp(r->slots[i].sid, sid, OP2_SYNC_SID_BYTES) == 0) {
            return i;
        }
    }
    return -1;
}

const op2_ring_slot_t *op2_ring_slot(const op2_ring_t *r, int index)
{
    if (!r || index < 0 || index >= r->n_slots) {
        return NULL;
    }
    return &r->slots[index];
}

/* Keep the table ordered by start_ts so slots[0] is the oldest session. */
static void slot_insert(op2_ring_t *r, const op2_ring_slot_t *s)
{
    int pos = r->n_slots;
    while (pos > 0 && r->slots[pos - 1].start_ts > s->start_ts) {
        r->slots[pos] = r->slots[pos - 1];
        pos--;
    }
    r->slots[pos] = *s;
    r->n_slots++;
}

static void slot_remove(op2_ring_t *r, int index)
{
    for (int i = index; i + 1 < r->n_slots; i++) {
        r->slots[i] = r->slots[i + 1];
    }
    r->n_slots--;
}

static void mark_slot_sectors(op2_ring_t *r, const op2_ring_slot_t *s, bool used)
{
    for (uint32_t i = 0; i <= s->payload_sectors; i++) {
        uint32_t sec = s->hdr_sector + i;
        if (sec >= r->n_sectors) {
            break;
        }
        if (used) {
            bit_set(r, sec);
        } else {
            bit_clr(r, sec);
        }
    }
}

static void refresh_pointers(op2_ring_t *r)
{
    r->read_sector = 0;
    for (int i = 0; i < r->n_slots; i++) {
        if (!(r->slots[i].flags & OP2_SHDR_F_CORRUPT)) {
            r->read_sector = r->slots[i].hdr_sector;
            break;
        }
    }
    uint32_t first = 0;
    if (find_run(r, 1, &first)) {
        r->write_sector = first;
    }
}

/* ---------------- header write / rewrite ---------------- */

static int write_header(op2_ring_t *r, uint32_t sector, const op2_ring_slot_t *s)
{
    uint8_t hdr[OP2_RING_HDR_BYTES];
    op2_ring_header_pack(s, hdr);
    if (r->flash.erase(r->flash.ctx, sector * r->flash.sector, r->flash.sector) != 0) {
        return -1;
    }
    return r->flash.write(r->flash.ctx, sector * r->flash.sector, hdr, sizeof(hdr));
}

/* ---------------- boot scan ---------------- */

static bool payload_crc_ok(op2_ring_t *r, const op2_ring_slot_t *s)
{
    uint8_t buf[256];
    uint32_t off = (s->hdr_sector + 1u) * r->flash.sector;
    uint32_t left = s->payload_bytes;
    uint32_t crc = 0;
    while (left > 0) {
        uint32_t n = left < sizeof(buf) ? left : (uint32_t)sizeof(buf);
        if (r->flash.read(r->flash.ctx, off, buf, n) != 0) {
            return false;
        }
        crc = op2_crc32_update(crc, buf, n);
        off += n;
        left -= n;
    }
    return crc == s->crc32;
}

int op2_ring_init(op2_ring_t *r, const op2_flash_if_t *flash, const op2_sb_if_t *sb)
{
    if (!r || !flash || !flash->read || !flash->write || !flash->erase) {
        return -1;
    }
    if (flash->sector == 0 || flash->size < flash->sector) {
        return -1;
    }
    memset(r, 0, sizeof(*r));
    r->flash = *flash;
    if (sb) {
        r->sb = *sb;
    }
    r->n_sectors = flash->size / flash->sector;
    if (r->n_sectors == 0 || r->n_sectors > OP2_RING_MAX_SECTORS) {
        return -1;
    }

    load_sb(r);

    /* Every sector start is checked for a header: the scan does not trust the
     * superblock pointers, so a torn superblock cannot hide a session. */
    uint8_t hdr[OP2_RING_HDR_BYTES];
    for (uint32_t s = 0; s < r->n_sectors; s++) {
        if (r->flash.read(r->flash.ctx, s * r->flash.sector, hdr, sizeof(hdr)) != 0) {
            continue;
        }
        op2_ring_slot_t slot;
        if (!op2_ring_header_unpack(hdr, &slot)) {
            if (get_u32(hdr + OP2_SHDR_OFF_MAGIC) == OP2_RING_MAGIC) {
                /* A torn header: the magic landed but the rest of the sector
                 * did not (power lost during the final header write). Its
                 * length and CRC are unreadable, so the session can never be
                 * offered for sync. The header sector is reserved so the
                 * evidence is not overwritten; the payload sectors it pointed
                 * at cannot be identified and return to the pool. */
                r->stat_discarded++;
                bit_set(r, s);
            }
            continue;
        }
        slot.hdr_sector = s;
        if (slot.flags & OP2_SHDR_F_PARTIAL) {
            /* in progress when the power went: nothing to preserve */
            r->stat_discarded++;
            continue;
        }
        if (slot.payload_bytes == 0 || slot.payload_bytes > r->flash.size) {
            r->stat_discarded++;
            continue;
        }
        uint32_t need = (slot.payload_bytes + r->flash.sector - 1u) / r->flash.sector;
        if (s + 1u + need > r->n_sectors) {
            slot.flags |= OP2_SHDR_F_CORRUPT;
            r->stat_corrupt++;
        } else {
            slot.payload_sectors = need;
            if (!payload_crc_ok(r, &slot)) {
                slot.flags |= OP2_SHDR_F_CORRUPT;
                r->stat_corrupt++;
            }
        }
        if (slot.payload_sectors == 0) {
            slot.payload_sectors = need;
        }
        mark_slot_sectors(r, &slot, true);
        if (r->n_slots >= (int)OP2_RING_MAX_SESSIONS) {
            /* Space is reserved so the data is never overwritten, but the
             * session cannot be listed or synced until the table has room. */
            r->stat_overflow++;
            continue;
        }
        slot_insert(r, &slot);
    }

    recount(r);
    refresh_pointers(r);
    save_sb(r);
    return 0;
}

/* ---------------- recorder ---------------- */

static bool grow(op2_ring_t *r)
{
    uint32_t next = (r->rec_sectors == 0) ? r->rec_hdr_sector + 1u : r->rec_cur_sector + 1u;
    if (next >= r->n_sectors || bit_get(r, next)) {
        return false;
    }
    if (r->flash.erase(r->flash.ctx, next * r->flash.sector, r->flash.sector) != 0) {
        return false;
    }
    bit_set(r, next);
    r->rec_cur_sector = next;
    r->rec_sectors++;
    r->rec_sector_used = 0;
    recount(r);
    return true;
}

static int append_bytes(op2_ring_t *r, const uint8_t *data, size_t len)
{
    while (len > 0) {
        if (r->rec_sectors == 0 || r->rec_sector_used == r->flash.sector) {
            if (!grow(r)) {
                return OP2_OFFLINE_FULL;
            }
        }
        uint32_t room = r->flash.sector - r->rec_sector_used;
        uint32_t n = len < room ? (uint32_t)len : room;
        uint32_t off = r->rec_cur_sector * r->flash.sector + r->rec_sector_used;
        if (r->flash.write(r->flash.ctx, off, data, n) != 0) {
            return OP2_OFFLINE_ERR;
        }
        r->rec_sector_used += n;
        r->rec_payload_bytes += n;
        r->rec_crc = op2_crc32_update(r->rec_crc, data, n);
        data += n;
        len -= n;
    }
    return OP2_OFFLINE_OK;
}

/* Optional reclamation: drop the oldest session that the phone already
 * acknowledged. Un-synced and corrupt sessions are never touched, so data the
 * phone has not stored yet can never be overwritten. */
static bool evict_oldest_synced(op2_ring_t *r)
{
    for (int i = 0; i < r->n_slots; i++) {
        if (r->slots[i].flags & OP2_SHDR_F_SYNCED) {
            if (r->flash.erase(r->flash.ctx, r->slots[i].hdr_sector * r->flash.sector,
                               r->flash.sector) != 0) return false;
            mark_slot_sectors(r, &r->slots[i], false);
            slot_remove(r, i);
            recount(r);
            return true;
        }
    }
    return false;
}

static int ring_begin(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t ts_ms)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !sid || r->rec_open) {
        return OP2_OFFLINE_ERR;
    }
    if (r->n_slots >= (int)OP2_RING_MAX_SESSIONS) {
        return OP2_OFFLINE_FULL;
    }
    uint32_t first = 0;
    while (!find_run(r, OP2_RING_MIN_FREE_SECTORS, &first)) {
        /* Reclaim is opt-in and only ever touches acknowledged sessions. The
         * oldest acknowledged session is freed first; several may have to go
         * before a contiguous run long enough for a new session appears. */
        if (!r->overwrite_oldest_synced || !evict_oldest_synced(r)) {
            return OP2_OFFLINE_FULL;
        }
    }

    op2_ring_slot_t intent;
    memset(&intent, 0, sizeof(intent));
    memcpy(intent.sid, sid, OP2_SYNC_SID_BYTES);
    intent.codec = OP2_CODEC_ADPCM;
    intent.sample_rate = OP2_SAMPLE_RATE_HZ;
    intent.start_ts = ts_ms;
    intent.flags = OP2_SHDR_F_PARTIAL;
    if (write_header(r, first, &intent) != 0) {
        return OP2_OFFLINE_ERR;
    }

    bit_set(r, first);
    recount(r);
    r->rec_open = true;
    memcpy(r->rec_sid, sid, OP2_SYNC_SID_BYTES);
    r->rec_hdr_sector = first;
    r->rec_cur_sector = first;
    r->rec_sectors = 0;
    r->rec_sector_used = 0;
    r->rec_payload_bytes = 0;
    r->rec_crc = 0;
    r->rec_chunks = 0;
    r->rec_start_ts = ts_ms;
    op2_adpcm_reset(&r->rec_adpcm);

    r->write_sector = first;
    save_sb(r);
    return OP2_OFFLINE_OK;
}

static int ring_write(void *ctx, const uint8_t *pcm, size_t len)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !pcm || !r->rec_open) {
        return OP2_OFFLINE_ERR;
    }
    if (len == 0 || (len % 4u) != 0) {
        return OP2_OFFLINE_ERR;   /* whole ADPCM byte pairs only */
    }
    int16_t block[128];
    size_t samples = len / 2u;
    while (samples > 0) {
        size_t n = samples < (sizeof(block) / sizeof(block[0]))
                       ? samples : (sizeof(block) / sizeof(block[0]));
        n &= ~(size_t)1u;
        /* the hook hands over a byte buffer: copy, never cast (alignment) */
        for (size_t i = 0; i < n; i++) {
            int16_t v;
            memcpy(&v, pcm + i * 2u, sizeof(v));
            block[i] = v;
        }
        size_t enc = op2_adpcm_encode(&r->rec_adpcm, block, n, r->rec_stage,
                                      sizeof(r->rec_stage));
        if (enc == 0) {
            return OP2_OFFLINE_ERR;
        }
        int rc = append_bytes(r, r->rec_stage, enc);
        if (rc != OP2_OFFLINE_OK) {
            return rc;
        }
        pcm += n * 2u;
        samples -= n;
    }
    r->rec_chunks++;
    return OP2_OFFLINE_OK;
}

static void release_recorder(op2_ring_t *r)
{
    if (r->rec_sectors > 0) {
        for (uint32_t i = 0; i < r->rec_sectors; i++) {
            bit_clr(r, r->rec_hdr_sector + 1u + i);
        }
    }
    bit_clr(r, r->rec_hdr_sector);
    r->rec_open = false;
    r->rec_sectors = 0;
    recount(r);
}

static int ring_end(void *ctx, uint32_t chunks, uint32_t duration_ms)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !r->rec_open) {
        return OP2_OFFLINE_ERR;
    }
    if (r->rec_payload_bytes == 0) {
        /* nothing recorded: give the sectors back, leave no slot */
        release_recorder(r);
        refresh_pointers(r);
        save_sb(r);
        return OP2_OFFLINE_OK;
    }

    op2_ring_slot_t slot;
    memset(&slot, 0, sizeof(slot));
    memcpy(slot.sid, r->rec_sid, OP2_SYNC_SID_BYTES);
    slot.hdr_sector = r->rec_hdr_sector;
    slot.payload_sectors = r->rec_sectors;
    slot.payload_bytes = r->rec_payload_bytes;
    slot.crc32 = r->rec_crc;
    slot.duration_ms = duration_ms;
    slot.chunk_count = chunks ? chunks : r->rec_chunks;
    slot.start_ts = r->rec_start_ts;
    slot.sample_rate = OP2_SAMPLE_RATE_HZ;
    slot.codec = OP2_CODEC_ADPCM;
    slot.flags = 0;

    if (write_header(r, slot.hdr_sector, &slot) != 0) {
        release_recorder(r);
        return OP2_OFFLINE_ERR;
    }
    r->rec_open = false;
    r->rec_sectors = 0;
    slot_insert(r, &slot);
    recount(r);
    refresh_pointers(r);
    save_sb(r);
    return OP2_OFFLINE_OK;
}

/* ---------------- status ---------------- */

static int ring_used_pct(void *ctx)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || r->n_sectors == 0) {
        return 0;
    }
    return (int)((uint32_t)((uint64_t)r->used_sectors * 100u / r->n_sectors));
}

static bool ring_can_fit(void *ctx)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r) {
        return false;
    }
    if (r->rec_open) {
        /* the session in progress only needs one more sector */
        uint32_t next = (r->rec_sectors == 0) ? r->rec_hdr_sector + 1u : r->rec_cur_sector + 1u;
        return next < r->n_sectors && !bit_get(r, next);
    }
    if (r->n_slots >= (int)OP2_RING_MAX_SESSIONS) {
        return false;
    }
    if (r->max_run >= OP2_RING_MIN_FREE_SECTORS) {
        return true;
    }
    if (!r->overwrite_oldest_synced) {
        return false;
    }
    /* With reclaim enabled this is an estimate: whether evicting the
     * acknowledged sessions actually produces a contiguous run is only known
     * at begin(). A begin() that still cannot find room returns
     * OP2_OFFLINE_FULL and the capture stops with a buffer_full notice. */
    for (int i = 0; i < r->n_slots; i++) {
        if (r->slots[i].flags & OP2_SHDR_F_SYNCED) {
            return true;   /* an eviction would free the space */
        }
    }
    return false;
}

static int ring_oldest(void *ctx, char *sid_out, size_t cap)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !sid_out || cap < OP2_ID_LEN) {
        return OP2_OFFLINE_ERR;
    }
    sid_out[0] = '\0';
    for (int i = 0; i < r->n_slots; i++) {
        if (r->slots[i].flags & OP2_SHDR_F_CORRUPT) {
            continue;
        }
        op2_uuid_to_str(r->slots[i].sid, sid_out);
        return OP2_OFFLINE_OK;
    }
    return OP2_OFFLINE_ERR;
}

/* ---------------- sync ---------------- */

static const char *codec_name(uint8_t codec)
{
    switch (codec) {
    case OP2_CODEC_PCM:   return "pcm";
    case OP2_CODEC_OPUS:  return "opus";
    case OP2_CODEC_ADPCM:
    default:              return "adpcm";
    }
}

static int ring_list(void *ctx, uint32_t start_index, char *out, size_t cap,
                     uint32_t *next_index)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (next_index) {
        *next_index = 0;
    }
    if (!r || !out || cap < 4) {
        return OP2_OFFLINE_ERR;
    }
    size_t pos = 0;
    out[pos++] = '[';
    out[pos] = '\0';

    uint32_t idx = 0;
    uint32_t emitted = 0;
    for (int i = 0; i < r->n_slots; i++) {
        if (r->slots[i].flags & OP2_SHDR_F_CORRUPT) {
            continue;   /* never offered for sync */
        }
        if (idx++ < start_index) {
            continue;
        }
        char sid[OP2_ID_LEN];
        op2_uuid_to_str(r->slots[i].sid, sid);
        char entry[224];
        /* crc32 is a u32 and travels as a JSON number, like every other
         * numeric field of a v:2 envelope. A phone that still expects the
         * old hex string accepts both (see the app parser). */
        int n = snprintf(entry, sizeof(entry),
                         "%s{\"session_id\":\"%s\",\"codec\":\"%s\",\"bytes\":%u,"
                         "\"duration_ms\":%u,\"crc32\":%u,\"synced\":%s}",
                         emitted ? "," : "", sid, codec_name(r->slots[i].codec),
                         (unsigned)r->slots[i].payload_bytes,
                         (unsigned)r->slots[i].duration_ms,
                         (unsigned)r->slots[i].crc32,
                         (r->slots[i].flags & OP2_SHDR_F_SYNCED) ? "true" : "false");
        if (n <= 0 || pos + (size_t)n + 2 > cap) {
            if (next_index) {
                *next_index = idx - 1u;
            }
            break;
        }
        memcpy(out + pos, entry, (size_t)n);
        pos += (size_t)n;
        out[pos] = '\0';
        emitted++;
    }
    if (pos + 1 < cap) {
        out[pos++] = ']';
        out[pos] = '\0';
    }
    return OP2_OFFLINE_OK;
}

static int ring_frame(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t offset,
                      uint8_t *payload, size_t cap, size_t *out_len)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (out_len) {
        *out_len = 0;
    }
    if (!r || !sid || !payload || !out_len) {
        return OP2_OFFLINE_ERR;
    }
    int i = op2_ring_find(r, sid);
    if (i < 0) {
        return OP2_OFFLINE_ERR;
    }
    const op2_ring_slot_t *s = &r->slots[i];
    if (s->flags & OP2_SHDR_F_CORRUPT) {
        return OP2_OFFLINE_ERR;
    }
    if (offset >= s->payload_bytes) {
        return OP2_OFFLINE_OK;   /* end of session */
    }
    uint32_t left = s->payload_bytes - offset;
    uint32_t n = left < cap ? left : (uint32_t)cap;
    uint32_t off = (s->hdr_sector + 1u) * r->flash.sector + offset;
    if (r->flash.read(r->flash.ctx, off, payload, n) != 0) {
        return OP2_OFFLINE_ERR;
    }
    *out_len = n;
    return OP2_OFFLINE_OK;
}

static int ring_mark_synced(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], bool crc_ok)
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !sid) {
        return OP2_OFFLINE_ERR;
    }
    int i = op2_ring_find(r, sid);
    if (i < 0) {
        return OP2_OFFLINE_ERR;
    }
    op2_ring_slot_t *s = &r->slots[i];
    if (s->flags & OP2_SHDR_F_CORRUPT) {
        return OP2_OFFLINE_ERR;
    }
    if (crc_ok) {
        s->flags |= OP2_SHDR_F_SYNCED;
        s->failures = 0;
    } else {
        /* the phone re-requests from its last good offset; three consecutive
         * failures mark the session corrupt and alert the user */
        if (s->failures < 255) {
            s->failures++;
        }
        if (s->failures >= 3) {
            s->flags |= OP2_SHDR_F_CORRUPT;
            r->stat_corrupt++;
        }
    }
    if (write_header(r, s->hdr_sector, s) != 0) {
        return OP2_OFFLINE_ERR;
    }
    return OP2_OFFLINE_OK;
}

static int ring_delete(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES])
{
    op2_ring_t *r = (op2_ring_t *)ctx;
    if (!r || !sid) {
        return OP2_OFFLINE_ERR;
    }
    int i = op2_ring_find(r, sid);
    if (i < 0) {
        return OP2_OFFLINE_ERR;
    }
    const op2_ring_slot_t *s = &r->slots[i];
    if (!(s->flags & (OP2_SHDR_F_SYNCED | OP2_SHDR_F_CORRUPT))) {
        return OP2_OFFLINE_NOT_SYNCED;   /* delete-after-ack, never before */
    }
    /* Boot reconstructs the index from headers, not the superblock. Retire
     * the header durably before any of its sectors can be reused. */
    if (r->flash.erase(r->flash.ctx, s->hdr_sector * r->flash.sector,
                       r->flash.sector) != 0) return OP2_OFFLINE_ERR;
    mark_slot_sectors(r, s, false);
    slot_remove(r, i);
    recount(r);
    refresh_pointers(r);
    save_sb(r);
    return OP2_OFFLINE_OK;
}

/* ---------------- hook binding ---------------- */

void op2_ring_bind(op2_ring_t *r, op2_offline_t *out)
{
    if (!out) {
        return;
    }
    memset(out, 0, sizeof(*out));
    out->ctx = r;
    out->begin = ring_begin;
    out->write = ring_write;
    out->end = ring_end;
    out->used_pct = ring_used_pct;
    out->can_fit = ring_can_fit;
    out->oldest = ring_oldest;
    out->list = ring_list;
    out->frame = ring_frame;
    out->mark_synced = ring_mark_synced;
    out->delete = ring_delete;
}
