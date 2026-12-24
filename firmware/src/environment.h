#pragma once
#include <stdint.h>

enum {
    PWR_UNWORN = 0,
    PWR_ACTIVE = 1,
    PWR_SLEEP  = 2,
};

enum {
    FLASH_ABSENT = 0,
    FLASH_SCAN,
    FLASH_READY,
    FLASH_VERIFY,
    FLASH_FULL,
    FLASH_FOREIGN,
    FLASH_ERROR,
    FLASH_UNSUPPORTED,
    FLASH_UNSTABLE,
    FLASH_ERASING,
};

void env_boot_init(void);
void env_stop_sensors(void);
void env_measure_start(void);
void env_tick(void);
void env_sample_sensors(void);

// Append one 20-byte 0xE4 record to W25Q128 (if state == FLASH_READY).
void env_log_record(uint32_t uptime_s, uint8_t bpm, uint8_t spo2,
                    int16_t skin_c, uint8_t skin_ok, uint16_t motion_mg,
                    uint8_t worn, uint8_t pwr_mode);

// Fill 16-byte BLE status/environment notification frame.
void env_fill_packet(uint8_t *frame, uint8_t pwr_mode, uint8_t bpm);

// Sync & erase helpers
uint32_t env_record_count(void);
uint8_t env_flash_state(void);
int env_read_record(uint32_t index, uint8_t out[20]);
void env_erase_start(void);
void env_enter_deep_sleep(void);
