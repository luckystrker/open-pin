/* Adapter: op2_audio_if_t over the hardware audio transport. */
#ifndef OPENPIN_V2_AUDIO_IF_H
#define OPENPIN_V2_AUDIO_IF_H

#include "op2_core.h"

/* Creates the hardware transport (I2S or mock, per Kconfig) and returns the
 * core-facing interface. NULL when the transport cannot be created. */
const op2_audio_if_t *audio_if_create(void);

#endif /* OPENPIN_V2_AUDIO_IF_H */
