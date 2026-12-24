**[简体中文](README.md) | [English](README.en.md)**

# DA14531 睡眠生理采集与算法验证平台

本项目围绕 Renesas DA14531 Development Kit Pro（主板 376-18-B2，子板 376-04-F）。TMP117、MAX30102 和 LIS2DW12 共用一条 I²C 总线。DA14531 通过 BLE 发送数据，安卓应用「眠测」实时显示温度、脉搏波和三轴加速度，并从红外信号估算心率。

**2026 年 12 月 24 日 · 六模块离线同步与多级低功耗版（v4.1）实板验证通过**

在三传感器基础平台上扩展接入 **SHT40**（室温/湿度）、**VEML7700**（卧室光照）与 **W25Q128**（16 MB 外置 SPI Flash），实现脱离手机的边缘离线监测原型：
- **上电自动脱机录制**：开机自动扫描 W25Q128 断点续录，手机断开蓝牙后后台继续采集写入，单条 20 字节定长记录含 CRC-8 校验（32 字节槽位，16 MB 可存 524,288 条）。
- **DA14531 片上算法**：片上自相关计算心率（40~188 bpm）、血氧估算、佩戴状态与三轴体动强度（`mg`）。
- **多级自适应低功耗**：活跃/运动期 **1 s/条** 捕捉剧烈心率波动；静息连续静止 ≥ 30 s 自动切换 **5 s/条** 且 `MAX30102` 进入 **6 s 开 / 14 s 关** 占空比节能；未佩戴自动关断光学与体温传感器（10 s/条环境记录）；W25Q128 每次读写后立刻进 `0xB9` Deep Power-Down；支持 App 一键触发 DA14531 **Deep Sleep**（按 `SW1/RESET` 唤醒续录）。
- **增量同步与睡眠报告**：手机连接后一键增量同步未同步新数据（`0xB1`）或清空板载缓存（`0xB2`），自动生成生理指标摘要、睡眠阶段色带（Hypnogram）、卧室微环境评分与 CSV 导出。

**2026 年 12 月 21 日 · 三传感器实板联调通过**　[30 秒实测录屏](docs/media/android.mp4) · [验证记录](docs/validation.md) · [编译与烧录](docs/build.md)

录屏第 10 秒，手机同时显示 **80 bpm**、**26.89 °C** 和 **−0.07 / −0.95 / −0.35 g**。本次验证覆盖三路采集、传输和前台显示。测量精度、整夜记录和睡眠分期仍需独立验证。

[传感器驱动](firmware/src) · [SDK 集成改动](firmware/changes/src) · [安卓端 1.1](android/app/src/main/java/dev/sleep/monitor) · [自动化测试](tests)

| 眠测 Android 1.1 | 开发板与面包板接线 |
|:---:|:---:|
| <img src="docs/media/monitor.png" width="234" alt="Android"> | <img src="docs/media/bench.jpg" width="595" alt="DA14531"> |

## 仓库内容

- [中文项目概述](docs/project-overview.zh-CN.md)
- [系统架构](docs/architecture.md)
- [硬件平台](hardware/README.md)
- [固件与 SDK 参考](docs/firmware-references.md)
- [中文相关研究文献](docs/literature.zh-CN.md)
- [资料索引](references/README.md)

## 使用边界

本项目用于工程评估、教学和研究原型。它不用于疾病诊断、治疗或临床决策。心率、血氧、温度和睡眠阶段结果，在没有完成适当验证和法规审查前，不得作为医学结论发布。

## 许可与第三方资料

项目原创内容目前尚未指定开源许可证。第三方 SDK、数据手册和论文分别遵循其原有许可和使用条款。
