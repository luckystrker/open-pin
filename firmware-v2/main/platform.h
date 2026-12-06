/* Small platform helpers shared by the target layer. */
#ifndef OPENPIN_V2_PLATFORM_H
#define OPENPIN_V2_PLATFORM_H

#include <stdint.h>

/* Monotonic milliseconds since boot. */
uint32_t platform_now_ms(void);

#endif /* OPENPIN_V2_PLATFORM_H */
