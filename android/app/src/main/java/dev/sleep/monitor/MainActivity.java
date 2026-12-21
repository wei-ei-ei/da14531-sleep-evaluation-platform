package dev.sleep.monitor;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.Locale;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    private static final int BG=0xfff1f5f3, INK=0xff153b43, MUTED=0xff577271,
            MINT=0xff8ce8ce, GREEN=0xff12685d, WHITE=0xffffffff, PALE=0xffbbd9d6;
    private static final int FIT=-2, FULL=-1;
    private final Pulse pulse = new Pulse();
    private final Handler clock = new Handler(Looper.getMainLooper());
    private TextView pill, rate, temp, info, raw, tempStatus, heartStatus;
    private Button button;
    private Wave wave;
    private BleLink link;
    private long lastTemp, lastPulse, lastMotion;
    private final Motion acc=new Motion();
    private TextView axes, motionStatus;
    private boolean live, visible;

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density*n); }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radius));
        d.setColor(color);
        return d;
    }
    private LinearLayout.LayoutParams size(int width, int height, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width,height);
        p.topMargin = dp(gap);
        return p;
    }
    private LinearLayout box(LinearLayout parent, boolean row, int gap) {
        LinearLayout child = new LinearLayout(this);
        child.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        child.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(child, size(FULL,FIT,gap));
        return child;
    }
    private void spacer(LinearLayout row) {
        row.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
    }
    private TextView label(LinearLayout parent, String text, int sp, int color, int gap) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        parent.addView(view,size(FIT,FIT,gap));
        return view;
    }
    private TextView metric(LinearLayout parent, int sp, String unit, int color, int secondary) {
        LinearLayout row = box(parent,true,9);
        row.setGravity(Gravity.BOTTOM);
        TextView num = label(row,"—",sp,color,0);
        num.setLetterSpacing(-0.045f);
        num.setFontFeatureSettings("tnum");
        TextView u = label(row,unit,17,secondary,0);
        u.setPadding(dp(12),0,0,dp(sp/6));
        return num;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR |
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((v,in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(),in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(),in.getSystemWindowInsetBottom());
            return in;
        });
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20),dp(24),dp(20),dp(18));
        scroll.addView(page, new ScrollView.LayoutParams(FULL,FIT));

        LinearLayout header=box(page,true,0);
        ImageView icon=new ImageView(this);
        icon.setImageResource(R.drawable.ic_moon);
        icon.setBackground(round(INK,13));
        icon.setClipToOutline(true);
        header.addView(icon,dp(42),dp(42));
        label(header,"眠测",24,INK,0).setPadding(dp(12),0,0,0);
        spacer(header);
        pill=label(header,"未连接",13,MUTED,0);
        pill.setPadding(dp(14),dp(7),dp(14),dp(7));

        LinearLayout heart=box(page,false,26);
        ((LinearLayout.LayoutParams)heart.getLayoutParams()).weight=5;
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff174c50,0xff102f39});
        surface.setCornerRadius(dp(26));
        heart.setBackground(surface);
        heart.setPadding(dp(22),dp(22),dp(22),dp(20));
        LinearLayout h=box(heart,true,0);
        h.addView(new Symbol(true),dp(23),dp(23));
        label(h,"心率",18,WHITE,0).setPadding(dp(9),0,0,0);
        spacer(h);
        label(h,"MAX30102",12,PALE,0).setLetterSpacing(0.07f);
        rate=metric(heart,66,"bpm",WHITE,MINT);
        heartStatus=label(heart,"等待连接",14,PALE,0);
        wave = new Wave();
        heart.addView(wave,size(FULL,dp(82),14));
        ((LinearLayout.LayoutParams)wave.getLayoutParams()).weight=1;
        raw=label(heart,"红外脉搏波  ·  最近 6 秒",12,PALE,12);

        LinearLayout thermometer=box(page,false,16);
        ((LinearLayout.LayoutParams)thermometer.getLayoutParams()).weight=2;
        thermometer.setBackground(round(WHITE,24));
        thermometer.setPadding(dp(22),dp(20),dp(22),dp(20));
        LinearLayout t=box(thermometer,true,0);
        t.addView(new Symbol(false),dp(23),dp(23));
        label(t,"温度",18,INK,0).setPadding(dp(9),0,0,0);
        spacer(t);
        label(t,"TMP117",12,MUTED,0).setLetterSpacing(0.07f);
        temp=metric(thermometer,46,"°C",INK,0xffa35c25);
        tempStatus=label(thermometer,"等待连接",14,MUTED,3);

        LinearLayout motion=box(page,false,14);
        motion.setBackground(round(WHITE,24));
        motion.setPadding(dp(20),dp(16),dp(20),dp(16));
        LinearLayout heading=box(motion,true,0);
        label(heading,"三轴加速度  (g)",16,INK,0);
        spacer(heading);
        label(heading,"LIS2DW12",12,MUTED,0);
        axes=label(motion,"",16,GREEN,10);
        axes.setFontFeatureSettings("tnum");
        motionStatus=label(motion,"等待连接",13,MUTED,6);

        page.addView(new View(this),new LinearLayout.LayoutParams(FULL,0,1));
        info=label(page,"",14,MUTED,24);
        info.setGravity(Gravity.CENTER);
        info.getLayoutParams().width=FULL;
        button=new Button(this);
        button.setAllCaps(false);
        button.setTextSize(17);
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(56));
        button.setOnClickListener(v -> {
            if (link != null) link.stop("已断开，可重新连接");
            else connect();
        });
        page.addView(button,size(FULL,FIT,13));
        TextView note=label(page,"仅供实验参考  ·  离开页面即停止采集",12,MUTED,14);
        note.setGravity(Gravity.CENTER);
        note.getLayoutParams().width=FULL;
        setContentView(scroll);
        ended("请将 DA-SLEEP 放在手机附近");
    }

    private void connect() {
        String[] permissions = Build.VERSION.SDK_INT >= 31 ?
                new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT} :
                new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for (String p: permissions) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(permissions,1);
                return;
            }
        }
        if (Build.VERSION.SDK_INT < 31 && Settings.Secure.getInt(getContentResolver(),
                Settings.Secure.LOCATION_MODE,0) == 0) {
            info.setText("请先开启系统定位，再扫描蓝牙设备");
            return;
        }
        link=new BleLink(this);
        link.start();
    }
    @Override public void onRequestPermissionsResult(int request, String[] perms, int[] result) {
        super.onRequestPermissionsResult(request,perms,result);
        if (request!=1 || result.length==0) return;
        for (int r:result) if (r!=PackageManager.PERMISSION_GRANTED) {
            info.setText(Build.VERSION.SDK_INT>=31 ? "请允许“附近的设备”权限" : "请允许定位权限以扫描设备");
            return;
        }
        if (visible && link==null) connect();
    }
    @Override protected void onStart() { super.onStart(); visible=true; }
    @Override protected void onStop() {
        visible=false;
        if (link!=null) link.stop("采集已停止，点击重新连接");
        super.onStop();
    }

    void state(String title,String message,boolean connected) {
        live=connected;
        info.setText(message);
        pill.setText(title);
        pill.setBackground(round(live ? 0xffcff3e5 : 0xffe2ebe8,30));
        pill.setTextColor(live ? GREEN : MUTED);
        button.setText(live ? "断开连接" : link==null ? "连接设备" : "取消连接");
        button.setTextColor(live ? GREEN : WHITE);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x339ce6cc),
                round(live ? 0xffd3eae2 : GREEN,18),null));
        if (live) {
            lastMotion=lastTemp=lastPulse=SystemClock.elapsedRealtime();
            clearMotion("等待三轴数据");
            heartStatus.setText("等待脉搏数据");
            tempStatus.setText("等待温度数据");
            clock.postDelayed(watch,1000);
        }
    }
    void ended(String message) {
        clock.removeCallbacks(watch);
        link=null;
        state("未连接",message,false);
        clearPulse("等待连接");
        clearMotion("等待连接");
        temp.setText("—");
        tempStatus.setText("等待连接");
    }
    private void clearPulse(String message) {
        pulse.reset(message);
        rate.setText("—");
        heartStatus.setText(message);
        raw.setText("红外脉搏波  ·  最近 6 秒");
        wave.invalidate();
    }
    private final Runnable watch=new Runnable(){
        public void run() {
            if (!live) return;
            long now=SystemClock.elapsedRealtime();
            if (now-lastTemp>3500) { temp.setText("—"); tempStatus.setText("温度数据超时"); }
            if (now-lastPulse>2000) clearPulse("脉搏数据超时");
            if (now-lastMotion>2000) clearMotion("三轴数据超时，请检查固件版本");
            if (now-Math.max(lastMotion,Math.max(lastPulse,lastTemp))>10000) { link.stop("未收到数据，请检查固件后重连"); return; }
            clock.postDelayed(this,1000);
        }
    };
    void temperature(byte[] bytes) {
        lastTemp=SystemClock.elapsedRealtime();
        int c=Pulse.temperature(bytes);
        boolean valid=c>=-5500 && c<=15000;
        temp.setText(valid ? String.format(Locale.US,"%.2f",c/100.0) : "—");
        tempStatus.setText(valid ? "传感器温度  ·  每秒更新" : Pulse.temperatureError(c));
    }
    private void clearMotion(String reason) {
        acc.reset(reason);
        axes.setText(acc.axes);
        motionStatus.setText(acc.status);
    }
    void motion(byte[] bytes) {
        lastMotion=SystemClock.elapsedRealtime();
        acc.packet(bytes);
        axes.setText(acc.axes);
        motionStatus.setText(acc.status);
    }
    void optical(byte[] bytes) {
        lastPulse=SystemClock.elapsedRealtime();
        pulse.packet(bytes);
        rate.setText(pulse.bpm>0 ? String.valueOf(pulse.bpm) : "—");
        heartStatus.setText(pulse.status);
        raw.setText(pulse.ir==0 && pulse.red==0 ? "红外脉搏波  ·  最近 6 秒" :
                "红外  " + pulse.ir + "     红光  " + pulse.red);
        wave.invalidate();
    }

    private final class Symbol extends View {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final boolean heart;
        Symbol(boolean heart) {
            super(MainActivity.this);
            this.heart=heart;
            pen.setColor(heart?MINT:0xffda8240);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(2);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            if (heart) {
                path.moveTo(12,21); path.cubicTo(-9,8,7,-2,12,6);
                path.cubicTo(17,-2,33,8,12,21); path.close();
            } else {
                path.moveTo(9,13); path.lineTo(9,5); path.cubicTo(9,1,15,1,15,5);
                path.lineTo(15,13); path.cubicTo(21,24,3,24,9,13); path.close();
                path.moveTo(12,10); path.lineTo(12,17);
            }
        }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth()/24f,getHeight()/24f);
            c.drawPath(path,pen);
            if (!heart) c.drawCircle(12,17,1,pen);
        }
    }
    private final class Wave extends View {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final float[] y=new float[Pulse.HZ*6];
        private LinearGradient shade;
        Wave(){ super(MainActivity.this); }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            shade=new LinearGradient(0,0,0,h,0x558ce8ce,0x008ce8ce,Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c) {
            float w=getWidth(), h=getHeight();
            pen.setShader(null);
            pen.setStrokeWidth(1);
            pen.setColor(0x305faeaa);
            for(int i=0;i<=4;i++) c.drawLine(0,h*i/4,w,h*i/4,pen);
            for(int i=0;i<=6;i++) c.drawLine(w*i/6,0,w*i/6,h,pen);
            int n=pulse.waveform(y);
            if(n<2) {
                pen.setColor(0x888ce8ce);
                for(int x=0;x<w;x+=dp(10)) c.drawLine(x,h/2,x+dp(5),h/2,pen);
                return;
            }
            float min=y[0],max=y[0];
            for(int i=1;i<n;i++){ min=Math.min(min,y[i]); max=Math.max(max,y[i]); }
            float step=(w-dp(8))/(y.length-1), x0=dp(4)+(y.length-n)*step;
            float scale=h*0.82f/Math.max(max-min,80);
            path.reset();
            float last=0;
            for(int i=0;i<n;i++){
                last=h/2-(y[i]-(max+min)/2)*scale;
                if(i==0) path.moveTo(x0,last);
                else path.lineTo(x0+i*step,last);
            }
            pen.setColor(MINT);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(dp(2));
            pen.setStrokeJoin(Paint.Join.ROUND);
            c.drawPath(path,pen);
            pen.setStyle(Paint.Style.FILL);
            c.drawCircle(w-dp(4),last,dp(3),pen);
            path.lineTo(w-dp(4),h); path.lineTo(x0,h); path.close();
            pen.setShader(shade);
            c.drawPath(path,pen);
        }
    }
}
