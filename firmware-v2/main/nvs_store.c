/* NVS-backed store: app token, device name, factory reset. */
#include <string.h>

#include "nvs_store.h"

#include "esp_log.h"
#include "nvs.h"
#include "nvs_flash.h"

static const char *TAG = "nvs_store";

static const char *KEY_TOKEN = "token";
static const char *KEY_NAME = "name";

static nvs_handle_t s_handle = 0;
static bool s_open = false;

int nvs_store_init(void)
{
    esp_err_t err = nvs_flash_init();
    if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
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

    /* Create-or-open: a fresh device has no namespace yet. */
    err = nvs_open(OP2_NVS_NAMESPACE, NVS_READWRITE, &s_handle);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "nvs_open(%s) failed: %s", OP2_NVS_NAMESPACE,
                 esp_err_to_name(err));
        return -1;
    }
    s_open = true;
    ESP_LOGI(TAG, "namespace '%s' ready", OP2_NVS_NAMESPACE);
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
