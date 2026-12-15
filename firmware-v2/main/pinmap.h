/* open-pin v2 GPIO pin map — XIAO ESP32-S3 (spec-v2 section 5.1).
 * Base signals shared by XIAO and Plus. See pinmap_plus.h for D11-D13. */
#ifndef OPENPIN_V2_PINMAP_H
#define OPENPIN_V2_PINMAP_H

/* INMP441 on I2S0 RX */
#define PIN_MIC_SCK    4   /* D3 — BCLK */
#define PIN_MIC_WS     5   /* D4 — LRCL */
#define PIN_MIC_SD     6   /* D5 — data; left L/R low, optional right L/R high */

/* MAX98357A on I2S1 TX */
#define PIN_AMP_BCLK   7   /* D8 */
#define PIN_AMP_LRC    8   /* D9 */
#define PIN_AMP_DIN    9   /* D10 */

/* Button: internal pull-up, to GND, RTC wake capable */
#define PIN_BUTTON     2   /* D1 */

/* Status LED (red): privacy invariant. Console runs on USB-CDC, so GPIO43 is
 * free for the LED. */
#define PIN_LED        43  /* D6 */

/* NPN collector, active low when current passes through the LED. */
#define PIN_LED_SENSE  44  /* D7 */

/* Battery sense: external 100k/100k divider from switched BAT+ + 100 nF */
#define PIN_BAT_ADC    1   /* D0 — ADC1_CH0 */

/* Left unused on purpose: GPIO3 (D2) is a strapping pin. */

#ifdef CONFIG_OPENPIN_DUAL_SD
#define BOARD_NAME "xiao_s3_plus"
#else
#define BOARD_NAME "xiao_s3"
#endif

#endif /* OPENPIN_V2_PINMAP_H */
