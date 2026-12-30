# Hardware Platform

## Base platform

The board in use is the Renesas DA14531 Development Kit Pro, not the SmartBond TINY Module kit.

- Motherboard: DA145xx DEVKT-P PRO-MB, PCB 376-18-B2.
- Daughterboard: DA14531 FCGQFN24 PRO-DB, PCB 376-04-F.
- SPI flash: Macronix MX25R2035, 2 Mbit, soldered on the motherboard. The daughterboard has no flash of its own.
- SWD, single-wire UART, reset and a user LED are on the motherboard.
- The motherboard MikroBUS footprints are not populated. External sensors wire to the pin headers.

PCB 376-25-C is a different product, the DA14531 module daughterboard. Its flash is inside the shielded module, so its motherboard jumper map is not valid on 376-04-F.

## Programming jumpers

SmartSnippets Toolbox 5.0.22 programs this pair over single-wire UART on P0_5, COM port of the FTDI UART channel. In Board Setup, set both UART pins to P0_5. SPI pins stay at CLK P0_4, CS P0_1, MOSI P0_0, MISO P0_3.

Motherboard jumpers required to program the flash:

| Header | Setting [System schematic](../docs/media/schematic.png) · [Ground pin diagram](pro-mb-gnd.png)

| PRO-MB marking | DA14531 | TMP117 | MAX30102 module | LIS2DW12 SEN0409 |
|---|---|---|---|---|
| P27 | P0_7 | SCL | SCL | C |
| P28 | P0_8 | SDA | SDA | D |
| Verified 3.3 V rail | Supply | VCC | VIN | + |
| GND | Ground | GND | GND | − |
| 7-bit address | | 0x48–0x4B | 0x57 | 0x19 or 0x18 |

Use the silkscreen labels P27 and P28. J18 SCL on P0_2 is a different signal. Disconnect power before wiring. Check the supply, I/O voltage and combined pull-ups. Leave TMP117 ALERT and MAX30102 INT, RD and IRD open. The Gravity board uses polling.

## Reference documents

- UM-B-114, DA14531 Development Kit Pro Hardware User Manual. It covers motherboard 376-18-B and daughterboard 376-04-F.
- Daughterboard schematic 376-04-F, published by Renesas.
- [Reference index](../references/README.md).
