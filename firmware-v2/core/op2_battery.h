/* open-pin v2 battery thresholds and discharge curve.
 *
 * Single source of truth for the low-battery boundary (the first-generation
 * review found the thresholds duplicated across firmware, docs and app):
 *
 *   OP2_BAT_WARN_MV    3500  warn at or below 3.50 V
 *   OP2_BAT_REFUSE_MV  3300  refuse a new capture at or below 3.30 V
 *
 * Both numbers are inclusive: exactly 3.50 V warns and exactly 3.30 V refuses.
 * The firmware publishes them in the `hello` envelope (low_battery_mv /
 * refuse_mv) so the phone renders the same boundary instead of keeping its own
 * copy. Recovery needs hysteresis so a sagging cell does not flap:
 * the warning clears at 3.60 V and the refusal clears at 3.35 V.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_BATTERY_H
#define OPENPIN_V2_BATTERY_H

#include <stdbool.h>
#include <stdint.h>

#define OP2_BAT_WARN_MV         3500
#define OP2_BAT_WARN_CLEAR_MV   3600
#define OP2_BAT_REFUSE_MV       3300
#define OP2_BAT_REFUSE_CLEAR_MV 3350

typedef enum {
    OP2_BAT_OK = 0,
    OP2_BAT_WARN = 1,
    OP2_BAT_REFUSE = 2
} op2_bat_level_t;

typedef struct {
    op2_bat_level_t level;
} op2_bat_state_t;

/* Interpolated single-cell LiPo resting voltage -> percent (0..100). */
int op2_battery_pct_from_mv(int mv);

/* Evaluate with hysteresis; returns the (possibly changed) level. */
op2_bat_level_t op2_battery_eval(op2_bat_state_t *st, int mv);

bool op2_battery_capture_allowed(int mv);
bool op2_battery_warn_needed(int mv);

#endif /* OPENPIN_V2_BATTERY_H */
