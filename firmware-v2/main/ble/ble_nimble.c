/* NimBLE peripheral implementing the v2 GATT contract (spec-v2 section 2).
 *
 * Service F000AA00-0451-4000-B000-000000000000
 *   AA01 audio uplink    notify          pin -> phone  244 B frames
 *   AA02 control         write + notify  JSON envelopes
 *   AA03 TTS downlink    write + notify  speaker PCM   (see erratum below)
 *   AA04 status          read + notify   16 B struct
 *   AA05 offline sync    write + notify  resume request / session frames
 *   AA06 app token       write           32 B token
 *   AA07 provisioning    write           JSON
 * Plus the SIG Device Information Service (0x180A) and Battery Service (0x180F).
 *
 * ERRATUM (direction of AA03): the contract lists AA03 as "Notify, phone ->
 * pin". A notification only ever travels from the peripheral to the central, so
 * a phone could never deliver PCM to the pin over a notify-only characteristic.
 * This implementation keeps the notify property (and its CCCD) and adds
 * write-without-response, which is what the stated direction actually needs.
 *
 * Security model (spec-v2 section 2.4):
 *   - LE Secure Connections, Just Works: the pin has no display and no
 *     keyboard, so there is no MITM protection and none is claimed.
 *   - Every custom characteristic rejects access unless the link is bonded AND
 *     encrypted. The gate lives here, in addition to the core's own gate.
 *   - Pairing is gated by the physical pairing window: a bond created while the
 *     window is closed is discarded and the connection is dropped.
 */
#include "sdkconfig.h"
#ifdef CONFIG_OPENPIN_BLE_NIMBLE

#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "ble.h"
#include "platform.h"

#include "esp_app_desc.h"
#include "esp_log.h"
#include "nimble/ble.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "host/ble_att.h"
#include "host/ble_gap.h"
#include "host/ble_gatt.h"
#include "host/ble_hs.h"
#include "host/ble_hs_adv.h"
#include "host/ble_hs_id.h"
#include "host/ble_hs_mbuf.h"
#include "host/ble_sm.h"
#include "host/ble_store.h"
#include "host/ble_uuid.h"
#include "os/os_mbuf.h"
#include "services/bas/ble_svc_bas.h"
#include "services/dis/ble_svc_dis.h"
#include "services/gap/ble_svc_gap.h"

void ble_store_config_init(void);

static int gap_event(struct ble_gap_event *event, void *arg);

static const char *TAG = "ble";

/* ---------------- UUIDs ---------------- */

/* NimBLE stores 128-bit UUIDs least-significant byte first. The base UUID
 * F000AAxx-0451-4000-B000-000000000000 leaves the varying byte at index 12. */
#define OP2_UUID128(aa) \
    BLE_UUID128_INIT(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xB0, \
                     0x00, 0x40, 0x51, 0x04, (aa), 0xAA, 0x00, 0xF0)

static const ble_uuid128_t uuid_svc = OP2_UUID128(0x00);
static const ble_uuid128_t uuid_audio = OP2_UUID128(0x01);
static const ble_uuid128_t uuid_ctrl = OP2_UUID128(0x02);
static const ble_uuid128_t uuid_tts = OP2_UUID128(0x03);
static const ble_uuid128_t uuid_status = OP2_UUID128(0x04);
static const ble_uuid128_t uuid_sync = OP2_UUID128(0x05);
static const ble_uuid128_t uuid_token = OP2_UUID128(0x06);
static const ble_uuid128_t uuid_prov = OP2_UUID128(0x07);

enum {
    CHR_AUDIO = 1,
    CHR_CTRL,
    CHR_TTS,
    CHR_STATUS,
    CHR_SYNC,
    CHR_TOKEN,
    CHR_PROV
};

static uint16_t h_audio;
static uint16_t h_ctrl;
static uint16_t h_tts;
static uint16_t h_status;
static uint16_t h_sync;
static uint16_t h_token;
static uint16_t h_prov;
static uint16_t h_bas = 0;

/* ---------------- link state ---------------- */

static op2_core_t *s_core = NULL;
static uint16_t s_conn = BLE_HS_CONN_HANDLE_NONE;
static bool s_connected = false;
static bool s_bonded = false;
static bool s_encrypted = false;
static uint16_t s_mtu = 23;
static uint16_t s_dle_octets = 27;
static bool s_phy_2m = false;

static bool s_pairing_mode = false;
static bool s_audio_active = false;
static bool s_had_bond_at_connect = false;

static bool s_sub_audio = false;
static bool s_sub_ctrl = false;
static bool s_sub_tts = false;
static bool s_sub_status = false;
static bool s_sub_sync = false;
static bool s_sub_bas = false;

static char s_name[OP2_NAME_MAX + 1];
static bool s_adv_running = false;
static bool s_adv_restart = false;
static bool s_have_bonds = false;
static bool s_adv_unfiltered_fallback = false;
static uint32_t s_adv_since_ms = 0;

/* Idle link is 30 ms; capture tightens it to 15 ms (spec-v2 section 2.2). */
#define OP2_IDLE_ITVL_UNITS   24u
#define OP2_ADV_FILTER_MS     20000u

/* ---------------- helpers ---------------- */

static bool peer_has_bond(const ble_addr_t *id_addr)
{
    ble_addr_t peers[8];
    int n = 8;
    if (ble_store_util_bonded_peers(peers, &n, 8) != 0) {
        return false;
    }
    for (int i = 0; i < n; i++) {
        if (peers[i].type == id_addr->type &&
            memcmp(peers[i].val, id_addr->val, 6) == 0) {
            return true;
        }
    }
    return false;
}

static bool link_secured(uint16_t conn_handle)
{
    struct ble_gap_conn_desc desc;
    if (ble_gap_conn_find(conn_handle, &desc) != 0) {
        return false;
    }
    return desc.sec_state.bonded && desc.sec_state.encrypted;
}

static void push_link_params(void)
{
    if (s_core) {
        op2_core_set_link_params(s_core, s_mtu, s_dle_octets, s_phy_2m,
                                 platform_now_ms());
    }
}

static void push_link_state(void)
{
    if (s_core) {
        op2_core_on_link(s_core, s_connected, s_bonded, s_encrypted,
                         platform_now_ms());
    }
}

static void request_conn_params(void)
{
    if (s_conn == BLE_HS_CONN_HANDLE_NONE) {
        return;
    }
    struct ble_gap_upd_params p = {
        .itvl_min = s_audio_active ? OP2_CONN_ITVL_UNITS : OP2_IDLE_ITVL_UNITS,
        .itvl_max = s_audio_active ? OP2_CONN_ITVL_UNITS : OP2_IDLE_ITVL_UNITS,
        .latency = 0,   /* never skip a connection event while notifying */
        .supervision_timeout = OP2_SUPERVISION_UNITS,
        .min_ce_len = 0,
        .max_ce_len = 0,
    };
    int rc = ble_gap_update_params(s_conn, &p);
    if (rc != 0 && rc != BLE_HS_EALREADY) {
        ESP_LOGW(TAG, "conn param request failed: %d", rc);
    }
}

static void apply_link_preferences(void)
{
    if (s_conn == BLE_HS_CONN_HANDLE_NONE) {
        return;
    }
    int rc = ble_gap_set_data_len(s_conn, OP2_DLE_OCTETS, OP2_DLE_TIME_US);
    if (rc != 0) {
        ESP_LOGW(TAG, "set_data_len(%u) failed: %d", OP2_DLE_OCTETS, rc);
    }
    rc = ble_gap_set_prefered_le_phy(s_conn, BLE_GAP_LE_PHY_2M_MASK,
                                     BLE_GAP_LE_PHY_2M_MASK, 0);
    if (rc != 0) {
        ESP_LOGW(TAG, "set_prefered_le_phy(2M) failed: %d", rc);
    }
    request_conn_params();
}

static void clear_subscriptions(void)
{
    s_sub_audio = s_sub_ctrl = s_sub_tts = false;
    s_sub_status = s_sub_sync = s_sub_bas = false;
}

/* ---------------- advertising ---------------- */

static void refresh_whitelist(void)
{
    ble_addr_t peers[8];
    int n = 8;
    s_have_bonds = (ble_store_util_bonded_peers(peers, &n, 8) == 0 && n > 0);
    if (s_have_bonds) {
        ble_gap_wl_set(peers, (uint8_t)n);
    }
}

static uint8_t adv_filter_policy(void)
{
    if (s_pairing_mode || !s_have_bonds || s_adv_unfiltered_fallback) {
        return 0;   /* accept any central */
    }
    return 2;       /* scan/connect requests from the whitelist only */
}

static void adv_start(void)
{
    struct ble_hs_adv_fields fields;
    memset(&fields, 0, sizeof(fields));
    fields.flags = BLE_HS_ADV_F_DISC_GEN | BLE_HS_ADV_F_BREDR_UNSUP;
    fields.uuids128 = &uuid_svc;
    fields.num_uuids128 = 1;
    fields.uuids128_is_complete = 1;
    ble_gap_adv_set_fields(&fields);

    struct ble_hs_adv_fields rsp;
    memset(&rsp, 0, sizeof(rsp));
    rsp.name = (const uint8_t *)s_name;
    rsp.name_len = (uint8_t)strlen(s_name);
    rsp.name_is_complete = 1;
    ble_gap_adv_rsp_set_fields(&rsp);

    struct ble_gap_adv_params params;
    memset(&params, 0, sizeof(params));
    params.conn_mode = BLE_GAP_CONN_MODE_UND;
    params.disc_mode = BLE_GAP_DISC_MODE_GEN;
    params.filter_policy = adv_filter_policy();

    uint8_t own_addr_type = 0;
    ble_hs_id_infer_auto(0, &own_addr_type);

    int rc = ble_gap_adv_start(own_addr_type, NULL, BLE_HS_FOREVER, &params,
                               gap_event, NULL);
    if (rc != 0) {
        ESP_LOGE(TAG, "advertising start failed: %d", rc);
        s_adv_running = false;
        return;
    }
    s_adv_running = true;
    s_adv_since_ms = platform_now_ms();
    ESP_LOGI(TAG, "advertising as '%s' (filter policy %u%s)", s_name,
             params.filter_policy, s_pairing_mode ? ", pairing window open" : "");
}

static void adv_request_restart(void)
{
    /* Restarting advertising is only reliable from the host task, so the actual
     * start happens in the ADV_COMPLETE handler. */
    if (s_connected) {
        /* The policy takes effect on the next disconnect. */
        s_adv_restart = false;
        return;
    }
    if (s_adv_running) {
        s_adv_restart = true;
        ble_gap_adv_stop();
    } else {
        adv_start();
    }
}

/* ---------------- GATT access ---------------- */

static int read_flat(struct ble_gatt_access_ctxt *ctxt, const uint8_t *data,
                     size_t len)
{
    return os_mbuf_append(ctxt->om, data, len) == 0 ? 0 : BLE_ATT_ERR_UNLIKELY;
}

static int handle_access(uint16_t conn_handle, uint16_t attr_handle,
                         struct ble_gatt_access_ctxt *ctxt, void *arg);

static int gatt_access(uint16_t conn_handle, uint16_t attr_handle,
                       struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    platform_lock();
    int rc = handle_access(conn_handle, attr_handle, ctxt, arg);
    platform_unlock();
    return rc;
}

static int handle_access(uint16_t conn_handle, uint16_t attr_handle,
                       struct ble_gatt_access_ctxt *ctxt, void *arg)
{
    int chr = (int)(intptr_t)arg;

    if (!link_secured(conn_handle)) {
        ESP_LOGW(TAG, "chr %d: rejecting access from an unbonded or unencrypted link",
                 chr);
        return BLE_ATT_ERR_INSUFFICIENT_AUTHEN;
    }

    switch (chr) {
    case CHR_STATUS: {
        if (ctxt->op != BLE_GATT_ACCESS_OP_READ_CHR) {
            return BLE_ATT_ERR_WRITE_NOT_PERMITTED;
        }
        if (!s_core) {
            return BLE_ATT_ERR_UNLIKELY;
        }
        return read_flat(ctxt, op2_core_status_bytes(s_core), OP2_STATUS_BYTES);
    }

    case CHR_CTRL:
    case CHR_TTS:
    case CHR_SYNC:
    case CHR_TOKEN:
    case CHR_PROV: {
        if (ctxt->op != BLE_GATT_ACCESS_OP_WRITE_CHR) {
            return BLE_ATT_ERR_READ_NOT_PERMITTED;
        }
        uint8_t buf[OP2_MAX_ENVELOPE + 1];
        uint16_t len = 0;
        int rc = ble_hs_mbuf_to_flat(ctxt->om, buf, sizeof(buf) - 1, &len);
        if (rc != 0) {
            ESP_LOGW(TAG, "chr %d: write too large (%d)", chr, rc);
            return BLE_ATT_ERR_UNLIKELY;
        }
        buf[len] = 0;
        uint32_t now = platform_now_ms();
        if (!s_core) {
            return 0;
        }
        if (chr == CHR_CTRL) {
            op2_core_on_control(s_core, (const char *)buf, len, now);
        } else if (chr == CHR_TTS) {
            op2_core_on_tts(s_core, buf, len, now);
        } else if (chr == CHR_SYNC) {
            op2_core_on_sync(s_core, buf, len, now);
        } else if (chr == CHR_TOKEN) {
            op2_core_on_token(s_core, buf, len, now);
        } else {
            op2_core_on_provision(s_core, (const char *)buf, len, now);
        }
        return 0;
    }

    case CHR_AUDIO:
    default:
        /* AA01 is notify-only; nothing may read or write it. */
        return (ctxt->op == BLE_GATT_ACCESS_OP_READ_CHR)
                   ? BLE_ATT_ERR_READ_NOT_PERMITTED
                   : BLE_ATT_ERR_WRITE_NOT_PERMITTED;
    }
}

static const struct ble_gatt_svc_def gatt_svcs[] = {
    {
        .type = BLE_GATT_SVC_TYPE_PRIMARY,
        .uuid = &uuid_svc.u,
        .characteristics = (struct ble_gatt_chr_def[]) {
            {
                .uuid = &uuid_audio.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_AUDIO,
                .flags = BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &h_audio,
            },
            {
                .uuid = &uuid_ctrl.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_CTRL,
                .flags = BLE_GATT_CHR_F_WRITE | BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &h_ctrl,
            },
            {
                .uuid = &uuid_tts.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_TTS,
                .flags = BLE_GATT_CHR_F_WRITE_NO_RSP | BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &h_tts,
            },
            {
                .uuid = &uuid_status.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_STATUS,
                .flags = BLE_GATT_CHR_F_READ | BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &h_status,
            },
            {
                .uuid = &uuid_sync.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_SYNC,
                .flags = BLE_GATT_CHR_F_WRITE | BLE_GATT_CHR_F_NOTIFY,
                .val_handle = &h_sync,
            },
            {
                .uuid = &uuid_token.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_TOKEN,
                .flags = BLE_GATT_CHR_F_WRITE,
                .val_handle = &h_token,
            },
            {
                .uuid = &uuid_prov.u,
                .access_cb = gatt_access,
                .arg = (void *)(intptr_t)CHR_PROV,
                .flags = BLE_GATT_CHR_F_WRITE,
                .val_handle = &h_prov,
            },
            { 0 },
        },
    },
    { 0 },
};

/* ---------------- notifications ---------------- */

static int notify_raw(uint16_t val_handle, const uint8_t *data, size_t len)
{
    if (s_conn == BLE_HS_CONN_HANDLE_NONE || !s_connected) {
        return -1;
    }
    struct os_mbuf *om = ble_hs_mbuf_att_pkt();
    if (!om) {
        return -1;
    }
    if (os_mbuf_append(om, data, len) != 0) {
        os_mbuf_free_chain(om);
        return -1;
    }
    /* Ownership of om passes to the stack in every path. */
    int rc = ble_gatts_notify_custom(s_conn, val_handle, om);
    return (rc == 0) ? 0 : -1;
}

static int tp_notify_audio(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_sub_audio || !s_encrypted || !s_bonded || !s_core || !s_core->authed) {
        return -1;   /* the phone has not enabled AA01 notifications */
    }
    return notify_raw(h_audio, data, len);
}

static int tp_notify_control(void *ctx, const char *json, size_t len)
{
    (void)ctx;
    if (!s_sub_ctrl) {
        return -1;
    }
    return notify_raw(h_ctrl, (const uint8_t *)json, len);
}

static int tp_notify_status(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_sub_status) {
        return -1;
    }
    return notify_raw(h_status, data, len);
}

static int tp_notify_sync(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_sub_sync) {
        return -1;
    }
    return notify_raw(h_sync, data, len);
}

static int tp_notify_battery(void *ctx, uint8_t pct)
{
    (void)ctx;
    ble_svc_bas_battery_level_set(pct);
    if (!s_sub_bas || h_bas == 0) {
        return -1;
    }
    return notify_raw(h_bas, &pct, 1);
}

static bool tp_connected(void *ctx)
{
    (void)ctx;
    return s_connected;
}

static bool tp_bonded(void *ctx)
{
    (void)ctx;
    return s_bonded;
}

static bool tp_encrypted(void *ctx)
{
    (void)ctx;
    return s_encrypted;
}

static uint16_t tp_mtu(void *ctx)
{
    (void)ctx;
    return s_mtu;
}

static uint16_t tp_dle_octets(void *ctx)
{
    (void)ctx;
    return s_dle_octets;
}

static bool tp_phy_2m(void *ctx)
{
    (void)ctx;
    return s_phy_2m;
}

static void tp_set_audio_link_params(void *ctx, bool audio_active)
{
    (void)ctx;
    if (s_audio_active == audio_active) {
        return;
    }
    s_audio_active = audio_active;
    ESP_LOGI(TAG, "audio link params: %s", audio_active ? "capture (15 ms)"
                                                         : "idle (30 ms)");
    request_conn_params();
}

static void tp_set_pairing_mode(void *ctx, bool on)
{
    (void)ctx;
    if (s_pairing_mode == on) {
        return;
    }
    s_pairing_mode = on;
    ESP_LOGI(TAG, "pairing window %s", on ? "OPEN" : "closed");
    if (on) {
        s_adv_unfiltered_fallback = false;
    }
    adv_request_restart();
}

static void tp_set_device_name(void *ctx, const char *name)
{
    (void)ctx;
    if (!name || !*name) {
        return;
    }
    snprintf(s_name, sizeof(s_name), "%s", name);
    ble_svc_gap_device_name_set(s_name);
    adv_request_restart();
}

static void tp_clear_bonds(void *ctx)
{
    (void)ctx;
    ESP_LOGW(TAG, "clearing all stored bonds");
    ble_store_clear();
    s_have_bonds = false;
    s_bonded = false;
    s_encrypted = false;
    if (s_conn != BLE_HS_CONN_HANDLE_NONE) {
        ble_gap_terminate(s_conn, BLE_ERR_REM_USER_CONN_TERM);
    }
    adv_request_restart();
}

static const op2_transport_t s_transport = {
    .ctx = NULL,
    .notify_audio = tp_notify_audio,
    .notify_control = tp_notify_control,
    .notify_status = tp_notify_status,
    .notify_sync = tp_notify_sync,
    .notify_battery = tp_notify_battery,
    .connected = tp_connected,
    .bonded = tp_bonded,
    .encrypted = tp_encrypted,
    .mtu = tp_mtu,
    .dle_octets = tp_dle_octets,
    .phy_2m = tp_phy_2m,
    .set_audio_link_params = tp_set_audio_link_params,
    .set_pairing_mode = tp_set_pairing_mode,
    .set_device_name = tp_set_device_name,
    .clear_bonds = tp_clear_bonds,
};

const op2_transport_t *ble_transport(void)
{
    return &s_transport;
}

/* ---------------- GAP events ---------------- */

static int handle_gap(struct ble_gap_event *event, void *arg);

static int gap_event(struct ble_gap_event *event, void *arg)
{
    /* TX completions do not touch the state machine. */
    if (event->type == BLE_GAP_EVENT_NOTIFY_TX) return 0;
    platform_lock();
    int rc = handle_gap(event, arg);
    platform_unlock();
    return rc;
}

static int handle_gap(struct ble_gap_event *event, void *arg)
{
    (void)arg;

    switch (event->type) {
    case BLE_GAP_EVENT_CONNECT:
        if (event->connect.status != 0) {
            ESP_LOGW(TAG, "connection failed: %d", event->connect.status);
            s_adv_running = false;
            adv_start();
            return 0;
        }
        s_conn = event->connect.conn_handle;
        s_connected = true;
        s_bonded = false;
        s_encrypted = false;
        s_mtu = 23;
        s_dle_octets = 27;
        s_phy_2m = false;
        s_audio_active = false;
        clear_subscriptions();

        struct ble_gap_conn_desc desc;
        if (ble_gap_conn_find(s_conn, &desc) == 0) {
            s_had_bond_at_connect = peer_has_bond(&desc.peer_id_addr);
            ESP_LOGI(TAG, "connected (handle %u), known bond: %s", s_conn,
                     s_had_bond_at_connect ? "yes" : "no");
        } else {
            s_had_bond_at_connect = false;
        }
        /* Restore link encryption with a known peer before the first
         * protected GATT write. New bonds still require the physical button. */
        if (s_had_bond_at_connect) {
            int rc = ble_gap_security_initiate(s_conn);
            if (rc && rc != BLE_HS_EALREADY) ESP_LOGW(TAG, "resume encryption: %d", rc);
        }
        apply_link_preferences();
        push_link_state();
        push_link_params();
        return 0;

    case BLE_GAP_EVENT_DISCONNECT:
        ESP_LOGI(TAG, "disconnected (reason %d)", event->disconnect.reason);
        s_conn = BLE_HS_CONN_HANDLE_NONE;
        s_connected = false;
        s_bonded = false;
        s_encrypted = false;
        s_audio_active = false;
        clear_subscriptions();
        push_link_state();
        s_adv_running = false;
        s_adv_restart = false;
        refresh_whitelist();
        adv_start();
        return 0;

    case BLE_GAP_EVENT_ENC_CHANGE: {
        int status = event->enc_change.status;
        uint16_t h = event->enc_change.conn_handle;
        struct ble_gap_conn_desc d;
        if (ble_gap_conn_find(h, &d) != 0) {
            return 0;
        }
        s_bonded = d.sec_state.bonded;
        s_encrypted = d.sec_state.encrypted;
        ESP_LOGI(TAG, "enc change status %d (bonded=%d encrypted=%d)", status,
                 s_bonded, s_encrypted);

        if (status == 0 && s_bonded && !s_had_bond_at_connect && !s_pairing_mode) {
            /* A bond was just created while the pairing window was closed. */
            ESP_LOGE(TAG, "pairing without the button window: dropping bond");
            ble_store_util_delete_peer(&d.peer_id_addr);
            ble_gap_terminate(h, BLE_ERR_REM_USER_CONN_TERM);
            return 0;
        }
        if (status == 0 && s_bonded && !s_had_bond_at_connect) {
            ESP_LOGI(TAG, "bond created inside the pairing window");
            s_had_bond_at_connect = true;
            s_pairing_mode = false;   /* one bond per button press */
            if (s_core) {
                op2_bond_exit_pairing(&s_core->bond);
            }
            refresh_whitelist();
            adv_request_restart();
        }
        push_link_state();
        return 0;
    }

    case BLE_GAP_EVENT_PARING_COMPLETE:
        ESP_LOGI(TAG, "pairing complete (status %d)", event->pairing_complete.status);
        return 0;

    case BLE_GAP_EVENT_MTU:
        s_mtu = event->mtu.value;
        ESP_LOGI(TAG, "ATT MTU %u", s_mtu);
        push_link_params();
        return 0;

    case BLE_GAP_EVENT_DATA_LEN_CHG:
        s_dle_octets = event->data_len_chg.max_tx_octets;
        ESP_LOGI(TAG, "DLE tx octets %u", s_dle_octets);
        push_link_params();
        return 0;

    case BLE_GAP_EVENT_PHY_UPDATE_COMPLETE:
        s_phy_2m = (event->phy_updated.tx_phy == BLE_GAP_LE_PHY_2M);
        ESP_LOGI(TAG, "PHY tx=%u rx=%u (2M: %s)", event->phy_updated.tx_phy,
                 event->phy_updated.rx_phy, s_phy_2m ? "yes" : "no");
        push_link_params();
        return 0;

    case BLE_GAP_EVENT_SUBSCRIBE: {
        bool on = event->subscribe.cur_notify;
        uint16_t a = event->subscribe.attr_handle;
        if (a == h_audio) {
            s_sub_audio = on;
        } else if (a == h_ctrl) {
            s_sub_ctrl = on;
        } else if (a == h_tts) {
            s_sub_tts = on;
        } else if (a == h_status) {
            s_sub_status = on;
        } else if (a == h_sync) {
            s_sub_sync = on;
        } else if (a == h_bas) {
            s_sub_bas = on;
        }
        ESP_LOGI(TAG, "subscribe handle %u -> %s", a, on ? "on" : "off");
        return 0;
    }

    case BLE_GAP_EVENT_NOTIFY_TX:
        if (event->notify_tx.status != 0 && event->notify_tx.status != BLE_HS_EDONE) {
            /* Handled as a link problem by the core on the next notify. */
            ESP_LOGD(TAG, "notify tx status %d", event->notify_tx.status);
        }
        return 0;

    case BLE_GAP_EVENT_REPEAT_PAIRING: {
        if (!s_pairing_mode) return BLE_GAP_REPEAT_PAIRING_IGNORE;
        ESP_LOGW(TAG, "repeat pairing: replacing the conflicting bond");
        struct ble_gap_conn_desc d;
        if (ble_gap_conn_find(event->repeat_pairing.conn_handle, &d) == 0) {
            ble_store_util_delete_peer(&d.peer_id_addr);
        }
        return BLE_GAP_REPEAT_PAIRING_RETRY;
    }

    case BLE_GAP_EVENT_PASSKEY_ACTION:
        /* Just Works: the stack must never ask for a passkey on this device. */
        ESP_LOGE(TAG, "unexpected passkey action %u on a no-IO device",
                 event->passkey.params.action);
        return 0;

    case BLE_GAP_EVENT_ADV_COMPLETE:
        s_adv_running = false;
        if (s_adv_restart && !s_connected) {
            s_adv_restart = false;
            refresh_whitelist();
            adv_start();
        }
        return 0;

    case BLE_GAP_EVENT_CONN_UPDATE:
        ESP_LOGI(TAG, "conn params updated (status %d)", event->conn_update.status);
        return 0;

    default:
        return 0;
    }
}

/* ---------------- stack bring-up ---------------- */

static void on_stack_reset(int reason)
{
    ESP_LOGE(TAG, "nimble stack reset, reason %d", reason);
}

static void on_stack_sync(void)
{
    refresh_whitelist();
    adv_start();
}

static void host_task(void *param)
{
    (void)param;
    nimble_port_run();
    nimble_port_freertos_deinit();
}

static void default_name(char *out, size_t cap)
{
    uint8_t addr[6] = { 0 };
    if (ble_hs_id_copy_addr(BLE_ADDR_PUBLIC, addr, NULL) != 0 &&
        ble_hs_id_copy_addr(BLE_ADDR_RANDOM, addr, NULL) != 0) {
        snprintf(out, cap, "open-pin");
        return;
    }
    snprintf(out, cap, "open-pin-%02X%02X", addr[4], addr[5]);
}

int ble_init(const char *device_name)
{
    if (nimble_port_init() != ESP_OK) {
        ESP_LOGE(TAG, "nimble_port_init failed");
        return -1;
    }

    if (device_name && *device_name) {
        snprintf(s_name, sizeof(s_name), "%s", device_name);
    } else {
        default_name(s_name, sizeof(s_name));
    }

    ble_svc_gap_init();
    ble_svc_gap_device_name_set(s_name);
    ble_svc_gap_device_appearance_set(0x0000);

    ble_svc_dis_data.model_number = "open-pin";
    /* The app descriptor is generated from the repository VERSION file, so the
     * Pin screen shows the same version as the release tag and the APK. */
    ble_svc_dis_data.firmware_revision = esp_app_get_description()->version;
    ble_svc_dis_data.hardware_revision = "v3";
    ble_svc_dis_data.software_revision = esp_app_get_description()->version;
    ble_svc_dis_data.manufacturer_name = "open-pin project";
    ble_svc_dis_init();

    ble_svc_bas_init();
    ble_svc_bas_battery_level_set(100);

    /* No display, no keyboard: Just Works, Secure Connections, bonding on,
     * no MITM claim. */
    ble_hs_cfg.reset_cb = on_stack_reset;
    ble_hs_cfg.sync_cb = on_stack_sync;
    ble_hs_cfg.store_status_cb = ble_store_util_status_rr;
    ble_hs_cfg.sm_io_cap = BLE_SM_IO_CAP_NO_IO;
    ble_hs_cfg.sm_sc = 1;
    ble_hs_cfg.sm_mitm = 0;
    ble_hs_cfg.sm_bonding = 1;
    ble_hs_cfg.sm_our_key_dist = BLE_SM_PAIR_KEY_DIST_ENC |
                                 BLE_SM_PAIR_KEY_DIST_ID;
    ble_hs_cfg.sm_their_key_dist = BLE_SM_PAIR_KEY_DIST_ENC |
                                   BLE_SM_PAIR_KEY_DIST_ID;

    ble_store_config_init();

    int rc = ble_gatts_count_cfg(gatt_svcs);
    if (rc == 0) {
        rc = ble_gatts_add_svcs(gatt_svcs);
    }
    if (rc != 0) {
        ESP_LOGE(TAG, "GATT registration failed: %d", rc);
        return -1;
    }

    /* Locate the Battery Service level characteristic for notifications. */
    ble_gatts_find_chr(BLE_UUID16_DECLARE(BLE_SVC_BAS_UUID16),
                       BLE_UUID16_DECLARE(BLE_SVC_BAS_CHR_UUID16_BATTERY_LEVEL),
                       NULL, &h_bas);

    ESP_LOGI(TAG, "NimBLE peripheral ready: AA01=%u AA02=%u AA03=%u AA04=%u "
                  "AA05=%u AA06=%u AA07=%u BAS=%u",
             h_audio, h_ctrl, h_tts, h_status, h_sync, h_token, h_prov, h_bas);

    nimble_port_freertos_init(host_task);
    return 0;
}

void ble_set_core(op2_core_t *core)
{
    s_core = core;
}

void ble_poll(uint32_t now_ms)
{
    if (!s_adv_running || s_connected) {
        return;
    }
    /* Filtered advertising can hide the pin from a bonded phone that uses a
     * resolvable private address. If nobody has connected for a while, fall
     * back to unfiltered advertising so the device can never be bricked. */
    if (!s_pairing_mode && s_have_bonds && !s_adv_unfiltered_fallback &&
        (now_ms - s_adv_since_ms) > OP2_ADV_FILTER_MS) {
        ESP_LOGW(TAG, "no connection while filtered; falling back to unfiltered advertising");
        s_adv_unfiltered_fallback = true;
        adv_request_restart();
    } else if (s_adv_unfiltered_fallback && !s_pairing_mode &&
               (now_ms - s_adv_since_ms) > OP2_ADV_FILTER_MS) {
        s_adv_unfiltered_fallback = false;
        adv_request_restart();
    }
}

bool ble_is_mock(void)
{
    return false;
}

#endif /* CONFIG_OPENPIN_BLE_NIMBLE */
