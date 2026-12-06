/* Battery sense driver — GPIO1 (D0), ADC1 channel 0, 100k/100k divider. */
#include <stdbool.h>

#include "battery_adc.h"
#include "pinmap.h"

#include "esp_adc/adc_cali.h"
#include "esp_adc/adc_cali_scheme.h"
#include "esp_adc/adc_oneshot.h"
#include "esp_log.h"
#include "soc/adc_channel.h"

#if defined(CONFIG_ESP_CONSOLE_USB_CDC) || defined(CONFIG_ESP_CONSOLE_USB_SERIAL_JTAG)
#include "driver/usb_serial_jtag.h"
#define OP2_HAVE_USB_SENSE 1
#endif

static const char *TAG = "battery_adc";

/* The divider is 100k over 100k, so the cell voltage is twice the ADC voltage. */
#define OP2_DIVIDER_NUM 2

/* GPIO1 is ADC1 channel 0 on the ESP32-S3. */
#define OP2_BAT_ADC_UNIT    ADC_UNIT_1
#define OP2_BAT_ADC_CHANNEL ADC_CHANNEL_0
#define OP2_BAT_ADC_ATTEN   ADC_ATTEN_DB_12

/* Fallback conversion when the eFuse calibration block is not usable
 * (no factory calibration, or a simulated target). 12-bit full scale at
 * 12 dB attenuation is roughly 3100 mV at the pin. */
#define OP2_FALLBACK_FULL_SCALE_MV 3100
#define OP2_ADC_RAW_MAX            4095

static adc_oneshot_unit_handle_t s_unit = NULL;
static adc_cali_handle_t s_cali = NULL;
static bool s_ready = false;
static bool s_calibrated = false;

int battery_adc_init(void)
{
    adc_oneshot_unit_init_cfg_t unit_cfg = {
        .unit_id = OP2_BAT_ADC_UNIT,
        .ulp_mode = ADC_ULP_MODE_DISABLE,
    };
    esp_err_t err = adc_oneshot_new_unit(&unit_cfg, &s_unit);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "adc_oneshot_new_unit failed: %s", esp_err_to_name(err));
        return -1;
    }
    adc_oneshot_chan_cfg_t chan_cfg = {
        .bitwidth = ADC_BITWIDTH_DEFAULT,
        .atten = OP2_BAT_ADC_ATTEN,
    };
    err = adc_oneshot_config_channel(s_unit, OP2_BAT_ADC_CHANNEL, &chan_cfg);
    if (err != ESP_OK) {
        ESP_LOGE(TAG, "adc_oneshot_config_channel failed: %s", esp_err_to_name(err));
        return -1;
    }

#if ADC_CALI_SCHEME_CURVE_FITTING_SUPPORTED
    adc_cali_curve_fitting_config_t cali_cfg = {
        .unit_id = OP2_BAT_ADC_UNIT,
        .chan = OP2_BAT_ADC_CHANNEL,
        .atten = OP2_BAT_ADC_ATTEN,
        .bitwidth = ADC_BITWIDTH_DEFAULT,
    };
    if (adc_cali_create_scheme_curve_fitting(&cali_cfg, &s_cali) == ESP_OK) {
        s_calibrated = true;
    }
#endif
    if (!s_calibrated) {
        ESP_LOGW(TAG, "no ADC calibration available, using the linear fallback");
    }
    s_ready = true;
    ESP_LOGI(TAG, "battery ADC on GPIO%d (ADC1_CH0, 100k/100k divider)", PIN_BAT_ADC);
    return 0;
}

int battery_adc_read_mv(void)
{
    if (!s_ready) {
        return -1;
    }
    /* Median of three samples: the rail is noisy while the radio transmits. */
    int raw[3] = { 0, 0, 0 };
    for (int i = 0; i < 3; i++) {
        if (adc_oneshot_read(s_unit, OP2_BAT_ADC_CHANNEL, &raw[i]) != ESP_OK) {
            return -1;
        }
    }
    int r = raw[0];
    if (raw[1] > raw[2]) { int t = raw[1]; raw[1] = raw[2]; raw[2] = t; }
    if (raw[0] > raw[1]) { int t = raw[0]; raw[0] = raw[1]; raw[1] = t; }
    if (raw[1] > raw[2]) { int t = raw[1]; raw[1] = raw[2]; raw[2] = t; }
    r = raw[1];   /* median */

    int pin_mv = 0;
    if (s_calibrated && s_cali) {
        if (adc_cali_raw_to_voltage(s_cali, r, &pin_mv) != ESP_OK) {
            return -1;
        }
    } else {
        pin_mv = (r * OP2_FALLBACK_FULL_SCALE_MV) / OP2_ADC_RAW_MAX;
    }
    return pin_mv * OP2_DIVIDER_NUM;
}

bool battery_adc_is_charging(void)
{
#ifdef OP2_HAVE_USB_SENSE
    /* This board revision does not route the charger status pin to a GPIO, so
     * "charging" is approximated by the USB link being enumerated. That is an
     * approximation, and it is documented as such: a plugged-in cable with no
     * host enumerating it reports not charging. */
    return usb_serial_jtag_is_connected();
#else
    return false;
#endif
}
