#ifndef SLEEP_OXYGEN_H
#define SLEEP_OXYGEN_H
#include <stdint.h>
// Wire format: integer percent, zero when no valid estimate is available.
void oxygen_reset(void);
uint8_t oxygen_feed(const uint8_t *samples, uint8_t count);
uint8_t oxygen_bpm(void);
uint8_t oxygen_worn(void);
#endif
