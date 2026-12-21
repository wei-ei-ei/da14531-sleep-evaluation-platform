#ifndef SLEEP_LIS2DW12_H
#define SLEEP_LIS2DW12_H
#include <stdint.h>
enum { ACC_MISSING=0x80, ACC_BAD_ID, ACC_IO, ACC_OVERRUN };
/* Returns number of six-byte XYZ tuples (0..3), or a fault code. */
uint8_t lis2dw12_poll(uint8_t data[18]);
void lis2dw12_stop(void);
#endif
