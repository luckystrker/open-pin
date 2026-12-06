/* open-pin v2 battery thresholds and discharge curve. Pure C. */
#include "op2_battery.h"

typedef struct {
    int mv;
    int pct;
} bat_point_t;

/* Resting voltage of a typical single-cell LiPo; calibrate against a
 * multimeter at acceptance (target: reported mV within +/-100 mV). */
static const bat_point_t TABLE[] = {
    { 4200, 100 }, { 4150, 97 }, { 4100, 93 }, { 4050, 89 }, { 4000, 84 },
    { 3950, 78 },  { 3900, 72 }, { 3850, 65 }, { 3800, 58 }, { 3750, 50 },
    { 3700, 42 },  { 3650, 33 }, { 3600, 25 }, { 3550, 17 }, { 3500, 10 },
    { 3450, 6 },   { 3400, 3 },  { 3350, 1 },  { 3300, 0 },
};
#define TABLE_N ((int)(sizeof(TABLE) / sizeof(TABLE[0])))

int op2_battery_pct_from_mv(int mv)
{
    if (mv >= TABLE[0].mv) {
        return 100;
    }
    if (mv <= TABLE[TABLE_N - 1].mv) {
        return 0;
    }
    for (int i = 0; i < TABLE_N - 1; i++) {
        int hi = TABLE[i].mv;
        int lo = TABLE[i + 1].mv;
        if (mv <= hi && mv >= lo) {
            int hp = TABLE[i].pct;
            int lp = TABLE[i + 1].pct;
            return lp + (hp - lp) * (mv - lo) / (hi - lo);
        }
    }
    return 0;
}

bool op2_battery_capture_allowed(int mv)
{
    return mv > OP2_BAT_REFUSE_MV;   /* refused at or below 3.30 V */
}

bool op2_battery_warn_needed(int mv)
{
    return mv <= OP2_BAT_WARN_MV;    /* warned at or below 3.50 V */
}

op2_bat_level_t op2_battery_eval(op2_bat_state_t *st, int mv)
{
    op2_bat_level_t cur = st ? st->level : OP2_BAT_OK;
    op2_bat_level_t next = cur;

    switch (cur) {
    case OP2_BAT_REFUSE:
        if (mv >= OP2_BAT_REFUSE_CLEAR_MV) {
            next = (mv <= OP2_BAT_WARN_MV) ? OP2_BAT_WARN : OP2_BAT_OK;
        }
        break;
    case OP2_BAT_WARN:
        if (mv <= OP2_BAT_REFUSE_MV) {
            next = OP2_BAT_REFUSE;
        } else if (mv >= OP2_BAT_WARN_CLEAR_MV) {
            next = OP2_BAT_OK;
        }
        break;
    case OP2_BAT_OK:
    default:
        if (mv <= OP2_BAT_REFUSE_MV) {
            next = OP2_BAT_REFUSE;
        } else if (mv <= OP2_BAT_WARN_MV) {
            next = OP2_BAT_WARN;
        }
        break;
    }
    if (st) {
        st->level = next;
    }
    return next;
}
