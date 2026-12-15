/* Small platform helpers shared by the target layer. */
#ifndef OPENPIN_V2_PLATFORM_H
#define OPENPIN_V2_PLATFORM_H

#include <stdint.h>

/* The device task and NimBLE callbacks share the core and its flash index. */
void platform_lock_init(void);
void platform_lock(void);
void platform_unlock(void);

/* Monotonic milliseconds since boot. */
uint32_t platform_now_ms(void);

#endif /* OPENPIN_V2_PLATFORM_H */
