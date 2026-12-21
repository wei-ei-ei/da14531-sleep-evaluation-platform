#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "sensor_bus.h"
#include "tmp117.h"
#include "max30102.h"
#include "lis2dw12.h"
static uint8_t acc_addr, acc[256];

static uint8_t maxreg[256], sample[6]={1,2,3,2,1,0};
static uint16_t t[16];
static int present, optical, writes;
bus_result_t bus_read(uint8_t addr, uint8_t reg, uint8_t *data, uint8_t len) {
    if (addr==acc_addr) {
        memcpy(data,acc+reg,len);
        if (reg==0x28) { assert(len==6); --acc[0x2f]; }
        return BUS_OK;
    }
    if (addr==0x57 && optical) {
        if (reg==7) {
            assert(len==6);
            memcpy(data,sample,6);
            maxreg[6]=(maxreg[6]+1)&31;
        } else memcpy(data,maxreg+reg,len);
        return BUS_OK;
    }
    if (addr!=present) return BUS_NACK;
    assert(len==2 && reg<16);
    data[0]=(uint8_t)(t[reg]>>8);
    data[1]=(uint8_t)t[reg];
    return BUS_OK;
}
bus_result_t bus_write(uint8_t addr, uint8_t reg, const uint8_t *data, uint8_t len) {
    if (addr==acc_addr) {
        assert(len==1 && acc[15]==0x44);
        acc[reg]=*data;
        return BUS_OK;
    }
    if (addr==0x57 && optical) {
        if (reg==9 && *data==0x40) memset(maxreg,0,0xFE);
        else memcpy(maxreg+reg,data,len);
        return BUS_OK;
    }
    if (addr!=present) return BUS_NACK;
    assert(reg==1 && len==2);
    t[1]=(uint16_t)((data[0]<<8)|data[1]);
    writes++;
    return BUS_OK;
}
int main(void) {
    uint8_t bytes[18]={0};
    char text[20];
    assert(tmp117_sample().centi_c==TMP117_NOT_FOUND);
    present=0x48;
    assert(tmp117_sample().centi_c==TMP117_BAD_ID && writes==0);
    t[15]=0x117;
    assert(tmp117_sample().centi_c==TMP117_NOT_READY && t[1]==0x220);
    t[0]=3045;
    assert(tmp117_sample().centi_c==2379);
    tmp117_text(tmp117_sample(),text);
    assert(strcmp(text,"0x48 23.79 C")==0);
    t[0]=0xFF80;
    assert(tmp117_sample().centi_c==-100);
    tmp117_stop();
    assert(t[1]==0x620);
    present=0x4B;
    assert(tmp117_sample().address==0x4B);
    assert(max30102_poll(bytes)==PPG_NO_ACK);
    optical=1;
    for(int i=0;i<9;i++) assert(max30102_poll(bytes)==PPG_NO_ACK);
    assert(max30102_poll(bytes)==PPG_ID_ERROR);
    max30102_stop();
    maxreg[255]=0x15;
    assert(max30102_poll(bytes)==0 && max30102_poll(bytes)==0);
    assert(maxreg[8]==0x40 && maxreg[9]==3 && maxreg[10]==0x27);
    assert(maxreg[12]==31 && maxreg[13]==31);
    maxreg[4]=2; maxreg[6]=30;
    assert(max30102_poll(bytes)==3 && maxreg[6]==1);
    assert(!memcmp(bytes,sample,6) && !memcmp(bytes+12,sample,6));
    assert(max30102_poll(bytes)==1 && maxreg[6]==2);
    maxreg[5]=1;
    assert(max30102_poll(bytes)==PPG_OVERFLOW && maxreg[9]==0x83);
    assert(tmp117_sample().centi_c==-100);
    assert(lis2dw12_poll(bytes)==ACC_MISSING);
    acc_addr=0x19;
    for(int i=0;i<9;i++) assert(lis2dw12_poll(bytes)==ACC_MISSING);
    assert(lis2dw12_poll(bytes)==ACC_BAD_ID);
    acc[15]=0x44;
    for (int a=0x19;a>=0x18;a--) {
        lis2dw12_stop();
        acc_addr=(uint8_t)a;
        assert(lis2dw12_poll(bytes)==0);
        assert(acc[0x20]==0x31 && acc[0x21]==12 && acc[0x2e]==0xc0);
        acc[0x2f]=4;
        acc[0x2d]=0x40;
        assert(lis2dw12_poll(bytes)==3 && bytes[17]==64);
        assert(lis2dw12_poll(bytes)==1 && bytes[5]==64);
        acc[0x2f]=0x40;
        assert(lis2dw12_poll(bytes)==ACC_OVERRUN && !acc[0x20] && !acc[0x2e]);
        assert(tmp117_sample().centi_c==-100);
    }
    puts("PASS: LIS2DW12, both addresses, batch, overrun, stop");
    puts("PASS: mock I2C, TMP117, MAX30102, FIFO, stop, faults");
    return 0;
}
