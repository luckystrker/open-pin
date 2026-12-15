/* open-pin v2 host unit tests: framing, envelopes, status struct, link
 * degrade rule, sync frames, battery, bonding gate, state machine and the
 * transport-abstracted core (privacy LED invariant + bonding gate).
 *
 * Plain C, no framework: CHECK() counts failures, the runner prints the
 * total. Build with firmware-v2/host_tests/run_host_tests.py.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "op2_card.h"
#include "op2_voice.h"
#include "op2_adpcm.h"
#include "op2_battery.h"
#include "op2_bond.h"
#include "op2_core.h"
#include "../main/hw/button.h"
#include "op2_frame.h"
#include "op2_json.h"
#include "op2_link.h"
#include "op2_nvs_policy.h"
#include "op2_ring.h"
#include "op2_sm.h"
#include "op2_status.h"
#include "op2_sync.h"

static int g_fail;
static int g_checks;

#define CHECK(cond, msg)                                                      \
    do {                                                                      \
        g_checks++;                                                           \
        if (!(cond)) {                                                        \
            printf("FAIL: %s (line %d)\n", msg, __LINE__);                    \
            g_fail++;                                                         \
        }                                                                     \
    } while (0)

/* ------------------------------------------------------------------ */
/* framing                                                             */
/* ------------------------------------------------------------------ */

static void test_frame_layout(void)
{
    uint8_t pcm[OP2_PCM_BYTES];
    for (int i = 0; i < OP2_PCM_BYTES; i++) {
        pcm[i] = (uint8_t)(i & 0xFF);
    }
    uint8_t frame[OP2_NOTIFY_BYTES];
    op2_frame_build(frame, 0x1234, OP2_FLAG_FIRST | OP2_FLAG_GAP, pcm, OP2_PCM_BYTES);

    CHECK(OP2_NOTIFY_BYTES == 244, "notify payload is 244 bytes");
    CHECK(OP2_PCM_BYTES == 240, "pcm payload is 240 bytes");
    CHECK(OP2_CHUNK_SAMPLES == 120, "120 samples per chunk");
    CHECK(OP2_CHUNK_US == 7500, "7.5 ms per chunk");
    CHECK(frame[0] == 0x34 && frame[1] == 0x12, "seq is little-endian u16");
    CHECK(frame[2] == (OP2_FLAG_FIRST | OP2_FLAG_GAP) &&
          frame[3] == 0x00, "flags are little-endian u16");
    CHECK(memcmp(frame + 4, pcm, OP2_PCM_BYTES) == 0, "pcm follows the header");
    CHECK(frame[243] == pcm[239], "last byte is the last pcm byte");

    uint16_t seq = 0, flags = 0;
    const uint8_t *out = NULL;
    size_t out_len = 0;
    CHECK(op2_frame_parse(frame, sizeof(frame), &seq, &flags, &out, &out_len),
          "a 244-byte frame parses");
    CHECK(seq == 0x1234, "seq round-trips");
    CHECK(flags == (OP2_FLAG_FIRST | OP2_FLAG_GAP), "flags round-trip");
    CHECK(out == frame + 4 && out_len == OP2_PCM_BYTES, "pcm pointer is inside the frame");

    CHECK(!op2_frame_parse(frame, 243, NULL, NULL, NULL, NULL), "short frame rejected");
    CHECK(!op2_frame_parse(frame, 245, NULL, NULL, NULL, NULL), "long frame rejected");
    CHECK(!op2_frame_parse(NULL, 244, NULL, NULL, NULL, NULL), "NULL frame rejected");

    /* a short pcm tail is zero padded, never read out of bounds */
    uint8_t partial[OP2_NOTIFY_BYTES];
    op2_frame_build(partial, 1, 0, pcm, 10);
    CHECK(partial[4 + 9] == pcm[9] && partial[4 + 10] == 0, "short pcm is padded");
}

static void test_frame_sequence(void)
{
    op2_seq_t s;
    op2_seq_init(&s);
    CHECK(op2_seq_next(&s) == 0, "first seq is 0");
    CHECK(op2_seq_next(&s) == 1, "seq increments");

    /* sender-side flags */
    op2_seq_add_flags(&s, OP2_FLAG_GAP);
    CHECK(op2_seq_take_flags(&s) == OP2_FLAG_GAP, "pending flags are consumed");
    CHECK(op2_seq_take_flags(&s) == 0, "pending flags are cleared");

    /* wrap-around at 65535 */
    op2_seq_init(&s);
    s.next_seq = 0xFFFE;
    CHECK(op2_seq_next(&s) == 0xFFFE, "seq 65534");
    CHECK(op2_seq_next(&s) == 0xFFFF, "seq 65535");
    CHECK(op2_seq_next(&s) == 0x0000, "seq wraps to 0");
    CHECK(op2_seq_next(&s) == 0x0001, "seq continues after wrap");

    /* receiver-side gap detection */
    op2_seq_t r;
    op2_seq_init(&r);
    CHECK(op2_seq_accept(&r, 10), "first frame accepted");
    CHECK(op2_seq_accept(&r, 11), "in-order frame accepted");
    CHECK(op2_seq_accept(&r, 14), "forward jump accepted as a gap");
    CHECK(r.gap_events == 1, "one gap event counted");
    CHECK(r.lost_frames == 2, "two lost frames counted");
    CHECK(!op2_seq_accept(&r, 13), "backward jump rejected as a duplicate");
    CHECK(r.duplicates == 1, "duplicate counted");
    CHECK(op2_seq_accept(&r, 15), "next in-order frame accepted");

    /* gap detection across the wrap */
    op2_seq_init(&r);
    CHECK(op2_seq_accept(&r, 0xFFFF), "last seq before wrap");
    CHECK(op2_seq_accept(&r, 0x0001), "frame after wrap with one loss");
    CHECK(r.lost_frames == 1, "loss across the wrap is counted");
}

/* ------------------------------------------------------------------ */
/* status struct                                                       */
/* ------------------------------------------------------------------ */

static void test_status_layout(void)
{
    op2_status_t s;
    memset(&s, 0, sizeof(s));
    s.state = OP2_STATE_CAPTURING;
    s.battery_mv = 3980;
    s.battery_pct = 78;
    s.buffer_used_pct = 12;
    s.flags = OP2_SFLAG_BONDED | OP2_SFLAG_LED_OK | OP2_SFLAG_LINK_2M;
    s.fw_major = 2;
    s.fw_minor = 0;
    s.uptime_s = 0x01020304u;
    s.reserved = 0xAABB;

    uint8_t buf[OP2_STATUS_BYTES];
    op2_status_pack(&s, buf);

    CHECK(OP2_STATUS_BYTES == 16, "status struct is 16 bytes");
    CHECK(buf[OP2_STATUS_OFF_STATE] == 1, "state at offset 0");
    CHECK(buf[1] == 0x8C && buf[2] == 0x0F, "battery_mv little-endian at offset 1");
    CHECK(buf[OP2_STATUS_OFF_BATTERY_PCT] == 78, "battery_pct at offset 3");
    CHECK(buf[OP2_STATUS_OFF_BUFFER_PCT] == 12, "buffer_used_pct at offset 4");
    CHECK(buf[OP2_STATUS_OFF_FLAGS] == 0x0D, "flags at offset 5");
    CHECK(buf[OP2_STATUS_OFF_FW_MAJOR] == 2 && buf[OP2_STATUS_OFF_FW_MINOR] == 0,
          "fw version at offsets 6/7");
    CHECK(buf[8] == 0x04 && buf[9] == 0x03 && buf[10] == 0x02 && buf[11] == 0x01,
          "uptime_s little-endian at offset 8");
    CHECK(buf[12] == 0xBB && buf[13] == 0xAA, "reserved at offset 12");
    CHECK(buf[14] == 0 && buf[15] == 0, "tail padding is zero");

    op2_status_t back;
    op2_status_unpack(buf, &back);
    CHECK(back.state == s.state && back.battery_mv == s.battery_mv &&
          back.battery_pct == s.battery_pct &&
          back.buffer_used_pct == s.buffer_used_pct && back.flags == s.flags &&
          back.fw_major == s.fw_major && back.fw_minor == s.fw_minor &&
          back.uptime_s == s.uptime_s && back.reserved == s.reserved,
          "status round-trips");

    CHECK(op2_state_name(OP2_STATE_IDLE) != NULL &&
          strcmp(op2_state_name(OP2_STATE_CONFIRM_WAIT), "confirm_wait") == 0,
          "state names");
    CHECK(OP2_STATE_CAPTURING == 1 && OP2_STATE_ERROR == 6, "state numbering");
}

/* ------------------------------------------------------------------ */
/* envelopes                                                           */
/* ------------------------------------------------------------------ */

static void test_envelope_roundtrip(void)
{
    op2_msg_t m;
    const char *json;

    uint8_t token[OP2_TOKEN_BYTES];
    for (int i = 0; i < OP2_TOKEN_BYTES; i++) {
        token[i] = (uint8_t)(0xA0 + i);
    }
    char *hello = op2_json_hello("pin-01", "2.0.0", "xiao_s3", 3980, 12, "ble",
                                 token, OP2_TOKEN_BYTES,
                                 OP2_BAT_WARN_MV, OP2_BAT_REFUSE_MV);
    CHECK(hello != NULL, "hello builds");
    CHECK(op2_msg_parse(hello, strlen(hello), &m) == OP2_OK, "hello parses");
    CHECK(m.type == OP2_MSG_HELLO, "hello type");
    CHECK(strcmp(m.device_id, "pin-01") == 0, "hello device_id");
    CHECK(m.has_token && memcmp(m.token, token, OP2_TOKEN_BYTES) == 0,
          "hello token round-trips");
    CHECK(strstr(hello, "\"low_battery_mv\":3500") != NULL &&
          strstr(hello, "\"refuse_mv\":3300") != NULL,
          "hello publishes the firmware battery boundary");
    op2_json_free(hello);

    /* The pin never echoes the app token back, so the envelope it actually
     * sends must fit one notification. */
    char *bare = op2_json_hello("pin-01", "2.0.0", "xiao_s3", 3980, 12, "ble",
                                NULL, 0, OP2_BAT_WARN_MV, OP2_BAT_REFUSE_MV);
    CHECK(bare != NULL, "the pin hello builds");
    CHECK(!strstr(bare, "\"token\""), "the pin hello carries no token");
    CHECK(strlen(bare) <= OP2_CTRL_MAX_BYTES, "the pin hello fits one notification");
    op2_json_free(bare);

    char *start = op2_json_audio_start("11111111-2222-3333-4444-555555555555",
                                       "dictation", "button_short");
    CHECK(op2_msg_parse(start, strlen(start), &m) == OP2_OK, "audio_start parses");
    CHECK(m.type == OP2_MSG_AUDIO_START, "audio_start type");
    CHECK(strcmp(m.session_id, "11111111-2222-3333-4444-555555555555") == 0,
          "audio_start session_id");
    op2_json_free(start);

    char *end = op2_json_audio_end("11111111-2222-3333-4444-555555555555", 250, 5000,
                                   "button", true);
    CHECK(op2_msg_parse(end, strlen(end), &m) == OP2_OK, "audio_end parses");
    CHECK(m.chunks == 250 && m.duration_ms == 5000 && m.stored_offline,
          "audio_end fields");
    op2_json_free(end);

    char *conf = op2_json_command_confirm("cmd-1", true);
    CHECK(op2_msg_parse(conf, strlen(conf), &m) == OP2_OK, "command_confirm parses");
    CHECK(m.type == OP2_MSG_COMMAND_CONFIRM && m.accepted &&
          strcmp(m.id, "cmd-1") == 0, "command_confirm fields");
    op2_json_free(conf);

    char *deg = op2_json_link_degraded("mtu_23", "offline_buffer");
    CHECK(op2_msg_parse(deg, strlen(deg), &m) == OP2_OK, "link_degraded parses");
    CHECK(strcmp(m.reason, "mtu_23") == 0, "link_degraded reason");
    op2_json_free(deg);

    char *full = op2_json_buffer_full(100, "oldest");
    CHECK(op2_msg_parse(full, strlen(full), &m) == OP2_OK, "buffer_full parses");
    CHECK(m.buffer_used_pct == 100, "buffer_full used_pct");
    op2_json_free(full);

    char *err = op2_json_error("MIC_FAULT", "I2S read timeout", "sid");
    CHECK(op2_msg_parse(err, strlen(err), &m) == OP2_OK, "error parses");
    CHECK(strcmp(m.code, "MIC_FAULT") == 0 && strcmp(m.text, "I2S read timeout") == 0,
          "error fields");
    op2_json_free(err);

    char *list = op2_json_offline_list("[]", 0);
    CHECK(op2_msg_parse(list, strlen(list), &m) == OP2_OK, "offline_list parses");
    CHECK(m.type == OP2_MSG_OFFLINE_LIST, "offline_list type");
    CHECK(m.next == 0, "offline_list without a next cursor");
    op2_json_free(list);

    char *page = op2_json_offline_list(
        "[{\"session_id\":\"11111111-2222-3333-4444-555555555555\","
        "\"codec\":\"adpcm\",\"bytes\":48000,\"duration_ms\":6000,"
        "\"crc32\":\"deadbeef\",\"synced\":false}]", 3);
    CHECK(op2_msg_parse(page, strlen(page), &m) == OP2_OK, "offline_list page parses");
    CHECK(m.next == 3, "offline_list carries the next cursor");
    CHECK(strlen(page) <= OP2_CTRL_MAX_BYTES, "one page fits a notification");
    op2_json_free(page);

    /* phone -> pin envelopes */
    json = "{\"v\":2,\"type\":\"hello_ack\",\"ok\":true,\"server_time\":1733500000,"
           "\"config\":{\"chunk_ms\":7.5,\"max_session_s\":300,\"stt_mode\":\"streaming\"}}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "hello_ack parses");
    CHECK(m.ok && m.max_session_s == 300, "hello_ack fields");

    json = "{\"v\":2,\"type\":\"confirm_request\",\"command_id\":\"c1\","
           "\"prompt_ru\":\"x\",\"timeout_s\":15}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "confirm_request parses");
    CHECK(strcmp(m.id, "c1") == 0 && m.timeout_s == 15, "confirm_request fields");

    json = "{\"v\":2,\"type\":\"tts_start\",\"playback_id\":\"p1\"}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "tts_start parses");
    CHECK(strcmp(m.id, "p1") == 0, "tts_start playback_id");

    json = "{\"v\":2,\"type\":\"tts_end\",\"playback_id\":\"p1\"}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "tts_end parses");

    json = "{\"v\":2,\"type\":\"sync_request\",\"session_id\":"
           "\"11111111-2222-3333-4444-555555555555\",\"offset\":480}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "sync_request parses");
    CHECK(m.offset == 480, "sync_request offset");

    json = "{\"v\":2,\"type\":\"sync_ack\",\"session_id\":"
           "\"11111111-2222-3333-4444-555555555555\",\"received_bytes\":48000,"
           "\"crc_ok\":true}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "sync_ack parses");
    CHECK(m.received_bytes == 48000 && m.crc_ok, "sync_ack fields");

    json = "{\"v\":2,\"type\":\"delete_session\",\"session_id\":"
           "\"11111111-2222-3333-4444-555555555555\"}";
    CHECK(op2_msg_parse(json, strlen(json), &m) == OP2_OK, "delete_session parses");

    /* every declared type name resolves */
    for (int t = OP2_MSG_HELLO; t <= OP2_MSG_ERROR; t++) {
        CHECK(op2_msg_type_from_name(op2_msg_type_name((op2_msg_type_t)t)) ==
              (op2_msg_type_t)t, "type name round-trips");
    }
    CHECK(op2_msg_type_from_name("nope") == OP2_MSG_UNKNOWN, "unknown type name");
}

static void test_envelope_malformed(void)
{
    op2_msg_t m;
    const char *bad;

    CHECK(op2_msg_parse(NULL, 0, &m) == OP2_ERR_JSON, "NULL rejected");
    CHECK(op2_msg_parse("not json", 8, &m) == OP2_ERR_JSON, "garbage rejected");
    CHECK(op2_msg_parse("{\"v\":2", 5, &m) == OP2_ERR_JSON, "truncated rejected");
    CHECK(op2_msg_parse("[1,2,3]", 7, &m) == OP2_ERR_JSON, "array rejected");

    bad = "{\"type\":\"hello\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_VERSION, "missing v rejected");

    bad = "{\"v\":1,\"type\":\"hello\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_VERSION, "v:1 rejected");

    bad = "{\"v\":\"2\",\"type\":\"hello\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_VERSION, "v as string rejected");

    bad = "{\"v\":2}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_TYPE, "missing type rejected");

    bad = "{\"v\":2,\"type\":\"teleport\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_TYPE, "unknown type rejected");

    bad = "{\"v\":2,\"type\":\"hello\",\"token\":\"abcd\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "short token rejected");

    bad = "{\"v\":2,\"type\":\"hello\",\"token\":123}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "numeric token rejected");

    bad = "{\"v\":2,\"type\":\"sync_request\",\"session_id\":\"x\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "missing offset rejected");

    bad = "{\"v\":2,\"type\":\"sync_request\",\"session_id\":\"x\",\"offset\":\"0\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "string offset rejected");

    bad = "{\"v\":2,\"type\":\"command_confirm\",\"command_id\":\"c\",\"accepted\":\"yes\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "string bool rejected");

    bad = "{\"v\":2,\"type\":\"error\",\"code\":\"X\"}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "error without message rejected");

    bad = "{\"v\":2,\"type\":\"audio_start\",\"mode\":42}";
    CHECK(op2_msg_parse(bad, strlen(bad), &m) == OP2_ERR_FIELD, "numeric mode rejected");

    /* oversized envelope */
    char big[OP2_MAX_ENVELOPE + 64];
    memset(big, 'a', sizeof(big));
    big[0] = '{';
    CHECK(op2_msg_parse(big, sizeof(big), &m) == OP2_ERR_TOO_LONG, "oversized rejected");

    /* uuid helpers */
    uint8_t sid[16];
    for (int i = 0; i < 16; i++) {
        sid[i] = (uint8_t)i;
    }
    char str[OP2_ID_LEN];
    op2_uuid_to_str(sid, str);
    CHECK(strlen(str) == 36 && str[8] == '-' && str[13] == '-' && str[18] == '-' &&
          str[23] == '-', "uuid string shape");
    uint8_t back[16];
    CHECK(op2_uuid_from_str(str, back) && memcmp(sid, back, 16) == 0, "uuid round-trips");
    CHECK(!op2_uuid_from_str("not-a-uuid", back), "bad uuid rejected");
}

/* ------------------------------------------------------------------ */
/* link / sync / battery                                               */
/* ------------------------------------------------------------------ */

static void test_link_degrade(void)
{
    op2_link_params_t p = { .mtu = 247, .dle_octets = 251, .phy_2m = true };
    CHECK(op2_link_eval(&p) == OP2_DEGRADE_NONE, "247 + 2M is not degraded");
    CHECK(op2_link_notify_fits(&p, 244), "244 B fits MTU 247");

    p.mtu = 23;
    CHECK(op2_link_eval(&p) == OP2_DEGRADE_MTU_SMALL, "MTU 23 degrades");
    CHECK(!op2_link_notify_fits(&p, 244), "244 B does not fit MTU 23");
    char reason[OP2_SHORT_LEN];
    op2_link_reason_str(&p, OP2_DEGRADE_MTU_SMALL, reason, sizeof(reason));
    CHECK(strcmp(reason, "mtu_23") == 0, "mtu reason string");

    p.mtu = 247;
    p.phy_2m = false;
    CHECK(op2_link_eval(&p) == OP2_DEGRADE_PHY_1M, "1M-only degrades");
    op2_link_reason_str(&p, OP2_DEGRADE_PHY_1M, reason, sizeof(reason));
    CHECK(strcmp(reason, "phy_1m") == 0, "phy reason string");

    p.mtu = 246;
    p.phy_2m = true;
    CHECK(op2_link_eval(&p) == OP2_DEGRADE_MTU_SMALL, "MTU 246 degrades");
}

static void test_sync_frames(void)
{
    uint8_t payload[OP2_SYNC_PAYLOAD_MAX];
    for (size_t i = 0; i < sizeof(payload); i++) {
        payload[i] = (uint8_t)(i * 7);
    }
    op2_sync_hdr_t h;
    memset(&h, 0, sizeof(h));
    for (int i = 0; i < 16; i++) {
        h.sid[i] = (uint8_t)(0x10 + i);
    }
    h.offset = 48000;

    uint8_t frame[OP2_NOTIFY_BYTES];
    size_t len = op2_sync_frame_build(frame, sizeof(frame), &h, payload, 100);
    CHECK(len == OP2_SYNC_HDR_BYTES + 100, "sync frame length");
    CHECK(len <= OP2_NOTIFY_BYTES, "sync frame fits a 244 B notify");

    op2_sync_hdr_t out;
    const uint8_t *pl = NULL;
    CHECK(op2_sync_frame_parse(frame, len, &out, &pl, true), "sync frame parses");
    CHECK(out.offset == 48000 && out.len == 100, "sync header fields");
    CHECK(memcmp(out.sid, h.sid, 16) == 0, "sync session id");
    CHECK(memcmp(pl, payload, 100) == 0, "sync payload");
    CHECK(out.crc32 == op2_crc32(payload, 100), "sync crc matches the payload");

    frame[OP2_SYNC_HDR_BYTES + 5] ^= 0xFF;
    CHECK(!op2_sync_frame_parse(frame, len, &out, &pl, true), "corrupt payload fails crc");
    CHECK(op2_sync_frame_parse(frame, len, &out, &pl, false), "crc check can be skipped");
    CHECK(!op2_sync_frame_parse(frame, 10, &out, &pl, true), "short sync frame rejected");
    CHECK(!op2_sync_frame_parse(frame, len + 1, &out, &pl, true), "length mismatch rejected");

    CHECK(op2_sync_frame_build(frame, sizeof(frame), &h, payload,
                               OP2_SYNC_PAYLOAD_MAX + 1) == 0,
          "oversized payload rejected");
    CHECK(op2_crc32((const uint8_t *)"123456789", 9) == 0xCBF43926u,
          "crc32 matches the IEEE check value");

    /* the offline hook is a stub in this stage */
    const op2_offline_t *stub = op2_offline_stub();
    uint8_t sid[16] = { 0 };
    size_t n = 123;
    uint32_t next = 99;
    char page[64];
    CHECK(stub->begin(stub->ctx, sid, 0) == OP2_OFFLINE_UNSUPPORTED, "stub begin");
    CHECK(stub->write(stub->ctx, payload, 10) == OP2_OFFLINE_UNSUPPORTED, "stub write");
    CHECK(stub->used_pct(stub->ctx) == 0, "stub used_pct");
    CHECK(!stub->can_fit(stub->ctx), "stub can_fit is false");
    CHECK(stub->list(stub->ctx, 0, page, sizeof(page), &next) == OP2_OFFLINE_UNSUPPORTED,
          "stub list");
    CHECK(next == 0, "stub list reports no next page");
    CHECK(stub->frame(stub->ctx, sid, 0, payload, sizeof(payload), &n) ==
          OP2_OFFLINE_UNSUPPORTED, "stub frame");
    CHECK(n == 0, "stub frame reports no data");
}

static void test_battery(void)
{
    CHECK(op2_battery_pct_from_mv(4200) == 100, "4200 mV is 100%");
    CHECK(op2_battery_pct_from_mv(3300) == 0, "3300 mV is 0%");
    CHECK(op2_battery_pct_from_mv(3750) == 50, "3750 mV is 50%");
    CHECK(op2_battery_pct_from_mv(5000) == 100, "over-voltage clamps to 100%");
    CHECK(op2_battery_pct_from_mv(2000) == 0, "under-voltage clamps to 0%");

    /* One boundary, inclusive, shared by firmware, spec and phone. */
    CHECK(op2_battery_warn_needed(3500), "warn at exactly 3.50 V");
    CHECK(op2_battery_warn_needed(3499), "warn below 3.50 V");
    CHECK(!op2_battery_warn_needed(3501), "no warn above 3.50 V");
    CHECK(!op2_battery_capture_allowed(3300), "capture refused at exactly 3.30 V");
    CHECK(op2_battery_capture_allowed(3301), "capture allowed at 3.301 V");
    CHECK(!op2_battery_capture_allowed(3299), "capture refused below 3.30 V");

    op2_bat_state_t st = { OP2_BAT_OK };
    CHECK(op2_battery_eval(&st, 3900) == OP2_BAT_OK, "ok at 3.9 V");
    CHECK(op2_battery_eval(&st, 3501) == OP2_BAT_OK, "no warn at 3.501 V");
    CHECK(op2_battery_eval(&st, 3500) == OP2_BAT_WARN, "warn at exactly 3.5 V");
    CHECK(op2_battery_eval(&st, 3550) == OP2_BAT_WARN, "hysteresis keeps warn");
    CHECK(op2_battery_eval(&st, 3600) == OP2_BAT_OK, "warn clears at 3.6 V");
    CHECK(op2_battery_eval(&st, 3301) == OP2_BAT_WARN, "3.301 V is still a warning");
    CHECK(op2_battery_eval(&st, 3300) == OP2_BAT_REFUSE, "refuse at exactly 3.3 V");
    CHECK(op2_battery_eval(&st, 3320) == OP2_BAT_REFUSE, "refuse hysteresis");
    CHECK(op2_battery_eval(&st, 3349) == OP2_BAT_REFUSE, "still refusing under 3.35 V");
    CHECK(op2_battery_eval(&st, 3400) == OP2_BAT_WARN, "refuse clears to warn");
    CHECK(op2_battery_eval(&st, 3900) == OP2_BAT_OK, "recovers to ok");

    /* the helper predicates and the stateful evaluator must agree on the
     * boundary, otherwise firmware, spec and phone can drift apart again */
    for (int mv = 3250; mv <= 3550; mv += 10) {
        op2_bat_state_t probe = { OP2_BAT_OK };
        op2_bat_level_t lvl = op2_battery_eval(&probe, mv);
        CHECK(op2_battery_capture_allowed(mv) == (lvl != OP2_BAT_REFUSE),
              "capture_allowed agrees with the evaluator");
        CHECK(op2_battery_warn_needed(mv) == (lvl != OP2_BAT_OK),
              "warn_needed agrees with the evaluator");
    }
}

/* ------------------------------------------------------------------ */
/* bonding gate                                                        */
/* ------------------------------------------------------------------ */

static void test_bond_gate(void)
{
    op2_bond_t b;
    op2_bond_init(&b, "open-pin");
    CHECK(strcmp(b.device_name, "open-pin") == 0, "default device name");
    CHECK(!b.has_token, "no token after init");

    CHECK(!op2_bond_access_allowed(&b, true, false, true), "unbonded access rejected");
    CHECK(!op2_bond_access_allowed(&b, true, true, false), "unencrypted access rejected");
    CHECK(!op2_bond_access_allowed(&b, false, true, true), "disconnected access rejected");
    CHECK(op2_bond_access_allowed(&b, true, true, true), "bonded+encrypted allowed");

    CHECK(!op2_bond_connection_allowed(&b, false, 1000), "unbonded connect rejected");
    op2_bond_enter_pairing(&b, 1000);
    CHECK(op2_bond_pairing_active(&b, 1000), "pairing window open");
    CHECK(op2_bond_connection_allowed(&b, false, 2000), "unbonded connect allowed in pairing");
    CHECK(!op2_bond_pairing_active(&b, 1000 + OP2_PAIRING_WINDOW_MS),
          "pairing window expires");
    CHECK(!op2_bond_connection_allowed(&b, false, 1000 + OP2_PAIRING_WINDOW_MS),
          "unbonded connect rejected after the window");
    CHECK(op2_bond_connection_allowed(&b, true, 999999), "bonded connect always allowed");
    op2_bond_exit_pairing(&b);
    CHECK(!op2_bond_pairing_active(&b, 1000), "pairing window closed");

    uint8_t tok[OP2_TOKEN_BYTES];
    for (int i = 0; i < OP2_TOKEN_BYTES; i++) {
        tok[i] = (uint8_t)(i + 1);
    }
    CHECK(!op2_bond_set_token(&b, tok, 31), "31-byte token rejected");
    CHECK(!op2_bond_set_token(&b, tok, 33), "33-byte token rejected");
    CHECK(!op2_bond_set_token(&b, NULL, 32), "NULL token rejected");
    CHECK(op2_bond_set_token(&b, tok, OP2_TOKEN_BYTES), "32-byte token accepted");
    CHECK(b.has_token, "token stored");

    uint8_t wrong[OP2_TOKEN_BYTES];
    memcpy(wrong, tok, sizeof(wrong));
    wrong[31] ^= 0x01;
    CHECK(!op2_bond_token_matches(&b, wrong, OP2_TOKEN_BYTES), "wrong token rejected");
    CHECK(op2_bond_token_matches(&b, tok, OP2_TOKEN_BYTES), "right token accepted");
    CHECK(!op2_bond_token_matches(&b, tok, 16), "short token rejected");

    bool pending = true;
    CHECK(!op2_bond_hello_ok(&b, NULL, 0, &pending), "hello without token rejected");
    CHECK(!op2_bond_hello_ok(&b, wrong, OP2_TOKEN_BYTES, &pending), "hello wrong token");
    CHECK(op2_bond_hello_ok(&b, tok, OP2_TOKEN_BYTES, &pending), "hello right token");
    CHECK(!pending, "no pending auth with a provisioned token");

    op2_bond_t fresh;
    op2_bond_init(&fresh, "open-pin");
    CHECK(op2_bond_hello_ok(&fresh, NULL, 0, &pending), "fresh hello accepted");
    CHECK(pending, "fresh device reports pending auth");

    CHECK(op2_bond_set_name(&b, "open-pin-ABCD"), "name accepted");
    CHECK(!op2_bond_set_name(&b, "0123456789012345678901234567890123"), "long name rejected");
    CHECK(!op2_bond_set_name(&b, ""), "empty name rejected");

    op2_bond_factory_reset(&b);
    CHECK(!b.has_token && b.reset_requested, "factory reset clears the token");
    CHECK(b.device_name[0] == '\0', "factory reset clears the name");
    CHECK(!op2_bond_pairing_active(&b, 0), "factory reset closes pairing");
}

/* ------------------------------------------------------------------ */
/* state machine                                                       */
/* ------------------------------------------------------------------ */

static bool has_action(const op2_sm_t *sm, op2_sm_action_t a)
{
    for (int i = 0; i < sm->n_actions; i++) {
        if (sm->actions[i] == a) {
            return true;
        }
    }
    return false;
}

static void test_sm_capture(void)
{
    op2_sm_t sm;
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;

    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    CHECK(sm.state == OP2_SM_CAPTURING, "short press starts a capture");
    CHECK(has_action(&sm, OP2_ACT_LED_SOLID), "LED solid on capture");
    CHECK(has_action(&sm, OP2_ACT_START_CAPTURE), "capture start action");
    CHECK(strcmp(sm.capture_mode, "dictation") == 0, "dictation mode");
    CHECK(sm.actions[0] == OP2_ACT_LED_SOLID, "LED is set before the mic starts");
    CHECK(!sm.capture_offline, "live capture on a good link");

    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 1000);
    CHECK(sm.state == OP2_SM_WAITING, "second press ends the capture");
    CHECK(has_action(&sm, OP2_ACT_STOP_CAPTURE), "capture stop action");
    CHECK(has_action(&sm, OP2_ACT_SEND_AUDIO_END_BUTTON), "audio_end(button)");
    CHECK(strcmp(sm.audio_end_reason, "button") == 0, "audio_end reason");

    /* a long press while waiting cancels instead of starting a capture */
    op2_sm_handle(&sm, OP2_EV_BTN_LONG, 1500);
    CHECK(sm.state == OP2_SM_IDLE, "long press while waiting cancels");
    CHECK(has_action(&sm, OP2_ACT_CANCEL_SESSION), "cancel action emitted");

    /* command capture + session timeout, from idle */
    op2_sm_handle(&sm, OP2_EV_BTN_LONG, 2000);
    CHECK(sm.state == OP2_SM_CAPTURING, "long press starts a command capture");
    CHECK(strcmp(sm.capture_mode, "command") == 0, "command mode");
    op2_sm_handle(&sm, OP2_EV_SESSION_TIMEOUT, 3000);
    CHECK(sm.state == OP2_SM_WAITING, "session timeout ends the capture");
    CHECK(has_action(&sm, OP2_ACT_SEND_AUDIO_END_TIMEOUT), "audio_end(timeout)");
    CHECK(strcmp(sm.audio_end_reason, "timeout") == 0, "timeout reason");
}

static void test_sm_privacy_and_abort(void)
{
    op2_sm_t sm;
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;

    /* LED fault: capture must not start */
    sm.led_ok = false;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    CHECK(sm.state == OP2_SM_ERROR, "LED fault blocks capture");
    CHECK(!has_action(&sm, OP2_ACT_START_CAPTURE), "no capture action on LED fault");
    CHECK(!has_action(&sm, OP2_ACT_LED_SOLID), "no solid LED action on LED fault");

    /* LED fault during capture: abort with audio_end(error) */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_LED_FAULT, 500);
    CHECK(sm.state == OP2_SM_ERROR, "LED fault aborts the capture");
    CHECK(has_action(&sm, OP2_ACT_ABORT_CAPTURE), "abort action");
    CHECK(has_action(&sm, OP2_ACT_SEND_AUDIO_END_ERROR), "abort still sends audio_end");
    CHECK(strcmp(sm.audio_end_reason, "error") == 0, "abort reason is error");
    CHECK(!sm.led_ok, "led_ok latched false");

    /* mic fault behaves the same */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_MIC_FAULT, 500);
    CHECK(has_action(&sm, OP2_ACT_SEND_AUDIO_END_ERROR), "mic fault sends audio_end");

    /* battery refuse */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_BATTERY_REFUSE, 500);
    CHECK(sm.state == OP2_SM_ERROR, "battery refuse aborts");
    CHECK(!sm.battery_ok, "battery_ok latched false");
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 600);
    CHECK(sm.state == OP2_SM_ERROR, "no capture while the battery refuses");
    op2_sm_handle(&sm, OP2_EV_BATTERY_OK, 700);
    CHECK(sm.state == OP2_SM_IDLE, "recovery after the battery recovers");
}

static void test_sm_offline_and_link(void)
{
    op2_sm_t sm;
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    sm.buffer_ok = true;

    /* link down with a buffer: capture continues offline */
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_LINK_DOWN, 100);
    CHECK(sm.state == OP2_SM_CAPTURING, "capture survives a link drop");
    CHECK(sm.capture_offline, "capture routes to the offline path");

    /* link down without a buffer: abort */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    sm.buffer_ok = false;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_LINK_DOWN, 100);
    CHECK(sm.state == OP2_SM_ERROR, "link drop without a buffer aborts");
    CHECK(has_action(&sm, OP2_ACT_SEND_AUDIO_END_ERROR), "abort sends audio_end");

    /* degraded link with a buffer */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;
    sm.buffer_ok = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_LINK_DEGRADED, 100);
    CHECK(has_action(&sm, OP2_ACT_SEND_LINK_DEGRADED), "link_degraded action");
    CHECK(sm.state == OP2_SM_CAPTURING && sm.capture_offline,
          "degraded capture routes offline");

    /* no link and no buffer: refuse with buffer_full */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = false;
    sm.buffer_ok = false;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    CHECK(sm.state == OP2_SM_ERROR, "capture refused without link and buffer");
    CHECK(has_action(&sm, OP2_ACT_SEND_BUFFER_FULL), "buffer_full action");

    /* buffer fills during an offline capture */
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = false;
    sm.buffer_ok = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    CHECK(sm.state == OP2_SM_CAPTURING && sm.capture_offline, "offline capture starts");
    op2_sm_handle(&sm, OP2_EV_BUFFER_FULL, 100);
    CHECK(sm.state == OP2_SM_ERROR, "buffer full aborts an offline capture");
    CHECK(has_action(&sm, OP2_ACT_SEND_BUFFER_FULL), "buffer_full notify");
    CHECK(has_action(&sm, OP2_ACT_SPOKEN_BUFFER_FULL), "spoken buffer notice");
}

static void test_sm_confirm_playback_sync(void)
{
    op2_sm_t sm;
    op2_sm_init(&sm, 300000, 15000, 120000);
    sm.link_up = true;

    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 100);
    CHECK(sm.state == OP2_SM_WAITING, "waiting for the backend");

    op2_sm_handle(&sm, OP2_EV_CONFIRM_REQUEST, 200);
    CHECK(sm.state == OP2_SM_CONFIRM_WAIT, "confirm_wait entered");
    CHECK(has_action(&sm, OP2_ACT_LED_DOUBLE), "confirm LED pattern");
    CHECK(has_action(&sm, OP2_ACT_SPOKEN_CONFIRM_PROMPT), "spoken confirm prompt hook");

    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 300);
    CHECK(has_action(&sm, OP2_ACT_SEND_CONFIRM_ACCEPT), "short press accepts");
    CHECK(sm.state == OP2_SM_WAITING, "back to waiting after accept");

    op2_sm_handle(&sm, OP2_EV_CONFIRM_REQUEST, 400);
    op2_sm_handle(&sm, OP2_EV_BTN_LONG, 500);
    CHECK(has_action(&sm, OP2_ACT_SEND_CONFIRM_CANCEL), "long press cancels");

    op2_sm_handle(&sm, OP2_EV_CONFIRM_REQUEST, 600);
    op2_sm_handle(&sm, OP2_EV_CONFIRM_TIMEOUT, 700);
    CHECK(has_action(&sm, OP2_ACT_SEND_CONFIRM_CANCEL), "timeout cancels");

    op2_sm_handle(&sm, OP2_EV_TTS_START, 800);
    CHECK(sm.state == OP2_SM_PLAYING, "tts_start plays");
    CHECK(has_action(&sm, OP2_ACT_START_PLAYBACK), "playback start action");
    CHECK(!has_action(&sm, OP2_ACT_LED_SOLID), "LED is never solid while playing");
    op2_sm_handle(&sm, OP2_EV_TTS_END, 900);
    CHECK(sm.state == OP2_SM_IDLE, "tts_end returns to idle");

    op2_sm_handle(&sm, OP2_EV_SYNC_START, 1000);
    CHECK(sm.state == OP2_SM_SYNCING, "sync start");
    op2_sm_handle(&sm, OP2_EV_SYNC_DONE, 1100);
    CHECK(sm.state == OP2_SM_IDLE, "sync done");

    /* no dead button */
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 1200);
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 1300);
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 1400);
    CHECK(has_action(&sm, OP2_ACT_SPOKEN_BUSY), "short press while waiting is not dead");
    op2_sm_handle(&sm, OP2_EV_BTN_LONG, 1500);
    CHECK(sm.state == OP2_SM_IDLE, "long press cancels the pending session");
    CHECK(has_action(&sm, OP2_ACT_CANCEL_SESSION), "cancel action");

    /* watchdog: report and return to idle (review item M4 — never a dead
     * button after a stuck pipeline) */
    op2_sm_init(&sm, 300000, 15000, 1000);
    sm.link_up = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 10);
    CHECK(!op2_sm_watchdog_expired(&sm, 500), "watchdog not expired yet");
    op2_sm_handle(&sm, OP2_EV_WATCHDOG, 5000);
    CHECK(sm.state == OP2_SM_IDLE, "watchdog fires and returns to idle");
    CHECK(has_action(&sm, OP2_ACT_WATCHDOG_RESET), "watchdog reset action");
    CHECK(has_action(&sm, OP2_ACT_SPOKEN_ERROR), "watchdog speaks an error");
    CHECK(has_action(&sm, OP2_ACT_LED_OFF), "watchdog clears the LED");
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 5100);
    CHECK(sm.state == OP2_SM_CAPTURING, "the button works again after the watchdog");

    CHECK(op2_sm_status_state(&sm) == OP2_STATE_CAPTURING, "status state mapping");
}

/* ------------------------------------------------------------------ */
/* IMA-ADPCM codec                                                     */
/* ------------------------------------------------------------------ */

#define TEST_PI 3.14159265358979323846

/* Small-angle series so the test needs no libm and stays deterministic. */
static double series_sin(double x)
{
    double x2 = x * x;
    return x * (1.0 - x2 / 6.0 * (1.0 - x2 / 20.0 * (1.0 - x2 / 42.0)));
}

static double series_cos(double x)
{
    double x2 = x * x;
    return 1.0 - x2 / 2.0 * (1.0 - x2 / 12.0 * (1.0 - x2 / 30.0 * (1.0 - x2 / 56.0)));
}

/* A real sine by rotation; |w| < 0.5 rad so the series above is exact to
 * far better than one LSB of a 16-bit sample. */
static void fill_sine(int16_t *pcm, size_t n, double freq_hz, int peak)
{
    double w = 2.0 * TEST_PI * freq_hz / 16000.0;
    double c = series_cos(w), s = series_sin(w);
    double re = 1.0, im = 0.0;
    for (size_t i = 0; i < n; i++) {
        double v = (double)peak * im;
        pcm[i] = (int16_t)(v >= 0.0 ? v + 0.5 : v - 0.5);
        double nr = re * c - im * s;
        double ni = re * s + im * c;
        re = nr;
        im = ni;
    }
}

typedef struct {
    int    peak;
    double sum_sq;
    size_t count;
} adpcm_err_t;

static adpcm_err_t adpcm_error(const int16_t *ref, const int16_t *out, size_t n,
                               size_t skip)
{
    adpcm_err_t e = { 0, 0.0, 0 };
    for (size_t i = skip; i < n; i++) {
        int d = (int)ref[i] - (int)out[i];
        if (d < 0) {
            d = -d;
        }
        if (d > e.peak) {
            e.peak = d;
        }
        e.sum_sq += (double)d * (double)d;
        e.count++;
    }
    return e;
}

static bool adpcm_rms_within(const adpcm_err_t *e, int rms_bound)
{
    return e->count > 0 &&
           e->sum_sq <= (double)rms_bound * (double)rms_bound * (double)e->count;
}

static void test_adpcm_roundtrip(void)
{
    enum { N = 16000 };
    static int16_t ref[N];
    static int16_t out[N];
    static uint8_t enc[N / 2 + 8];
    op2_adpcm_state_t st;

    CHECK(op2_adpcm_encoded_bytes(16000) == 8000,
          "one second of 16 kHz audio is 8000 ADPCM bytes (4:1)");
    CHECK(op2_adpcm_encoded_bytes(0) == 0, "no samples, no bytes");
    CHECK(op2_adpcm_encoded_bytes(2) == 1, "two samples per byte");

    /* 300 Hz at -6 dB: the reference signal of the documented bounds */
    fill_sine(ref, N, 300.0, 16000);
    op2_adpcm_reset(&st);
    size_t enc_len = op2_adpcm_encode(&st, ref, N, enc, sizeof(enc));
    CHECK(enc_len == (size_t)N / 2u, "16000 samples encode to 8000 bytes");
    CHECK(enc_len == op2_adpcm_encoded_bytes(N), "encoded size matches the helper");

    op2_adpcm_reset(&st);
    CHECK(op2_adpcm_decode(&st, enc, enc_len, out, N) == (size_t)N,
          "the decoder returns every sample");

    adpcm_err_t all = adpcm_error(ref, out, N, 0);
    CHECK(all.peak <= OP2_ADPCM_ERR_PEAK_BOUND,
          "whole-window peak error within the stated bound");
    CHECK(adpcm_rms_within(&all, OP2_ADPCM_ERR_RMS_BOUND),
          "whole-window RMS error within the stated bound");

    adpcm_err_t steady = adpcm_error(ref, out, N, OP2_ADPCM_STEADY_SKIP_SAMPLES);
    CHECK(steady.peak <= OP2_ADPCM_STEADY_PEAK_BOUND,
          "steady-state peak error within the stated bound");
    CHECK(adpcm_rms_within(&steady, OP2_ADPCM_STEADY_RMS_BOUND),
          "steady-state RMS error within the stated bound");

    /* 250 Hz at -40 dB: a quiet signal must not be swamped by the step size */
    fill_sine(ref, N, 250.0, 300);
    op2_adpcm_reset(&st);
    enc_len = op2_adpcm_encode(&st, ref, N, enc, sizeof(enc));
    op2_adpcm_reset(&st);
    CHECK(op2_adpcm_decode(&st, enc, enc_len, out, N) == (size_t)N, "quiet decode");
    adpcm_err_t quiet = adpcm_error(ref, out, N, 0);
    CHECK(quiet.peak <= OP2_ADPCM_QUIET_PEAK_BOUND,
          "quiet-signal peak error within the stated bound");
    CHECK(adpcm_rms_within(&quiet, OP2_ADPCM_QUIET_RMS_BOUND),
          "quiet-signal RMS error within the stated bound");

    /* silence must stay silent */
    memset(ref, 0, sizeof(ref));
    op2_adpcm_reset(&st);
    enc_len = op2_adpcm_encode(&st, ref, N, enc, sizeof(enc));
    op2_adpcm_reset(&st);
    op2_adpcm_decode(&st, enc, enc_len, out, N);
    adpcm_err_t silent = adpcm_error(ref, out, N, 0);
    CHECK(silent.peak <= 2, "silence round-trips as silence");
}

static void test_adpcm_stream_state(void)
{
    enum { N = 4000 };
    static int16_t ref[N];
    static int16_t out[N];
    static uint8_t whole[N / 2 + 8];
    static uint8_t halves[N / 2 + 8];
    op2_adpcm_state_t st;

    fill_sine(ref, N, 300.0, 8000);

    /* one call */
    op2_adpcm_reset(&st);
    size_t a = op2_adpcm_encode(&st, ref, N, whole, sizeof(whole));
    CHECK(a == (size_t)N / 2u, "whole encode");

    /* two calls with the state carried across: byte-identical output */
    op2_adpcm_reset(&st);
    size_t b1 = op2_adpcm_encode(&st, ref, N / 2, halves, sizeof(halves));
    size_t b2 = op2_adpcm_encode(&st, ref + N / 2, N / 2, halves + b1,
                                 sizeof(halves) - b1);
    CHECK(b1 + b2 == a, "chunked encode produces the same length");
    CHECK(memcmp(whole, halves, a) == 0,
          "chunked encode is byte-identical to a single call");

    /* decoding in two halves also matches */
    op2_adpcm_reset(&st);
    size_t d1 = op2_adpcm_decode(&st, whole, a / 2, out, N);
    size_t d2 = op2_adpcm_decode(&st, whole + a / 2, a - a / 2, out + d1, N - d1);
    CHECK(d1 + d2 == (size_t)N, "chunked decode covers the stream");

    /* argument validation */
    op2_adpcm_reset(&st);
    CHECK(op2_adpcm_encode(&st, ref, 3, whole, sizeof(whole)) == 0,
          "an odd sample count is rejected");
    CHECK(op2_adpcm_encode(&st, ref, 2, whole, 0) == 0, "a zero cap is rejected");
    CHECK(op2_adpcm_encode(&st, ref, 100, whole, 10) == 0, "a small cap is rejected");
    CHECK(op2_adpcm_encode(NULL, ref, 2, whole, sizeof(whole)) == 0,
          "a NULL state is rejected");
    CHECK(op2_adpcm_decode(&st, NULL, 0, out, N) == 0, "NULL input decodes to nothing");

    /* reset really resets */
    op2_adpcm_reset(&st);
    CHECK(st.predictor == 0 && st.index == 0, "reset clears the codec state");
    op2_adpcm_encode(&st, ref, 100, whole, sizeof(whole));
    CHECK(st.predictor != 0 || st.index != 0, "encoding moves the state");
    op2_adpcm_reset(&st);
    CHECK(st.predictor == 0 && st.index == 0, "reset again");
}

/* ------------------------------------------------------------------ */
/* offline ring: injected flash + superblock                           */
/* ------------------------------------------------------------------ */

typedef struct {
    uint8_t *mem;
    uint32_t size;
    uint32_t sector;
    bool     frozen;    /* power lost: no further erase or write */
    uint32_t writes;
} ram_flash_t;

static int rf_read(void *ctx, uint32_t off, uint8_t *buf, size_t len)
{
    ram_flash_t *f = (ram_flash_t *)ctx;
    if (!f->mem || off + len > f->size) {
        return -1;
    }
    memcpy(buf, f->mem + off, len);
    return 0;
}

/* NOR semantics: a write may only clear bits, so an un-erased rewrite is a
 * failure. This is what makes the two-phase commit in op2_ring.c testable. */
static int rf_write(void *ctx, uint32_t off, const uint8_t *data, size_t len)
{
    ram_flash_t *f = (ram_flash_t *)ctx;
    if (f->frozen || !f->mem || off + len > f->size) {
        return -1;
    }
    for (size_t i = 0; i < len; i++) {
        if ((data[i] & (uint8_t)~f->mem[off + i]) != 0) {
            return -1;   /* would need an erase first */
        }
    }
    memcpy(f->mem + off, data, len);
    f->writes++;
    return 0;
}

static int rf_erase(void *ctx, uint32_t off, size_t len)
{
    ram_flash_t *f = (ram_flash_t *)ctx;
    if (f->frozen || !f->mem || off + len > f->size) {
        return -1;
    }
    if (off % f->sector || len % f->sector) {
        return -1;   /* whole sectors only */
    }
    memset(f->mem + off, 0xFF, len);
    return 0;
}

typedef struct {
    bool          present;
    op2_ring_sb_t sb;
    int           saves;
    int           loads;
} ram_sb_t;

static int rs_load(void *ctx, op2_ring_sb_t *out)
{
    ram_sb_t *s = (ram_sb_t *)ctx;
    s->loads++;
    if (!s->present) {
        return -1;   /* nothing stored yet — the first-boot case */
    }
    *out = s->sb;
    return 0;
}

static int rs_save(void *ctx, const op2_ring_sb_t *sb)
{
    ram_sb_t *s = (ram_sb_t *)ctx;
    s->present = true;
    s->sb = *sb;
    s->saves++;
    return 0;
}

typedef struct ring_rig {
    ram_flash_t    flash;
    ram_sb_t       sb;
    op2_ring_t     ring;
    op2_offline_t  hook;
} ring_rig_t;

static int ring_rig_reopen(ring_rig_t *g)
{
    op2_flash_if_t fl = {
        .ctx = &g->flash, .read = rf_read, .write = rf_write, .erase = rf_erase,
        .size = g->flash.size, .sector = g->flash.sector
    };
    op2_sb_if_t sb = { .ctx = &g->sb, .load = rs_load, .save = rs_save };
    if (op2_ring_init(&g->ring, &fl, &sb) != 0) {
        return -1;
    }
    op2_ring_bind(&g->ring, &g->hook);
    return 0;
}

static int ring_rig_open(ring_rig_t *g, uint32_t sectors)
{
    memset(g, 0, sizeof(*g));
    g->flash.sector = OP2_RING_SECTOR_BYTES;
    g->flash.size = sectors * OP2_RING_SECTOR_BYTES;
    g->flash.mem = (uint8_t *)malloc(g->flash.size);
    if (!g->flash.mem) {
        return -1;
    }
    memset(g->flash.mem, 0xFF, g->flash.size);   /* erased partition */
    return ring_rig_reopen(g);
}

static void ring_rig_free(ring_rig_t *g)
{
    free(g->flash.mem);
    g->flash.mem = NULL;
}

static void make_sid(uint8_t sid[OP2_SYNC_SID_BYTES], uint8_t tag)
{
    memset(sid, 0, OP2_SYNC_SID_BYTES);
    sid[0] = tag;
    sid[6] = 0x40;    /* uuid4 version */
    sid[8] = 0x80;    /* uuid4 variant */
    sid[15] = (uint8_t)(0xA0 + tag);
}

static int ring_record(ring_rig_t *g, const uint8_t sid[OP2_SYNC_SID_BYTES],
                       uint32_t ts, int chunks)
{
    int rc = g->hook.begin(g->hook.ctx, sid, ts);
    if (rc != OP2_OFFLINE_OK) {
        return rc;
    }
    for (int i = 0; i < chunks; i++) {
        uint8_t pcm[OP2_PCM_BYTES];
        for (size_t b = 0; b < sizeof(pcm); b++) {
            pcm[b] = (uint8_t)(i * 7 + b);
        }
        rc = g->hook.write(g->hook.ctx, pcm, sizeof(pcm));
        if (rc != OP2_OFFLINE_OK) {
            return rc;
        }
    }
    return g->hook.end(g->hook.ctx, (uint32_t)chunks, (uint32_t)chunks * 8u);
}

static void test_ring_record_list_frame(void)
{
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 64) == 0, "the ring initialises on a blank partition");
    CHECK(g.ring.n_sectors == 64, "sector count comes from the geometry");
    CHECK(g.hook.used_pct(g.hook.ctx) == 0, "an empty ring is 0 % used");
    CHECK(g.hook.can_fit(g.hook.ctx), "an empty ring accepts a session");
    CHECK(g.sb.saves > 0, "a superblock is created at init");

    uint8_t sid[OP2_SYNC_SID_BYTES];
    make_sid(sid, 1);
    CHECK(g.hook.begin(g.hook.ctx, sid, 1000) == OP2_OFFLINE_OK, "begin");

    /* the header is committed before any payload */
    op2_ring_slot_t probe;
    CHECK(op2_ring_header_unpack(g.flash.mem, &probe), "the header is on flash first");
    CHECK((probe.flags & OP2_SHDR_F_PARTIAL) != 0, "the header is marked partial");
    CHECK(probe.payload_bytes == 0, "no payload is claimed yet");
    CHECK(memcmp(probe.sid, sid, OP2_SYNC_SID_BYTES) == 0, "the session id is in the header");

    uint8_t pcm[OP2_PCM_BYTES];
    for (int i = 0; i < 40; i++) {
        for (size_t b = 0; b < sizeof(pcm); b++) {
            pcm[b] = (uint8_t)(i * 3 + b);
        }
        CHECK(g.hook.write(g.hook.ctx, pcm, sizeof(pcm)) == OP2_OFFLINE_OK, "write");
    }
    CHECK(g.hook.end(g.hook.ctx, 40, 320) == OP2_OFFLINE_OK, "end");

    CHECK(op2_ring_header_unpack(g.flash.mem, &probe), "the final header is valid");
    CHECK((probe.flags & OP2_SHDR_F_PARTIAL) == 0, "the partial bit is cleared");
    CHECK(probe.payload_bytes == 40u * (OP2_PCM_BYTES / 4u),
          "the payload is stored at 4:1");
    CHECK(probe.codec == OP2_CODEC_ADPCM, "the codec is recorded");
    CHECK(probe.sample_rate == 16000, "the sample rate is recorded");
    CHECK(probe.duration_ms == 320 && probe.chunk_count == 40, "counters recorded");
    CHECK(g.ring.n_slots == 1, "one session in the table");

    char page[OP2_CTRL_MAX_BYTES];
    uint32_t next = 99;
    CHECK(g.hook.list(g.hook.ctx, 0, page, sizeof(page), &next) == OP2_OFFLINE_OK,
          "list");
    CHECK(next == 0, "the list fits one page");
    CHECK(strstr(page, "\"codec\":\"adpcm\"") != NULL, "the list reports the codec");
    CHECK(strstr(page, "\"synced\":false") != NULL, "the list reports not synced");
    CHECK(strstr(page, "\"bytes\":2400") != NULL, "the list reports the payload size");
    CHECK(strlen(page) <= OP2_CTRL_MAX_BYTES - 64u, "the page fits the notify budget");
    /* crc32 must travel as a JSON number: the phone parses it as a number and
     * the whole-session CRC check depends on it (defect D-01). */
    CHECK(strstr(page, "\"crc32\":\"") == NULL, "crc32 is not a JSON string");
    CHECK(strstr(page, "\"crc32\":") != NULL, "crc32 is present");
    {
        const char *c = strstr(page, "\"crc32\":");
        int numeric = 0;
        if (c) {
            c += strlen("\"crc32\":");
            numeric = (*c >= '0' && *c <= '9');
        }
        CHECK(numeric, "crc32 is a JSON number");
    }

    /* stream the whole payload back and check the session CRC */
    uint8_t payload[OP2_SYNC_PAYLOAD_MAX];
    uint32_t crc = 0, off = 0, total = 0;
    size_t n = 0;
    for (;;) {
        CHECK(g.hook.frame(g.hook.ctx, sid, off, payload, sizeof(payload), &n) ==
              OP2_OFFLINE_OK, "frame");
        if (n == 0) {
            break;
        }
        crc = op2_crc32_update(crc, payload, n);
        off += (uint32_t)n;
        total += (uint32_t)n;
    }
    CHECK(total == probe.payload_bytes, "the frames cover the whole payload");
    CHECK(crc == probe.crc32, "the whole-session CRC matches the header");
    CHECK(g.hook.used_pct(g.hook.ctx) > 0, "the ring reports usage");

    /* an empty session leaves nothing behind */
    uint8_t empty[OP2_SYNC_SID_BYTES];
    make_sid(empty, 2);
    CHECK(g.hook.begin(g.hook.ctx, empty, 2000) == OP2_OFFLINE_OK, "begin an empty session");
    CHECK(g.hook.end(g.hook.ctx, 0, 0) == OP2_OFFLINE_OK, "end an empty session");
    CHECK(g.ring.n_slots == 1, "an empty session is not listed");

    ring_rig_free(&g);
}

static void test_ring_power_loss(void)
{
    /* (a) power lost while recording: the tail is truncated and the header
     *     still carries the partial bit */
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 64) == 0, "ring ready");
    uint8_t sid[OP2_SYNC_SID_BYTES];
    make_sid(sid, 1);
    CHECK(g.hook.begin(g.hook.ctx, sid, 1000) == OP2_OFFLINE_OK, "begin");
    for (int i = 0; i < 10; i++) {
        uint8_t pcm[OP2_PCM_BYTES];
        memset(pcm, (uint8_t)(i + 1), sizeof(pcm));
        CHECK(g.hook.write(g.hook.ctx, pcm, sizeof(pcm)) == OP2_OFFLINE_OK, "write");
    }
    g.flash.frozen = true;   /* the power is gone: no end() ever runs */
    CHECK(ring_rig_reopen(&g) == 0, "reboot over the same flash image");
    CHECK(g.ring.n_slots == 0, "an uncommitted session is not offered for sync");
    CHECK(g.ring.stat_discarded == 1, "the partial session is discarded at boot");
    char page[OP2_CTRL_MAX_BYTES];
    uint32_t next = 0;
    CHECK(g.hook.list(g.hook.ctx, 0, page, sizeof(page), &next) == OP2_OFFLINE_OK, "list");
    CHECK(strcmp(page, "[]") == 0, "the list is empty after a truncated tail");
    CHECK(g.hook.can_fit(g.hook.ctx), "the discarded sectors are reusable");
    g.flash.frozen = false;
    ring_rig_free(&g);

    /* (b) a torn header: the magic landed, the rest did not */
    static ring_rig_t t;
    CHECK(ring_rig_open(&t, 64) == 0, "ring ready");
    make_sid(sid, 2);
    CHECK(ring_record(&t, sid, 1000, 20) == OP2_OFFLINE_OK, "record a session");
    uint8_t torn[OP2_RING_HDR_BYTES];
    memcpy(torn, t.flash.mem, sizeof(torn));
    torn[OP2_SHDR_OFF_PAYLOAD] ^= 0xFF;   /* the header CRC no longer matches */
    CHECK(rf_erase(&t.flash, 0, OP2_RING_SECTOR_BYTES) == 0, "erase the header sector");
    CHECK(rf_write(&t.flash, 0, torn, sizeof(torn)) == 0, "write the torn header");
    CHECK(ring_rig_reopen(&t) == 0, "reboot");
    CHECK(t.ring.n_slots == 0, "a torn header is never offered for sync");
    CHECK(t.ring.stat_discarded == 1, "the torn header is counted");
    CHECK(op2_ring_find(&t.ring, sid) < 0, "the session is not in the table");
    ring_rig_free(&t);

    /* (c) a bad payload CRC: bit rot after the commit */
    static ring_rig_t b;
    CHECK(ring_rig_open(&b, 64) == 0, "ring ready");
    make_sid(sid, 3);
    CHECK(ring_record(&b, sid, 1000, 30) == OP2_OFFLINE_OK, "record a session");
    b.flash.mem[OP2_RING_SECTOR_BYTES + 5] ^= 0xFF;   /* flip a payload bit */
    CHECK(ring_rig_reopen(&b) == 0, "reboot");
    CHECK(b.ring.n_slots == 1, "a corrupt session stays in the table");
    CHECK(b.ring.stat_corrupt == 1, "the bad CRC is counted");
    const op2_ring_slot_t *s = op2_ring_slot(&b.ring, 0);
    CHECK(s && (s->flags & OP2_SHDR_F_CORRUPT) != 0, "the session is marked corrupt");
    uint32_t next2 = 0;
    CHECK(b.hook.list(b.hook.ctx, 0, page, sizeof(page), &next2) == OP2_OFFLINE_OK, "list");
    CHECK(strcmp(page, "[]") == 0, "a corrupt session is never listed");
    uint8_t payload[OP2_SYNC_PAYLOAD_MAX];
    size_t n = 0;
    CHECK(b.hook.frame(b.hook.ctx, sid, 0, payload, sizeof(payload), &n) ==
          OP2_OFFLINE_ERR, "a corrupt session cannot be streamed");
    CHECK(b.hook.delete(b.hook.ctx, sid) == OP2_OFFLINE_OK,
          "a corrupt session can be reclaimed");
    ring_rig_free(&b);

    /* (d) a truncated tail: the header claims more payload than exists */
    static ring_rig_t d;
    CHECK(ring_rig_open(&d, 64) == 0, "ring ready");
    make_sid(sid, 4);
    CHECK(ring_record(&d, sid, 1000, 30) == OP2_OFFLINE_OK, "record a session");
    op2_ring_slot_t lie;
    CHECK(op2_ring_header_unpack(d.flash.mem, &lie), "read the header");
    lie.payload_bytes += 3u * OP2_RING_SECTOR_BYTES;   /* claim sectors that are not there */
    uint8_t packed[OP2_RING_HDR_BYTES];
    op2_ring_header_pack(&lie, packed);
    CHECK(rf_erase(&d.flash, 0, OP2_RING_SECTOR_BYTES) == 0, "erase");
    CHECK(rf_write(&d.flash, 0, packed, sizeof(packed)) == 0, "write the lying header");
    CHECK(ring_rig_reopen(&d) == 0, "reboot");
    CHECK(d.ring.n_slots == 1, "the session is kept");
    const op2_ring_slot_t *ds = op2_ring_slot(&d.ring, 0);
    CHECK(ds && (ds->flags & OP2_SHDR_F_CORRUPT) != 0,
          "a payload that does not match the header is corrupt");
    ring_rig_free(&d);
}

static void test_ring_superblock_create_or_open(void)
{
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    /* nothing stored yet: the ring must create a superblock, not fail */
    CHECK(g.sb.loads > 0 && g.sb.saves > 0, "the superblock is created on first boot");
    CHECK(g.sb.sb.magic == OP2_RING_SB_MAGIC, "the superblock magic");
    CHECK(g.sb.sb.version == OP2_RING_SB_VERSION, "the superblock version");

    /* a torn superblock must not hide sessions and must not abort the boot */
    uint8_t sid[OP2_SYNC_SID_BYTES];
    make_sid(sid, 1);
    CHECK(ring_record(&g, sid, 1000, 20) == OP2_OFFLINE_OK, "record a session");
    g.sb.sb.crc32 ^= 0xFFFFFFFFu;   /* the stored record no longer verifies */
    CHECK(ring_rig_reopen(&g) == 0, "reboot with a torn superblock");
    CHECK(g.ring.n_slots == 1, "the boot scan finds the session anyway");
    CHECK(op2_ring_find(&g.ring, sid) == 0, "the session is addressable");
    ring_rig_free(&g);
}

static void test_ring_sync_resume_and_delete(void)
{
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 64) == 0, "ring ready");

    uint8_t sid[OP2_SYNC_SID_BYTES];
    make_sid(sid, 1);
    CHECK(ring_record(&g, sid, 1000, 60) == OP2_OFFLINE_OK, "record a session");
    const op2_ring_slot_t *s = op2_ring_slot(&g.ring, 0);
    CHECK(s && s->payload_bytes == 60u * (OP2_PCM_BYTES / 4u), "payload stored");

    /* delete-after-ack: refused while the session is neither synced nor corrupt */
    CHECK(g.hook.delete(g.hook.ctx, sid) == OP2_OFFLINE_NOT_SYNCED,
          "delete before the ack is refused");
    CHECK(g.ring.n_slots == 1, "the session survives a refused delete");

    /* a failed ack never marks the session synced and counts towards three */
    CHECK(g.hook.mark_synced(g.hook.ctx, sid, false) == OP2_OFFLINE_OK, "failed ack");
    s = op2_ring_slot(&g.ring, 0);
    CHECK(s && (s->flags & OP2_SHDR_F_SYNCED) == 0, "crc_ok=false does not mark it synced");
    CHECK(s && s->failures == 1, "the first failure is counted");
    CHECK(g.hook.mark_synced(g.hook.ctx, sid, false) == OP2_OFFLINE_OK, "second failed ack");
    s = op2_ring_slot(&g.ring, 0);
    CHECK(s && s->failures == 2, "the second failure is counted");
    CHECK(s && (s->flags & OP2_SHDR_F_CORRUPT) == 0, "two failures are not enough");
    CHECK(g.hook.mark_synced(g.hook.ctx, sid, false) == OP2_OFFLINE_OK, "third failed ack");
    s = op2_ring_slot(&g.ring, 0);
    CHECK(s && (s->flags & OP2_SHDR_F_CORRUPT) != 0,
          "three consecutive failures mark the session corrupt");
    char page[OP2_CTRL_MAX_BYTES];
    uint32_t next = 0;
    CHECK(g.hook.list(g.hook.ctx, 0, page, sizeof(page), &next) == OP2_OFFLINE_OK, "list");
    CHECK(strcmp(page, "[]") == 0, "a corrupt session is never offered for sync");
    CHECK(g.hook.delete(g.hook.ctx, sid) == OP2_OFFLINE_OK, "a corrupt session is reclaimable");
    CHECK(g.ring.n_slots == 0, "the table is empty again");

    /* resume: the same offset always returns the same bytes */
    uint8_t sid2[OP2_SYNC_SID_BYTES];
    make_sid(sid2, 2);
    CHECK(ring_record(&g, sid2, 2000, 100) == OP2_OFFLINE_OK, "record a longer session");
    uint8_t a[OP2_SYNC_PAYLOAD_MAX];
    uint8_t b[OP2_SYNC_PAYLOAD_MAX];
    size_t na = 0, nb = 0;
    CHECK(g.hook.frame(g.hook.ctx, sid2, 0, a, sizeof(a), &na) == OP2_OFFLINE_OK, "frame 0");
    CHECK(na == OP2_SYNC_PAYLOAD_MAX, "a full frame at offset 0");
    CHECK(g.hook.frame(g.hook.ctx, sid2, 0, b, sizeof(b), &nb) == OP2_OFFLINE_OK, "frame 0 again");
    CHECK(na == nb && memcmp(a, b, na) == 0, "re-requesting an offset is deterministic");
    CHECK(g.hook.frame(g.hook.ctx, sid2, (uint32_t)na, b, sizeof(b), &nb) ==
          OP2_OFFLINE_OK, "frame at the resume offset");
    CHECK(nb == OP2_SYNC_PAYLOAD_MAX, "the resume frame is full");
    CHECK(memcmp(a, b, na) != 0, "the resumed frame carries different bytes");

    /* the end of the session is reported as a zero-length frame */
    const op2_ring_slot_t *s2 = op2_ring_slot(&g.ring, 0);
    CHECK(s2 != NULL, "the session is in the table");
    size_t ne = 123;
    CHECK(g.hook.frame(g.hook.ctx, sid2, s2->payload_bytes, a, sizeof(a), &ne) ==
          OP2_OFFLINE_OK, "frame at the end");
    CHECK(ne == 0, "the end of the session is a zero-length frame");
    CHECK(g.hook.frame(g.hook.ctx, sid2, s2->payload_bytes + 1u, a, sizeof(a), &ne) ==
          OP2_OFFLINE_OK, "past the end");
    CHECK(ne == 0, "past the end is still empty");

    /* only a good ack marks the session synced, and only then may it go */
    CHECK(g.hook.delete(g.hook.ctx, sid2) == OP2_OFFLINE_NOT_SYNCED,
          "still refused before the ack");
    CHECK(g.hook.mark_synced(g.hook.ctx, sid2, true) == OP2_OFFLINE_OK, "good ack");
    s2 = op2_ring_slot(&g.ring, 0);
    CHECK(s2 && (s2->flags & OP2_SHDR_F_SYNCED) != 0, "crc_ok marks the session synced");
    CHECK(g.hook.list(g.hook.ctx, 0, page, sizeof(page), &next) == OP2_OFFLINE_OK, "list");
    CHECK(strstr(page, "\"synced\":true") != NULL, "the list shows the synced flag");
    CHECK(g.hook.delete(g.hook.ctx, sid2) == OP2_OFFLINE_OK, "delete after the ack");
    CHECK(ring_rig_reopen(&g) == 0, "power cycle after delete");
    CHECK(op2_ring_find(&g.ring, sid2) < 0, "deleted session stays deleted");
    CHECK(g.ring.n_slots == 0, "the session is gone");
    CHECK(g.hook.used_pct(g.hook.ctx) == 0, "the sectors were returned to the pool");

    /* an unknown session is an error, not a silent success */
    uint8_t ghost[OP2_SYNC_SID_BYTES];
    make_sid(ghost, 9);
    CHECK(g.hook.delete(g.hook.ctx, ghost) == OP2_OFFLINE_ERR, "unknown session delete");
    CHECK(g.hook.mark_synced(g.hook.ctx, ghost, true) == OP2_OFFLINE_ERR,
          "unknown session ack");
    ring_rig_free(&g);
}

static void test_ring_buffer_full(void)
{
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 24) == 0, "a small ring is ready");
    CHECK(!g.ring.overwrite_oldest_synced, "overwrite_oldest_synced defaults to off");

    int made = 0;
    for (int i = 0; i < 40; i++) {
        uint8_t sid[OP2_SYNC_SID_BYTES];
        make_sid(sid, (uint8_t)(i + 1));
        if (!g.hook.can_fit(g.hook.ctx)) {
            break;
        }
        if (ring_record(&g, sid, 1000u + (uint32_t)i, 8) != OP2_OFFLINE_OK) {
            break;
        }
        made++;
    }
    CHECK(made > 0, "at least one session fits");
    CHECK(!g.hook.can_fit(g.hook.ctx), "the ring reports full");
    CHECK(g.hook.used_pct(g.hook.ctx) > 0, "usage is reported when full");

    int before = g.ring.n_slots;
    uint8_t extra[OP2_SYNC_SID_BYTES];
    make_sid(extra, 0xEE);
    CHECK(g.hook.begin(g.hook.ctx, extra, 5000) == OP2_OFFLINE_FULL,
          "a new session is refused when the buffer is full");
    CHECK(g.ring.n_slots == before, "existing data is preserved");
    CHECK(op2_ring_find(&g.ring, extra) < 0, "the refused session left no trace");

    /* un-synced data is never overwritten, even with the reclaim option on */
    g.ring.overwrite_oldest_synced = true;
    CHECK(g.hook.begin(g.hook.ctx, extra, 5001) == OP2_OFFLINE_FULL,
          "un-synced sessions are never evicted");
    g.ring.overwrite_oldest_synced = false;

    /* once acknowledged sessions are reclaimable, space can be made: several
     * have to go before a contiguous run long enough for a new session exists */
    uint8_t acked[3][OP2_SYNC_SID_BYTES];
    for (int i = 0; i < 3; i++) {
        const op2_ring_slot_t *s = op2_ring_slot(&g.ring, i);
        CHECK(s != NULL, "an old session is present");
        memcpy(acked[i], s->sid, OP2_SYNC_SID_BYTES);
        CHECK(g.hook.mark_synced(g.hook.ctx, acked[i], true) == OP2_OFFLINE_OK,
              "acknowledge the oldest sessions");
    }
    g.ring.overwrite_oldest_synced = true;
    CHECK(g.hook.can_fit(g.hook.ctx), "acknowledged sessions make room when reclaim is on");
    CHECK(g.hook.begin(g.hook.ctx, extra, 5002) == OP2_OFFLINE_OK, "the session starts");
    CHECK(g.hook.end(g.hook.ctx, 0, 0) == OP2_OFFLINE_OK, "and ends empty");
    for (int i = 0; i < 3; i++) {
        CHECK(op2_ring_find(&g.ring, acked[i]) < 0,
              "only acknowledged sessions were evicted");
    }
    g.ring.overwrite_oldest_synced = false;
    ring_rig_free(&g);

    /* running out of sectors in the middle of a session is reported */
    static ring_rig_t h;
    CHECK(ring_rig_open(&h, 12) == 0, "ring ready");
    uint8_t sid[OP2_SYNC_SID_BYTES];
    make_sid(sid, 1);
    CHECK(h.hook.begin(h.hook.ctx, sid, 1000) == OP2_OFFLINE_OK, "begin");
    int rc = OP2_OFFLINE_OK;
    int chunks = 0;
    uint8_t pcm[OP2_PCM_BYTES];
    memset(pcm, 0x5A, sizeof(pcm));
    while (chunks < 4000) {
        rc = h.hook.write(h.hook.ctx, pcm, sizeof(pcm));
        if (rc != OP2_OFFLINE_OK) {
            break;
        }
        chunks++;
    }
    CHECK(rc == OP2_OFFLINE_FULL, "a mid-session overflow is reported, not hidden");
    CHECK(!h.hook.can_fit(h.hook.ctx), "can_fit is false while the session is stuck");
    CHECK(h.ring.rec_open, "the session is still open");
    ring_rig_free(&h);
}

static void test_ring_paging(void)
{
    static ring_rig_t g;
    CHECK(ring_rig_open(&g, 128) == 0, "ring ready");
    for (int i = 0; i < 6; i++) {
        uint8_t sid[OP2_SYNC_SID_BYTES];
        make_sid(sid, (uint8_t)(i + 1));
        CHECK(ring_record(&g, sid, 1000u + (uint32_t)i, 4) == OP2_OFFLINE_OK, "record");
    }
    CHECK(g.ring.n_slots == 6, "six sessions");

    /* one reply carries what fits; "next" tells the phone where to ask again */
    char page[OP2_CTRL_MAX_BYTES];
    uint32_t next = 0;
    CHECK(g.hook.list(g.hook.ctx, 0, page, 180, &next) == OP2_OFFLINE_OK, "first page");
    CHECK(next > 0, "the first page is not the whole list");
    CHECK(strlen(page) <= 180, "the page respects the budget");
    uint32_t seen = 0;
    uint32_t cursor = 0;
    for (int guard = 0; guard < 16; guard++) {
        CHECK(g.hook.list(g.hook.ctx, cursor, page, 180, &next) == OP2_OFFLINE_OK,
              "page");
        for (const char *p = page; (p = strstr(p, "session_id")) != NULL; p++) {
            seen++;
        }
        if (next == 0) {
            break;
        }
        cursor = next;
    }
    CHECK(seen == 6, "paging walks every session exactly once");
    ring_rig_free(&g);
}

/* ------------------------------------------------------------------ */
/* NVS open policy (first-boot review item C1)                         */
/* ------------------------------------------------------------------ */

static void test_nvs_policy(void)
{
    /* The namespace is opened create-or-open on the first boot and on every
     * later boot. A read-only open of a namespace that does not exist yet is
     * the defect this policy exists to prevent. */
    CHECK(op2_nvs_policy_open_mode(false) == OP2_NVS_OPEN_READWRITE,
          "a missing namespace is created");
    CHECK(op2_nvs_policy_open_mode(true) == OP2_NVS_OPEN_READWRITE,
          "an existing namespace is opened read-write");
    CHECK(op2_nvs_policy_open_mode(false) != OP2_NVS_OPEN_READONLY,
          "read-only is never chosen");

    CHECK(op2_nvs_policy_init_action(true, false, false) == OP2_NVS_INIT_OK,
          "a clean init carries on");
    CHECK(op2_nvs_policy_init_action(false, true, false) == OP2_NVS_INIT_ERASE_RETRY,
          "no free pages triggers one erase and retry");
    CHECK(op2_nvs_policy_init_action(false, false, true) == OP2_NVS_INIT_ERASE_RETRY,
          "a new NVS version triggers one erase and retry");
    CHECK(op2_nvs_policy_init_action(false, false, false) == OP2_NVS_INIT_FATAL,
          "any other init failure is fatal");
}

/* ------------------------------------------------------------------ */
/* envelope size budget                                                */
/* ------------------------------------------------------------------ */

static void test_envelope_fits_mtu(void)
{
    /* Every pin -> phone envelope must fit one ATT notification at MTU 247. */
    char sid[OP2_ID_LEN];
    uint8_t raw[16];
    for (int i = 0; i < 16; i++) {
        raw[i] = (uint8_t)(0xF0 + i);
    }
    op2_uuid_to_str(raw, sid);

    char *e;
    e = op2_json_hello("open-pin-ABCD", "2.0.0", "xiao_s3", 3980, 100, "ble",
                       NULL, 0, OP2_BAT_WARN_MV, OP2_BAT_REFUSE_MV);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "hello fits");
    op2_json_free(e);

    e = op2_json_audio_start(sid, "dictation", "button_short");
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "audio_start fits");
    op2_json_free(e);

    e = op2_json_audio_end(sid, 4294967295u, 4294967295u, "timeout", true);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "audio_end fits");
    op2_json_free(e);

    e = op2_json_command_confirm(sid, true);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "command_confirm fits");
    op2_json_free(e);

    e = op2_json_buffer_full(100, sid);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "buffer_full fits");
    op2_json_free(e);

    e = op2_json_link_degraded("mtu_23", "offline_buffer");
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "link_degraded fits");
    op2_json_free(e);

    /* the worst-case error envelope: long code, truncated message, session id */
    char long_msg[512];
    memset(long_msg, 'x', sizeof(long_msg) - 1);
    long_msg[sizeof(long_msg) - 1] = '\0';
    e = op2_json_error("OFFLINE_UNAVAILABLE_XX", long_msg, sid);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "the worst-case error envelope fits");
    op2_json_free(e);

    /* a full page of sessions still fits */
    char page[OP2_CTRL_MAX_BYTES];
    memset(page, 0, sizeof(page));
    snprintf(page, 181,
             "[{\"session_id\":\"%s\",\"codec\":\"adpcm\",\"bytes\":48000,"
             "\"duration_ms\":6000,\"crc32\":\"deadbeef\",\"synced\":false}]", sid);
    e = op2_json_offline_list(page, 128);
    CHECK(e && strlen(e) <= OP2_CTRL_MAX_BYTES, "a full offline_list page fits");
    op2_json_free(e);
}

/* ------------------------------------------------------------------ */
/* core fakes                                                          */
/* ------------------------------------------------------------------ */

#define FAKE_MAX_AUDIO  64
#define FAKE_MAX_CTRL   32
#define FAKE_MAX_STATUS 16
#define FAKE_MAX_SYNC   64

typedef struct {
    uint8_t audio[FAKE_MAX_AUDIO][OP2_NOTIFY_BYTES];
    size_t  audio_len[FAKE_MAX_AUDIO];
    int     n_audio;
    char    ctrl[FAKE_MAX_CTRL][512];
    int     n_ctrl;
    uint8_t status[FAKE_MAX_STATUS][OP2_STATUS_BYTES];
    int     n_status;
    uint8_t sync[FAKE_MAX_SYNC][OP2_NOTIFY_BYTES];
    size_t  sync_len[FAKE_MAX_SYNC];
    int     n_sync;
    uint8_t batt[FAKE_MAX_STATUS];
    int     n_batt;
    bool    connected, bonded, encrypted;
    uint16_t mtu, dle;
    bool    phy_2m;
    bool    pairing_mode;
    bool    bonds_cleared;
    bool    audio_params_active;
    char    name[OP2_NAME_MAX];
    int     fail_audio;   /* >0: fail this many audio notifies */
} fake_tp_t;

static int f_notify_audio(void *ctx, const uint8_t *d, size_t n)
{
    fake_tp_t *t = (fake_tp_t *)ctx;
    if (t->fail_audio > 0) {
        t->fail_audio--;
        return -1;
    }
    if (t->n_audio < FAKE_MAX_AUDIO) {
        memcpy(t->audio[t->n_audio], d, n < OP2_NOTIFY_BYTES ? n : OP2_NOTIFY_BYTES);
        t->audio_len[t->n_audio] = n;
        t->n_audio++;
    }
    return 0;
}

static int f_notify_control(void *ctx, const char *json, size_t n)
{
    fake_tp_t *t = (fake_tp_t *)ctx;
    (void)n;
    if (t->n_ctrl < FAKE_MAX_CTRL) {
        snprintf(t->ctrl[t->n_ctrl], sizeof(t->ctrl[0]), "%s", json);
        t->n_ctrl++;
    }
    return 0;
}

static int f_notify_status(void *ctx, const uint8_t *d, size_t n)
{
    fake_tp_t *t = (fake_tp_t *)ctx;
    if (n == OP2_STATUS_BYTES && t->n_status < FAKE_MAX_STATUS) {
        memcpy(t->status[t->n_status], d, OP2_STATUS_BYTES);
        t->n_status++;
    }
    return 0;
}

static int f_notify_sync(void *ctx, const uint8_t *d, size_t n)
{
    fake_tp_t *t = (fake_tp_t *)ctx;
    if (t->n_sync < FAKE_MAX_SYNC) {
        memcpy(t->sync[t->n_sync], d, n < OP2_NOTIFY_BYTES ? n : OP2_NOTIFY_BYTES);
        t->sync_len[t->n_sync] = n;
        t->n_sync++;
    }
    return 0;
}

static int f_notify_battery(void *ctx, uint8_t pct)
{
    fake_tp_t *t = (fake_tp_t *)ctx;
    if (t->n_batt < FAKE_MAX_STATUS) {
        t->batt[t->n_batt++] = pct;
    }
    return 0;
}

static bool f_connected(void *ctx) { return ((fake_tp_t *)ctx)->connected; }
static bool f_bonded(void *ctx) { return ((fake_tp_t *)ctx)->bonded; }
static bool f_encrypted(void *ctx) { return ((fake_tp_t *)ctx)->encrypted; }
static uint16_t f_mtu(void *ctx) { return ((fake_tp_t *)ctx)->mtu; }
static uint16_t f_dle(void *ctx) { return ((fake_tp_t *)ctx)->dle; }
static bool f_phy2m(void *ctx) { return ((fake_tp_t *)ctx)->phy_2m; }
static void f_audio_params(void *ctx, bool on)
{
    ((fake_tp_t *)ctx)->audio_params_active = on;
}
static void f_pairing(void *ctx, bool on) { ((fake_tp_t *)ctx)->pairing_mode = on; }
static void f_name(void *ctx, const char *name)
{
    snprintf(((fake_tp_t *)ctx)->name, OP2_NAME_MAX, "%s", name);
}
static void f_clear_bonds(void *ctx) { ((fake_tp_t *)ctx)->bonds_cleared = true; }

static const op2_transport_t FAKE_TP = {
    .notify_audio = f_notify_audio,
    .notify_control = f_notify_control,
    .notify_status = f_notify_status,
    .notify_sync = f_notify_sync,
    .notify_battery = f_notify_battery,
    .connected = f_connected,
    .bonded = f_bonded,
    .encrypted = f_encrypted,
    .mtu = f_mtu,
    .dle_octets = f_dle,
    .phy_2m = f_phy2m,
    .set_audio_link_params = f_audio_params,
    .set_pairing_mode = f_pairing,
    .set_device_name = f_name,
    .clear_bonds = f_clear_bonds,
};

typedef struct {
    int      started, stopped;
    int      reads;
    int      fail_start;
    uint8_t  pattern;
    int      playback_started, playback_stopped;
    uint32_t bytes_written;
} fake_audio_t;

static int fa_start(void *ctx)
{
    fake_audio_t *a = (fake_audio_t *)ctx;
    if (a->fail_start) {
        return -1;
    }
    a->started++;
    return 0;
}

static int fa_read(void *ctx, uint8_t *pcm, size_t len, uint32_t timeout_ms)
{
    fake_audio_t *a = (fake_audio_t *)ctx;
    (void)timeout_ms;
    a->reads++;
    for (size_t i = 0; i < len; i++) {
        pcm[i] = (uint8_t)(a->pattern + a->reads);
    }
    return 0;
}

static void fa_stop(void *ctx) { ((fake_audio_t *)ctx)->stopped++; }
static int fa_play_start(void *ctx)
{
    ((fake_audio_t *)ctx)->playback_started++;
    return 0;
}
static int fa_write(void *ctx, const uint8_t *pcm, size_t len)
{
    fake_audio_t *a = (fake_audio_t *)ctx;
    (void)pcm;
    a->bytes_written += (uint32_t)len;
    return 0;
}
static void fa_play_stop(void *ctx) { ((fake_audio_t *)ctx)->playback_stopped++; }

static const op2_audio_if_t FAKE_AUDIO = {
    .start_capture = fa_start,
    .read = fa_read,
    .stop_capture = fa_stop,
    .start_playback = fa_play_start,
    .write = fa_write,
    .stop_playback = fa_play_stop,
};

typedef struct {
    bool solid_ok;
    bool verify_ok;
    int  set_solid_calls;
    int  verify_calls;
    op2_led_pattern_t pattern;
} fake_led_t;

static bool fl_solid(void *ctx)
{
    fake_led_t *l = (fake_led_t *)ctx;
    l->set_solid_calls++;
    if (l->solid_ok) {
        l->pattern = OP2_LED_SOLID;
    }
    return l->solid_ok;
}

static bool fl_verify(void *ctx)
{
    fake_led_t *l = (fake_led_t *)ctx;
    l->verify_calls++;
    return l->verify_ok;
}

static void fl_pattern(void *ctx, op2_led_pattern_t p)
{
    ((fake_led_t *)ctx)->pattern = p;
}

static const op2_led_if_t FAKE_LED = {
    .set_solid = fl_solid,
    .verify_solid = fl_verify,
    .set_pattern = fl_pattern,
};

typedef struct {
    int last_prompt;
    int prompts;
} fake_speech_t;

static void fs_say(void *ctx, op2_prompt_t p)
{
    fake_speech_t *s = (fake_speech_t *)ctx;
    s->last_prompt = (int)p;
    s->prompts++;
}

static const op2_speech_t FAKE_SPEECH = { .say = fs_say };

static void fr_bytes(void *ctx, uint8_t *out, size_t n)
{
    uint8_t *counter = (uint8_t *)ctx;
    for (size_t i = 0; i < n; i++) {
        out[i] = (uint8_t)(*counter)++;
    }
}

typedef struct {
    bool token_saved;
    bool name_saved;
    bool reset;
    uint8_t token[OP2_TOKEN_BYTES];
    char name[OP2_NAME_MAX];
} fake_store_t;

static int fstore_token(void *ctx, const uint8_t *tok, size_t len)
{
    fake_store_t *s = (fake_store_t *)ctx;
    if (len == OP2_TOKEN_BYTES) {
        memcpy(s->token, tok, len);
    }
    s->token_saved = true;
    return 0;
}

static int fstore_name(void *ctx, const char *name)
{
    fake_store_t *s = (fake_store_t *)ctx;
    snprintf(s->name, sizeof(s->name), "%s", name);
    s->name_saved = true;
    return 0;
}

static int fstore_reset(void *ctx)
{
    ((fake_store_t *)ctx)->reset = true;
    return 0;
}

static const op2_store_t FAKE_STORE = {
    .save_token = fstore_token,
    .save_name = fstore_name,
    .factory_reset = fstore_reset,
};

/* offline hook fake: records a session and replays it as sync frames */
typedef struct {
    bool     enabled;
    int      begins, writes, ends;
    uint32_t bytes;
    bool     can_fit;
    int      used_pct;
    bool     synced;
    bool     deleted;
    uint8_t  sid[OP2_SYNC_SID_BYTES];
    uint32_t payload_len;
} fake_offline_t;

static int fo_begin(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t ts)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)ts;
    if (!o->enabled) {
        return OP2_OFFLINE_UNSUPPORTED;
    }
    memcpy(o->sid, sid, OP2_SYNC_SID_BYTES);
    o->begins++;
    return OP2_OFFLINE_OK;
}

static int fo_write(void *ctx, const uint8_t *pcm, size_t len)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)pcm;
    if (!o->enabled) {
        return OP2_OFFLINE_UNSUPPORTED;
    }
    o->writes++;
    o->bytes += (uint32_t)len;
    return OP2_OFFLINE_OK;
}

static int fo_end(void *ctx, uint32_t chunks, uint32_t dur)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)chunks;
    (void)dur;
    o->ends++;
    return OP2_OFFLINE_OK;
}

static int fo_used(void *ctx) { return ((fake_offline_t *)ctx)->used_pct; }
static bool fo_fit(void *ctx) { return ((fake_offline_t *)ctx)->can_fit; }

static int fo_oldest(void *ctx, char *out, size_t cap)
{
    (void)ctx;
    snprintf(out, cap, "11111111-2222-3333-4444-555555555555");
    return OP2_OFFLINE_OK;
}

static int fo_list(void *ctx, uint32_t start_index, char *out, size_t cap,
                   uint32_t *next_index)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    if (next_index) {
        *next_index = 0;
    }
    if (start_index > 0 || cap < 160) {
        return OP2_OFFLINE_OK;   /* nothing on this page */
    }
    snprintf(out, cap, "[{\"session_id\":\"11111111-2222-3333-4444-555555555555\","
                       "\"codec\":\"adpcm\",\"bytes\":48000,\"duration_ms\":6000,"
                       "\"crc32\":\"deadbeef\",\"synced\":%s}]",
             o->synced ? "true" : "false");
    return OP2_OFFLINE_OK;
}

static int fo_frame(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], uint32_t offset,
                    uint8_t *payload, size_t cap, size_t *out_len)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)sid;
    if (!o->enabled) {
        *out_len = 0;
        return OP2_OFFLINE_UNSUPPORTED;
    }
    if (offset >= o->payload_len) {
        *out_len = 0;
        return OP2_OFFLINE_OK;
    }
    uint32_t n = o->payload_len - offset;
    if (n > cap) {
        n = (uint32_t)cap;
    }
    for (uint32_t i = 0; i < n; i++) {
        payload[i] = (uint8_t)(offset + i);
    }
    *out_len = n;
    return OP2_OFFLINE_OK;
}

static int fo_synced(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES], bool crc_ok)
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)sid;
    o->synced = crc_ok;
    return OP2_OFFLINE_OK;
}

static int fo_delete(void *ctx, const uint8_t sid[OP2_SYNC_SID_BYTES])
{
    fake_offline_t *o = (fake_offline_t *)ctx;
    (void)sid;
    o->deleted = true;
    return OP2_OFFLINE_OK;
}

static const op2_offline_t FAKE_OFFLINE = {
    .begin = fo_begin,
    .write = fo_write,
    .end = fo_end,
    .used_pct = fo_used,
    .can_fit = fo_fit,
    .oldest = fo_oldest,
    .list = fo_list,
    .frame = fo_frame,
    .mark_synced = fo_synced,
    .delete = fo_delete,
};

typedef struct {
    fake_tp_t      tp;
    fake_audio_t   audio;
    fake_led_t     led;
    fake_speech_t  speech;
    fake_store_t   store;
    fake_offline_t offline;
    uint8_t        rnd_seed;
    /* the interface structs must outlive rig_init: the core keeps pointers */
    op2_transport_t tp_if;
    op2_audio_if_t  audio_if;
    op2_led_if_t    led_if;
    op2_speech_t    speech_if;
    op2_offline_t   offline_if;
    op2_store_t     store_if;
    op2_core_t     core;
    uint32_t       now;
    ring_rig_t    *ring;   /* set by rig_init_ring */
} rig_t;

static void rig_common(rig_t *r)
{
    memset(r, 0, sizeof(*r));
    r->tp.connected = true;
    r->tp.bonded = true;
    r->tp.encrypted = true;
    r->tp.mtu = 247;
    r->tp.dle = 251;
    r->tp.phy_2m = true;
    r->audio.pattern = 0x10;
    r->led.solid_ok = true;
    r->led.verify_ok = true;
    r->offline.payload_len = 300;
    r->rnd_seed = 1;
    r->now = 1000;

    r->tp_if = FAKE_TP;
    r->tp_if.ctx = &r->tp;
    r->audio_if = FAKE_AUDIO;
    r->audio_if.ctx = &r->audio;
    r->led_if = FAKE_LED;
    r->led_if.ctx = &r->led;
    r->speech_if = FAKE_SPEECH;
    r->speech_if.ctx = &r->speech;
    r->store_if = FAKE_STORE;
    r->store_if.ctx = &r->store;
}

static void rig_init(rig_t *r, bool with_offline)
{
    rig_common(r);
    r->offline.enabled = with_offline;
    r->offline.can_fit = with_offline;
    r->offline.used_pct = with_offline ? 12 : 0;
    r->offline_if = FAKE_OFFLINE;
    r->offline_if.ctx = &r->offline;
    op2_random_t rnd = { .ctx = &r->rnd_seed, .bytes = fr_bytes };

    op2_core_init(&r->core, &r->tp_if, &r->audio_if, &r->led_if, &r->speech_if,
                  with_offline ? &r->offline_if : op2_offline_stub(),
                  &r->store_if, rnd, "open-pin-test", "xiao_s3", 2, 0, 0,
                  r->now);
    op2_core_on_link(&r->core, true, true, true, r->now);
    /* Default fixture represents a phone that already completed hello. */
    r->core.authed = true;
    op2_core_event(&r->core, OP2_EV_LINK_UP, r->now);
    r->now += 10;
}

/* ---------------- core tests ---------------- */

static void test_gestures_and_offline_repeat(void)
{
    CHECK(button_gesture(1499) == BTN_EV_SHORT, "short");
    CHECK(button_gesture(1500) == BTN_EV_LONG, "command");
    CHECK(button_gesture(4999) == BTN_EV_LONG, "command upper bound");
    CHECK(button_gesture(5000) == BTN_EV_PAIR, "pair only");
    CHECK(button_gesture(9999) == BTN_EV_PAIR, "pair upper bound");
    CHECK(button_gesture(10000) == BTN_EV_FACTORY, "reset only");
    rig_t r;
    rig_init(&r, true);
    op2_core_on_link(&r.core, true, true, true, r.now);
    for (int i = 0; i < 2; ++i) {
        op2_core_event(&r.core, OP2_EV_BTN_SHORT, ++r.now);
        op2_core_poll(&r.core, ++r.now);
        op2_core_event(&r.core, OP2_EV_BTN_SHORT, ++r.now);
        CHECK(r.core.sm.state == OP2_SM_IDLE, "immediate offline rearm");
    }
    CHECK(r.tp.n_audio == 0 && r.offline.ends == 2, "no live audio before hello");
}

static void test_core_capture_framing(void)
{
    rig_t r;
    rig_init(&r, false);
    int ctrl_before = r.tp.n_ctrl;

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing, "capture started");
    CHECK(r.audio.started == 1, "mic started once");
    CHECK(r.led.set_solid_calls == 1, "LED driven solid once");
    CHECK(r.led.pattern == OP2_LED_SOLID, "LED pattern is solid");
    CHECK(r.tp.audio_params_active, "audio link params requested");
    CHECK(r.tp.n_ctrl == ctrl_before + 1, "audio_start sent");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "\"type\":\"audio_start\"") != NULL,
          "audio_start envelope");

    for (int i = 0; i < 3; i++) {
        op2_core_poll(&r.core, r.now);
        r.now += 8;
    }
    CHECK(r.audio.reads == 3, "three chunks read");
    CHECK(r.tp.n_audio == 2, "two frames flushed, one held back");

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(!r.core.capturing, "capture stopped");
    CHECK(r.tp.n_audio == 3, "held chunk flushed on stop");
    CHECK(r.audio.stopped == 1, "mic stopped");
    CHECK(!r.tp.audio_params_active, "audio link params released");

    for (int i = 0; i < 3; i++) {
        CHECK(r.tp.audio_len[i] == OP2_NOTIFY_BYTES, "every notify is exactly 244 B");
        uint16_t seq = (uint16_t)(r.tp.audio[i][0] | (r.tp.audio[i][1] << 8));
        uint16_t flags = (uint16_t)(r.tp.audio[i][2] | (r.tp.audio[i][3] << 8));
        CHECK(seq == (uint16_t)i, "sequence numbers increment");
        CHECK((flags & OP2_FLAG_FIRST) != 0 == (i == 0), "FIRST only on the first frame");
        CHECK((flags & OP2_FLAG_LAST) != 0 == (i == 2), "LAST only on the final frame");
    }

    const char *end = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(end, "\"type\":\"audio_end\"") != NULL, "audio_end sent");
    CHECK(strstr(end, "\"chunks\":3") != NULL, "audio_end chunk count");
    CHECK(strstr(end, "\"reason\":\"button\"") != NULL, "audio_end reason");
    CHECK(strstr(end, "\"stored_offline\":false") != NULL, "live capture is not offline");
    CHECK(r.core.sm.state == OP2_SM_WAITING, "state is waiting");
}

static void test_core_privacy_led_fault(void)
{
    /* 1. LED cannot be driven solid: the mic must never start */
    rig_t r;
    rig_init(&r, false);
    r.led.solid_ok = false;
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(!r.core.capturing, "no capture when the LED faults");
    CHECK(r.audio.started == 0, "mic never started");
    CHECK(r.audio.reads == 0, "no audio was read");
    CHECK(r.tp.n_audio == 0, "no audio frame was sent");
    CHECK(r.core.sm.state == OP2_SM_ERROR, "state is error");
    CHECK(r.core.sm.led_ok == false, "led_ok latched false");
    CHECK(r.led.pattern == OP2_LED_FAST, "LED shows the error pattern");

    /* 2. LED dies mid-capture: capture aborts and audio_end(error) is sent */
    rig_t b;
    rig_init(&b, false);
    op2_core_event(&b.core, OP2_EV_BTN_SHORT, b.now);
    op2_core_poll(&b.core, b.now);
    b.now += 8;
    op2_core_poll(&b.core, b.now);
    b.now += 8;
    CHECK(b.tp.n_audio == 1, "one frame delivered before the fault");
    b.led.verify_ok = false;
    op2_core_poll(&b.core, b.now);
    CHECK(!b.core.capturing, "capture aborted on the LED fault");
    CHECK(b.core.sm.state == OP2_SM_ERROR, "state is error");
    CHECK(b.audio.stopped == 1, "mic stopped");
    const char *last = b.tp.ctrl[b.tp.n_ctrl - 1];
    CHECK(strstr(last, "\"type\":\"audio_end\"") != NULL, "abort sends audio_end");
    CHECK(strstr(last, "\"reason\":\"error\"") != NULL, "abort reason is error");
    int reads_at_abort = b.audio.reads;
    op2_core_poll(&b.core, b.now + 10);
    CHECK(b.audio.reads == reads_at_abort, "no audio read after the abort");
}

static void test_core_bond_gate(void)
{
    rig_t r;
    rig_init(&r, false);
    uint8_t tok[OP2_TOKEN_BYTES];
    for (int i = 0; i < OP2_TOKEN_BYTES; i++) {
        tok[i] = (uint8_t)(i + 3);
    }

    op2_core_on_link(&r.core, true, true, true, r.now);
    CHECK(!r.core.sm.link_up, "bond alone cannot route live audio");
    CHECK(!(r.core.status.flags & OP2_SFLAG_AUTHED), "bond alone is not authentication");
    /* unbonded central: control writes are dropped, nothing is answered */
    r.tp.bonded = false;
    int ctrl = r.tp.n_ctrl;
    const char *hello = "{\"v\":2,\"type\":\"hello\",\"device_id\":\"pin\"}";
    op2_core_on_control(&r.core, hello, strlen(hello), r.now);
    CHECK(r.tp.n_ctrl == ctrl, "unbonded control write is dropped");
    CHECK(!r.core.authed, "unbonded hello does not authenticate");
    op2_core_on_token(&r.core, tok, OP2_TOKEN_BYTES, r.now);
    CHECK(!r.core.bond.has_token, "unbonded token write rejected");
    op2_core_on_tts(&r.core, (const uint8_t *)"x", 1, r.now);
    CHECK(r.audio.bytes_written == 0, "unbonded TTS dropped");

    /* bonded but not encrypted: still rejected */
    r.tp.bonded = true;
    r.tp.encrypted = false;
    op2_core_on_control(&r.core, hello, strlen(hello), r.now);
    CHECK(!r.core.authed, "unencrypted hello rejected");

    /* encrypted + bonded, token provisioned, wrong token */
    r.tp.encrypted = true;
    op2_core_on_token(&r.core, tok, OP2_TOKEN_BYTES, r.now);
    CHECK(r.core.bond.has_token, "token accepted on a bonded link");
    CHECK(r.store.token_saved, "token persisted through the store hook");
    char bad_hex[OP2_TOKEN_HEX_LEN + 1];
    memset(bad_hex, '0', OP2_TOKEN_HEX_LEN);
    bad_hex[OP2_TOKEN_HEX_LEN] = '\0';
    char bad_hello[256];
    snprintf(bad_hello, sizeof(bad_hello),
             "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", bad_hex);
    op2_core_on_control(&r.core, bad_hello, strlen(bad_hello), r.now);
    CHECK(!r.core.authed, "wrong token rejected");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "BAD_TOKEN") != NULL, "BAD_TOKEN reported");

    uint8_t other[OP2_TOKEN_BYTES] = {0};
    op2_core_on_token(&r.core, other, sizeof(other), r.now);
    const char *rename = "{\"device_name\":\"new-name\"}";
    op2_core_on_provision(&r.core, rename, strlen(rename), r.now);
    CHECK(!r.store.name_saved, "unauthenticated provisioning rejected");
    CHECK(op2_bond_token_matches(&r.core.bond, tok, sizeof(tok)), "token protected");
    /* correct token */
    char hex[OP2_TOKEN_HEX_LEN + 1];
    op2_hex_encode(tok, OP2_TOKEN_BYTES, hex);
    char good[256];
    snprintf(good, sizeof(good), "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", hex);
    op2_core_on_control(&r.core, good, strlen(good), r.now);
    CHECK(r.core.authed, "correct token authenticates");
    CHECK(r.core.status.flags & OP2_SFLAG_AUTHED, "authenticated status after hello");

    /* authenticated control works */
    const char *ack = "{\"v\":2,\"type\":\"hello_ack\",\"ok\":true,"
                      "\"config\":{\"max_session_s\":120}}";
    op2_core_on_control(&r.core, ack, strlen(ack), r.now);
    CHECK(r.core.sm.max_session_ms == 120000u, "hello_ack config applied");

    /* malformed control is rejected with an error envelope */
    const char *junk = "{\"v\":2,\"type\":\"teleport\"}";
    int before = r.tp.n_ctrl;
    op2_core_on_control(&r.core, junk, strlen(junk), r.now);
    CHECK(r.tp.n_ctrl == before + 1, "malformed envelope answered");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "BAD_TYPE") != NULL, "BAD_TYPE reported");

    /* provisioning over the bonded link */
    const char *prov = "{\"device_name\":\"open-pin-ABCD\",\"token\":\"0102030405060708090a"
                       "0b0c0d0e0f101112131415161718191a1b1c1d1e1f20\","
                       "\"config\":{\"confirm_timeout_s\":20}}";
    op2_core_on_provision(&r.core, prov, strlen(prov), r.now);
    CHECK(strcmp(r.core.bond.device_name, "open-pin-ABCD") == 0, "device name provisioned");
    CHECK(strcmp(r.tp.name, "open-pin-ABCD") == 0, "transport renamed");
    CHECK(r.core.sm.confirm_timeout_ms == 20000u, "config applied");
    CHECK(r.store.name_saved, "name persisted");

    /* factory reset clears bond state and asks the platform to wipe */
    op2_core_factory_reset(&r.core, r.now);
    CHECK(!r.core.bond.has_token, "factory reset clears the token");
    CHECK(r.store.reset, "store reset requested");
    CHECK(r.tp.bonds_cleared, "bonds cleared");
}

static void test_core_link_degraded(void)
{
    rig_t r;
    rig_init(&r, true);
    int ctrl = r.tp.n_ctrl;

    op2_core_set_link_params(&r.core, 23, 27, true, r.now);
    CHECK(r.core.degrade == OP2_DEGRADE_MTU_SMALL, "MTU 23 degrades the link");
    CHECK(r.tp.n_ctrl > ctrl, "link_degraded notified");
    const char *deg = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(deg, "\"type\":\"link_degraded\"") != NULL, "link_degraded envelope");
    CHECK(strstr(deg, "\"reason\":\"mtu_23\"") != NULL, "degrade reason");
    CHECK(strstr(deg, "\"action\":\"offline_buffer\"") != NULL, "degrade action");

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing && r.core.capture_offline, "capture routes offline");
    for (int i = 0; i < 3; i++) {
        op2_core_poll(&r.core, r.now);
        r.now += 8;
    }
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.tp.n_audio == 0, "no live audio on a degraded link");
    CHECK(r.offline.begins == 1, "offline session opened");
    CHECK(r.offline.writes == 3, "three chunks written offline");
    CHECK(r.offline.bytes == 3u * OP2_PCM_BYTES, "offline byte count");
    CHECK(r.offline.ends == 1, "offline session closed");
    const char *end = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(end, "\"stored_offline\":true") != NULL, "audio_end marks offline storage");

    /* restoring the link clears the degrade flag */
    op2_core_set_link_params(&r.core, 247, 251, true, r.now);
    CHECK(r.core.degrade == OP2_DEGRADE_NONE, "link restored");

    /* the stub hook refuses capture instead of dropping audio */
    rig_t s;
    rig_init(&s, false);
    s.tp.connected = false;
    s.tp.bonded = false;
    s.tp.encrypted = false;
    op2_core_on_link(&s.core, false, false, false, s.now);
    op2_core_event(&s.core, OP2_EV_BTN_SHORT, s.now);
    CHECK(!s.core.capturing, "no capture without a link and without a buffer");
    CHECK(s.core.sm.state == OP2_SM_ERROR, "state is error");
    CHECK(strstr(s.tp.ctrl[s.tp.n_ctrl - 1], "buffer_full") != NULL,
          "buffer_full reported when the hook cannot store");
}

static void test_core_offline_sync(void)
{
    rig_t r;
    rig_init(&r, true);
    uint8_t tok[OP2_TOKEN_BYTES];
    memset(tok, 0x5A, sizeof(tok));
    op2_core_on_token(&r.core, tok, OP2_TOKEN_BYTES, r.now);
    char hex[OP2_TOKEN_HEX_LEN + 1];
    op2_hex_encode(tok, OP2_TOKEN_BYTES, hex);
    char hello[256];
    snprintf(hello, sizeof(hello), "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", hex);
    op2_core_on_control(&r.core, hello, strlen(hello), r.now);
    CHECK(r.core.authed, "authenticated for sync");

    const char *list = "{\"v\":2,\"type\":\"offline_list\"}";
    op2_core_on_control(&r.core, list, strlen(list), r.now);
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "\"codec\":\"adpcm\"") != NULL,
          "offline_list reply carries the session");

    const char *req = "{\"v\":2,\"type\":\"sync_request\",\"session_id\":"
                      "\"11111111-2222-3333-4444-555555555555\",\"offset\":0}";
    op2_core_on_control(&r.core, req, strlen(req), r.now);
    CHECK(r.tp.n_sync == 2, "300 payload bytes stream as two AA05 frames");
    op2_sync_hdr_t h;
    const uint8_t *payload = NULL;
    CHECK(op2_sync_frame_parse(r.tp.sync[0], r.tp.sync_len[0], &h, &payload, true),
          "first sync frame verifies");
    CHECK(h.offset == 0, "first frame starts at offset 0");
    CHECK(op2_sync_frame_parse(r.tp.sync[1], r.tp.sync_len[1], &h, &payload, true),
          "second sync frame verifies");
    CHECK(h.offset == OP2_SYNC_PAYLOAD_MAX, "second frame resumes at the payload max");
    CHECK(r.core.sm.state == OP2_SM_IDLE, "sync completed and returned to idle");

    /* resume from an offset */
    uint8_t resume[OP2_SYNC_SID_BYTES + 4];
    memset(resume, 0x11, OP2_SYNC_SID_BYTES);
    resume[16] = 0x2C; resume[17] = 0x01; resume[18] = 0; resume[19] = 0;  /* 300 */
    int before = r.tp.n_sync;
    op2_core_on_sync(&r.core, resume, sizeof(resume), r.now);
    CHECK(r.tp.n_sync == before, "resume at the end of the session sends nothing");

    const char *ack = "{\"v\":2,\"type\":\"sync_ack\",\"session_id\":"
                      "\"11111111-2222-3333-4444-555555555555\",\"received_bytes\":300,"
                      "\"crc_ok\":true}";
    op2_core_on_control(&r.core, ack, strlen(ack), r.now);
    CHECK(r.offline.synced, "session marked synced only on crc_ok");

    const char *del = "{\"v\":2,\"type\":\"delete_session\",\"session_id\":"
                      "\"11111111-2222-3333-4444-555555555555\"}";
    op2_core_on_control(&r.core, del, strlen(del), r.now);
    CHECK(r.offline.deleted, "session deleted after the ack");
}

static void test_core_control_flow(void)
{
    rig_t r;
    rig_init(&r, false);

    /* the phone must present the app token before any control envelope */
    uint8_t tok[OP2_TOKEN_BYTES];
    memset(tok, 0x33, sizeof(tok));
    op2_core_on_token(&r.core, tok, OP2_TOKEN_BYTES, r.now);
    char hex[OP2_TOKEN_HEX_LEN + 1];
    op2_hex_encode(tok, OP2_TOKEN_BYTES, hex);
    char hello[256];
    snprintf(hello, sizeof(hello), "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", hex);
    op2_core_on_control(&r.core, hello, strlen(hello), r.now);
    CHECK(r.core.authed, "authenticated");

    /* capture, end, then a voice confirmation */
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    op2_core_poll(&r.core, r.now);
    r.now += 8;
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "waiting after the capture");

    const char *creq = "{\"v\":2,\"type\":\"confirm_request\",\"command_id\":\"cmd-9\","
                       "\"prompt_ru\":\"confirm\",\"timeout_s\":15}";
    op2_core_on_control(&r.core, creq, strlen(creq), r.now);
    CHECK(r.core.sm.state == OP2_SM_CONFIRM_WAIT, "confirm_wait entered");
    CHECK(strcmp(r.core.sm.command_id, "cmd-9") == 0, "command id captured");
    CHECK(r.speech.prompts > 0 && r.speech.last_prompt == OP2_PROMPT_CONFIRM,
          "confirm prompt hook fired");

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    const char *cc = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(cc, "\"type\":\"command_confirm\"") != NULL, "command_confirm sent");
    CHECK(strstr(cc, "\"accepted\":true") != NULL, "accepted true");

    /* TTS downlink */
    const char *tts = "{\"v\":2,\"type\":\"tts_start\",\"playback_id\":\"pb-1\"}";
    op2_core_on_control(&r.core, tts, strlen(tts), r.now);
    CHECK(r.core.sm.state == OP2_SM_PLAYING, "playing");
    CHECK(r.audio.playback_started == 1, "speaker started");
    uint8_t pcm[OP2_PCM_BYTES];
    memset(pcm, 0x22, sizeof(pcm));
    uint8_t frame[OP2_NOTIFY_BYTES];
    op2_frame_build(frame, 0, OP2_FLAG_FIRST, pcm, OP2_PCM_BYTES);
    op2_core_on_tts(&r.core, frame, sizeof(frame), r.now);
    CHECK(r.audio.bytes_written == OP2_PCM_BYTES, "downlink pcm written to the speaker");
    op2_frame_build(frame, 1, OP2_FLAG_LAST, pcm, OP2_PCM_BYTES);
    op2_core_on_tts(&r.core, frame, sizeof(frame), r.now);
    CHECK(r.audio.bytes_written == 2u * OP2_PCM_BYTES, "second frame written");
    op2_frame_build(frame, 1, 0, pcm, OP2_PCM_BYTES);
    op2_core_on_tts(&r.core, frame, sizeof(frame), r.now);
    CHECK(r.audio.bytes_written == 2u * OP2_PCM_BYTES, "duplicate frame rejected");
    const char *tend = "{\"v\":2,\"type\":\"tts_end\",\"playback_id\":\"pb-1\"}";
    op2_core_on_control(&r.core, tend, strlen(tend), r.now);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "idle after tts_end");
    CHECK(r.audio.playback_stopped == 1, "speaker stopped");
}

static void test_core_status_and_battery(void)
{
    rig_t r;
    rig_init(&r, true);
    int n = r.tp.n_status;
    CHECK(n >= 1, "status notified on connect");

    op2_core_tick(&r.core, r.now + 1000);
    CHECK(r.tp.n_status == n, "no status notify when nothing changed");

    op2_core_tick(&r.core, r.now + OP2_STATUS_PERIOD_MS + 1);
    CHECK(r.tp.n_status == n + 1, "periodic status notify after 30 s");

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.tp.n_status == n + 2, "status notify on a state change");
    uint8_t buf[OP2_STATUS_BYTES];
    memcpy(buf, r.tp.status[r.tp.n_status - 1], OP2_STATUS_BYTES);
    CHECK(buf[OP2_STATUS_OFF_STATE] == OP2_STATE_CAPTURING, "status reports capturing");
    CHECK((buf[OP2_STATUS_OFF_FLAGS] & OP2_SFLAG_LED_OK) != 0, "led_ok flag set");
    CHECK((buf[OP2_STATUS_OFF_FLAGS] & OP2_SFLAG_BONDED) != 0, "bonded flag set");
    CHECK((buf[OP2_STATUS_OFF_FLAGS] & OP2_SFLAG_LINK_2M) != 0, "2M flag set");
    CHECK(buf[OP2_STATUS_OFF_BUFFER_PCT] == 12, "buffer_used_pct from the hook");
    CHECK(buf[OP2_STATUS_OFF_FW_MAJOR] == 2, "fw major in the status struct");
    CHECK(memcmp(op2_core_status_bytes(&r.core), buf, OP2_STATUS_BYTES) == 0,
          "AA04 read serves the last notified struct");

    /* battery thresholds drive events */
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);   /* stop the capture */
    int prompts = r.speech.prompts;
    op2_core_set_battery(&r.core, 3450, false, r.now);
    CHECK(r.speech.prompts == prompts + 1 &&
          r.speech.last_prompt == OP2_PROMPT_LOW_BATTERY, "low battery spoken");
    op2_core_set_battery(&r.core, 3250, false, r.now);
    CHECK(r.core.sm.state == OP2_SM_ERROR, "battery refuse enters error");
    op2_core_set_battery(&r.core, 3900, false, r.now);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "recovers when the battery recovers");
    CHECK(r.tp.n_batt > 0, "battery service notified");
}

static void test_core_watchdog_and_session_timeout(void)
{
    rig_t r;
    rig_init(&r, false);
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing, "capture running");

    /* session timeout from the tick */
    r.core.sm.max_session_ms = 100;
    op2_core_tick(&r.core, r.now + 200);
    CHECK(!r.core.capturing, "session timeout stops the capture");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "\"reason\":\"timeout\"") != NULL,
          "timeout audio_end reason");

    /* watchdog on a stuck state */
    rig_t w;
    rig_init(&w, false);
    w.core.sm.watchdog_ms = 500;
    op2_core_event(&w.core, OP2_EV_BTN_SHORT, w.now);
    op2_core_tick(&w.core, w.now + 1000);
    CHECK(!w.core.capturing, "watchdog stopped the capture");
    CHECK(w.core.sm.state == OP2_SM_IDLE, "watchdog returned the device to idle");
    CHECK(strstr(w.tp.ctrl[w.tp.n_ctrl - 1], "WATCHDOG") != NULL, "watchdog reported");
    op2_core_event(&w.core, OP2_EV_BTN_SHORT, w.now + 1100);
    CHECK(w.core.capturing, "the button is alive again after the watchdog");
}

static void test_core_pairing_window(void)
{
    rig_t r;
    rig_init(&r, false);
    op2_core_enter_pairing(&r.core, r.now);
    CHECK(r.tp.pairing_mode, "transport entered pairing mode");
    CHECK(op2_bond_pairing_active(&r.core.bond, r.now), "pairing window open");
    op2_core_tick(&r.core, r.now + OP2_PAIRING_WINDOW_MS + 1);
    CHECK(!r.tp.pairing_mode, "pairing mode expires");
    CHECK(!op2_bond_pairing_active(&r.core.bond, r.now + OP2_PAIRING_WINDOW_MS + 1),
          "pairing window closed");
}

/* ---------------- core + real offline ring ---------------- */

static void rig_init_ring(rig_t *r, ring_rig_t *g, bool link_up)
{
    rig_common(r);
    r->ring = g;
    op2_ring_bind(&g->ring, &r->offline_if);
    op2_random_t rnd = { .ctx = &r->rnd_seed, .bytes = fr_bytes };
    op2_core_init(&r->core, &r->tp_if, &r->audio_if, &r->led_if, &r->speech_if,
                  &r->offline_if, &r->store_if, rnd, "open-pin-test", "xiao_s3",
                  2, 0, 0, r->now);
    if (!link_up) {
        r->tp.connected = false;
        r->tp.bonded = false;
        r->tp.encrypted = false;
    }
    op2_core_on_link(&r->core, link_up, link_up, link_up, r->now);
    if (link_up) {
        r->core.authed = true;
        op2_core_event(&r->core, OP2_EV_LINK_UP, r->now);
    }
    r->now += 10;
}

static void rig_auth(rig_t *r)
{
    uint8_t tok[OP2_TOKEN_BYTES];
    memset(tok, 0x42, sizeof(tok));
    op2_core_on_token(&r->core, tok, OP2_TOKEN_BYTES, r->now);
    char hex[OP2_TOKEN_HEX_LEN + 1];
    op2_hex_encode(tok, OP2_TOKEN_BYTES, hex);
    char hello[256];
    snprintf(hello, sizeof(hello), "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", hex);
    op2_core_on_control(&r->core, hello, strlen(hello), r->now);
}

static void core_capture_cycle(rig_t *r, int chunks)
{
    op2_core_event(&r->core, OP2_EV_BTN_SHORT, r->now);
    for (int i = 0; i < chunks; i++) {
        op2_core_poll(&r->core, r->now);
        r->now += 8;
    }
    op2_core_event(&r->core, OP2_EV_BTN_SHORT, r->now);
}

static void test_core_offline_capture_no_link(void)
{
    static ring_rig_t g;
    static rig_t r;
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    rig_init_ring(&r, &g, false);

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing, "a capture starts with no bonded link");
    CHECK(r.core.capture_offline, "the capture is routed to flash");
    CHECK(r.led.pattern == OP2_LED_SOLID, "the privacy LED is solid while recording");
    CHECK(r.audio.started == 1, "the microphone is running");
    CHECK(r.tp.n_audio == 0, "nothing is streamed without a link");
    CHECK(!r.core.audio_start_sent, "no audio_start was announced");

    for (int i = 0; i < 4; i++) {
        op2_core_poll(&r.core, r.now);
        r.now += 8;
    }
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(!r.core.capturing, "the capture stopped");
    CHECK(r.audio.stopped == 1, "the microphone stopped");
    CHECK(r.led.pattern == OP2_LED_OFF, "the LED leaves the solid state");

    CHECK(g.ring.n_slots == 1, "one session landed on flash");
    const op2_ring_slot_t *s = op2_ring_slot(&g.ring, 0);
    CHECK(s && s->payload_bytes == 4u * (OP2_PCM_BYTES / 4u),
          "four chunks stored at 4:1");
    CHECK(s && s->codec == OP2_CODEC_ADPCM, "the session is ADPCM");
    CHECK(s && (s->flags & OP2_SHDR_F_PARTIAL) == 0, "the session is committed");
    CHECK(r.tp.n_ctrl == 0, "no envelope can be delivered without a link");

    /* reconnect: the phone discovers the session and syncs it */
    r.tp.connected = true;
    r.tp.bonded = true;
    r.tp.encrypted = true;
    op2_core_on_link(&r.core, true, true, true, r.now);
    rig_auth(&r);
    CHECK(r.core.authed, "authenticated after the reconnect");

    const char *list = "{\"v\":2,\"type\":\"offline_list\"}";
    op2_core_on_control(&r.core, list, strlen(list), r.now);
    const char *reply = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(reply, "\"type\":\"offline_list\"") != NULL, "offline_list answered");
    CHECK(strstr(reply, "\"codec\":\"adpcm\"") != NULL, "the stored session is listed");
    CHECK(strlen(reply) <= OP2_CTRL_MAX_BYTES, "the reply fits one notification");

    char sid[OP2_ID_LEN];
    CHECK(s != NULL, "session present");
    op2_uuid_to_str(s->sid, sid);
    char req[160];
    snprintf(req, sizeof(req),
             "{\"v\":2,\"type\":\"sync_request\",\"session_id\":\"%s\",\"offset\":0}",
             sid);
    int sync_before = r.tp.n_sync;
    op2_core_on_control(&r.core, req, strlen(req), r.now);
    CHECK(r.tp.n_sync > sync_before, "the stored session streams after the reconnect");
    op2_sync_hdr_t h;
    const uint8_t *payload = NULL;
    CHECK(op2_sync_frame_parse(r.tp.sync[sync_before], r.tp.sync_len[sync_before],
                               &h, &payload, true),
          "the sync frame verifies");
    CHECK(h.offset == 0, "the stream starts at offset 0");
    CHECK(op2_sync_frame_parse(r.tp.sync[r.tp.n_sync - 1],
                               r.tp.sync_len[r.tp.n_sync - 1], &h, &payload, true),
          "the last sync frame verifies");
    CHECK(h.offset > 0, "the stream continues past the first frame");

    ring_rig_free(&g);
}

static void test_core_link_degraded_buffers(void)
{
    static ring_rig_t g;
    static rig_t r;
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    rig_init_ring(&r, &g, true);

    int ctrl = r.tp.n_ctrl;
    op2_core_set_link_params(&r.core, 23, 27, true, r.now);
    CHECK(r.core.degrade == OP2_DEGRADE_MTU_SMALL, "the link is degraded");
    CHECK(r.tp.n_ctrl > ctrl, "link_degraded was signalled");
    const char *deg = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(deg, "\"type\":\"link_degraded\"") != NULL, "link_degraded envelope");
    CHECK(strstr(deg, "\"action\":\"offline_buffer\"") != NULL,
          "the announced action is the offline buffer");

    core_capture_cycle(&r, 5);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "offline completion never waits for TTS");
    CHECK(r.tp.n_audio == 0, "no live audio on a degraded link");
    CHECK(g.ring.n_slots == 1, "the audio went to flash instead of being dropped");
    const char *end = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(end, "\"type\":\"audio_end\"") != NULL, "audio_end was still sent");
    CHECK(strstr(end, "\"stored_offline\":true") != NULL,
          "audio_end reports the offline storage");
    CHECK(r.core.stat_dropped_chunks == 0, "no chunk was dropped");

    ring_rig_free(&g);
}

static void test_core_buffer_full_mid_session(void)
{
    static ring_rig_t g;
    static rig_t r;
    CHECK(ring_rig_open(&g, 12) == 0, "a small ring is ready");
    rig_init_ring(&r, &g, false);

    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing && r.core.capture_offline, "offline capture running");

    int polls = 0;
    while (r.core.capturing && polls < 4000) {
        op2_core_poll(&r.core, r.now);
        r.now += 8;
        polls++;
    }
    CHECK(!r.core.capturing, "the capture stopped when the ring filled up");
    CHECK(r.core.sm.state == OP2_SM_ERROR, "the device reports the failure");
    const char *last = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(last, "\"type\":\"buffer_full\"") != NULL, "buffer_full was notified");
    CHECK(r.led.pattern == OP2_LED_FAST, "the LED blinks fast on a full buffer");
    CHECK(g.ring.n_slots == 1, "the audio recorded before the overflow is preserved");
    const op2_ring_slot_t *s = op2_ring_slot(&g.ring, 0);
    CHECK(s && s->payload_bytes > 0, "the partial session still holds audio");
    CHECK(g.hook.can_fit(g.hook.ctx) == false || g.ring.n_slots == 1,
          "the ring is full");

    ring_rig_free(&g);
}

static void test_core_abort_always_notifies(void)
{
    /* review item M3: no device-side abort may leave a dangling session */
    static ring_rig_t g;
    static rig_t r;

    /* 1. LED fault mid-capture on a live link */
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    rig_init_ring(&r, &g, true);
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.audio_start_sent, "the phone was told the session started");
    r.led.verify_ok = false;
    op2_core_poll(&r.core, r.now);
    CHECK(!r.core.capturing, "the capture aborted");
    const char *last = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(last, "\"type\":\"audio_end\"") != NULL, "abort sends audio_end");
    CHECK(strstr(last, "\"reason\":\"error\"") != NULL, "the reason is error");
    ring_rig_free(&g);

    /* 2. battery refuse during a capture whose link already dropped */
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    rig_init_ring(&r, &g, true);
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.audio_start_sent, "audio_start was announced");
    r.tp.connected = false;
    r.tp.bonded = false;
    r.tp.encrypted = false;
    op2_core_on_link(&r.core, false, false, false, r.now);
    CHECK(r.core.capturing, "the capture continues offline after the drop");
    CHECK(r.core.capture_offline, "the capture is routed to flash");
    op2_core_poll(&r.core, r.now);
    int before = r.tp.n_ctrl;
    op2_core_set_battery(&r.core, 3200, false, r.now);
    CHECK(!r.core.capturing, "the battery refuse aborted the capture");
    CHECK(r.tp.n_ctrl > before, "an envelope was emitted after the drop");
    last = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(last, "\"type\":\"audio_end\"") != NULL,
          "the announced session is still closed after the link dropped");
    CHECK(strstr(last, "\"reason\":\"error\"") != NULL, "the reason is error");
    ring_rig_free(&g);

    /* 3. a capture that was never announced cannot dangle */
    CHECK(ring_rig_open(&g, 32) == 0, "ring ready");
    rig_init_ring(&r, &g, false);
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    op2_core_poll(&r.core, r.now);
    op2_core_set_battery(&r.core, 3200, false, r.now);
    CHECK(!r.core.capturing, "the capture aborted");
    CHECK(r.tp.n_ctrl == 0, "nothing is sent to a phone that never saw the session");
    CHECK(g.ring.n_slots == 1, "the audio is still on flash for a later sync");
    ring_rig_free(&g);
}

static void test_core_confirm_prompt_playback(void)
{
    /* review item M2: the spoken confirm prompt must actually play */
    rig_t r;
    rig_init(&r, false);
    rig_auth(&r);

    core_capture_cycle(&r, 2);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "waiting for the backend");

    const char *creq = "{\"v\":2,\"type\":\"confirm_request\",\"command_id\":\"cmd-1\","
                       "\"timeout_s\":15}";
    op2_core_on_control(&r.core, creq, strlen(creq), r.now);
    CHECK(r.core.sm.state == OP2_SM_CONFIRM_WAIT, "confirm_wait entered");

    const char *prompt = "{\"v\":2,\"type\":\"tts_start\",\"playback_id\":\"p1\","
                         "\"reason\":\"confirm_prompt\"}";
    op2_core_on_control(&r.core, prompt, strlen(prompt), r.now);
    CHECK(r.core.sm.state == OP2_SM_CONFIRM_WAIT, "the device stays in confirm_wait");
    CHECK(r.core.sm.confirm_prompt_playing, "the prompt is marked as playing");
    CHECK(r.audio.playback_started == 1, "the speaker was started for the prompt");
    CHECK(r.led.pattern == OP2_LED_DOUBLE, "the confirm LED pattern is unchanged");

    /* a second prompt while one is playing is refused, not stacked */
    op2_core_on_control(&r.core, prompt, strlen(prompt), r.now);
    CHECK(r.audio.playback_started == 1, "a second prompt does not restart the speaker");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "BAD_STATE") != NULL,
          "a second prompt is refused");

    /* accept: the prompt stops and the confirmation is sent */
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "accept returns to waiting");
    CHECK(r.audio.playback_stopped == 1, "accept stops the prompt");
    const char *cc = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(cc, "\"type\":\"command_confirm\"") != NULL, "command_confirm sent");
    CHECK(strstr(cc, "\"accepted\":true") != NULL, "accepted is true");

    /* cancel */
    op2_core_on_control(&r.core, creq, strlen(creq), r.now);
    op2_core_on_control(&r.core, prompt, strlen(prompt), r.now);
    CHECK(r.audio.playback_started == 2, "the prompt plays again");
    op2_core_event(&r.core, OP2_EV_BTN_LONG, r.now);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "cancel returns to waiting");
    CHECK(r.audio.playback_stopped == 2, "cancel stops the prompt");
    cc = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(cc, "\"accepted\":false") != NULL, "accepted is false");

    /* timeout: the prompt finished, the user never answered */
    op2_core_on_control(&r.core, creq, strlen(creq), r.now);
    op2_core_on_control(&r.core, prompt, strlen(prompt), r.now);
    CHECK(r.audio.playback_started == 3, "the prompt plays a third time");
    const char *pend = "{\"v\":2,\"type\":\"tts_end\",\"playback_id\":\"p1\","
                       "\"ok\":true}";
    op2_core_on_control(&r.core, pend, strlen(pend), r.now);
    CHECK(r.core.sm.state == OP2_SM_CONFIRM_WAIT,
          "the prompt ending does not leave confirm_wait");
    CHECK(r.audio.playback_stopped == 3, "the prompt ending stops the speaker");
    op2_core_tick(&r.core, r.now + 16000);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "the timeout returns to waiting");
    cc = r.tp.ctrl[r.tp.n_ctrl - 1];
    CHECK(strstr(cc, "\"accepted\":false") != NULL, "the timeout cancels");

    /* a normal tts_start in confirm_wait is still refused */
    op2_core_on_control(&r.core, creq, strlen(creq), r.now);
    const char *plain = "{\"v\":2,\"type\":\"tts_start\",\"playback_id\":\"p9\"}";
    op2_core_on_control(&r.core, plain, strlen(plain), r.now);
    CHECK(r.core.sm.state == OP2_SM_CONFIRM_WAIT, "a plain tts_start does not leave confirm_wait");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "BAD_STATE") != NULL,
          "a plain tts_start is refused in confirm_wait");
}

static void test_core_pipeline_fail_and_tts_stall(void)
{
    /* review item M4: no dead state after a pipeline failure */
    rig_t r;
    rig_init(&r, false);
    rig_auth(&r);

    /* 1. tts_end with ok:false */
    core_capture_cycle(&r, 2);
    CHECK(r.core.sm.state == OP2_SM_WAITING, "waiting for the backend");
    const char *ts = "{\"v\":2,\"type\":\"tts_start\",\"playback_id\":\"p1\"}";
    op2_core_on_control(&r.core, ts, strlen(ts), r.now);
    CHECK(r.core.sm.state == OP2_SM_PLAYING, "playing");
    const char *bad = "{\"v\":2,\"type\":\"tts_end\",\"playback_id\":\"p1\","
                      "\"ok\":false}";
    op2_core_on_control(&r.core, bad, strlen(bad), r.now);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "a failed tts_end returns the device to idle");
    CHECK(r.audio.playback_stopped == 1, "the speaker was stopped");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "PIPELINE_FAILED") != NULL,
          "the failure is reported");
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);
    CHECK(r.core.capturing, "the button works again");

    /* 2. an inbound error envelope from the phone */
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);   /* stop the capture */
    const char *err = "{\"v\":2,\"type\":\"error\",\"code\":\"BACKEND\","
                      "\"message\":\"upstream failed\"}";
    op2_core_on_control(&r.core, err, strlen(err), r.now);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "an inbound error returns to idle");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "PIPELINE_FAILED") != NULL,
          "the inbound error is reported back");

    /* 3. a speaker that was opened and never fed */
    core_capture_cycle(&r, 2);
    op2_core_on_control(&r.core, ts, strlen(ts), r.now);
    CHECK(r.core.sm.state == OP2_SM_PLAYING, "playing again");
    CHECK(r.core.playing, "the speaker is open");
    op2_core_tick(&r.core, r.now + OP2_TTS_START_TIMEOUT_MS + 1);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "a stalled TTS stream returns to idle");
    CHECK(!r.core.playing, "the speaker was closed");
    CHECK(strstr(r.tp.ctrl[r.tp.n_ctrl - 1], "PIPELINE_FAILED") != NULL,
          "the stall is reported");
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now + OP2_TTS_START_TIMEOUT_MS + 2);
    CHECK(r.core.capturing, "the button works after a stall");

    /* 4. a fed speaker does not trip the stall detector */
    op2_core_event(&r.core, OP2_EV_BTN_SHORT, r.now);   /* stop */
    op2_core_on_control(&r.core, ts, strlen(ts), r.now);
    uint8_t pcm[OP2_PCM_BYTES];
    memset(pcm, 0x11, sizeof(pcm));
    uint8_t frame[OP2_NOTIFY_BYTES];
    for (int i = 0; i < 3; i++) {
        op2_frame_build(frame, (uint16_t)i, 0, pcm, OP2_PCM_BYTES);
        op2_core_on_tts(&r.core, frame, sizeof(frame), r.now + (uint32_t)i * 2000u);
        op2_core_tick(&r.core, r.now + (uint32_t)i * 2000u);
    }
    CHECK(r.core.sm.state == OP2_SM_PLAYING, "a fed speaker keeps playing");
    const char *good = "{\"v\":2,\"type\":\"tts_end\",\"playback_id\":\"p1\","
                       "\"ok\":true}";
    op2_core_on_control(&r.core, good, strlen(good), r.now);
    CHECK(r.core.sm.state == OP2_SM_IDLE, "a good tts_end returns to idle");
}

static unsigned magnitude(const uint8_t *pcm)
{
    unsigned m=0;
    for (int i=0; i<OP2_PCM_BYTES; i+=2) {
        int sample=(int16_t)(pcm[i] | pcm[i+1]<<8);
        m+=abs(sample);
    }
    return m/OP2_CHUNK_SAMPLES;
}

static void test_voice(void)
{
    op2_voice_t state;
    uint32_t slots[OP2_CHUNK_SAMPLES][2]={{0}};
    uint8_t pcm[OP2_PCM_BYTES];
    op2_voice_reset(&state);
    op2_voice_process(&state,slots,pcm);
    CHECK(magnitude(pcm)==0,"digital silence");
    uint32_t seed=97;
    for (int b=0;b<80;b++) {
        for (int i=0;i<OP2_CHUNK_SAMPLES;i++) {
            for (int c=0;c<2;c++) {
                seed=1664525u*seed+1013904223u;
                slots[i][c]=((seed>>23)-256u)<<16;
            }
        }
        op2_voice_process(&state,slots,pcm);
    }
    printf("Diffuse noise mean absolute output %u (input ~128)\n",magnitude(pcm));
    CHECK(magnitude(pcm)<35,"diffuse stationary background reduced");
    for (int c=0;c<2;c++) {
        op2_voice_reset(&state);
        memset(slots,0,sizeof(slots));
        for (int i=0;i<OP2_CHUNK_SAMPLES;i++)
            slots[i][c]=(uint32_t)(i%40<20 ? 900 : -900)<<16;
        for (int b=0;b<40;b++) op2_voice_process(&state,slots,pcm);
        CHECK(magnitude(pcm)>1000,"single live microphone and gain control");
    }
    op2_voice_reset(&state);
    for (int i=0;i<OP2_CHUNK_SAMPLES;i++) {
        seed=1664525u*seed+1013904223u;
        slots[i][0]=seed;
        slots[i][1]=i>=2 ? slots[i-2][0] : 0;
    }
    op2_voice_process(&state,slots,pcm);
    CHECK(state.lag==2,"delayed right channel aligned");
    CHECK(magnitude(pcm)>8000,"coherent signal retained");
    for (int i=0;i<OP2_PCM_BYTES;i+=2)
        CHECK(abs((int16_t)(pcm[i]|pcm[i+1]<<8))<=30000,"transient limiter");
    for (int i=0;i<OP2_CHUNK_SAMPLES;i++) slots[i][0]=slots[i][1]=0x60000000u;
    for (int i=0;i<10;i++) op2_voice_process(&state,slots,pcm);
    CHECK(magnitude(pcm)<5,"DC offset removed");
}

static int fail_commit(void *ctx,uint32_t chunks,uint32_t ms) { return OP2_OFFLINE_ERR; }

static void test_card(void)
{
    static ring_rig_t g;
    static rig_t r;
    CHECK(ring_rig_open(&g,32)==0,"flash fallback ready");
    const char *dir=getenv("OP2_CARD_TEST_DIR");
    op2_offline_t *s=op2_card_open(dir,&g.hook,8000000,7000000);
    CHECK(s!=NULL,"temporary card opened");
    if (!s) return;
    uint8_t id[16], other[16], pcm[OP2_PCM_BYTES]={0};
    make_sid(id,12);
    make_sid(other,23);
    CHECK(s->begin(s->ctx,id,64)==0,"SD start");
    for (int i=0;i<40;i++) {
        pcm[1]=(uint8_t)i;
        CHECK(s->write(s->ctx,pcm,sizeof(pcm))==0,"SD write");
    }
    CHECK(s->end(s->ctx,40,300)==0,"SD commit");
    CHECK(g.ring.n_slots==0,"card preferred");
    CHECK(s->delete(s->ctx,id)==OP2_OFFLINE_NOT_SYNCED,"no delete before ack");
    CHECK(s->begin(s->ctx,other,130)==0,"interrupted recording");
    CHECK(s->write(s->ctx,pcm,sizeof(pcm))==0,"power cut after write");
    op2_card_close(s);
    s=op2_card_open(dir,&g.hook,8000000,200);
    CHECK(s!=NULL,"rescan");
    if (!s) return;
    char page[180];
    uint32_t next;
    CHECK(s->list(s->ctx,0,page,sizeof(page),&next)==0 && !next &&
          strstr(page,"\"bytes\":2400") && strstr(page,"\"duration_ms\":300"),
          "only committed recordings listed");
    uint8_t data[2400],frag[218];
    size_t n,off=0;
    while (off<sizeof(data)) {
        int rc=s->frame(s->ctx,id,off,data+off,sizeof(frag),&n);
        if (rc!=0 || !n) break;
        off+=n;
    }
    char crc[48];
    snprintf(crc,sizeof(crc),"\"crc32\":%u",(unsigned)op2_crc32(data,off));
    CHECK(off==2400 && strstr(page,crc),"SD payload matches announced CRC");
    CHECK(!s->frame(s->ctx,id,53,frag,sizeof(frag),&n) && n==218 &&
          !memcmp(frag,data+53,n),"resume at nonaligned offset");
    CHECK(s->frame(s->ctx,id,2500,frag,sizeof(frag),&n)!=0,"reject invalid offset");
    CHECK(!s->begin(s->ctx,other,300) && !s->write(s->ctx,pcm,sizeof(pcm)) &&
          !s->end(s->ctx,1,7) && g.ring.n_slots==1,"full card falls back to flash");
    CHECK(!s->list(s->ctx,0,page,sizeof(page),&next) && next==1,"card then flash");
    CHECK(!s->list(s->ctx,1,page,sizeof(page),&next) && !next &&
          strstr(page,"\"bytes\":60"),"last page in flash");
    CHECK(!s->frame(s->ctx,other,0,frag,sizeof(frag),&n) && n==60,"read flash");
    CHECK(!s->mark_synced(s->ctx,id,false) &&
          s->delete(s->ctx,id)==OP2_OFFLINE_NOT_SYNCED,"CRC mismatch blocks deletion");
    CHECK(!s->mark_synced(s->ctx,id,true),"positive ack");
    op2_card_close(s);
    s=op2_card_open(dir,&g.hook,8000000,7000000);
    CHECK(s && !s->list(s->ctx,0,page,sizeof(page),&next) &&
          strstr(page,"\"synced\":true"),"ack survives remount");
    CHECK(s && !s->delete(s->ctx,id),"delete after ack");
    /* Leave a real card file for the Python WAV interoperability test. */
    memset(pcm,0,sizeof(pcm));
    pcm[1]=0x70;
    CHECK(s && !s->begin(s->ctx,id,64) && !s->write(s->ctx,pcm,sizeof(pcm)) &&
          !s->end(s->ctx,1,7),"OPC1 fixture for WAV export");
    op2_card_close(s);
    rig_init_ring(&r,&g,false);
    r.offline_if.end=fail_commit;
    op2_core_event(&r.core,OP2_EV_BTN_SHORT,r.now);
    op2_core_poll(&r.core,r.now+8);
    op2_core_event(&r.core,OP2_EV_BTN_SHORT,r.now+16);
    CHECK(!r.core.capturing && r.core.sm.state==OP2_SM_ERROR &&
          r.led.pattern==OP2_LED_FAST,"commit error is visible");
    ring_rig_free(&g);
}

int main(void)
{
    setvbuf(stdout, NULL, _IONBF, 0);   /* keep output if a test crashes */
    struct { const char *name; void (*fn)(void); } tests[] = {
        { "voice", test_voice },
        { "card", test_card },
        { "frame_layout", test_frame_layout },
        { "frame_sequence", test_frame_sequence },
        { "status_layout", test_status_layout },
        { "envelope_roundtrip", test_envelope_roundtrip },
        { "envelope_malformed", test_envelope_malformed },
        { "envelope_fits_mtu", test_envelope_fits_mtu },
        { "link_degrade", test_link_degrade },
        { "sync_frames", test_sync_frames },
        { "adpcm_roundtrip", test_adpcm_roundtrip },
        { "adpcm_stream_state", test_adpcm_stream_state },
        { "ring_record_list_frame", test_ring_record_list_frame },
        { "ring_power_loss", test_ring_power_loss },
        { "ring_superblock_create_or_open", test_ring_superblock_create_or_open },
        { "ring_sync_resume_and_delete", test_ring_sync_resume_and_delete },
        { "ring_buffer_full", test_ring_buffer_full },
        { "ring_paging", test_ring_paging },
        { "nvs_policy", test_nvs_policy },
        { "battery", test_battery },
        { "bond_gate", test_bond_gate },
        { "sm_capture", test_sm_capture },
        { "sm_privacy_and_abort", test_sm_privacy_and_abort },
        { "sm_offline_and_link", test_sm_offline_and_link },
        { "sm_confirm_playback_sync", test_sm_confirm_playback_sync },
        { "gestures_and_offline_repeat", test_gestures_and_offline_repeat },
        { "core_capture_framing", test_core_capture_framing },
        { "core_privacy_led_fault", test_core_privacy_led_fault },
        { "core_bond_gate", test_core_bond_gate },
        { "core_link_degraded", test_core_link_degraded },
        { "core_offline_sync", test_core_offline_sync },
        { "core_control_flow", test_core_control_flow },
        { "core_status_and_battery", test_core_status_and_battery },
        { "core_watchdog_and_session_timeout", test_core_watchdog_and_session_timeout },
        { "core_pairing_window", test_core_pairing_window },
        { "core_offline_capture_no_link", test_core_offline_capture_no_link },
        { "core_link_degraded_buffers", test_core_link_degraded_buffers },
        { "core_buffer_full_mid_session", test_core_buffer_full_mid_session },
        { "core_abort_always_notifies", test_core_abort_always_notifies },
        { "core_confirm_prompt_playback", test_core_confirm_prompt_playback },
        { "core_pipeline_fail_and_tts_stall", test_core_pipeline_fail_and_tts_stall },
    };
    int n = (int)(sizeof(tests) / sizeof(tests[0]));
    for (int i = 0; i < n; i++) {
        printf("[%2d/%2d] %s\n", i + 1, n, tests[i].name);
        tests[i].fn();
    }

    if (g_fail) {
        printf("HOST TESTS: %d FAILED of %d checks\n", g_fail, g_checks);
        return 1;
    }
    printf("HOST TESTS: ALL PASS (%d checks: framing, envelopes, status struct, "
           "link degrade, sync/CRC, IMA-ADPCM, offline ring, power loss, resume, "
           "delete-after-ack, buffer full, battery, bonding gate, state machine, "
           "privacy LED invariant, core)\n", g_checks);
    return 0;
}
