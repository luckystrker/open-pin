/* Offline audio ring on the `audio_buf` flash partition (target layer).
 *
 * This file only supplies the two seams the pure-C ring in core/op2_ring.c
 * needs: a raw flash interface over esp_partition, and the NVS superblock
 * interface from nvs_store. No ring logic lives here. */
#ifndef OPENPIN_V2_FLASH_RING_H
#define OPENPIN_V2_FLASH_RING_H

#include "op2_ring.h"

/* Locate the audio_buf partition (data / subtype 0x40), scan it and load or
 * create the superblock. Returns 0 when the offline buffer is usable, -1 when
 * the partition is missing, read-only or has unusable geometry. The caller
 * must not start capture on -1: the offline path would silently lose audio. */
int flash_ring_init(void);

/* The real offline hook, bound to the ring. NULL before flash_ring_init() has
 * succeeded. The returned object is static and outlives the core. */
const op2_offline_t *flash_ring_offline(void);

#endif /* OPENPIN_V2_FLASH_RING_H */
