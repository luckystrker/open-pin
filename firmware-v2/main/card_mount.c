#include "sdkconfig.h"
#ifdef CONFIG_OPENPIN_DUAL_SD
#include "op2_card.h"
#include "pinmap_plus.h"
#include "esp_vfs_fat.h"
#include "esp_log.h"
#include "driver/sdmmc_host.h"
#include "sdmmc_cmd.h"
#include <sys/stat.h>
#include <errno.h>

#define ROOT "/sd"
#define DIR_NAME ROOT "/OPENPIN"

const op2_offline_t *card_mount(const op2_offline_t *flash)
{
    sdmmc_host_t host=SDMMC_HOST_DEFAULT();
    host.max_freq_khz=10000;
    sdmmc_slot_config_t bus=SDMMC_SLOT_CONFIG_DEFAULT();
    bus.width=1;
    bus.d1=bus.d2=bus.d3=GPIO_NUM_NC;
    bus.clk=PIN_SD_CLK;  /* Plus D11 */
    bus.cmd=PIN_SD_CMD;  /* Plus D12 */
    bus.d0=PIN_SD_DAT0;   /* Plus D13 */
    const esp_vfs_fat_mount_config_t config={
        .format_if_mount_failed=false, .max_files=5
    };
    sdmmc_card_t *media=NULL;
    esp_err_t err=esp_vfs_fat_sdmmc_mount(ROOT,&host,&bus,&config,&media);
    if (err==ESP_OK) {
        uint64_t size,free_bytes;
        if ((mkdir(DIR_NAME,0700)==0 || errno==EEXIST) &&
            esp_vfs_fat_info(ROOT,&size,&free_bytes)==ESP_OK) {
            op2_offline_t *card=op2_card_open(DIR_NAME,flash,size,free_bytes);
            if (card) {
                ESP_LOGI("sd","Mounted SDMMC, %u MiB free",(unsigned)(free_bytes>>20));
                return card;
            }
        }
        esp_vfs_fat_sdcard_unmount(ROOT,media);
    }
    ESP_LOGW("sd","Card unavailable, using internal flash. No format attempted.");
    return flash;
}
#endif
