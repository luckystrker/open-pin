/* NVS-backed store: app token, device name, offline ring superblock, factory
 * reset. */
#include <string.h>

#include "nvs_store.h"

#include "esp_log.h"
#include "nvs.h"
#include "nvs_flash.h"
#include "op2_nvs_policy.h"

static const char *TAG = "nvs_store";

static const char *KEY_TOKEN = "token";
static const char *KEY_NAME = "name";
static const char *KEY_RING_SB = "ring_sb";

static nvs_handle_t s_handle = 0;
static bool s_open = false;

int nvs_store_init(void)
{
    esp_err_t err = nvs_flash_init();
    op2_nvs_init_action_t act =
        op2_nvs_policy_init_action(err == ESP_OK,
                                   err == ESP_ERR_NVS_NO_FREE_PAGES,
                                   err == ESP_ERR_NVS_NEW_VERSION_FOUND);
    if (act == OP2_NVS_INIT_ERASE_RETRY) {
        ESP_LOGW(TAG, "NVS needs erasing (%s)", esp_err_to_name(err));
        if (nvs_flash_erase() != ESP_OK) {
            return -1;
        }
        err = nvs_flash_init();
    }
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "nvs_flash_init failed: %s", esp_err_to_name(err));
        return -1;
    }

    /* Create-or-open, on the first boot and on every later boot. The mode is
     * decided by core/op2_nvs_policy.c so the rule is host-tested. The mapping
     * is explicit: the policy enum deliberately does not share the numeric
     * values of nvs_open_mode_t, where read-only is 0. */
    nvs_open_mode_t mode = (op2_nvs_policy_open_mode(false) == OP2_NVS_OPEN_READWRITE)
                               ? NVS_READWRITE
                               : NVS_READONLY;
    err = nvs_open(OP2_NVS_NAMESPACE, mode, &s_handle);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "nvs_open(%s) failed: %s", OP2_NVS_NAMESPACE,
                 esp_err_to_name(err));
        return -1;
    }
    s_open = true;
    ESP_LOGI(TAG, "namespace '%s' ready (create-or-open)", OP2_NVS_NAMESPACE);
    return 0;
}

int nvs_store_load_token(uint8_t out[OP2_TOKEN_BYTES])
{
    if (!s_open || !out) {
        return -1;
    }
    size_t len = OP2_TOKEN_BYTES;
    esp_err_t err = nvs_get_blob(s_handle, KEY_TOKEN, out, &len);
    if (err != ESP_OK || len != OP2_TOKEN_BYTES) {
        return -1;
    }
    ESP_LOGI(TAG, "app token restored from NVS");
    return 0;
}

int nvs_store_load_name(char *out, size_t cap)
{
    if (!s_open || !out || cap == 0) {
        return -1;
    }
    size_t len = cap;
    esp_err_t err = nvs_get_str(s_handle, KEY_NAME, out, &len);
    if (err != ESP_OK || len == 0 || len > cap) {
        return -1;
    }
    return 0;
}

int nvs_store_load_ring_sb(op2_ring_sb_t *out)
{
    if (!s_open || !out) {
        return -1;
    }
    size_t len = sizeof(*out);
    esp_err_t err = nvs_get_blob(s_handle, KEY_RING_SB, out, &len);
    if (err != ESP_OK || len != sizeof(*out)) {
        return -1;   /* nothing stored yet: the ring creates a fresh record */
    }
    return 0;
}

int nvs_store_save_ring_sb(const op2_ring_sb_t *sb)
{
    if (!s_open || !sb) {
        return -1;
    }
    if (nvs_set_blob(s_handle, KEY_RING_SB, sb, sizeof(*sb)) != ESP_OK) {
        return -1;
    }
    return nvs_commit(s_handle) == ESP_OK ? 0 : -1;
}

static int save_token(void *ctx, const uint8_t *token, size_t len)
{
    (void)ctx;
    if (!s_open || !token || len != OP2_TOKEN_BYTES) {
        return -1;
    }
    if (nvs_set_blob(s_handle, KEY_TOKEN, token, len) != ESP_OK) {
        return -1;
    }
    return nvs_commit(s_handle) == ESP_OK ? 0 : -1;
}

static int save_name(void *ctx, const char *name)
{
    (void)ctx;
    if (!s_open || !name || !*name) {
        return -1;
    }
    if (nvs_set_str(s_handle, KEY_NAME, name) != ESP_OK) {
        return -1;
    }
    return nvs_commit(s_handle) == ESP_OK ? 0 : -1;
}

static int factory_reset(void *ctx)
{
    (void)ctx;
    if (!s_open) {
        return -1;
    }
    ESP_LOGW(TAG, "factory reset: erasing namespace '%s'", OP2_NVS_NAMESPACE);
    if (nvs_erase_all(s_handle) != ESP_OK) {
        return -1;
    }
    return nvs_commit(s_handle) == ESP_OK ? 0 : -1;
}

static const op2_store_t s_if = {
    .ctx = NULL,
    .save_token = save_token,
    .save_name = save_name,
    .factory_reset = factory_reset,
};

const op2_store_t *nvs_store_if(void)
{
    return &s_if;
}

static int sb_load(void *ctx, op2_ring_sb_t *out)
{
    (void)ctx;
    return nvs_store_load_ring_sb(out);
}

static int sb_save(void *ctx, const op2_ring_sb_t *sb)
{
    (void)ctx;
    return nvs_store_save_ring_sb(sb);
}

static const op2_sb_if_t s_sb_if = {
    .ctx = NULL,
    .load = sb_load,
    .save = sb_save,
};

const op2_sb_if_t *nvs_store_sb_if(void)
{
    return &s_sb_if;
}
