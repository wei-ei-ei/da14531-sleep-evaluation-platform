# 构建与测试 / Build and test

## DA14531

Install Renesas SDK 6.0.24.1464 separately. Keep the SDK and this checkout side by side. Run the commands from the repository root with Python 3.9+.

```text
workspace/
  SDK_6.0.24.1464/DA145xx_SDK/6.0.24.1464/
    sdk/
    projects/target_apps/ble_examples/ble_app_peripheral/
  da14531-sleep-evaluation-platform/
    firmware/
    android/
```

1. 单独安装对应版本的 Renesas SDK，按上图放置。执行 `python firmware/prepare.py`。脚本检查 SDK 示例源码版本，将 [I²C 驱动](../firmware/src) 与 [BLE 应用改动](../firmware/changes/src) 合并到本地生成目录。重新运行会覆盖生成的源码和项目文件。原始 SDK 保持不变。
2. Open `firmware/generated/Keil_5/DA14531_Sleep.uvprojx` in Keil µVision. Select DA14531 and Arm Compiler 6. Rebuild. The raw application is `out_DA14531/Objects/DA14531_Sleep.bin` below the generated Keil folder.
3. 按[主板配置说明](../hardware/README.md)连接单线 UART。先备份旧固件，使用 SmartSnippets Toolbox 的 Flash Code 导入 BIN，勾选 Bootable、起始偏移 0，按提示复位并写入 SPI Flash。启动头只添加一次，勿写 OTP。重新上电。
4. Edit the standalone drivers under `firmware/src`. Each delta in `firmware/changes` contains the source hash followed by zero-based replacement ranges [start, end) and added lines. Generated files retain their original notices. The Renesas SDK and generated binaries are excluded from this checkout.

## Android

用 Android Studio 打开 [android](../android)，安装 Android SDK Platform 37，使用 Studio JBR 和随附的 Gradle wrapper。应用最低 API 26。首次构建需要网络或完整本地依赖缓存。

```powershell
cd android
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
cd ..
```

Install `android/app/build/outputs/apk/debug/app-debug.apk` on a BLE phone. Grant Nearby Devices on Android 12+ or location access and enable location on older versions. Tap **连接设备**. The app selects the first DA-SLEEP advertiser and starts streaming. Leaving the foreground ends the session.

## Host checks

在具有 MSVC、Java 17+ 和 Python 的开发者终端运行。固件镜像检查需要先完成 Keil 构建。

```powershell
cd tests
cl /nologo /std:c11 /W4 /WX /I..\firmware\src ..\firmware\src\tmp117.c ..\firmware\src\max30102.c ..\firmware\src\lis2dw12.c test_sensors.c /Fe:test_sensors.exe
.\test_sensors.exe
$java = '..\android\app\src\main\java\dev\sleep\monitor'
javac -encoding UTF-8 -d . "$java\Pulse.java" "$java\Motion.java" PulseTest.java
java -cp . dev.sleep.monitor.PulseTest
python check_protocol.py
```

The [bench report](validation.md) separates simulated tests from observations on real hardware.
