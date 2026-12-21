#ifndef DA_TMP117_H
#define DA_TMP117_H

#include <stdint.h>

/* Values outside the TMP117 range. BLE sends these as signed 16-bit LE. */
enum {
    TMP117_NOT_FOUND = -32768,
    TMP117_BAD_ID    = -32767,
    TMP117_BUS_ERROR = -32766,
    TMP117_NOT_READY = -32765,
    TMP117_TEXT_SIZE = 20
};



typedef struct {
    uint8_t address;
    uint16_t id;
    uint16_t raw;
    int16_t centi_c;
} tmp117_sample_t;

void tmp117_stop(void);
tmp117_sample_t tmp117_sample(void);
uint8_t tmp117_text(tmp117_sample_t sample, char text[TMP117_TEXT_SIZE]);

#endif
