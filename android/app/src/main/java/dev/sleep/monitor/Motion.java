package dev.sleep.monitor;

import java.util.Locale;

/** LIS2DW12 LP2, 14 useful bits left justified in each signed little-endian word. */
final class Motion {
    private int previous=-1;
    String status;
    String axes;
    void reset(String reason) {
        previous=-1;
        status=reason;
        axes="X  —      Y  —      Z  —";
    }
    static double gravity(byte[] b,int i) {
        int sample=(short)((b[i]&255)|(b[i+1]<<8));
        return (sample>>2)*0.000244;
    }
    void packet(byte[] b) {
        if (b.length<2) { reset("数据格式异常"); return; }
        int n=b[1]&255, seq=b[0]&255;
        if (n>3 || b.length!=2+6*n) {
            reset(switch(n) {
                case 128 -> "未检测到 LIS2DW12";
                case 129 -> "加速度计 ID 不符";
                case 130 -> "加速度计读写异常";
                case 131 -> "采样溢出，正在恢复";
                default -> "数据格式异常";
            });
            return;
        }
        if(n==0) { reset("等待三轴采样"); return; }
        boolean gap=previous>=0 && ((previous+1)&255)!=seq;
        previous=seq;
        int i=b.length-6;
        axes=String.format(Locale.US,"X %+.2f    Y %+.2f    Z %+.2f",
                gravity(b,i),gravity(b,i+2),gravity(b,i+4));
        status=gap ? "通知序号不连续" : "低功耗  ·  25 Hz  ·  ±2 g";
    }
}
