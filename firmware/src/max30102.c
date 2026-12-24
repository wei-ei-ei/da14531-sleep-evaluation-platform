#include "max30102.h"
#include "sensor_bus.h"

enum { ADDRESS=0x57, PART_ID=0xFF, WRITE_PTR=4, FIFO=7, FIFO_CFG=8,
       MODE=9, ADC_CFG=10, RED=12, IR=13 };
static enum { OFF, RESETTING, SAMPLING } state;
static uint8_t retry, last_error, empty_ticks, absent, cooldown;

static int write8(uint8_t reg, uint8_t v)
{
    return bus_write(ADDRESS, reg, &v, 1) == BUS_OK;
}

static int matches(uint8_t reg, uint8_t expected)
{
    uint8_t v;
    return bus_read(ADDRESS, reg, &v, 1) == BUS_OK && v == expected;
}

void max30102_stop(void)
{
    if (state != OFF) write8(MODE, 0x83);
    retry = empty_ticks = absent = cooldown = 0;
    state = OFF;
}

static uint8_t fault(uint8_t error)
{
    max30102_stop();
    retry = 9;
    last_error = error;
    return error;
}

uint8_t max30102_poll(uint8_t data[18])
{
    if (cooldown) { --cooldown; return PPG_WAIT; }
    if (retry) {
        --retry;
        return last_error;
    }
    if (state == OFF) {
        uint8_t id;
        bus_result_t status = bus_read(ADDRESS, PART_ID, &id, 1);
        if (status != BUS_OK) return fault(status == BUS_NACK ? PPG_NO_ACK : PPG_IO_ERROR);
        if (id != 0x15) return fault(PPG_ID_ERROR);
        if (!write8(MODE, 0x40)) return fault(PPG_IO_ERROR);
        state = RESETTING;
        return PPG_WAIT; // wait for reset across ticks, never spin in the BLE task
    }
    if (state == RESETTING) {
        const uint8_t zeros[3] = {0};
        /* Red + IR, 4096 nA range, 100 Hz, 18 bit, average 4 -> 25 Hz.
         * Start in shutdown and verify configuration before sampling. */
        if (!matches(MODE, 0) || !write8(MODE, 0x83) ||
            !write8(FIFO_CFG, 0x40) || !write8(ADC_CFG, 0x27) ||
            !write8(RED, 0x18) || !write8(IR, 0x18) ||
            bus_write(ADDRESS, WRITE_PTR, zeros, 3) != BUS_OK ||
            !matches(FIFO_CFG, 0x40) || !matches(ADC_CFG, 0x27) ||
            !write8(MODE, 3) || !matches(MODE, 3))
            return fault(PPG_IO_ERROR);
        state = SAMPLING;
        return PPG_WAIT;
    }
    uint8_t ptr[3];
    if (bus_read(ADDRESS, WRITE_PTR, ptr, 3) != BUS_OK) return fault(PPG_IO_ERROR);
    if (ptr[1] & 31) return fault(PPG_OVERFLOW);
    unsigned count = (ptr[0] - ptr[2]) & 31;
    if (!count) {
        if (++empty_ticks >= 10) return fault(PPG_IO_ERROR);
        return PPG_WAIT;
    }
    empty_ticks = 0;
    if (count > 3) count = 3;
    for (unsigned i = 0; i < count; ++i) {
        if (bus_read(ADDRESS, FIFO, data + i * 6, 6) != BUS_OK)
            return fault(PPG_IO_ERROR);
    }
    // After one second without contact, sleep between optical probes.
    // Deliver the low samples first so the receiver clears the previous result.
    for (unsigned i=0; i<count; ++i) {
        const uint8_t *p=data+6*i+3;
        unsigned ir=((unsigned)(p[0]&3)<<16) | ((unsigned)p[1]<<8) | p[2];
        absent=ir<5000 ? (uint8_t)(absent+1) : 0;
    }
    if (absent>=25) {
        if (!write8(MODE,0x83)) return fault(PPG_IO_ERROR);
        state=OFF;
        cooldown=18;
        absent=0;
    }
    return (uint8_t)count;
}
