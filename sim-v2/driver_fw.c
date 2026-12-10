/*
 * sim-v2 firmware driver.
 *
 * Speaks a line-based op protocol on stdin/stdout so the harness can drive the
 * real firmware core (firmware-v2/core) from Python and compare it with the
 * Android protocol layer. Nothing here is product code: it only wires the core
 * to a capturing transport and a RAM flash model.
 *
 * Protocol:  <op> <arg> <arg> ...   ->  "ok <fields...>"  |  "err <code>"
 * Binary values are hex. Tokens are space separated.
 *
 * Build: see sim-v2/run_harness.py (zig cc, same toolchain as the host tests).
 */
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "op2_adpcm.h"
#include "op2_bond.h"
#include "op2_core.h"
#include "op2_frame.h"
#include "op2_json.h"
#include "op2_link.h"
#include "op2_ring.h"
#include "op2_sm.h"
#include "op2_status.h"
#include "op2_sync.h"

/* ------------------------------------------------------------------ utils */

static int hex_val(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static int unhex(const char *s, uint8_t *out, size_t cap)
{
    if (s && s[0] == '-' && s[1] == 0) return 0;   /* "-" means empty */
    size_t n = strlen(s);
    if (n % 2) return -1;
    if (n / 2 > cap) return -1;
    for (size_t i = 0; i < n / 2; i++) {
        int hi = hex_val(s[i * 2]), lo = hex_val(s[i * 2 + 1]);
        if (hi < 0 || lo < 0) return -1;
        out[i] = (uint8_t)((hi << 4) | lo);
    }
    return (int)(n / 2);
}

static void put_hex(const uint8_t *b, size_t n)
{
    static const char H[] = "0123456789abcdef";
    for (size_t i = 0; i < n; i++) {
        putchar(H[b[i] >> 4]);
        putchar(H[b[i] & 0x0F]);
    }
}

static void fail(const char *code)
{
    printf("err %s\n", code);
}

static int split(char *line, char **argv, int cap)
{
    int n = 0;
    char *p = line;
    while (*p && n < cap) {
        while (*p == ' ' || *p == '\t') p++;
        if (!*p) break;
        argv[n++] = p;
        while (*p && *p != ' ' && *p != '\t') p++;
        if (*p) *p++ = 0;
    }
    return n;
}

/* --------------------------------------------------------- capturing rig */

#define OUT_CAP 65536

typedef struct {
    uint8_t  audio[OUT_CAP];
    size_t   audio_len;
    uint32_t audio_frames;
    char     control[OUT_CAP];
    size_t   control_len;
    uint32_t control_count;
    uint8_t  status[OP2_STATUS_BYTES];
    uint32_t status_count;
    uint8_t  sync[OUT_CAP];
    size_t   sync_len;
    uint32_t sync_frames;
    uint8_t  battery;
    uint32_t battery_count;

    bool     connected;
    bool     bonded;
    bool     encrypted;
    uint16_t mtu;
    uint16_t dle;
    bool     phy_2m;
    bool     audio_active;
    bool     pairing_mode;
    char     device_name[OP2_NAME_MAX];

    /* audio in */
    uint8_t  mic[OP2_PCM_BYTES];
    bool     mic_ready;
    uint32_t mic_fill;
    bool     led_fault;
    op2_led_pattern_t led_pattern;

    /* offline ring */
    uint8_t     *flash;
    uint32_t     flash_size;
    uint32_t     flash_sector;
    op2_ring_t   ring;
    op2_offline_t hook;
    bool         sb_present;
    op2_ring_sb_t sb;

    op2_core_t core;
    bool       core_ready;
} rig_t;

static rig_t g;

/* ---- transport ---- */
static int tp_notify_audio(void *ctx, const uint8_t *d, size_t n)
{
    rig_t *r = (rig_t *)ctx;
    if (r->audio_len + n <= sizeof(r->audio)) {
        memcpy(r->audio + r->audio_len, d, n);
        r->audio_len += n;
    }
    r->audio_frames++;
    return 0;
}

static int tp_notify_control(void *ctx, const char *j, size_t n)
{
    rig_t *r = (rig_t *)ctx;
    if (r->control_len + n + 1 <= sizeof(r->control)) {
        memcpy(r->control + r->control_len, j, n);
        r->control_len += n;
        r->control[r->control_len++] = '\n';
    }
    r->control_count++;
    return 0;
}

static int tp_notify_status(void *ctx, const uint8_t *d, size_t n)
{
    rig_t *r = (rig_t *)ctx;
    if (n == OP2_STATUS_BYTES) memcpy(r->status, d, n);
    r->status_count++;
    return 0;
}

static int tp_notify_sync(void *ctx, const uint8_t *d, size_t n)
{
    rig_t *r = (rig_t *)ctx;
    if (r->sync_len + n <= sizeof(r->sync)) {
        memcpy(r->sync + r->sync_len, d, n);
        r->sync_len += n;
    }
    r->sync_frames++;
    return 0;
}

static int tp_notify_battery(void *ctx, uint8_t pct)
{
    rig_t *r = (rig_t *)ctx;
    r->battery = pct;
    r->battery_count++;
    return 0;
}

static bool tp_connected(void *ctx) { return ((rig_t *)ctx)->connected; }
static bool tp_bonded(void *ctx) { return ((rig_t *)ctx)->bonded; }
static bool tp_encrypted(void *ctx) { return ((rig_t *)ctx)->encrypted; }
static uint16_t tp_mtu(void *ctx) { return ((rig_t *)ctx)->mtu; }
static uint16_t tp_dle(void *ctx) { return ((rig_t *)ctx)->dle; }
static bool tp_phy2m(void *ctx) { return ((rig_t *)ctx)->phy_2m; }
static void tp_set_audio_params(void *ctx, bool on) { ((rig_t *)ctx)->audio_active = on; }
static void tp_set_pairing(void *ctx, bool on) { ((rig_t *)ctx)->pairing_mode = on; }
static void tp_set_name(void *ctx, const char *n)
{
    rig_t *r = (rig_t *)ctx;
    snprintf(r->device_name, sizeof(r->device_name), "%s", n ? n : "");
}
static void tp_clear_bonds(void *ctx) { ((rig_t *)ctx)->bonded = false; }

/* ---- audio ---- */
static int au_start(void *ctx) { ((rig_t *)ctx)->mic_fill = 0; return 0; }
static int au_read(void *ctx, uint8_t *pcm, size_t len, uint32_t timeout_ms)
{
    rig_t *r = (rig_t *)ctx;
    (void)timeout_ms;
    if (len > OP2_PCM_BYTES) return -1;
    for (size_t i = 0; i < len; i++) {
        pcm[i] = (uint8_t)((r->mic_fill + i) & 0xFF);
    }
    r->mic_fill += (uint32_t)len;
    return 0;
}
static void au_stop(void *ctx) { (void)ctx; }
static int au_play_start(void *ctx) { (void)ctx; return 0; }
static int au_write(void *ctx, const uint8_t *pcm, size_t len) { (void)ctx; (void)pcm; (void)len; return 0; }
static void au_play_stop(void *ctx) { (void)ctx; }

/* ---- led ---- */
static bool led_set_solid(void *ctx)
{
    rig_t *r = (rig_t *)ctx;
    if (r->led_fault) return false;
    r->led_pattern = OP2_LED_SOLID;
    return true;
}
static bool led_verify(void *ctx) { return !((rig_t *)ctx)->led_fault; }
static void led_pattern(void *ctx, op2_led_pattern_t p) { ((rig_t *)ctx)->led_pattern = p; }

/* ---- speech / random / store ---- */
static void sp_say(void *ctx, op2_prompt_t p) { (void)ctx; (void)p; }
static void rnd_bytes(void *ctx, uint8_t *out, size_t n)
{
    (void)ctx;
    for (size_t i = 0; i < n; i++) out[i] = (uint8_t)(i * 7 + 3);
}
static int st_save_token(void *ctx, const uint8_t *t, size_t n) { (void)ctx; (void)t; (void)n; return 0; }
static int st_save_name(void *ctx, const char *n) { (void)ctx; (void)n; return 0; }
static int st_factory(void *ctx) { (void)ctx; return 0; }

/* ---- flash ---- */
static int rf_read(void *ctx, uint32_t off, uint8_t *buf, size_t len)
{
    rig_t *r = (rig_t *)ctx;
    if (off + len > r->flash_size) return -1;
    memcpy(buf, r->flash + off, len);
    return 0;
}
static int rf_write(void *ctx, uint32_t off, const uint8_t *data, size_t len)
{
    rig_t *r = (rig_t *)ctx;
    if (off + len > r->flash_size) return -1;
    for (size_t i = 0; i < len; i++) {
        if ((data[i] & (uint8_t)~r->flash[off + i]) != 0) return -1;
    }
    memcpy(r->flash + off, data, len);
    return 0;
}
static int rf_erase(void *ctx, uint32_t off, size_t len)
{
    rig_t *r = (rig_t *)ctx;
    if (off + len > r->flash_size) return -1;
    if (off % r->flash_sector || len % r->flash_sector) return -1;
    memset(r->flash + off, 0xFF, len);
    return 0;
}
static int sb_load(void *ctx, op2_ring_sb_t *out)
{
    rig_t *r = (rig_t *)ctx;
    if (!r->sb_present) return -1;
    *out = r->sb;
    return 0;
}
static int sb_save(void *ctx, const op2_ring_sb_t *sb)
{
    rig_t *r = (rig_t *)ctx;
    r->sb_present = true;
    r->sb = *sb;
    return 0;
}

static void rig_free(void)
{
    free(g.flash);
    g.flash = NULL;
    g.core_ready = false;
}

static int rig_open(uint32_t sectors, uint32_t now_ms)
{
    rig_free();
    memset(&g, 0, sizeof(g));
    g.flash_sector = OP2_RING_SECTOR_BYTES;
    g.flash_size = sectors * OP2_RING_SECTOR_BYTES;
    g.flash = (uint8_t *)malloc(g.flash_size);
    if (!g.flash) return -1;
    memset(g.flash, 0xFF, g.flash_size);

    op2_flash_if_t fl = { .ctx = &g, .read = rf_read, .write = rf_write,
                          .erase = rf_erase, .size = g.flash_size,
                          .sector = g.flash_sector };
    op2_sb_if_t sb = { .ctx = &g, .load = sb_load, .save = sb_save };
    if (op2_ring_init(&g.ring, &fl, &sb) != 0) return -1;
    op2_ring_bind(&g.ring, &g.hook);

    static op2_transport_t tp;
    tp.ctx = &g;
    tp.notify_audio = tp_notify_audio;
    tp.notify_control = tp_notify_control;
    tp.notify_status = tp_notify_status;
    tp.notify_sync = tp_notify_sync;
    tp.notify_battery = tp_notify_battery;
    tp.connected = tp_connected;
    tp.bonded = tp_bonded;
    tp.encrypted = tp_encrypted;
    tp.mtu = tp_mtu;
    tp.dle_octets = tp_dle;
    tp.phy_2m = tp_phy2m;
    tp.set_audio_link_params = tp_set_audio_params;
    tp.set_pairing_mode = tp_set_pairing;
    tp.set_device_name = tp_set_name;
    tp.clear_bonds = tp_clear_bonds;

    static op2_audio_if_t au;
    au.ctx = &g;
    au.start_capture = au_start;
    au.read = au_read;
    au.stop_capture = au_stop;
    au.start_playback = au_play_start;
    au.write = au_write;
    au.stop_playback = au_play_stop;

    static op2_led_if_t led;
    led.ctx = &g;
    led.set_solid = led_set_solid;
    led.verify_solid = led_verify;
    led.set_pattern = led_pattern;

    static op2_speech_t sp;
    sp.ctx = &g;
    sp.say = sp_say;

    static op2_store_t st;
    st.ctx = &g;
    st.save_token = st_save_token;
    st.save_name = st_save_name;
    st.factory_reset = st_factory;

    op2_random_t rnd = { .ctx = &g, .bytes = rnd_bytes };

    g.mtu = OP2_MTU_REQUIRED;
    g.dle = OP2_DLE_OCTETS;
    g.phy_2m = true;

    op2_core_init(&g.core, &tp, &au, &led, &sp, &g.hook, &st, rnd,
                  "open-pin-sim", "xiao", 2, 7, 0, now_ms);
    g.core_ready = true;
    return 0;
}

/* ------------------------------------------------------------------- ops */

static void op_frame_build(char **a, int n)
{
    if (n < 4) { fail("args"); return; }
    uint16_t seq = (uint16_t)strtoul(a[1], NULL, 10);
    uint16_t flags = (uint16_t)strtoul(a[2], NULL, 10);
    uint8_t pcm[OP2_PCM_BYTES];
    if (unhex(a[3], pcm, sizeof(pcm)) != OP2_PCM_BYTES) { fail("pcm"); return; }
    uint8_t out[OP2_NOTIFY_BYTES];
    op2_frame_build(out, seq, flags, pcm, sizeof(pcm));
    fputs("ok ", stdout);
    put_hex(out, sizeof(out));
    putchar('\n');
}

static void op_frame_parse(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t buf[512];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    uint16_t seq = 0, flags = 0;
    const uint8_t *pcm = NULL;
    size_t pcm_len = 0;
    if (!op2_frame_parse(buf, (size_t)len, &seq, &flags, &pcm, &pcm_len)) {
        fail("size");
        return;
    }
    fputs("ok ", stdout);
    printf("%u %u ", seq, flags);
    put_hex(pcm, pcm_len);
    putchar('\n');
}

static void op_seq_run(char **a, int n)
{
    if (n < 3) { fail("args"); return; }
    op2_seq_t s;
    op2_seq_init(&s);
    fputs("ok ", stdout);
    for (int i = 2; i < n; i++) {
        uint16_t seq = (uint16_t)strtoul(a[i], NULL, 10);
        bool in_order = op2_seq_accept(&s, seq);
        putchar(in_order ? '1' : '0');
    }
    printf(" %u %u %u %u\n", s.frames, s.gap_events, s.lost_frames, s.duplicates);
}

static void op_status_pack(char **a, int n)
{
    if (n < 10) { fail("args"); return; }
    op2_status_t s;
    memset(&s, 0, sizeof(s));
    s.state = (uint8_t)strtoul(a[1], NULL, 10);
    s.battery_mv = (uint16_t)strtoul(a[2], NULL, 10);
    s.battery_pct = (uint8_t)strtoul(a[3], NULL, 10);
    s.buffer_used_pct = (uint8_t)strtoul(a[4], NULL, 10);
    s.flags = (uint8_t)strtoul(a[5], NULL, 10);
    s.fw_major = (uint8_t)strtoul(a[6], NULL, 10);
    s.fw_minor = (uint8_t)strtoul(a[7], NULL, 10);
    s.uptime_s = (uint32_t)strtoul(a[8], NULL, 10);
    s.reserved = (uint16_t)strtoul(a[9], NULL, 10);
    uint8_t out[OP2_STATUS_BYTES];
    op2_status_pack(&s, out);
    fputs("ok ", stdout);
    put_hex(out, sizeof(out));
    putchar('\n');
}

static void op_status_unpack(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t buf[64];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len != OP2_STATUS_BYTES) { fail("size"); return; }
    op2_status_t s;
    op2_status_unpack(buf, &s);
    printf("ok %u %u %u %u %u %u %u %u %u\n", s.state, s.battery_mv,
           s.battery_pct, s.buffer_used_pct, s.flags, s.fw_major, s.fw_minor,
           (unsigned)s.uptime_s, s.reserved);
}

static void op_msg_parse(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t buf[OP2_MAX_ENVELOPE + 1];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    op2_msg_t m;
    op2_err_t e = op2_msg_parse((const char *)buf, (size_t)len, &m);
    if (e != OP2_OK) { fail(op2_err_name(e)); return; }
    char tok[OP2_TOKEN_HEX_LEN + 1] = "-";
    if (m.has_token) {
        op2_hex_encode(m.token, OP2_TOKEN_BYTES, tok);
    }
    printf("ok %s session_id=%s id=%s device_id=%s reason=%s code=%s board=%s fw=%s"
           " offset=%u next=%u received_bytes=%u chunks=%u duration_ms=%u"
           " timeout_s=%u max_session_s=%u battery_mv=%d buffer_used_pct=%d"
           " ok=%d accepted=%d crc_ok=%d stored_offline=%d has_ok=%d has_token=%d"
           " used_pct=%u token=%s\n",
           op2_msg_type_name(m.type),
           m.session_id[0] ? m.session_id : "-",
           m.id[0] ? m.id : "-",
           m.device_id[0] ? m.device_id : "-",
           m.reason[0] ? m.reason : "-",
           m.code[0] ? m.code : "-",
           m.board[0] ? m.board : "-",
           m.fw[0] ? m.fw : "-",
           (unsigned)m.offset, (unsigned)m.next, (unsigned)m.received_bytes,
           (unsigned)m.chunks, (unsigned)m.duration_ms, (unsigned)m.timeout_s,
           (unsigned)m.max_session_s, m.battery_mv,
           m.type == OP2_MSG_HELLO ? m.buffer_used_pct : 0,
           m.ok ? 1 : 0, m.accepted ? 1 : 0, m.crc_ok ? 1 : 0,
           m.stored_offline ? 1 : 0, m.has_ok ? 1 : 0, m.has_token ? 1 : 0,
           m.type == OP2_MSG_BUFFER_FULL ? m.buffer_used_pct : 0u, tok);
}

static void op_sync_build(char **a, int n)
{
    if (n < 4) { fail("args"); return; }
    uint8_t sid[OP2_SYNC_SID_BYTES];
    if (unhex(a[1], sid, sizeof(sid)) != OP2_SYNC_SID_BYTES) { fail("sid"); return; }
    uint8_t payload[OP2_SYNC_PAYLOAD_MAX];
    int plen = unhex(a[3], payload, sizeof(payload));
    if (plen < 0) { fail("payload"); return; }
    op2_sync_hdr_t h;
    memcpy(h.sid, sid, sizeof(sid));
    h.offset = (uint32_t)strtoul(a[2], NULL, 10);
    h.len = (uint16_t)plen;
    h.crc32 = 0;
    uint8_t out[OP2_SYNC_HDR_BYTES + OP2_SYNC_PAYLOAD_MAX];
    size_t n2 = op2_sync_frame_build(out, sizeof(out), &h, payload, (size_t)plen);
    if (n2 == 0) { fail("toobig"); return; }
    fputs("ok ", stdout);
    put_hex(out, n2);
    putchar('\n');
}

static void op_sync_parse(char **a, int n)
{
    if (n < 3) { fail("args"); return; }
    uint8_t buf[OP2_SYNC_HDR_BYTES + OP2_SYNC_PAYLOAD_MAX + 8];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    op2_sync_hdr_t h;
    const uint8_t *payload = NULL;
    bool verify = atoi(a[2]) != 0;
    if (!op2_sync_frame_parse(buf, (size_t)len, &h, &payload, verify)) {
        fail("frame");
        return;
    }
    fputs("ok ", stdout);
    put_hex(h.sid, OP2_SYNC_SID_BYTES);
    printf(" %u %u %u ", (unsigned)h.offset, h.len, (unsigned)h.crc32);
    put_hex(payload, h.len);
    putchar('\n');
}

static void op_crc32(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t buf[4096];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    printf("ok %u\n", (unsigned)op2_crc32(buf, (size_t)len));
}

static void op_link_eval(char **a, int n)
{
    if (n < 3) { fail("args"); return; }
    op2_link_params_t p;
    p.mtu = (uint16_t)strtoul(a[1], NULL, 10);
    p.dle_octets = OP2_DLE_OCTETS;
    p.phy_2m = atoi(a[2]) != 0;
    op2_degrade_reason_t r = op2_link_eval(&p);
    char reason[32];
    op2_link_reason_str(&p, r, reason, sizeof(reason));
    const char *name = r == OP2_DEGRADE_NONE ? "none"
        : (r == OP2_DEGRADE_MTU_SMALL ? "mtu_small" : "phy_1m");
    printf("ok %s %s %d\n", name, reason[0] ? reason : "-",
           op2_link_notify_fits(&p, OP2_NOTIFY_PAYLOAD_MAX) ? 1 : 0);
}

static void op_bond_hello(char **a, int n)
{
    if (n < 3) { fail("args"); return; }
    op2_bond_t b;
    op2_bond_init(&b, "sim");
    uint8_t prov[OP2_TOKEN_BYTES];
    int plen = unhex(a[1], prov, sizeof(prov));
    if (plen == OP2_TOKEN_BYTES) {
        op2_bond_set_token(&b, prov, sizeof(prov));
    }
    uint8_t pres[OP2_TOKEN_BYTES];
    int tlen = unhex(a[2], pres, sizeof(pres));
    bool pending = false;
    bool okk = op2_bond_hello_ok(&b, tlen == OP2_TOKEN_BYTES ? pres : NULL,
                                 tlen == OP2_TOKEN_BYTES ? (size_t)tlen : 0u,
                                 &pending);
    const char *gate = okk ? (pending ? "pending" : "ok") : "rejected";
    printf("ok %s\n", gate);
}

static void op_bond_access(char **a, int n)
{
    if (n < 4) { fail("args"); return; }
    op2_bond_t b;
    op2_bond_init(&b, "sim");
    bool connected = atoi(a[1]) != 0;
    bool bonded = atoi(a[2]) != 0;
    bool encrypted = atoi(a[3]) != 0;
    printf("ok %d\n",
           op2_bond_access_allowed(&b, connected, bonded, encrypted) ? 1 : 0);
}

static void op_bond_connection(char **a, int n)
{
    if (n < 4) { fail("args"); return; }
    op2_bond_t b;
    op2_bond_init(&b, "sim");
    uint32_t now = (uint32_t)strtoul(a[3], NULL, 10);
    if (atoi(a[2]) != 0) op2_bond_enter_pairing(&b, now);
    printf("ok %d\n",
           op2_bond_connection_allowed(&b, atoi(a[1]) != 0, now) ? 1 : 0);
}

static void op_uuid_str(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t sid[16];
    if (unhex(a[1], sid, sizeof(sid)) != 16) { fail("sid"); return; }
    char out[OP2_ID_LEN];
    op2_uuid_to_str(sid, out);
    printf("ok %s\n", out);
}

static void op_uuid_parse(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t sid[16];
    if (!op2_uuid_from_str(a[1], sid)) { fail("uuid"); return; }
    fputs("ok ", stdout);
    put_hex(sid, sizeof(sid));
    putchar('\n');
}

static void op_resume_parse(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    uint8_t buf[64];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len != OP2_SYNC_SID_BYTES + 4) { fail("size"); return; }
    fputs("ok ", stdout);
    put_hex(buf, OP2_SYNC_SID_BYTES);
    printf(" %u\n", (unsigned)((uint32_t)buf[16] | ((uint32_t)buf[17] << 8) |
                                ((uint32_t)buf[18] << 16) | ((uint32_t)buf[19] << 24)));
}

/* ---------------------------------------------------------- core session */

static void op_core_open(char **a, int n)
{
    if (n < 3) { fail("args"); return; }
    uint32_t sectors = (uint32_t)strtoul(a[1], NULL, 10);
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    if (rig_open(sectors, now) != 0) { fail("rig"); return; }
    printf("ok %u\n", sectors);
}

static void op_core_link(char **a, int n)
{
    if (!g.core_ready || n < 5) { fail("state"); return; }
    g.connected = atoi(a[1]) != 0;
    g.bonded = atoi(a[2]) != 0;
    g.encrypted = atoi(a[3]) != 0;
    uint32_t now = (uint32_t)strtoul(a[4], NULL, 10);
    op2_core_on_link(&g.core, g.connected, g.bonded, g.encrypted, now);
    printf("ok %d %d\n", g.core.link_usable ? 1 : 0, g.core.authed ? 1 : 0);
}

static void op_core_params(char **a, int n)
{
    if (!g.core_ready || n < 4) { fail("state"); return; }
    g.mtu = (uint16_t)strtoul(a[1], NULL, 10);
    g.phy_2m = atoi(a[2]) != 0;
    uint32_t now = (uint32_t)strtoul(a[3], NULL, 10);
    op2_core_set_link_params(&g.core, g.mtu, OP2_DLE_OCTETS, g.phy_2m, now);
    printf("ok %d\n", (int)g.core.degrade);
}

static void op_core_event(char **a, int n)
{
    if (!g.core_ready || n < 3) { fail("state"); return; }
    op2_sm_event_t ev = (op2_sm_event_t)atoi(a[1]);
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    op2_core_event(&g.core, ev, now);
    printf("ok %d\n", (int)g.core.sm.state);
}

static void op_core_poll(char **a, int n)
{
    if (!g.core_ready || n < 2) { fail("state"); return; }
    uint32_t now = (uint32_t)strtoul(a[1], NULL, 10);
    op2_core_poll(&g.core, now);
    printf("ok %d\n", (int)g.core.sm.state);
}

static void op_core_tick(char **a, int n)
{
    if (!g.core_ready || n < 2) { fail("state"); return; }
    uint32_t now = (uint32_t)strtoul(a[1], NULL, 10);
    op2_core_tick(&g.core, now);
    printf("ok %d\n", (int)g.core.sm.state);
}

static void op_core_control(char **a, int n)
{
    if (!g.core_ready || n < 3) { fail("state"); return; }
    uint8_t buf[OP2_MAX_ENVELOPE + 1];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    op2_core_on_control(&g.core, (const char *)buf, (size_t)len, now);
    printf("ok %d %d\n", (int)g.core.sm.state, g.core.authed ? 1 : 0);
}

static void op_core_token(char **a, int n)
{
    if (!g.core_ready || n < 3) { fail("state"); return; }
    uint8_t tok[OP2_TOKEN_BYTES];
    int len = unhex(a[1], tok, sizeof(tok));
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    op2_core_on_token(&g.core, tok, (size_t)(len < 0 ? 0 : len), now);
    printf("ok %d\n", g.core.bond.has_token ? 1 : 0);
}

static void op_core_tts(char **a, int n)
{
    if (!g.core_ready || n < 3) { fail("state"); return; }
    uint8_t buf[512];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    op2_core_on_tts(&g.core, buf, (size_t)len, now);
    printf("ok %d %u\n", (int)g.core.sm.state, (unsigned)g.core.tts_bytes);
}

static void op_core_sync(char **a, int n)
{
    if (!g.core_ready || n < 3) { fail("state"); return; }
    uint8_t buf[64];
    int len = unhex(a[1], buf, sizeof(buf));
    if (len < 0) { fail("hex"); return; }
    uint32_t now = (uint32_t)strtoul(a[2], NULL, 10);
    op2_core_on_sync(&g.core, buf, (size_t)len, now);
    printf("ok %d\n", (int)g.core.sm.state);
}

static void op_core_pairing(char **a, int n)
{
    if (!g.core_ready || n < 2) { fail("state"); return; }
    uint32_t now = (uint32_t)strtoul(a[1], NULL, 10);
    op2_core_enter_pairing(&g.core, now);
    printf("ok %d\n", g.core.bond.pairing_mode ? 1 : 0);
}

static void op_core_battery(char **a, int n)
{
    if (!g.core_ready || n < 4) { fail("state"); return; }
    int mv = atoi(a[1]);
    bool charging = atoi(a[2]) != 0;
    uint32_t now = (uint32_t)strtoul(a[3], NULL, 10);
    op2_core_set_battery(&g.core, mv, charging, now);
    printf("ok %d\n", (int)g.core.bat.level);
}

static void op_core_led(char **a, int n)
{
    if (n < 2) { fail("args"); return; }
    g.led_fault = atoi(a[1]) != 0;
    printf("ok %d\n", g.led_fault ? 1 : 0);
}

static void op_core_drain(char **a, int n)
{
    if (!g.core_ready) { fail("state"); return; }
    (void)a; (void)n;
    fputs("ok", stdout);
    printf(" audio_frames=%u audio=%s", g.audio_frames,
           g.audio_len ? "" : "-");
    if (g.audio_len) {
        put_hex(g.audio, g.audio_len);
    }
    printf(" control_count=%u control=%s", g.control_count,
           g.control_len ? "" : "-");
    if (g.control_len) {
        for (size_t i = 0; i < g.control_len; i++) {
            if (g.control[i] == '\n') putchar('|');
            else putchar(g.control[i]);
        }
    }
    printf(" status_count=%u status=%s", g.status_count,
           g.status_count ? "" : "-");
    if (g.status_count) put_hex(g.status, OP2_STATUS_BYTES);
    printf(" sync_frames=%u sync=%s", g.sync_frames, g.sync_len ? "" : "-");
    if (g.sync_len) put_hex(g.sync, g.sync_len);
    printf(" battery=%u battery_count=%u state=%d authed=%d link_usable=%d"
           " degrade=%d capturing=%d capture_offline=%d used_pct=%d slots=%u\n",
           g.battery, g.battery_count, (int)g.core.sm.state,
           g.core.authed ? 1 : 0, g.core.link_usable ? 1 : 0,
           (int)g.core.degrade, g.core.capturing ? 1 : 0,
           g.core.capture_offline ? 1 : 0,
           g.hook.used_pct ? g.hook.used_pct(g.hook.ctx) : 0,
           (unsigned)g.ring.n_slots);
    g.audio_len = g.control_len = g.sync_len = 0;
    g.audio_frames = g.control_count = g.status_count = 0;
    g.sync_frames = g.battery_count = 0;
}

static void op_core_ring(char **a, int n)
{
    if (!g.core_ready) { fail("state"); return; }
    (void)a; (void)n;
    printf("ok slots=%u used_pct=%d can_fit=%d\n", (unsigned)g.ring.n_slots,
           g.hook.used_pct ? g.hook.used_pct(g.hook.ctx) : 0,
           g.hook.can_fit ? (g.hook.can_fit(g.hook.ctx) ? 1 : 0) : 0);
}

static void op_core_ring_list(char **a, int n)
{
    if (!g.core_ready || n < 2) { fail("state"); return; }
    uint32_t start = (uint32_t)strtoul(a[1], NULL, 10);
    char buf[OP2_CTRL_MAX_BYTES];
    uint32_t next = 0;
    int rc = g.hook.list ? g.hook.list(g.hook.ctx, start, buf, sizeof(buf), &next) : -1;
    printf("ok rc=%d next=%u json=%s\n", rc, next, buf[0] ? buf : "[]");
}

static void op_core_erase(char **a, int n)
{
    if (!g.core_ready || n < 2) { fail("state"); return; }
    uint8_t sid[16];
    if (unhex(a[1], sid, sizeof(sid)) != 16) { fail("sid"); return; }
    int rc = g.hook.delete ? g.hook.delete(g.hook.ctx, sid) : -1;
    printf("ok rc=%d slots=%u\n", rc, (unsigned)g.ring.n_slots);
}

int main(void)
{
    static char line[8192];
    while (fgets(line, sizeof(line), stdin)) {
        size_t len = strlen(line);
        while (len && (line[len - 1] == 0x0A || line[len - 1] == 0x0D)) {
            line[--len] = 0;
        }
        char *argv[64];
        int argc = split(line, argv, 64);
        if (argc == 0) continue;
        const char *op = argv[0];
        if (!strcmp(op, "frame_build")) op_frame_build(argv, argc);
        else if (!strcmp(op, "frame_parse")) op_frame_parse(argv, argc);
        else if (!strcmp(op, "seq_run")) op_seq_run(argv, argc);
        else if (!strcmp(op, "status_pack")) op_status_pack(argv, argc);
        else if (!strcmp(op, "status_unpack")) op_status_unpack(argv, argc);
        else if (!strcmp(op, "msg_parse")) op_msg_parse(argv, argc);
        else if (!strcmp(op, "sync_build")) op_sync_build(argv, argc);
        else if (!strcmp(op, "sync_parse")) op_sync_parse(argv, argc);
        else if (!strcmp(op, "crc32")) op_crc32(argv, argc);
        else if (!strcmp(op, "link_eval")) op_link_eval(argv, argc);
        else if (!strcmp(op, "bond_hello")) op_bond_hello(argv, argc);
        else if (!strcmp(op, "bond_access")) op_bond_access(argv, argc);
        else if (!strcmp(op, "bond_connection")) op_bond_connection(argv, argc);
        else if (!strcmp(op, "uuid_str")) op_uuid_str(argv, argc);
        else if (!strcmp(op, "uuid_parse")) op_uuid_parse(argv, argc);
        else if (!strcmp(op, "resume_parse")) op_resume_parse(argv, argc);
        else if (!strcmp(op, "core_open")) op_core_open(argv, argc);
        else if (!strcmp(op, "core_link")) op_core_link(argv, argc);
        else if (!strcmp(op, "core_params")) op_core_params(argv, argc);
        else if (!strcmp(op, "core_event")) op_core_event(argv, argc);
        else if (!strcmp(op, "core_poll")) op_core_poll(argv, argc);
        else if (!strcmp(op, "core_tick")) op_core_tick(argv, argc);
        else if (!strcmp(op, "core_control")) op_core_control(argv, argc);
        else if (!strcmp(op, "core_token")) op_core_token(argv, argc);
        else if (!strcmp(op, "core_tts")) op_core_tts(argv, argc);
        else if (!strcmp(op, "core_sync")) op_core_sync(argv, argc);
        else if (!strcmp(op, "core_pairing")) op_core_pairing(argv, argc);
        else if (!strcmp(op, "core_battery")) op_core_battery(argv, argc);
        else if (!strcmp(op, "core_led")) op_core_led(argv, argc);
        else if (!strcmp(op, "core_drain")) op_core_drain(argv, argc);
        else if (!strcmp(op, "core_ring")) op_core_ring(argv, argc);
        else if (!strcmp(op, "core_ring_list")) op_core_ring_list(argv, argc);
        else if (!strcmp(op, "core_erase")) op_core_erase(argv, argc);
        else if (!strcmp(op, "quit")) break;
        else fail("op");
        fflush(stdout);
    }
    rig_free();
    return 0;
}
