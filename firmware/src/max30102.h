#ifndef MAX30102_H
#define MAX30102_H
#include <stdint.h>
enum { PPG_WAIT = 0, PPG_NO_ACK = 0x80, PPG_ID_ERROR, PPG_IO_ERROR, PPG_OVERFLOW };
/* Returns a sample count (0..3), or a PPG_* error. Each sample is six bytes. */
uint8_t max30102_poll(uint8_t data[18]);
void max30102_stop(void);
#endif
