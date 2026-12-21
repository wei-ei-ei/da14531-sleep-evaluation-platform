# System Architecture

## Implemented in Android 1.1 and DA-SLEEP

DA14531 polls both FIFOs approximately every 100 ms and reads TMP117 every ten polls. The [Android client](../android/app/src/main/java/dev/sleep/monitor/BleLink.java) subscribes to all three notifications in sequence, then writes 01 to start. Write 00 or disconnect to stop. Sampling clocks are independent.

Service UUID is 18424398-7cbc-11e9-8f9e-2a86e4085a59.

| UUID prefix | Data | Wire format |
|---|---|---|
| 2d86686a | Control | One byte with write response |
| 15005991 | Temperature | Signed little-endian int16 in 0.01 °C. 0x8000 through 0x8003 denote missing, wrong ID, I/O error or waiting |
| 6c290d2e | PPG | Sequence, count, then big-endian 18-bit red and IR values in three bytes each |
| 772ae377 | Acceleration | Sequence, count, then XYZ as signed little-endian 16-bit words. Shift right two and multiply by 0.000244 for g |

PPG and acceleration share an 8-bit sequence per poll. Counts range from 0 to 3 at nominal 25 Hz per sensor. Counts 0x80 through 0x83 flag missing, wrong ID, I/O failure and overflow. Android plots six seconds of IR, estimates pulse over 6–8 seconds and displays the newest XYZ tuple.

## Planned extensions

The diagram and layers below describe the longer-term design. CSV, overnight logging, on-device features and sleep staging remain planned.

The platform uses the DA14531 development kit as the central BLE controller and sensor host. Sensor modules are connected through the development kit's I2C interface. The host application receives raw and processed data, stores it for replay and produces sleep-related reports.

```mermaid
flowchart TB
    SENSORS["PPG / IMU / Temperature"]
    MCU["DA14531 FCGQFN24 kit\nI2C + BLE + feature extraction"]
    APP["Phone or desktop application\nlive charts + CSV"]
    ANALYSIS["Analysis service\nHRV + sleep features"]
    POWER["Power Profiler\ncurrent and sleep-mode validation"]

    SENSORS <-->|I2C| MCU
    MCU <-->|BLE notifications and commands| APP
    APP <-->|local API or HTTPS| ANALYSIS
    POWER -.->|current trace| MCU
```

## Data layers

1. **Sensor layer**: PPG FIFO, three-axis acceleration and temperature readings.
2. **Device layer**: signal-quality checks, peak detection, RR intervals, HRV, activity counts and feature windows.
3. **Transport layer**: raw-sensor packets for diagnostics and compact feature packets for normal operation.
4. **Host layer**: live visualization, recording, replay, CSV export and analysis.

## BLE service model

| Service or characteristic | Direction | Purpose |
| --- | --- | --- |
| Raw Sensor Packet | Notify | Sequence, timestamp, raw sensor values and quality flags |
| Sleep Feature Packet | Notify | 30-second HR, HRV, motion, temperature and status summary |
| Control Command | Write | Start/stop recording and sampling-mode selection |
| Heart Rate | Notify | Standard BLE heart-rate interoperability |
| Device Status | Read / Notify | Firmware version, sensor health and packet-loss counters |

## Analysis boundary

The initial analysis targets sleep/wake state, sleep duration and related trends. Light/deep sleep classification is research-oriented and must be evaluated against reference data before any accuracy claim is made.
