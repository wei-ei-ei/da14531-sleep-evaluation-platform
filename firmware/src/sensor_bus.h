#ifndef SENSOR_BUS_H
#define SENSOR_BUS_H
#include <stdint.h>
typedef enum { BUS_OK, BUS_NACK, BUS_FAULT } bus_result_t;
bus_result_t bus_read(uint8_t addr, uint8_t reg, uint8_t *data, uint8_t len);
bus_result_t bus_write(uint8_t addr, uint8_t reg, const uint8_t *data, uint8_t len);
bus_result_t bus_command(uint8_t addr, uint8_t cmd);
bus_result_t bus_receive(uint8_t addr, uint8_t *data, uint8_t len);
#endif
