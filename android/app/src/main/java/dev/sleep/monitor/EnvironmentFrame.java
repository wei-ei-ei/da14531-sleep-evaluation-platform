package dev.sleep.monitor;
import java.util.Locale;

final class EnvironmentFrame {
    Double lux, air, rh;
    int flashState = -1;
    int flashCount = 0;
    int chipBpm = 0;
    int pwrMode = 1; // 0=未佩戴(10s), 1=活跃(1s), 2=静息(5s)
    String flash = "等待设备";

    private static int word(byte[] b, int i) { return (b[i] & 255) | ((b[i + 1] & 255) << 8); }
    private static int u32(byte[] b, int i) {
        return (b[i] & 255) | ((b[i + 1] & 255) << 8)
                | ((b[i + 2] & 255) << 16) | ((b[i + 3] & 255) << 24);
    }

    void clear() {
        lux = air = rh = null;
        flashState = -1;
        flashCount = 0;
        chipBpm = 0;
        pwrMode = 1;
        flash = "等待设备";
    }

    void accept(byte[] b) {
        clear();
        if (b.length != 16 || (b[3] & 0xF0) != 0x60) {
            flash = "请使用离线同步版固件";
            return;
        }
        if ((b[3] & 1) != 0) lux = Math.round(word(b, 4) * 5.76) / 100.0;
        if ((b[3] & 2) != 0) {
            air = ((short) word(b, 6)) / 100.0;
            rh = word(b, 8) / 100.0;
        }
        pwrMode = (b[3] >> 2) & 3;
        int status = b[10] & 255;
        flashState = status;
        String[] labels = {
            "未检测到", "扫描记录中", "自动录制中", "写入校验中",
            "已满", "存在旧格式数据（请点清空）", "读写失败", "型号不支持",
            "SPI 读数不稳定", "正在擦除清空…"
        };
        flash = status < labels.length ? labels[status] : "未知状态";
        if ((status == 0 || status == 7 || status == 8) && (b[14] & 255) == 0x9F) {
            flash += String.format(Locale.US, " · ID %02X %02X %02X",
                    b[11] & 255, b[12] & 255, b[13] & 255);
        } else {
            chipBpm = b[11] & 255;
            flashCount = Math.max(0, u32(b, 12));
            if (status == 2 || status == 3 || status == 4) {
                flash = "W25Q128 · " + flash + " · 共 " + flashCount + " 条";
            }
        }
    }

    String modeLabel() {
        if (pwrMode == 0) return "未佩戴节能 (10s/条)";
        if (pwrMode == 2) return "静息低功耗 (5s/条)";
        return "活跃监测 (1s/条)";
    }

    private String val(Double v) { return v == null ? "—" : String.format(Locale.US, "%.2f", v); }

    String summary() {
        return summaryWithPending(-1);
    }

    String summaryWithPending(int pending) {
        String pendingText = pending > 0 ? "（待同步 " + pending + " 条）"
                : pending == 0 && (flashState == 2 || flashState == 3 || flashState == 4) ? "（已全部同步）" : "";
        return "光照  " + val(lux) + " lx\n"
                + "环境  " + val(air) + " °C    " + val(rh) + " %RH\n"
                + "功耗  " + modeLabel() + "\n"
                + "存储  " + flash + pendingText;
    }
}
