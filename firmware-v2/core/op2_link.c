/* open-pin v2 link parameters and degrade rule (spec-v2 section 2.2). Pure C. */
#include "op2_link.h"

#include <stdio.h>

op2_degrade_reason_t op2_link_eval(const op2_link_params_t *p)
{
    if (!p) {
        return OP2_DEGRADE_MTU_SMALL;
    }
    if (p->mtu < OP2_MTU_REQUIRED) {
        return OP2_DEGRADE_MTU_SMALL;
    }
    if (!p->phy_2m) {
        return OP2_DEGRADE_PHY_1M;
    }
    return OP2_DEGRADE_NONE;
}

void op2_link_reason_str(const op2_link_params_t *p, op2_degrade_reason_t r,
                         char *out, uint32_t out_len)
{
    if (!out || out_len == 0) {
        return;
    }
    out[0] = '\0';
    switch (r) {
    case OP2_DEGRADE_MTU_SMALL:
        snprintf(out, out_len, "mtu_%u", (unsigned)(p ? p->mtu : 0));
        break;
    case OP2_DEGRADE_PHY_1M:
        snprintf(out, out_len, "phy_1m");
        break;
    case OP2_DEGRADE_NONE:
    default:
        break;
    }
}

bool op2_link_notify_fits(const op2_link_params_t *p, uint32_t bytes)
{
    if (!p || p->mtu < 4) {
        return false;
    }
    return bytes <= (uint32_t)(p->mtu - 3);
}
