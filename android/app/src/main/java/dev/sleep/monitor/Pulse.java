package dev.sleep.monitor;


/** 25 Hz optical pulse estimator for stationary fingers. No wall-clock BLE timing. */
final class Pulse {
    static final int HZ = 25, WINDOW = HZ * 8;
    private final double[] buffer = new double[WINDOW], signal = new double[WINDOW];
    private final double[] corr = new double[42];
    private int next, count, since, lastSeq = -1;
    int bpm, red, ir;
    String status = "等待脉搏数据";

    void reset(String state) {
        next = count = since = bpm = red = ir = 0;
        lastSeq = -1;
        status = state;
    }
    static int temperature(byte[] bytes) {
        return (bytes.length == 2 || bytes.length == 3 || bytes.length == 16) ? (short)((bytes[0] & 255) | (bytes[1] << 8)) : -32766;
    }
    static int oxygen(byte[] b) {
        int value=(b.length==3 || b.length==16) ? b[2]&255 : 0;
        return value>=70 && value<=100 ? value : 0;
    }
    static int broadcastOxygen(byte[] b) {
        return b!=null && b.length==2 && (b[0]&255)==0xB1 ? oxygen(new byte[]{0,0,b[1]}) : 0;
    }
    static String temperatureError(int value) {
        return switch (value) {
            case -32768 -> "温度传感器未响应";
            case -32767 -> "设备 ID 不匹配";
            case -32766 -> "温度读取异常";
            case -32765 -> "等待首次转换";
            default -> "温度超出范围";
        };
    }
    private static int raw(byte[] b, int i) {
        return ((b[i] & 3) << 16) | ((b[i+1] & 255) << 8) | (b[i+2] & 255);
    }
    void packet(byte[] b) {
        if (b.length < 2) { reset("数据格式异常"); return; }
        int seq = b[0] & 255, n = b[1] & 255;
        if (n > 3 || b.length != 2 + 6*n) {
            reset(switch (n) {
                case 128 -> "MAX30102 未响应";
                case 129 -> "MAX30102 ID 异常";
                case 130 -> "光学传感器读写异常";
                case 131 -> "采样溢出，正在恢复";
                default -> "数据格式异常";
            });
            return;
        }
        if (lastSeq >= 0 && seq != ((lastSeq + 1) & 255)) reset("数据中断，重新采集");
        lastSeq = seq;
        for (int i=0; i<n; i++) {
            red = raw(b,2+6*i);
            ir = raw(b,5+6*i);
            if (ir < 5000 || ir >= 260000) {
                count = next = bpm = since = 0;
                status = ir < 5000 ? "请将指腹轻放在传感器上" : "光信号饱和，请调整手指";
                continue;
            }
            buffer[next] = ir;
            next = (next+1) % WINDOW;
            count = Math.min(WINDOW, count+1);
            since++;
            if (count < 6*HZ) status = "请保持静止  ·  " + (6-count/HZ) + " 秒";
            else if (since >= HZ) {
                since = 0;
                bpm = estimate();
                status = bpm == 0 ? "信号不稳，请保持静止" : "脉搏节律稳定";
            }
        }
    }
    private double at(int i) { return buffer[(next+WINDOW-count+i)%WINDOW]; }
    int waveform(float[] out) {
        int n=Math.min(out.length, count);
        for (int i=0; i<n; ++i) out[i]=(float)at(count-n+i);
        return n;
    }
    private int estimate() {
        // Remove the local baseline and smooth over three samples.
        int len = count - 24;
        double energy=0, peak=0;
        for (int i=0;i<len;i++) {
            int j=i+12;
            double baseline=0;
            for (int k=j-12;k<=j+12;k++) baseline+=at(k);
            double s=(at(j-1)+2*at(j)+at(j+1))/4 - baseline/25;
            signal[i]=s;
            energy+=s*s;
            peak=Math.max(peak,Math.abs(s));
        }
        double rms=Math.sqrt(energy/len);
        if (rms < Math.max(6,ir*0.00015) || peak > 4.5*rms || rms>ir*0.12) return 0;
        double best=0;
        for(int lag=7;lag<=40;lag++) {
            double dot=0,a=0,b=0;
            for(int i=lag;i<len;i++){
                double x=signal[i], y=signal[i-lag];
                dot+=x*y; a+=x*x; b+=y*y;
            }
            corr[lag]=dot/Math.max(1,Math.sqrt(a*b));
            if(lag>=8 && lag<=38) best=Math.max(best,corr[lag]);
        }
        // Prefer the first strong local maximum to avoid subharmonics.
        for(int lag=8;lag<=38;lag++){
            double a=corr[lag-1], b=corr[lag], c=corr[lag+1];
            if(b<Math.max(0.65,best*0.88) || b<=a || b<c) continue;
            double period=lag+0.5*(a-c)/(a-2*b+c);
            int rate=(int)Math.round(60*HZ/period);
            return rate>=40 && rate<=180 ? rate : 0;
        }
        return 0;
    }
}
