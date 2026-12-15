#include "platform.h"

#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"

static SemaphoreHandle_t core_lock;

void platform_lock_init(void)
{
    core_lock = xSemaphoreCreateRecursiveMutex();
    configASSERT(core_lock);
}

void platform_lock(void)
{
    xSemaphoreTakeRecursive(core_lock, portMAX_DELAY);
}

void platform_unlock(void)
{
    xSemaphoreGiveRecursive(core_lock);
}

uint32_t platform_now_ms(void)
{
    return (uint32_t)(esp_timer_get_time() / 1000);
}
