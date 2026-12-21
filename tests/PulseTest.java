package dev.sleep.monitor;

import java.util.Random;

public final class PulseTest {
    private static void check(boolean value, String msg) {
        if (!value) throw new AssertionError(msg);
    }
    static byte[] data(int seq, int red, int ir) {
        return new byte[]{(byte)seq,1,(byte)(red>>16),(byte)(red>>8),(byte)red,
                (byte)(ir>>16),(byte)(ir>>8),(byte)ir};
    }
    public static void main(String[] args) {
        check(Pulse.temperature(new byte[]{0x4b,9})==2379,"23.79 C");
        check(Pulse.temperature(new byte[]{-100,-1})==-100,"-1 C");
        check(Pulse.temperature(new byte[]{3,-128})==-32765,"waiting");
        Motion m=new Motion();
        m.packet(new byte[]{-1,2,0,0,0,0,0,0,0,-64,0,32,0,64});
        check(m.axes.equals("X -1.00    Y +0.50    Z +1.00"),"motion units/endian");
        m.packet(new byte[]{0,1,0,0,0,0,0,64});
        check(m.status.contains("25 Hz"),"sequence rollover");
        m.packet(new byte[]{2,1,0,0,0,0,0,64});
        check(m.status.contains("不连续"),"motion gap");
        m.packet(new byte[]{3,-128});
        check(m.status.contains("未检测") && !m.axes.contains("1.00"),"missing");
        m.packet(new byte[]{4,3,1});
        check(m.status.contains("格式"),"short packet");
        System.out.println("PASS: motion packets");
        Pulse p=new Pulse();
        Random noise=new Random(101);
        for(int rate:new int[]{40,50,60,72,90,120,150,175,180}){
            p.reset("test");
            for(int i=0;i<300;i++) {
                double phase=2*Math.PI*i*rate/(60*Pulse.HZ);
                int ir=120000+(int)(700*Math.sin(phase)+160*Math.sin(2*phase)+noise.nextGaussian()*22);
                p.packet(data(i,70010,ir));
                if(i<149) check(p.bpm==0,"early");
            }
            System.out.println(rate+" -> "+p.bpm);
            check(Math.abs(rate-p.bpm)<=2,"rate");
            check(p.red==70010 && p.ir>100000,"18 bit");
        }
        p.packet(data(90,1000,85000));
        check(p.bpm==0 && p.waveform(new float[200])==1,"sequence gap");
        p.packet(data(91,40,30));
        check(p.bpm==0 && p.waveform(new float[200])==0,"no finger");
        for(int i=0;i<300;i++) p.packet(data(i,80000,90000));
        check(p.bpm==0,"flat");
        p.packet(new byte[]{0,(byte)0x80});
        check(p.ir==0 && p.status.contains("MAX30102"),"sensor missing");
        p.packet(new byte[]{0,3,1});
        check(p.waveform(new float[200])==0,"short packet");
        p.packet(new byte[]{1,3,0,3,4,1,0,1, 0,4,5,2,0,2, 0,5,6,3,0,3});
        check(p.waveform(new float[200])==3 && p.ir==196611 && p.red==1286,"full packet");
        System.out.println("PASS: temperature, signal, packet format, faults");
    }
}
