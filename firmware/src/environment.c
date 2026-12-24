#include "environment.h"
#include "sensor_bus.h"
#include <string.h>

// External W25Q128, SPI Mode 0, 32-byte slots (20-byte 0xE4 record + CRC8).
// Uses 0xB9 Deep Power-Down between accesses to minimize standby current (<1 uA).
#ifndef ENV_TEST
#include "gpio.h"
static void select_log(int on)
{
    if (on) GPIO_SetInactive(GPIO_PORT_0, GPIO_PIN_6);
    else GPIO_SetActive(GPIO_PORT_0, GPIO_PIN_6);
}
static uint8_t shift(uint8_t out)
{
    uint8_t in = 0;
    for (unsigned bit = 0; bit < 8; bit++) {
        if (out & 128) GPIO_SetActive(GPIO_PORT_0, GPIO_PIN_9);
        else GPIO_SetInactive(GPIO_PORT_0, GPIO_PIN_9);
        GPIO_SetActive(GPIO_PORT_0, GPIO_PIN_4);
        in = (uint8_t)((in << 1) | GPIO_GetPinStatus(GPIO_PORT_0, GPIO_PIN_11));
        GPIO_SetInactive(GPIO_PORT_0, GPIO_PIN_4);
        out <<= 1;
    }
    return in;
}
#endif

static uint8_t crc8(const uint8_t *p, unsigned n)
{
    uint8_t c = 255;
    while (n--) {
        c ^= *p++;
        for (int i = 0; i < 8; i++)
            c = (uint8_t)((c << 1) ^ ((c & 128) ? 0x31 : 0));
    }
    return c;
}

static void put16(uint8_t *p, uint16_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); }
static void put24(uint8_t *p, uint32_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); p[2] = (uint8_t)(v >> 16); }
static void put32(uint8_t *p, uint32_t v) { put16(p, (uint16_t)v); put16(p + 2, (uint16_t)(v >> 16)); }

static void flash_wake(void)
{
    select_log(1);
    shift(0xAB); // Release Power-Down
    select_log(0);
    // W25Q128 tRES1 max is 3 us; ~40 volatile iterations at 16 MHz >= 10 us.
    for (volatile unsigned i = 0; i < 48; ++i) {}
}

static void flash_sleep(void)
{
    select_log(1);
    shift(0xB9); // Deep Power-Down (<1 uA)
    select_log(0);
}

static uint8_t cmd1(uint8_t op)
{
    select_log(1);
    shift(op);
    uint8_t v = shift(255);
    select_log(0);
    return v;
}

static void slot_io(uint8_t op, uint32_t index, uint8_t *buf)
{
    uint32_t addr = index * 32u;
    select_log(1);
    shift(op);
    shift((uint8_t)(addr >> 16));
    shift((uint8_t)(addr >> 8));
    shift((uint8_t)addr);
    for (int i = 0; i < 20; i++) {
        if (op == 0x03) buf[i] = shift(255);
        else shift(buf[i]);
    }
    select_log(0);
}

static uint8_t state, capacity, record[20], waits, light_bus, sht_bus;
static uint8_t lux_ok, sht_ok, rh_pct;
static uint16_t lux_raw, rh_x100;
static int16_t air_c;
static uint32_t count, upper, limit;
static uint32_t erase_sec, erase_end_sec;
static uint8_t jedec[3], session_id[3];

static int is_blank(const uint8_t *b)
{
    for (int i = 0; i < 20; i++) if (b[i] != 255) return 0;
    return 1;
}

static int is_valid_rec(const uint8_t *b)
{
    return b[0] == 0xE4 && crc8(b, 19) == b[19];
}

static void read_id(uint8_t *id)
{
    select_log(1);
    shift(0x9F);
    for (unsigned i = 0; i < 3; i++) id[i] = shift(255);
    select_log(0);
}

static int identified(void)
{
    uint8_t check[3];
    flash_wake();
    read_id(jedec);
    read_id(check);
    if (memcmp(check, jedec, 3)) { state = FLASH_UNSTABLE; return 0; }
    if (jedec[0] == 0 || jedec[0] == 255) { state = FLASH_ABSENT; return 0; }
    // Winbond W25Q128JV IQ/JQ = EF4018, IM/JM = EF7018 (also supports W25Q40..W25Q128).
    if (jedec[0] != 0xEF || !((jedec[1] == 0x40 && jedec[2] >= 0x13 && jedec[2] <= 0x18)
                           || (jedec[1] == 0x70 && jedec[2] == 0x18))) {
        state = FLASH_UNSUPPORTED;
        return 0;
    }
    capacity = jedec[2];
    return 1;
}

void env_boot_init(void)
{
    count = capacity = 0;
    lux_ok = sht_ok = light_bus = sht_bus = 0;
    if (identified()) {
        memcpy(session_id, jedec, 3);
        // 32 bytes per slot => total slots = 2^(capacity - 5)
        limit = upper = 1u << (capacity - 5);
        state = FLASH_SCAN;
        // Keep awake during brief SCAN (finishes in ~0.5 s)
    }
}

void env_stop_sensors(void)
{
    uint8_t shutdown[2] = {1, 0};
    if (light_bus) bus_write(0x10, 0, shutdown, 2);
    light_bus = 0;
    sht_bus = 0;
}

void env_measure_start(void)
{
    sht_bus = bus_command(0x44, 0xFD) == BUS_OK ? 0x44 :
              bus_command(0x45, 0xFD) == BUS_OK ? 0x45 : 0;
    uint8_t config[2] = {0, 0}; // gain x1, integration 100 ms
    light_bus = bus_write(0x10, 0, config, 2) == BUS_OK;
}

void env_sample_sensors(void)
{
    uint8_t b[6];
    lux_ok = 0;
    if (light_bus && bus_read(0x10, 4, b, 2) == BUS_OK && (b[0] != 255 || b[1] != 255)) {
        lux_ok = 1;
        lux_raw = (uint16_t)(b[0] + 256u * b[1]);
    }
    uint8_t shutdown[2] = {1, 0};
    if (light_bus) bus_write(0x10, 0, shutdown, 2);
    light_bus = 0;

    sht_ok = 0;
    if (sht_bus && bus_receive(sht_bus, b, 6) == BUS_OK &&
        crc8(b, 2) == b[2] && crc8(b + 3, 2) == b[5]) {
        int t = (b[0] * 256 + b[1]), h = (b[3] * 256 + b[4]);
        t = (17500 * t + 32767) / 65535 - 4500;
        h = (12500 * h + 32767) / 65535 - 600;
        if (h < 0) h = 0;
        if (h > 10000) h = 10000;
        air_c = (int16_t)t;
        rh_x100 = (uint16_t)h;
        rh_pct = (uint8_t)((h + 50) / 100);
        sht_ok = 1;
    }
    sht_bus = 0;
}

void env_tick(void)
{
    uint8_t b[20];
    if (state == FLASH_SCAN) {
        // Run up to 5 binary-search probes per 100 ms tick (~0.4 s total scan)
        for (int step = 0; step < 5 && count < upper && state == FLASH_SCAN; ++step) {
            uint32_t mid = (count + upper) / 2;
            slot_io(0x03, mid, b);
            if (is_blank(b)) upper = mid;
            else if (is_valid_rec(b)) count = mid + 1;
            else state = FLASH_FOREIGN;
        }
        if (state == FLASH_SCAN && count == upper) {
            state = (count >= limit) ? FLASH_FULL : FLASH_READY;
            flash_sleep();
        } else if (state == FLASH_FOREIGN) {
            flash_sleep();
        }
    } else if (state == FLASH_VERIFY) {
        if (cmd1(0x05) & 1) {
            if (++waits > 5) { state = FLASH_ERROR; flash_sleep(); }
            return;
        }
        slot_io(0x03, count, b);
        if (memcmp(b, record, 20)) {
            state = FLASH_ERROR;
            flash_sleep();
            return;
        }
        count++;
        state = (count >= limit) ? FLASH_FULL : FLASH_READY;
        flash_sleep();
    } else if (state == FLASH_ERASING) {
        if (cmd1(0x05) & 1) return; // wait for sector erase WIP=0 (~45 ms)
        if (erase_sec < erase_end_sec) {
            uint32_t addr = erase_sec * 4096u;
            select_log(1); shift(0x06); select_log(0); // WREN
            if ((cmd1(0x05) & 3) != 2) {
                state = FLASH_ERROR;
                flash_sleep();
                return;
            }
            select_log(1);
            shift(0x20); // 4 KB Sector Erase
            shift((uint8_t)(addr >> 16));
            shift((uint8_t)(addr >> 8));
            shift((uint8_t)addr);
            select_log(0);
            erase_sec++;
        } else {
            count = 0;
            state = FLASH_READY;
            flash_sleep();
        }
    }
}

void env_log_record(uint32_t uptime_s, uint8_t bpm, uint8_t spo2,
                    int16_t skin_c, uint8_t skin_ok, uint16_t motion_mg,
                    uint8_t worn, uint8_t pwr_mode)
{
    if (state != FLASH_READY) return;
    if (count >= limit) { state = FLASH_FULL; return; }

    flash_wake();
    if (cmd1(0x05) & 1) { state = FLASH_ERROR; flash_sleep(); return; }

    uint8_t b[20];
    slot_io(0x03, count, b);
    if (!is_blank(b)) { state = FLASH_FOREIGN; flash_sleep(); return; }

    uint8_t flags = (uint8_t)((lux_ok ? 1 : 0) |
                              (sht_ok ? 2 : 0) |
                              (skin_ok ? 4 : 0) |
                              (worn ? 8 : 0) |
                              ((pwr_mode & 3) << 4));
    record[0] = 0xE4;
    put24(record + 1, count);
    put24(record + 4, uptime_s);
    record[7] = flags;
    record[8] = bpm;
    record[9] = spo2;
    put16(record + 10, (uint16_t)skin_c);
    put16(record + 12, motion_mg);
    put16(record + 14, lux_ok ? lux_raw : 0);
    put16(record + 16, sht_ok ? (uint16_t)air_c : 0);
    record[18] = sht_ok ? rh_pct : 0;
    record[19] = crc8(record, 19);

    select_log(1); shift(0x06); select_log(0); // WREN
    if ((cmd1(0x05) & 3) != 2) { state = FLASH_ERROR; flash_sleep(); return; }
    slot_io(0x02, count, record); // Page Program (20 bytes within 32-byte slot)
    waits = 0;
    state = FLASH_VERIFY;
}

void env_fill_packet(uint8_t *p, uint8_t pwr_mode, uint8_t bpm)
{
    p[3] = (uint8_t)(0x60 | (lux_ok ? 1 : 0) | (sht_ok ? 2 : 0) | ((pwr_mode & 3) << 2));
    if (lux_ok) put16(p + 4, lux_raw);
    if (sht_ok) { put16(p + 6, (uint16_t)air_c); put16(p + 8, rh_x100); }
    p[10] = state;
    if (state == FLASH_ABSENT || state == FLASH_UNSUPPORTED || state == FLASH_UNSTABLE) {
        memcpy(p + 11, jedec, 3);
        p[14] = 0x9F;
        p[15] = 0;
    } else {
        p[11] = bpm;
        put32(p + 12, count);
    }
}

uint32_t env_record_count(void) { return count; }
uint8_t env_flash_state(void) { return state; }

int env_read_record(uint32_t index, uint8_t out[20])
{
    if (state != FLASH_READY && state != FLASH_FULL) return 0;
    if (index >= count) return 0;
    flash_wake();
    slot_io(0x03, index, out);
    flash_sleep();
    return is_valid_rec(out);
}

void env_erase_start(void)
{
    if (!identified()) return;
    // Erase all used 4 KB sectors (128 slots/sector); if FOREIGN, erase first 4 sectors (16 KB)
    // to clear legacy E3 test records or corrupted head.
    if (state == FLASH_FOREIGN || count == 0) {
        erase_end_sec = 4;
    } else {
        erase_end_sec = ((count - 1) / 128u) + 1u;
    }
    erase_sec = 0;
    state = FLASH_ERASING;
    // Flash stays awake until ERASING completes in env_tick().
}

void env_enter_deep_sleep(void)
{
    env_stop_sensors();
    flash_sleep();
}
