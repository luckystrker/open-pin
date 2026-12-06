/* Battery sense — GPIO1 (D0) on ADC1 channel 0, 100k/100k divider.
 *
 * The divider halves the cell voltage, so the ADC sees Vbat / 2. The reading is
 * taken with the esp-idf ADC oneshot driver using the default 11 dB
 * attenuation, and converted with the curve-fitting calibration helper. */
#ifndef OPENPIN_V2_BATTERY_ADC_H
#define OPENPIN_V2_BATTERY_ADC_H

#include <stdbool.h>
#include <stdint.h>

int battery_adc_init(void);

/* Millivolts at the cell terminals (divider already compensated). */
int battery_adc_read_mv(void);

/* Charging detection: the board has no dedicated CHG pin wired to the pin
 * header, so charging is inferred from the USB supply being present. */
bool battery_adc_is_charging(void);

#endif /* OPENPIN_V2_BATTERY_ADC_H */
