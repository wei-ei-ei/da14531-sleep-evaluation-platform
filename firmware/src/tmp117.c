#include "tmp117.h"
#include "sensor_bus.h"
#include <string.h>

#define REG_TEMP 0x00
#define REG_ID   0x0F

static uint8_t configured;
static bus_result_t read_word(uint8_t addr, uint8_t reg, uint16_t *word)
{
    uint8_t bytes[2];
    bus_result_t s = bus_read(addr, reg, bytes, 2);
    if (s == BUS_OK)
        *word = ((uint16_t)bytes[0] << 8) | bytes[1];
    return s;
}

/* Only volatile configuration. Do not unlock the EEPROM. */
static int set_mode(uint8_t addr, uint16_t mode)
{
    uint16_t actual;
    uint8_t bytes[2] = {(uint8_t)(mode >> 8), (uint8_t)mode};
    return bus_write(addr, 1, bytes, 2) == BUS_OK &&
           read_word(addr, 1, &actual) == BUS_OK && (actual & 0x0FE0) == mode;
}

void tmp117_stop(void)
{
    if (configured)
        set_mode(configured, 0x0620); // shutdown
    configured = 0;
}

/* Try the last known address first.
 * The module schematic and example differ on ADD0, so verify the device ID. */
tmp117_sample_t tmp117_sample(void)
{
    static uint8_t preferred = 0x48;
    tmp117_sample_t result = {0, 0, 0, TMP117_NOT_FOUND};
    for (uint8_t n = 0; n < 4; ++n) {
        uint8_t addr = (uint8_t)(0x48 + ((preferred - 0x48 + n) & 3));
        uint16_t id;
        bus_result_t status = read_word(addr, REG_ID, &id);
        if (status == BUS_NACK)
            continue;
        result.address = addr;
        if (status != BUS_OK) {
            result.centi_c = TMP117_BUS_ERROR;
            break;
        }
        result.id = id;
        if ((id & 0x0FFF) != 0x0117) {
            result.centi_c = TMP117_BAD_ID;
            continue;
        }
        preferred = addr;
        if (configured != addr) {
            if (!set_mode(addr, 0x0220)) {
                result.centi_c = TMP117_BUS_ERROR;
                break;
            }
            configured = addr;
            result.centi_c = TMP117_NOT_READY;
            break;
        }
        if (read_word(addr, REG_TEMP, &result.raw) != BUS_OK) {
            result.centi_c = TMP117_BUS_ERROR;
        } else if (result.raw == 0x8000) {
            /* Reset value until the first conversion completes. */
            result.centi_c = TMP117_NOT_READY;
        } else {
            int32_t scaled = (int32_t)(int16_t)result.raw * 100;
            result.centi_c = (int16_t)((scaled + (scaled < 0 ? -64 : 64)) / 128);
        }
        break;
    }
    if (result.centi_c < TMP117_NOT_READY)
        configured = 0;
    return result;
}

/* Format an ASCII snapshot without pulling floating point printf into RAM. */
uint8_t tmp117_text(tmp117_sample_t sample, char text[TMP117_TEXT_SIZE])
{
    const char *error = NULL;
    switch (sample.centi_c) {
    case TMP117_NOT_FOUND: error = "NO ACK"; break;
    case TMP117_BAD_ID:    error = "BAD ID"; break;
    case TMP117_BUS_ERROR: error = "I2C ERROR"; break;
    case TMP117_NOT_READY: error = "WAIT"; break;
    default: break;
    }
    if (error) {
        strcpy(text, error);
        return (uint8_t)strlen(text);
    }
    const char hex[] = "0123456789ABCDEF";
    char *p = text;
    *p++ = '0';
    *p++ = 'x';
    *p++ = hex[sample.address >> 4];
    *p++ = hex[sample.address & 15];
    *p++ = ' ';
    int value = sample.centi_c;
    if (value < 0) {
        *p++ = '-';
        value = -value;
    }
    if (value >= 10000) *p++ = (char)('0' + value / 10000);
    if (value >= 1000) *p++ = (char)('0' + value / 1000 % 10);
    *p++ = (char)('0' + value / 100 % 10);
    *p++ = '.';
    *p++ = (char)('0' + value / 10 % 10);
    *p++ = (char)('0' + value % 10);
    *p++ = ' ';
    *p++ = 'C';
    *p = 0;
    return (uint8_t)(p - text);
}
