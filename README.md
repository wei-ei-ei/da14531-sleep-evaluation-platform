**[简体中文](README.md) | [English](README.en.md)**

# 基于 DA14531 的低功耗智能穿戴睡眠监测系统

本项目是基于 **Renesas DA14531** 超低功耗低功耗蓝牙（BLE 5.1）平台开发的**生理体征 + 卧室微环境双域离线睡眠监测系统**。系统通过共用 I²C 总线集成 5 颗传感器，外挂 16 MB SPI Flash（W25Q128）实现上电自动脱机记录与断点续录，并配套 **Android 移动应用**与 **Web Bluetooth 桌面控制台**，支持蓝牙实时预览、增量同步、睡眠阶段分析、卧室环境评分与 CSV 数据导出。

[固件驱动](firmware/src) · [SDK 增量补丁](firmware/changes/src) · [Android 客户端](android/app/src/main/java/dev/sleep/monitor) · [Web Bluetooth 桌面端](web/index.html) · [构建与烧录](docs/build.md) · [离线解码脚本](tests/decode_w25q.py)

---

## 系统硬件原理图

> 矢量高清版见 [schematic.svg](docs/media/schematic.svg)

<p align="center">
  <img src="docs/media/schematic.png" width="100%" alt="基于 DA14531 的智能穿戴设备系统硬件原理图">
</p>

### 硬件核心组成

| 子系统 | 器件型号 | 总线与引脚 | 功能职责 |
|---|---|---|---|
| **低功耗蓝牙主控** | Renesas DA14531 (FCGQFN24) | PRO-MB 376-18-B2 + 子板 376-04-F | ARM Cortex-M0+ 16 MHz、48 KB RAM、BLE 5.1、Extended / Deep Sleep |
| **人体生理域** | MAX30102 (`0x57`) | 共用 I²C (`P0_7` SCL / `P0_8` SDA) | 25 Hz 红光/红外脉搏波采集，用于片上心率、血氧估算与佩戴识别 |
| **人体生理域** | TMP117 (`0x48`–`0x4B`) | 共用 I²C (`P0_7` / `P0_8`) | ±0.1 °C 高精度皮肤温度监测，未佩戴时自动关断 |
| **人体生理域** | LIS2DW12 (`0x19` / `0x18`) | 共用 I²C (`P0_7` / `P0_8`) | 25 Hz LP2 低功耗三轴加速度体动监测与翻身唤醒 |
| **卧室微环境域** | SHT40 (`0x44` / `0x45`) | 共用 I²C (`P0_7` / `P0_8`) | 单次触发卧室环境温度与相对湿度采集 |
| **卧室微环境域** | VEML7700 (`0x10`) | 共用 I²C (`P0_7` / `P0_8`) | 卧室环境光照强度采集（lx），每次读完立即 Shutdown |
| **外置离线存储** | W25Q128JV (16 MB) | SPI Mode 0 (`P0_6` CS / `P0_4` SCK / `P0_9` DI / `P0_11` DO) | 脱机数据持久化存储，空闲即进 `0xB9` Deep Power-Down (`< 1 µA`) |
| **板载启动存储** | MX25R2035F (2 Mbit) | SPI (`P0_1` CS / `P0_4` SCK / `P0_0` MOSI / `P0_3` MISO) | 存放 DA14531 启动固件，运行时 `P0_1` 恒高片选关闭 |

---

## 系统架构与数据链路

```mermaid
flowchart LR
    subgraph SENSORS["I²C 传感器阵列 (100 kHz)"]
        direction TB
        S1["MAX30102<br/>心率 / 血氧 / 佩戴"]
        S2["TMP117<br/>皮肤温度"]
        S3["LIS2DW12<br/>三轴体动"]
        S4["SHT40 + VEML7700<br/>室温 / 湿度 / 光照"]
    end

    subgraph MCU["DA14531 片上处理与低功耗核心"]
        direction TB
        E1["片上定点算法<br/>自相关 BPM · SpO₂ · 体动 mg"]
        E2["四级自适应低功耗状态机<br/>1s / 5s / 10s · Deep Sleep"]
        E3["20B 定长帧打包 (0xE4 + CRC-8)"]
        E1 --> E2 --> E3
    end

    subgraph FLASH["W25Q128 (16 MB 外置 Flash)"]
        F1["32B 对齐槽位 (524,288 条)<br/>开机二分查找断点续录<br/>读写结束即 0xB9 掉电"]
    end

    subgraph CLIENTS["双端交互与分析"]
        direction TB
        C1["Android App<br/>实时监控 · 增量同步<br/>睡眠分期色带 · CSV 导出"]
        C2["Web Bluetooth 桌面端<br/>Chrome/Edge 免安装直连<br/>大屏演示 · 深度休眠控制"]
    end

    SENSORS -->|"I²C 轮询 (超时保护)"| MCU
    E3 -->|"持续写入 (无论蓝牙是否连接)"| FLASH
    FLASH -->|"0xB1 增量回传 / 0xB2 擦除"| MCU
    MCU <-->|"BLE 5.1 GATT (实时播报 & 同步)"| CLIENTS
```

---

## 核心工作原理

### 1. 片上边缘计算与 20 字节紧凑帧
为避免整夜保持 BLE 连接持续透传原始波形带来的高射频功耗，核心信号处理直接运行在 DA14531 片上：
- **心率与血氧**（[oxygen.c](firmware/src/oxygen.c)）：对 25 Hz 红外/红光脉搏波执行 5 秒滑动窗去基线，采用纯定点整数自相关在 `40–188 bpm` 范围内搜索主峰得到心率（BPM），并结合红/红外 AC/DC 比值估算 SpO₂，同时通过红外幅值阈值（`IR < 5000`）判定佩戴状态。
- **体动汇总**（[user_custs1_impl.c](firmware/changes/src/user_custs1_impl.c.delta)）：基于 LIS2DW12 连续 FIFO 样本累计每秒三轴加速度变化幅值（`mg`），用于驱动低功耗状态切换与睡眠分期。
- **定长记录结构**（[environment.c](firmware/src/environment.c)）：每条记录封装为 **20 字节 `0xE4` 帧**（序号 `u24` + 开机秒数 `u24` + 标志/功耗模式 `u8` + BPM `u8` + SpO₂ `u8` + 皮肤温度 `i16` + 体动 `u16` + 光照 `u16` + 室温 `i16` + 湿度 `u8` + `CRC-8`），恰好匹配单包 BLE 默认 MTU（20 字节），无需拆包重组。

### 2. W25Q128 脱机存储与增量同步协议
- **32 字节槽位对齐**：每条 20 字节记录写入 32 字节 Flash 槽位（每页 256 字节整除为 8 槽，永不跨页编程），16 MB 总容量支持 **524,288 条**记录（1 s/条可连续录制 > 6 天，自适应睡眠模式下 > 20 天）。
- **无易失指针的断点续录**：上电或深度休眠唤醒后，通过 19 步二分查找（约 0.4 s）自动定位首个空白槽位，断电重启不丢历史记录。
- **类手环增量同步**：无论蓝牙是否连接，板载 W25Q128 全程自动写入；客户端连上后读取板载总条数，下发 `0xB1 + uint32_le(start_seq)` 仅拉取未同步的新记录，传输结束由固件发送 `0xE5` 完成帧并做逐条 CRC-8 校验；下发 `0xB2` 可非阻塞按 4 KB 扇区清空缓存。

### 3. 四级自适应低功耗状态机

```mermaid
stateDiagram-v2
    [*] --> PWR_ACTIVE: 上电自启动 / SW1 复位唤醒
    PWR_ACTIVE --> PWR_SLEEP: BLE 断开 且 佩戴静止 ≥ 30s
    PWR_SLEEP --> PWR_ACTIVE: 检测到体动 (>120mg) 或 BLE 连接
    PWR_ACTIVE --> PWR_UNWORN: 检测到离手 (IR < 5000)
    PWR_SLEEP --> PWR_UNWORN: 检测到离手
    PWR_UNWORN --> PWR_ACTIVE: 重新佩戴 或 BLE 连接
    PWR_ACTIVE --> DEEP_SLEEP: 收到 0xB4 深度休眠指令
    DEEP_SLEEP --> PWR_ACTIVE: 按 SW1/RESET 唤醒 (二分定位续录)
```

| 功耗状态 | 触发条件 | 记录周期 | 外设与 DA14531 功耗策略 |
|---|---|---|---|
| **活跃监测态 (`PWR_ACTIVE`)** | 佩戴且有体动（`> 120 mg`）或 BLE 实时预览中 | **1 s / 条** | 捕捉运动剧烈心率波动；DA14531 100 ms 间隙自动退回 `Extended Sleep`；W25Q128 写完即 `0xB9` 掉电 |
| **静息睡眠态 (`PWR_SLEEP`)** | BLE 断开 + 佩戴且连续静止 `≥ 30 s` | **5 s / 条** | **MAX30102 切换为 6 s 开 / 14 s 关（30% 占空比，光学功耗降约 70%）**；LIS2DW12 低功耗值守秒级唤醒 |
| **未佩戴节能态 (`PWR_UNWORN`)** | 连续检测无手指（`IR < 5000`） | **10 s / 条** | 自动关断 MAX30102 LED 与 TMP117（`0x0620`），仅低频单次采集 SHT40 / VEML7700 卧室环境 |
| **系统深度休眠 (`Deep Sleep`)** | 客户端下发 `0xB4` 休眠指令 | 停止采集 | 全 5 颗传感器关断 + W25Q128 `0xB9` 掉电 + `arch_set_deep_sleep` 关闭全部 RAM 与射频；`SW1/RESET` 唤醒续录 |

---

## 仓库目录结构

```text
├── firmware/
│   ├── src/                 # 独立传感器与存储驱动 (MAX30102, TMP117, LIS2DW12, SHT40/VEML7700/W25Q128, 片上心率血氧)
│   ├── changes/src/         # 基于 Renesas SDK 6.0.24.1464 的增量补丁 (.delta)
│   ├── Keil_5/              # Keil µVision 工程配置
│   └── prepare.py           # 本地合成完整 Keil 工程脚本 (不含专有 SDK 源码)
├── android/                 # Android 客户端 (BLE 实时预览、增量同步、睡眠分期色带、环境评分与 CSV 导出)
├── web/                     # Web Bluetooth 桌面控制台 (单文件免安装，支持 Chrome / Edge 直连)
├── tests/                   # 离线 Flash 解码脚本 (decode_w25q.py) 与协议/算法单元测试
├── hardware/                # PRO-MB 硬件平台与跳线说明
└── docs/                    # 系统原理图 (SVG/PNG)、架构文档、构建指南与参考文献
```

---

## 快速开始

1. **合成并编译固件**：将 Renesas `SDK_6.0.24.1464` 置于仓库同级目录，执行 `python firmware/prepare.py` 生成本地 Keil 工程并编译 `.bin`（详见 [构建与烧录指南](docs/build.md)）。烧录完成后拔掉 `J10` 的 `RxTx` 跳线帽即可支持脱机上电自录与复位唤醒。
2. **手机端使用**：在 Android Studio 中构建 `android/` 安装 APK，连接 `DA-SLEEP-LP` 即可实时预览、一键增量同步离线记录、查看睡眠分析报告与导出 CSV。
3. **电脑端 Web Bluetooth 控制台**：在 `web/` 目录下执行 `python -m http.server 8080`，用 Chrome / Edge 访问 `http://localhost:8080` 即可直连板子并进行大屏演示与深度休眠控制。

---

## 使用边界与声明

本项目为嵌入式低功耗架构与多模态睡眠监测研究原型，**不用于任何医学诊断、治疗或临床决策**。心率、血氧估算、皮肤温度及睡眠分期结果仅作工程评估参考。第三方 SDK、传感器数据手册与参考文献分别遵循其原有许可协议。
