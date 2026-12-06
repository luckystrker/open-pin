/* open-pin v2 NVS open policy.
 *
 * A factory-fresh device has no namespace at all. Opening a namespace that
 * does not exist in read-only mode fails, and the first-generation firmware
 * aborted the boot that way. The rule here is small enough to state in one
 * line: the namespace is ALWAYS opened create-or-open, and a damaged NVS
 * partition is erased once and initialised again.
 *
 * This file holds the decision only, so the rule is host-unit-testable; the
 * target layer (main/nvs_store.c) calls it and performs the IDF calls.
 *
 * Pure C -> host-unit-testable.
 */
#ifndef OPENPIN_V2_NVS_POLICY_H
#define OPENPIN_V2_NVS_POLICY_H

#include <stdbool.h>

/* The open modes this policy may return. This is the policy's own enum and its
 * numeric values are NOT the IDF `nvs_open_mode_t` ones (IDF orders read-only
 * first). The caller must map explicitly and never cast. */
typedef enum {
    OP2_NVS_OPEN_READWRITE = 0,   /* create-or-open */
    OP2_NVS_OPEN_READONLY = 1
} op2_nvs_open_mode_t;

/* The open mode for the device namespace. `namespace_exists` is only there so
 * the answer can be asserted for both the first boot and a later boot; the
 * result is read-write in every case. */
op2_nvs_open_mode_t op2_nvs_policy_open_mode(bool namespace_exists);

/* What to do after nvs_flash_init() returned. The caller performs at most one
 * erase-and-retry: a second failure is reported as a boot failure. */
typedef enum {
    OP2_NVS_INIT_OK = 0,          /* init succeeded, carry on */
    OP2_NVS_INIT_ERASE_RETRY = 1, /* erase the partition once, then init again */
    OP2_NVS_INIT_FATAL = 2        /* give up; the caller reports a boot failure */
} op2_nvs_init_action_t;

op2_nvs_init_action_t op2_nvs_policy_init_action(bool init_ok, bool no_free_pages,
                                                 bool new_version_found);

#endif /* OPENPIN_V2_NVS_POLICY_H */
