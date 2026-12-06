/* open-pin v2 offline sync framing + offline-buffer hook stub. Pure C. */
#include "op2_sync.h"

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

uint32_t op2_crc32_update(uint32_t crc, const uint8_t *data, size_t len)
{
    if (!data) {
        return crc;
    }
    crc = ~crc;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (int b = 0; b < 8; b++) {
            uint32_t mask = (uint32_t)-(int32_t)(crc & 1u);
            crc = (crc >> 1) ^ (0xEDB88320u & mask);
        }
    }
    return ~crc;
}

uint32_t op2_crc32(const uint8_t *data, size_t len)
{
    return op2_crc32_update(0, data, len);
}

size_t op2_sync_frame_build(uint8_t *out, size_t cap, const op2_sync_hdr_t *h,
                            const uint8_t *payload, size_t payload_len)
{
    if (!out || !h || payload_len > OP2_SYNC_PAYLOAD_MAX) {
        return 0;
    }
    if (cap < OP2_SYNC_HDR_BYTES + payload_len) {
        return 0;
    }
    memcpy(out, h->sid, OP2_SYNC_SID_BYTES);
    put_u32(out + 16, h->offset);
    put_u16(out + 20, (uint16_t)payload_len);
    put_u32(out + 22, op2_crc32(payload, payload_len));
    if (payload_len && payload) {
        memcpy(out + OP2_SYNC_HDR_BYTES, payload, payload_len);
    }
    return OP2_SYNC_HDR_BYTES + payload_len;
}

bool op2_sync_frame_parse(const uint8_t *data, size_t len, op2_sync_hdr_t *h,
                          const uint8_t **payload, bool verify_crc)
{
    if (!data || len < OP2_SYNC_HDR_BYTES) {
        return false;
    }
    op2_sync_hdr_t local;
    memcpy(local.sid, data, OP2_SYNC_SID_BYTES);
    local.offset = get_u32(data + 16);
    local.len = get_u16(data + 20);
    local.crc32 = get_u32(data + 22);
    if (local.len > OP2_SYNC_PAYLOAD_MAX ||
        (size_t)local.len + OP2_SYNC_HDR_BYTES != len) {
        return false;
    }
    if (verify_crc && op2_crc32(data + OP2_SYNC_HDR_BYTES, local.len) != local.crc32) {
        return false;
    }
    if (h) {
        *h = local;
    }
    if (payload) {
        *payload = data + OP2_SYNC_HDR_BYTES;
    }
    return true;
}

/* ---------------- offline hook stub ---------------- */

static int stub_begin(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t ts_ms){
    (void)ctx; (void)sid; (void)ts_ms;
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_write(void *ctx, const uint8_t *pcm, size_t len)
{
    (void)ctx; (void)pcm; (void)len;
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_end(void *ctx, uint32_t chunks, uint32_t duration_ms)
{
    (void)ctx; (void)chunks; (void)duration_ms;
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_used_pct(void *ctx)
{
    (void)ctx;
    return 0;
}

static bool stub_can_fit(void *ctx)
{
    (void)ctx;
    return false;
}

static int stub_oldest(void *ctx, char *sid_out, size_t cap)
{
    (void)ctx;
    if (sid_out && cap) {
        sid_out[0] = '\0';
    }
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_list(void *ctx, uint32_t start_index, char *json_array_out, size_t cap,
                     uint32_t *next_index)
{
    (void)ctx;
    (void)start_index;
    if (next_index) {
        *next_index = 0;
    }
    if (json_array_out && cap >= 3) {
        json_array_out[0] = '[';
        json_array_out[1] = ']';
        json_array_out[2] = '\0';
    }
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_frame(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t offset,
                      uint8_t *payload, size_t cap, size_t *out_len)
{
    (void)ctx; (void)sid; (void)offset; (void)payload; (void)cap;
    if (out_len) {
        *out_len = 0;
    }
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_mark_synced(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], bool crc_ok)
{
    (void)ctx; (void)sid; (void)crc_ok;
    return OP2_OFFLINE_UNSUPPORTED;
}

static int stub_delete(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES])
{
    (void)ctx; (void)sid;
    return OP2_OFFLINE_UNSUPPORTED;
}

static const op2_offline_t STUB = {
    .ctx = NULL,
    .begin = stub_begin,
    .write = stub_write,
    .end = stub_end,
    .used_pct = stub_used_pct,
    .can_fit = stub_can_fit,
    .oldest = stub_oldest,
    .list = stub_list,
    .frame = stub_frame,
    .mark_synced = stub_mark_synced,
    .delete = stub_delete,
};

const op2_offline_t *op2_offline_stub(void)
{
    return &STUB;
}
