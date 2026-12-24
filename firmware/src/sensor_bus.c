#include "sensor_bus.h"
#include "i2c.h"

/* The SDK sets up the 100 kHz I2C master in periph_init(). The normal
 * synchronous SDK calls have unbounded waits on a stuck bus. Limit polling
 * here so a disconnected module cannot indefinitely stall the BLE task. */
#define POLL_LIMIT 3000u

static int controller_ready(i2c_controller_t state)
{
    i2c_set_controller_status(state);
    for (unsigned n = 0; n < POLL_LIMIT; ++n) {
        if (GetBits16(I2C_ENABLE_STATUS_REG, IC_EN) == (unsigned)state)
            return 1;
    }
    return 0;
}

/* Each sensor uses a one-byte register pointer. At most six data bytes,
 * with one STOP per transaction even for the MAX30102 FIFO register. */
static bus_result_t transfer(uint8_t addr, uint8_t reg, uint8_t *rx,
                             const uint8_t *tx, uint8_t len, int raw)
{
    if (len == 0 || len > 6 || (!rx && !tx)) return BUS_FAULT;
    if (!controller_ready(I2C_CONTROLLER_DISABLE)) return BUS_FAULT;
    i2c_set_target_address(addr);
    i2c_reset_int_all();
    if (!controller_ready(I2C_CONTROLLER_ENABLE)) return BUS_FAULT;
    unsigned queued = 0, received = 0;
    if (!raw) i2c_write_byte(reg);
    for (unsigned n = 0; n < POLL_LIMIT; ++n) {
        uint16_t flags = i2c_get_raw_int_state();
        if (flags & I2C_INT_TX_ABORT) {
            i2c_abort_t cause = i2c_get_abort_source();
            i2c_reset_int_tx_abort();
            return (cause & I2C_ABORT_7B_ADDR_NO_ACK) ? BUS_NACK : BUS_FAULT;
        }
        if (flags & (I2C_INT_TX_OVERFLOW | I2C_INT_RX_OVERFLOW)) break;
        if (queued < len && i2c_is_tx_fifo_not_full()) {
            uint16_t cmd = rx ? (I2C_CMD | (queued || raw ? 0 : I2C_RESTART)) : tx[queued];
            if (++queued == len) cmd |= I2C_STOP;
            i2c_write_byte(cmd);
        }
        if (rx && received < len && i2c_get_rx_fifo_level())
            rx[received++] = i2c_read_byte();
        if (queued == len && (!rx || received == len) &&
            (flags & I2C_INT_STOP_DETECTED) && !i2c_is_master_busy())
            return BUS_OK;
    }
    i2c_set_controller_status(I2C_CONTROLLER_DISABLE);
    return BUS_FAULT;
}

bus_result_t bus_read(uint8_t a, uint8_t reg, uint8_t *data, uint8_t n)
{
    return transfer(a, reg, data, 0, n, 0);
}

bus_result_t bus_write(uint8_t a, uint8_t reg, const uint8_t *data, uint8_t n)
{
    return transfer(a, reg, 0, data, n, 0);
}


bus_result_t bus_command(uint8_t addr, uint8_t cmd)
{
    return transfer(addr, 0, 0, &cmd, 1, 1);
}
bus_result_t bus_receive(uint8_t addr, uint8_t *data, uint8_t len)
{
    return transfer(addr, 0, data, 0, len, 1);
}
