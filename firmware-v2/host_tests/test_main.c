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

#include "op2_battery.h"
#include "op2_bond.h"
#include "op2_core.h"
#include "op2_frame.h"
#include "op2_json.h"
#include "op2_link.h"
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
                                 token, OP2_TOKEN_BYTES);
    CHECK(hello != NULL, "hello builds");
    CHECK(op2_msg_parse(hello, strlen(hello), &m) == OP2_OK, "hello parses");
    CHECK(m.type == OP2_MSG_HELLO, "hello type");
    CHECK(strcmp(m.device_id, "pin-01") == 0, "hello device_id");
    CHECK(m.has_token && memcmp(m.token, token, OP2_TOKEN_BYTES) == 0,
          "hello token round-trips");
    op2_json_free(hello);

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

    char *list = op2_json_offline_list("[]");
    CHECK(op2_msg_parse(list, strlen(list), &m) == OP2_OK, "offline_list parses");
    CHECK(m.type == OP2_MSG_OFFLINE_LIST, "offline_list type");
    op2_json_free(list);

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
    CHECK(stub->begin(stub->ctx, sid, 0) == OP2_OFFLINE_UNSUPPORTED, "stub begin");
    CHECK(stub->write(stub->ctx, payload, 10) == OP2_OFFLINE_UNSUPPORTED, "stub write");
    CHECK(stub->used_pct(stub->ctx) == 0, "stub used_pct");
    CHECK(!stub->can_fit(stub->ctx), "stub can_fit is false");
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

    CHECK(op2_battery_warn_needed(3500), "warn at 3.50 V");
    CHECK(!op2_battery_warn_needed(3600), "no warn at 3.60 V");
    CHECK(op2_battery_capture_allowed(3300), "capture allowed at 3.30 V");
    CHECK(!op2_battery_capture_allowed(3299), "capture refused below 3.30 V");

    op2_bat_state_t st = { OP2_BAT_OK };
    CHECK(op2_battery_eval(&st, 3900) == OP2_BAT_OK, "ok at 3.9 V");
    CHECK(op2_battery_eval(&st, 3500) == OP2_BAT_WARN, "warn at 3.5 V");
    CHECK(op2_battery_eval(&st, 3550) == OP2_BAT_WARN, "hysteresis keeps warn");
    CHECK(op2_battery_eval(&st, 3600) == OP2_BAT_OK, "warn clears at 3.6 V");
    CHECK(op2_battery_eval(&st, 3200) == OP2_BAT_REFUSE, "refuse below 3.3 V");
    CHECK(op2_battery_eval(&st, 3320) == OP2_BAT_REFUSE, "refuse hysteresis");
    CHECK(op2_battery_eval(&st, 3400) == OP2_BAT_WARN, "refuse clears to warn");
    CHECK(op2_battery_eval(&st, 3900) == OP2_BAT_OK, "recovers to ok");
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

    /* watchdog */
    op2_sm_init(&sm, 300000, 15000, 1000);
    sm.link_up = true;
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 0);
    op2_sm_handle(&sm, OP2_EV_BTN_SHORT, 10);
    CHECK(!op2_sm_watchdog_expired(&sm, 500), "watchdog not expired yet");
    op2_sm_handle(&sm, OP2_EV_WATCHDOG, 5000);
    CHECK(sm.state == OP2_SM_ERROR, "watchdog fires");
    CHECK(has_action(&sm, OP2_ACT_WATCHDOG_RESET), "watchdog reset action");

    CHECK(op2_sm_status_state(&sm) == OP2_STATE_ERROR, "status state mapping");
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

static int fo_list(void *ctx, char *out, size_t cap)
{
    (void)ctx;
    snprintf(out, cap, "[{\"session_id\":\"11111111-2222-3333-4444-555555555555\","
                       "\"codec\":\"adpcm\",\"bytes\":48000,\"duration_ms\":6000,"
                       "\"crc32\":\"deadbeef\"}]");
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
} rig_t;

static void rig_init(rig_t *r, bool with_offline)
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
    r->offline.enabled = with_offline;
    r->offline.can_fit = with_offline;
    r->offline.used_pct = with_offline ? 12 : 0;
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
    r->offline_if = FAKE_OFFLINE;
    r->offline_if.ctx = &r->offline;
    r->store_if = FAKE_STORE;
    r->store_if.ctx = &r->store;
    op2_random_t rnd = { .ctx = &r->rnd_seed, .bytes = fr_bytes };

    op2_core_init(&r->core, &r->tp_if, &r->audio_if, &r->led_if, &r->speech_if,
                  with_offline ? &r->offline_if : op2_offline_stub(),
                  &r->store_if, rnd, "open-pin-test", "xiao_s3", 2, 0, r->now);
    op2_core_on_link(&r->core, true, true, true, r->now);
    r->now += 10;
}

/* ---------------- core tests ---------------- */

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

    /* correct token */
    char hex[OP2_TOKEN_HEX_LEN + 1];
    op2_hex_encode(tok, OP2_TOKEN_BYTES, hex);
    char good[256];
    snprintf(good, sizeof(good), "{\"v\":2,\"type\":\"hello\",\"token\":\"%s\"}", hex);
    op2_core_on_control(&r.core, good, strlen(good), r.now);
    CHECK(r.core.authed, "correct token authenticates");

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
    CHECK(w.core.sm.state == OP2_SM_ERROR, "watchdog entered error");
    CHECK(strstr(w.tp.ctrl[w.tp.n_ctrl - 1], "WATCHDOG") != NULL, "watchdog reported");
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

int main(void)
{
    setvbuf(stdout, NULL, _IONBF, 0);   /* keep output if a test crashes */
    struct { const char *name; void (*fn)(void); } tests[] = {
        { "frame_layout", test_frame_layout },
        { "frame_sequence", test_frame_sequence },
        { "status_layout", test_status_layout },
        { "envelope_roundtrip", test_envelope_roundtrip },
        { "envelope_malformed", test_envelope_malformed },
        { "link_degrade", test_link_degrade },
        { "sync_frames", test_sync_frames },
        { "battery", test_battery },
        { "bond_gate", test_bond_gate },
        { "sm_capture", test_sm_capture },
        { "sm_privacy_and_abort", test_sm_privacy_and_abort },
        { "sm_offline_and_link", test_sm_offline_and_link },
        { "sm_confirm_playback_sync", test_sm_confirm_playback_sync },
        { "core_capture_framing", test_core_capture_framing },
        { "core_privacy_led_fault", test_core_privacy_led_fault },
        { "core_bond_gate", test_core_bond_gate },
        { "core_link_degraded", test_core_link_degraded },
        { "core_offline_sync", test_core_offline_sync },
        { "core_control_flow", test_core_control_flow },
        { "core_status_and_battery", test_core_status_and_battery },
        { "core_watchdog_and_session_timeout", test_core_watchdog_and_session_timeout },
        { "core_pairing_window", test_core_pairing_window },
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
           "link degrade, sync/CRC, battery, bonding gate, state machine, "
           "privacy LED invariant, core)\n", g_checks);
    return 0;
}
