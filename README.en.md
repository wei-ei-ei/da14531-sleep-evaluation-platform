**[简体中文](README.md) | [English](README.en.md)**

# DA14531 Ultra-Low-Power Wearable Sleep Monitoring System

An ultra-low-power **dual-domain (physiological + bedroom micro-environment) offline sleep monitoring platform** built on the **Renesas DA14531** BLE 5.1 SoC. Five I²C sensors share a single bus while an external 16 MB SPI Flash (**W25Q128JV**) provides autonomous boot-time logging and crash-safe resume. Both an **Android companion app** and a zero-install **Web Bluetooth desktop console** support real-time telemetry, smartwatch-style incremental sync, sleep-stage estimation, bedroom environment scoring, and CSV export.

[Firmware Drivers](firmware/src) · [SDK Delta Patches](firmware/changes/src) · [Android App](android/app/src/main/java/dev/sleep/monitor) · [Web Bluetooth Console](web/index.html) · [Build & Flash](docs/build.md) · [Flash Decoder](tests/decode_w25q.py)

---

## System Hardware Schematic

> Vector source: [schematic.svg](docs/media/schematic.svg)

<p align="center">
  <img src="docs/media/schematic.png" width="100%" alt="DA14531 Wearable Sleep Monitoring System Hardware Schematic">
</p>

### Hardware Overview

| Subsystem | Device | Bus & Pins | Role |
|---|---|---|---|
| **BLE MCU** | Renesas DA14531 (FCGQFN24) | PRO-MB 376-18-B2 + DB 376-04-F | ARM Cortex-M0+ 16 MHz, 48 KB RAM, BLE 5.1, Extended / Deep Sleep |
| **Physiology** | MAX30102 (`0x57`) | Shared I²C (`P0_7` SCL / `P0_8` SDA) | 25 Hz Red/IR PPG for on-chip HR, SpO₂ estimation, and wear detection |
| **Physiology** | TMP117 (`0x48`–`0x4B`) | Shared I²C (`P0_7` / `P0_8`) | ±0.1 °C skin temperature, auto-shutdown when unworn |
| **Physiology** | LIS2DW12 (`0x19` / `0x18`) | Shared I²C (`P0_7` / `P0_8`) | 25 Hz LP2 3-axis accelerometer for motion intensity and wake-on-motion |
| **Environment** | SHT40 (`0x44` / `0x45`) | Shared I²C (`P0_7` / `P0_8`) | On-demand bedroom ambient temperature & relative humidity |
| **Environment** | VEML7700 (`0x10`) | Shared I²C (`P0_7` / `P0_8`) | Ambient illuminance (lx), immediately shut down after each reading |
| **Offline Storage** | W25Q128JV (16 MB) | SPI Mode 0 (`P0_6` CS / `P0_4` SCK / `P0_9` DI / `P0_11` DO) | Autonomous offline log storage with `0xB9` Deep Power-Down (`< 1 µA`) |
| **Boot Flash** | MX25R2035F (2 Mbit) | SPI (`P0_1` CS / `P0_4` SCK / `P0_0` MOSI / `P0_3` MISO) | Onboard firmware boot flash (`P0_1` held HIGH at runtime) |

---

## System Architecture & Data Pipeline

```mermaid
flowchart LR
    subgraph SENSORS["Shared I²C Sensor Array (100 kHz)"]
        direction TB
        S1["MAX30102<br/>HR / SpO₂ / Wear"]
        S2["TMP117<br/>Skin Temp"]
        S3["LIS2DW12<br/>3-Axis Motion"]
        S4["SHT40 + VEML7700<br/>Temp / RH / Lux"]
    end

    subgraph MCU["DA14531 Edge Compute & Power Manager"]
        direction TB
        E1["Fixed-Point DSP<br/>Autocorr BPM · SpO₂ · Motion mg"]
        E2["4-Level Adaptive Power FSM<br/>1s / 5s / 10s · Deep Sleep"]
        E3["20B Compact Frame (0xE4 + CRC-8)"]
        E1 --> E2 --> E3
    end

    subgraph FLASH["W25Q128 (16 MB External Flash)"]
        F1["32B Aligned Slots (524,288 records)<br/>19-step Binary Search Boot Resume<br/>0xB9 Deep Power-Down after I/O"]
    end

    subgraph CLIENTS["Dual Clients & Analytics"]
        direction TB
        C1["Android App<br/>Live View · Incremental Sync<br/>Hypnogram · Env Score · CSV"]
        C2["Web Bluetooth Console<br/>Zero-Install Chrome/Edge<br/>Live Demo · Deep Sleep Control"]
    end

    SENSORS -->|"Bounded I²C Polling"| MCU
    E3 -->|"Continuous Logging (BLE-independent)"| FLASH
    FLASH -->|"0xB1 Incremental Sync / 0xB2 Erase"| MCU
    MCU <-->|"BLE 5.1 GATT"| CLIENTS
```

---

## Core Design Principles

### 1. On-Chip Edge Compute & 20-Byte Compact Record
- **Heart Rate & SpO₂** ([oxygen.c](firmware/src/oxygen.c)): Fixed-point 5-second sliding baseline removal and autocorrelation peak search (`40–188 bpm`) on 25 Hz IR/Red PPG samples, plus AC/DC ratio SpO₂ estimation and wear detection (`IR < 5000`).
- **Motion Metric** ([user_custs1_impl.c](firmware/changes/src/user_custs1_impl.c.delta)): Accumulates per-second 3-axis acceleration delta (`mg`) from LIS2DW12 FIFO samples.
- **Zero-Fragmentation Frame** ([environment.c](firmware/src/environment.c)): Every record is packed into **20 bytes (`0xE4` + CRC-8)** containing sequence ID, uptime seconds, flags/power mode, BPM, SpO₂, skin temperature, motion intensity, lux, ambient temp, and RH — fitting directly inside one default BLE MTU notification.

### 2. Autonomous W25Q128 Storage & Incremental Sync
- **32-Byte Aligned Slots**: 8 slots per 256-byte page (never crosses a page boundary), holding **524,288 records** (> 6 days at 1 Hz continuous, > 20 days in adaptive sleep mode).
- **Stateless Crash-Safe Resume**: On boot or reset wake, a 19-step binary search (~0.4 s) locates the first blank slot with zero data loss.
- **Incremental Sync & Non-Blocking Erase**: Logging runs continuously regardless of BLE connection state. Connected clients issue `0xB1 + uint32_le(start_seq)` to fetch only unsynced records (terminated by `0xE5`), or `0xB2` for non-blocking 4 KB sector erase.

### 3. Four-Level Adaptive Low-Power State Machine

```mermaid
stateDiagram-v2
    [*] --> PWR_ACTIVE: Boot / SW1 Reset Wake
    PWR_ACTIVE --> PWR_SLEEP: BLE Disconnected & Still ≥ 30s
    PWR_SLEEP --> PWR_ACTIVE: Motion (>120mg) or BLE Connected
    PWR_ACTIVE --> PWR_UNWORN: Off-Finger (IR < 5000)
    PWR_SLEEP --> PWR_UNWORN: Off-Finger
    PWR_UNWORN --> PWR_ACTIVE: Worn or BLE Connected
    PWR_ACTIVE --> DEEP_SLEEP: 0xB4 Deep Sleep Command
    DEEP_SLEEP --> PWR_ACTIVE: SW1/RESET Wake (Resume from Flash)
```

| Power State | Trigger | Log Period | DA14531 & Peripheral Strategy |
|---|---|---|---|
| **Active (`PWR_ACTIVE`)** | Worn + motion (`> 120 mg`) or BLE live view | **1 s** | Full-rate capture for exercise HR swings; `Extended Sleep` between 100 ms ticks; W25Q128 `0xB9` power-down after each write |
| **Sleep (`PWR_SLEEP`)** | BLE disconnected + worn & still `≥ 30 s` | **5 s** | **MAX30102 6 s ON / 14 s OFF (30% duty cycle, ~70% optical power reduction)**; LIS2DW12 wakes instantly on motion |
| **Unworn (`PWR_UNWORN`)** | Off-finger (`IR < 5000` for 1 s) | **10 s** | Shuts down MAX30102 LEDs and TMP117 (`0x0620`); logs bedroom micro-environment only |
| **Deep Sleep (`0xB4`)** | Host command `0xB4` | Stopped | All 5 sensors + W25Q128 powered down; `arch_set_deep_sleep` disables all RAM & RF; `SW1/RESET` wakes and resumes |

---

## Quick Start

1. **Firmware**: Place Renesas `SDK_6.0.24.1464` alongside this repository, run `python firmware/prepare.py`, and build in Keil µVision (see [docs/build.md](docs/build.md)). Remove the `J10 RxTx` jumper after flashing for normal reset wake.
2. **Android App**: Build `android/` in Android Studio to install the companion app for live view, incremental sync, sleep-stage report, and CSV export.
3. **Web Bluetooth Console**: Run `python -m http.server 8080` inside `web/` and open `http://localhost:8080` in Chrome or Edge.

---

## Intended Use & Disclaimer

This repository is an engineering evaluation and research prototype and is **not intended for medical diagnosis, treatment, or clinical decision-making**. Third-party SDKs, datasheets, and literature remain governed by their respective licenses.
