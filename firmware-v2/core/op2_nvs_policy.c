/* open-pin v2 NVS open policy — see op2_nvs_policy.h. */
#include "op2_nvs_policy.h"

op2_nvs_open_mode_t op2_nvs_policy_open_mode(bool namespace_exists)
{
    /* First boot and every later boot are the same call. A read-only open of a
     * namespace that does not exist yet is exactly the defect this policy
     * exists to prevent, so the flag is deliberately ignored. */
    (void)namespace_exists;
    return OP2_NVS_OPEN_READWRITE;
}

op2_nvs_init_action_t op2_nvs_policy_init_action(bool init_ok, bool no_free_pages,
                                                 bool new_version_found)
{
    if (init_ok) {
        return OP2_NVS_INIT_OK;
    }
    if (no_free_pages || new_version_found) {
        return OP2_NVS_INIT_ERASE_RETRY;
    }
    return OP2_NVS_INIT_FATAL;
}
