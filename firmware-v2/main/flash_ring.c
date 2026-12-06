/* Raw flash + superblock seams for the offline ring. See flash_ring.h. */
#include "flash_ring.h"

#include <stddef.h>

#include "esp_log.h"
#include "esp_partition.h"
#include "nvs_store.h"

static const char *TAG = "flash_ring";

#define FLASH_RING_LABEL   "audio_buf"
#define FLASH_RING_SUBTYPE 0x40   /* custom data subtype from partitions.csv */

static const esp_partition_t *s_part;
static op2_ring_t    s_ring;
static op2_offline_t s_hook;
static bool          s_ready;

static int fr_read(void *ctx, uint32_t off, uint8_t *buf, size_t len)
{
    (void)ctx;
    if (!s_part || !buf || (uint64_t)off + len > s_part->size) {
        return -1;
    }
    return esp_partition_read(s_part, off, buf, len) == ESP_OK ? 0 : -1;
}

static int fr_write(void *ctx, uint32_t off, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!s_part || !data || (uint64_t)off + len > s_part->size) {
        return -1;
    }
    /* The flash driver rejects a write to a region that is not erased, which
     * is exactly the NOR discipline the ring relies on: an erase that was
     * skipped or lost fails here instead of producing a silent bit soup. */
    return esp_partition_write(s_part, off, data, len) == ESP_OK ? 0 : -1;
}

static int fr_erase(void *ctx, uint32_t off, size_t len)
{
    (void)ctx;
    if (!s_part || len == 0 || (uint64_t)off + len > s_part->size) {
        return -1;
    }
    /* Whole sectors only; a partial erase is not expressible on this part. */
    if ((off % OP2_RING_SECTOR_BYTES) != 0 || (len % OP2_RING_SECTOR_BYTES) != 0) {
        return -1;
    }
    return esp_partition_erase_range(s_part, off, len) == ESP_OK ? 0 : -1;
}

int flash_ring_init(void)
{
    if (s_ready) {
        return 0;
    }

    s_part = esp_partition_find_first(ESP_PARTITION_TYPE_DATA,
                                      (esp_partition_subtype_t)FLASH_RING_SUBTYPE,
                                      FLASH_RING_LABEL);
    if (!s_part) {
        ESP_LOGE(TAG, "partition '%s' not found: offline buffer unavailable",
                 FLASH_RING_LABEL);
        return -1;
    }
    if (s_part->readonly) {
        ESP_LOGE(TAG, "partition '%s' is read-only", FLASH_RING_LABEL);
        return -1;
    }
    if (s_part->size < (OP2_RING_SECTOR_BYTES * OP2_RING_MIN_FREE_SECTORS) ||
        s_part->size > (OP2_RING_SECTOR_BYTES * OP2_RING_MAX_SECTORS) ||
        (s_part->size % OP2_RING_SECTOR_BYTES) != 0) {
        ESP_LOGE(TAG, "partition '%s' has unusable geometry (%u bytes)",
                 FLASH_RING_LABEL, (unsigned)s_part->size);
        return -1;
    }

    op2_flash_if_t flash = {
        .ctx = NULL,
        .read = fr_read,
        .write = fr_write,
        .erase = fr_erase,
        .size = (uint32_t)s_part->size,
        .sector = OP2_RING_SECTOR_BYTES,
    };

    if (op2_ring_init(&s_ring, &flash, nvs_store_sb_if()) != 0) {
        ESP_LOGE(TAG, "ring scan failed: offline buffer unavailable");
        return -1;
    }
    op2_ring_bind(&s_ring, &s_hook);
    s_ready = true;

    ESP_LOGI(TAG, "offline buffer ready: %u sectors of %u bytes, %u free, "
                  "%d session(s), %u discarded at boot",
             (unsigned)s_ring.n_sectors, (unsigned)OP2_RING_SECTOR_BYTES,
             (unsigned)op2_ring_free_sectors(&s_ring), s_ring.n_slots,
             (unsigned)s_ring.stat_discarded);
    return 0;
}

const op2_offline_t *flash_ring_offline(void)
{
    return s_ready ? &s_hook : NULL;
}
