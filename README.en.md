**[简体中文](README.md) | [English](README.en.md)**

# DA14531 Sleep Sensing Evaluation Platform

DA14531 Sleep Sensing Evaluation Platform is an engineering project built around the Renesas DA14531 Development Kit Pro (motherboard 376-18-B2, daughterboard 376-04-F). Three sensors share one I²C bus. The DA14531 streams temperature, optical samples and acceleration over BLE. Android estimates heart rate from infrared samples and displays all three streams together.

**Bench demonstration · 21 December 2026** · [30-second recording](docs/media/android.mp4) · [Results](docs/validation.md) · [Build and test](docs/build.md)

At ten seconds the phone showed **80 bpm**, **26.89 °C** and **−0.07 / −0.95 / −0.35 g**. The demonstration covers concurrent acquisition and foreground display. Accuracy, overnight logging and sleep staging remain open work.

[Drivers](firmware/src) · [SDK integration](firmware/changes/src) · [Android 1.1](android/app/src/main/java/dev/sleep/monitor) · [Tests](tests)

| Android 1.1 | DA14531 bench wiring |
|:---:|:---:|
| <img src="docs/media/monitor.png" width="234" alt="Android"> | <img src="docs/media/bench.jpg" width="595" alt="DA14531"> |

## Repository contents

- [Project overview](docs/project-overview.md)
- [System architecture](docs/architecture.md)
- [Hardware platform](hardware/README.md)
- [Firmware and SDK references](docs/firmware-references.md)
- [Related research literature](docs/literature.md)
- [Reference index](references/README.md)

## Intended use and limits

This project is for engineering evaluation, education and research prototyping. It is not intended for diagnosis, treatment or clinical decision-making. Heart rate, SpO2, temperature and sleep-stage outputs must not be presented as medical conclusions without appropriate validation and regulatory review.

## License and third-party material

No open-source license has been applied to the original project material yet. Third-party SDKs, datasheets and papers remain subject to their own licenses and terms.
