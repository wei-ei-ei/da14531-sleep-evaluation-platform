#include "lis2dw12.h"
#include "sensor_bus.h"

enum { WHO=0x0F, CTRL1=0x20, CTRL2=0x21, CTRL6=0x25, XYZ=0x28,
       FIFO_CTRL=0x2E, FIFO_SAMPLES=0x2F };
static uint8_t addr, retry, error, empty;

static int set(uint8_t reg, uint8_t value)
{
    uint8_t check;
    return bus_write(addr,reg,&value,1)==BUS_OK &&
           bus_read(addr,reg,&check,1)==BUS_OK && check==value;
}

void lis2dw12_stop(void)
{
    if (addr) {
        uint8_t off=0;
        bus_write(addr,CTRL1,&off,1);
        bus_write(addr,FIFO_CTRL,&off,1);
    }
    addr=retry=empty=0;
}

static uint8_t fail(uint8_t code)
{
    lis2dw12_stop();
    retry=9;
    error=code;
    return code;
}

uint8_t lis2dw12_poll(uint8_t data[18])
{
    if (retry) { --retry; return error; }
    if (!addr) {
        uint8_t fault=ACC_MISSING;
        for (unsigned i=0;i<2;i++) {
            uint8_t id, a=(uint8_t)(0x19-i);
            bus_result_t s=bus_read(a,WHO,&id,1);
            if (s==BUS_NACK) continue;
            if (s!=BUS_OK) { fault=ACC_IO; continue; }
            if (id!=0x44) { fault=ACC_BAD_ID; continue; }
            addr=a;
            break;
        }
        if (!addr) return fail(fault);
        // Stop, flush, BDU + address increment, +/-2 g, continuous FIFO, 25 Hz LP2.
        if (!set(CTRL1,0) || !set(FIFO_CTRL,0) || !set(CTRL2,0x0C) ||
            !set(CTRL6,0) || !set(FIFO_CTRL,0xC0) || !set(CTRL1,0x31))
            return fail(ACC_IO);
        return 0;
    }
    uint8_t status;
    if (bus_read(addr,FIFO_SAMPLES,&status,1)!=BUS_OK) return fail(ACC_IO);
    if (status&0x40) return fail(ACC_OVERRUN);
    uint8_t n=status&0x3F;
    if (!n) return ++empty>=10 ? fail(ACC_IO) : 0;
    empty=0;
    if (n>3) n=3;
    for (unsigned i=0;i<n;i++)
        if (bus_read(addr,XYZ,data+6*i,6)!=BUS_OK) return fail(ACC_IO);
    return n;
}
