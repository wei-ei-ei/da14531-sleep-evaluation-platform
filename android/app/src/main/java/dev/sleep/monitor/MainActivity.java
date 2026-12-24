package dev.sleep.monitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.Locale;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity implements BleLink.Sink {
    private static final int BG=0xfff1f5f3, INK=0xff153b43, MUTED=0xff577271,
            MINT=0xff8ce8ce, GREEN=0xff12685d, WHITE=0xffffffff, PALE=0xffbbd9d6;
    private static final int FIT=-2, FULL=-1;
    private final Pulse pulse = new Pulse();
    private final Handler clock = new Handler(Looper.getMainLooper());
    private TextView environment;
    private TextView pill, rate, temp, info, raw, tempStatus, heartStatus;
    private Button button, listenButton, syncButton, eraseButton, sleepButton;
    private LinearLayout syncRow;
    private CheckBox publish;
    private boolean listenOnly;
    private TextView oxygen;
    private Wave wave;
    private BleLink link;
    private long lastTemp, lastPulse, lastMotion;
    private final Motion acc=new Motion();
    private TextView axes, motionStatus;
    private boolean live, visible;

    private final EnvironmentFrame lastEnv = new EnvironmentFrame();
    private final ArrayList<byte[]> syncBuffer = new ArrayList<>();
    private int syncTargetTotal = 0;

    private SharedPreferences prefs() {
        return getSharedPreferences("w25q_sync", MODE_PRIVATE);
    }
    private int lastSyncedSeq() {
        return Math.max(0, prefs().getInt("last_seq", 0));
    }
    private void setLastSyncedSeq(int seq) {
        prefs().edit().putInt("last_seq", Math.max(0, seq)).apply();
    }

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
        label(header,"眠测 LP · 离线同步",22,INK,0).setPadding(dp(12),0,0,0);
        spacer(header);
        pill=label(header,"未连接",13,MUTED,0);
        pill.setPadding(dp(14),dp(7),dp(14),dp(7));

        LinearLayout nav=box(page,true,16);
        for(String name:new String[]{"睡眠监测","历史曲线"}) {
            Button tab=new Button(this);
            tab.setText(name);
            tab.setTextColor(GREEN);
            tab.setBackground(round(WHITE,16));
            tab.setOnClickListener(v -> {
                if(link!=null) link.stop("预览已停止，板子继续离线记录");
                startActivity(new android.content.Intent(this,NightActivity.class)
                        .putExtra("history",name.equals("历史曲线")));
            });
            nav.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
            if(name.equals("睡眠监测")) nav.addView(new View(this),dp(10),1);
        }

        LinearLayout room=box(page,false,14);
        room.setBackground(round(WHITE,24));
        room.setPadding(dp(20),dp(16),dp(20),dp(16));
        label(room,"离线存储与卧室环境",18,INK,0);
        label(room,"上电自动记录 · W25Q128 · VEML7700 · SHT40",12,MUTED,4);
        environment=label(room,"等待连接查看板载缓存",15,GREEN,10);
        environment.setLineSpacing(dp(5),1);

        syncRow = box(room, true, 12);
        syncButton = new Button(this);
        syncButton.setAllCaps(false);
        syncButton.setText("同步新数据");
        syncButton.setTextSize(14);
        syncButton.setTextColor(WHITE);
        syncButton.setBackground(round(GREEN, 14));
        syncButton.setOnClickListener(v -> startIncrementalSync());
        syncRow.addView(syncButton, new LinearLayout.LayoutParams(0, dp(44), 1.4f));
        syncRow.addView(new View(this), dp(10), 1);
        eraseButton = new Button(this);
        eraseButton.setAllCaps(false);
        eraseButton.setText("清空板载");
        eraseButton.setTextSize(14);
        eraseButton.setTextColor(0xffa34025);
        eraseButton.setBackground(round(0xfff5e9e4, 14));
        eraseButton.setOnClickListener(v -> confirmEraseFlash());
        syncRow.addView(eraseButton, new LinearLayout.LayoutParams(0, dp(44), 1f));
        syncRow.setVisibility(View.GONE);

        sleepButton = new Button(this);
        sleepButton.setAllCaps(false);
        sleepButton.setText("进入 DA14531 深度休眠（低功耗演示）");
        sleepButton.setTextSize(13);
        sleepButton.setTextColor(INK);
        sleepButton.setBackground(round(0xffe6efec, 14));
        sleepButton.setOnClickListener(v -> confirmDeepSleep());
        room.addView(sleepButton, size(FULL, dp(40), 8));
        sleepButton.setVisibility(View.GONE);

        LinearLayout heart=box(page,false,16);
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

        LinearLayout oxy=box(page,true,14);
        oxy.setBackground(round(WHITE,22));
        oxy.setPadding(dp(20),dp(16),dp(20),dp(16));
        LinearLayout caption=box(oxy,false,0);
        caption.setLayoutParams(new LinearLayout.LayoutParams(0,FIT,1));
        label(caption,"血氧估算  SpO₂",17,INK,0);
        label(caption,"片上计算 · 仅供实验",12,MUTED,5);
        oxygen=label(oxy,"—",34,GREEN,0);
        label(oxy," %",16,MUTED,0);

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
        publish=new CheckBox(this);
        publish.setText("本次断开后公开广播血氧 60 秒（附近可见）");
        publish.setTextColor(MUTED);
        publish.setTextSize(13);
        publish.setSaveEnabled(false);
        page.addView(publish,size(FULL,FIT,8));
        button=new Button(this);
        button.setAllCaps(false);
        button.setTextSize(17);
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(56));
        button.setOnClickListener(v -> {
            if(NightService.current!=null){
                startActivity(new android.content.Intent(this,NightActivity.class));
                return;
            }
            if (link != null) link.stop("已断开，板子仍在离线记录中");
            else { listenOnly=false; connect(); }
        });
        page.addView(button,size(FULL,FIT,13));
        listenButton=new Button(this);
        listenButton.setText("只监听血氧广播");
        listenButton.setTextColor(GREEN);
        listenButton.setBackground(round(WHITE,18));
        listenButton.setOnClickListener(v -> { if (link==null) { listenOnly=true; connect(); } });
        page.addView(listenButton,size(FULL,dp(46),8));
        TextView note=label(page,"断开手机后板子仍自动存 Flash · 连上后点击同步新数据",12,MUTED,14);
        note.setGravity(Gravity.CENTER);
        note.getLayoutParams().width=FULL;
        setContentView(scroll);
        ended("请将 DA-SLEEP-LP 放在手机附近");
    }

    private int pendingCount() {
        int total = lastEnv.flashCount;
        int synced = lastSyncedSeq();
        if (total < synced) {
            setLastSyncedSeq(0);
            synced = 0;
        }
        return Math.max(0, total - synced);
    }

    private void refreshSyncUi() {
        if (!live || link == null) {
            syncRow.setVisibility(View.GONE);
            sleepButton.setVisibility(View.GONE);
            return;
        }
        syncRow.setVisibility(View.VISIBLE);
        sleepButton.setVisibility(View.VISIBLE);
        boolean busy = link.isSyncing() || lastEnv.flashState == 9 || lastEnv.flashState == 1;
        int pending = pendingCount();
        if (link.isSyncing()) {
            syncButton.setText("同步中 " + syncBuffer.size() + "/" + Math.max(1, syncTargetTotal));
            syncButton.setEnabled(false);
            eraseButton.setEnabled(false);
            sleepButton.setEnabled(false);
        } else if (lastEnv.flashState == 9) {
            syncButton.setText("正在擦除…");
            syncButton.setEnabled(false);
            eraseButton.setEnabled(false);
            sleepButton.setEnabled(false);
        } else {
            syncButton.setText(pending > 0 ? "同步 " + pending + " 条新数据" : "已全部同步");
            syncButton.setEnabled(pending > 0 && (lastEnv.flashState == 2 || lastEnv.flashState == 3 || lastEnv.flashState == 4));
            eraseButton.setEnabled(true);
            sleepButton.setEnabled(true);
        }
    }

    private void startIncrementalSync() {
        if (link == null || !live || link.isSyncing()) return;
        int startSeq = lastSyncedSeq();
        if (lastEnv.flashCount < startSeq) {
            startSeq = 0;
            setLastSyncedSeq(0);
        }
        int pending = Math.max(0, lastEnv.flashCount - startSeq);
        if (pending <= 0) {
            Toast.makeText(this, "当前没有未同步的新数据", Toast.LENGTH_SHORT).show();
            return;
        }
        syncBuffer.clear();
        syncTargetTotal = pending;
        if (link.syncFrom(startSeq)) {
            info.setText("正在从 W25Q128 同步 " + pending + " 条新数据…");
            refreshSyncUi();
        } else {
            Toast.makeText(this, "发送同步指令失败，请重试", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmEraseFlash() {
        if (link == null || !live || link.isSyncing()) return;
        new AlertDialog.Builder(this)
                .setTitle("清空板载 W25Q128 缓存？")
                .setMessage("将擦除开发板外置 Flash 中的离线记录并从第 0 条重新录制（已同步到手机历史记录的数据不受影响）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确定清空", (d, w) -> {
                    if (link != null && link.eraseFlash()) {
                        setLastSyncedSeq(0);
                        info.setText("正在擦除 W25Q128 扇区…");
                        Toast.makeText(this, "已发送清空指令", Toast.LENGTH_SHORT).show();
                        refreshSyncUi();
                    }
                })
                .show();
    }

    private void confirmDeepSleep() {
        if (link == null || !live || link.isSyncing()) return;
        new AlertDialog.Builder(this)
                .setTitle("进入 DA14531 深度休眠？")
                .setMessage("开发板将关断全部 5 颗传感器、令 W25Q128 进入掉电模式并关闭蓝牙，进入 DA14531 Deep Sleep 超低功耗状态。\n\n按主板 SW1/RESET 复位键即可唤醒并保留历史记录继续录制。")
                .setNegativeButton("取消", null)
                .setPositiveButton("进入休眠", (d, w) -> {
                    if (link != null && link.enterDeepSleep()) {
                        Toast.makeText(this, "已进入深度休眠，按 SW1/RESET 唤醒", Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    private static int u16(byte[] b, int i) { return (b[i] & 255) | ((b[i + 1] & 255) << 8); }
    private static int u24(byte[] b, int i) {
        return (b[i] & 255) | ((b[i + 1] & 255) << 8) | ((b[i + 2] & 255) << 16);
    }

    @Override public void syncRecord(byte[] rec) {
        lastTemp = lastMotion = lastPulse = SystemClock.elapsedRealtime();
        syncBuffer.add(rec.clone());
        if (syncBuffer.size() % 5 == 0 || syncBuffer.size() == 1) {
            refreshSyncUi();
        }
    }

    @Override public void syncDone(int totalOnFlash, int syncedNow) {
        lastTemp = lastMotion = lastPulse = SystemClock.elapsedRealtime();
        ArrayList<byte[]> batch = new ArrayList<>(syncBuffer);
        syncBuffer.clear();
        setLastSyncedSeq(totalOnFlash);
        refreshSyncUi();
        if (batch.isEmpty()) {
            info.setText("同步完成（无新增有效记录）");
            return;
        }
        long nowWall = System.currentTimeMillis();
        int maxUptime = u24(batch.get(batch.size() - 1), 4);
        int minUptime = u24(batch.get(0), 4);
        long startWall = nowWall - Math.max(0L, (long) (maxUptime - minUptime)) * 1000L;
        info.setText("正在保存 " + batch.size() + " 条离线记录到本地数据库…");
        Records db = Records.db(this);
        Records.io.execute(() -> {
            try {
                SQLiteDatabase sq = db.getWritableDatabase();
                sq.beginTransaction();
                try {
                    long nightId = db.begin(startWall);
                    for (byte[] r : batch) {
                        int up = u24(r, 4);
                        int flags = r[7] & 255;
                        int bpm = r[8] & 255;
                        int spo2 = r[9] & 255;
                        short skinC = (short) u16(r, 10);
                        int motionMg = u16(r, 12);
                        int luxRaw = u16(r, 14);
                        short airC = (short) u16(r, 16);
                        int rhPct = r[18] & 255;

                        long elapsedMs = Math.max(0L, (long) (up - minUptime)) * 1000L;
                        long stamp = startWall + elapsedMs;
                        ContentValues cv = new ContentValues();
                        cv.put("stamp", stamp);
                        cv.put("elapsed", elapsedMs);
                        cv.put("connected", 1);
                        if (bpm > 0) cv.put("bpm", bpm);
                        if (spo2 > 0) cv.put("spo2", spo2);
                        if ((flags & 4) != 0 && skinC >= -5500 && skinC <= 15000) cv.put("temp", skinC / 100.0);
                        cv.put("x", motionMg / 1000.0);
                        if ((flags & 1) != 0) cv.put("lux", Math.round(luxRaw * 5.76) / 100.0);
                        if ((flags & 2) != 0) {
                            cv.put("air", airC / 100.0);
                            cv.put("rh", (double) rhPct);
                        }
                        db.add(nightId, cv);
                    }
                    db.finish(nightId, nowWall);
                    sq.setTransactionSuccessful();
                } finally {
                    sq.endTransaction();
                }
                runOnUiThread(() -> {
                    info.setText("已同步 " + batch.size() + " 条新数据 · 可点「历史曲线」查看和导出 CSV");
                    Toast.makeText(this, "成功同步 " + batch.size() + " 条离线记录", Toast.LENGTH_LONG).show();
                    refreshSyncUi();
                });
            } catch (RuntimeException ex) {
                runOnUiThread(() -> {
                    info.setText("保存同步数据失败");
                    Toast.makeText(this, "保存失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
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
        link=new BleLink(this,this,publish.isChecked() && !listenOnly,listenOnly);
        publish.setChecked(false);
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

    private boolean mirroring;
    private final Runnable mirror=new Runnable(){
        public void run(){
            NightService s=NightService.current;
            if(s!=null && link==null){
                mirroring=true;
                publish.setVisibility(View.GONE);
                listenButton.setVisibility(View.GONE);
                syncRow.setVisibility(View.GONE);
                button.setText("查看睡眠监测");
                pill.setText(s.live?"记录中":"重连中");
                info.setText(s.message);
                rate.setText(s.pulse.bpm>0?Integer.toString(s.pulse.bpm):"—");
                heartStatus.setText(s.pulse.status);
                raw.setText("红外  "+s.pulse.ir+"     红光  "+s.pulse.red);
                showOxygen(s.oxygen);
                temp.setText(s.temp==null?"—":String.format(Locale.US,"%.2f",s.temp));
                tempStatus.setText(s.temp==null?"等待温度":"传感器温度");
                environment.setText(s.env.summary());
                axes.setText(s.motion.axes);
                motionStatus.setText(s.motion.status);
                wave.invalidate();
            }else if(mirroring){
                mirroring=false;
                ended("监测已结束，可查看历史曲线");
            }
            if(visible)clock.postDelayed(this,s==null?500:150);
        }
    };

    @Override protected void onStart() { super.onStart(); visible=true; mirror.run(); }
    @Override protected void onStop() {
        visible=false;
        clock.removeCallbacks(mirror);
        if (link!=null) link.stop("已断开，板子仍在离线记录中");
        super.onStop();
    }

    public void state(String title,String message,boolean connected) {
        live=connected;
        publish.setVisibility(link==null ? View.VISIBLE : View.GONE);
        listenButton.setVisibility(link==null ? View.VISIBLE : View.GONE);
        info.setText(message);
        pill.setText(title);
        pill.setBackground(round(live ? 0xffcff3e5 : 0xffe2ebe8,30));
        pill.setTextColor(live ? GREEN : MUTED);
        button.setText(live ? "断开连接" : link==null ? "连接设备" : "取消连接");
        button.setTextColor(live ? GREEN : WHITE);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x339ce6cc),
                round(live ? 0xffd3eae2 : GREEN,18),null));
        refreshSyncUi();
        if (live) {
            lastMotion=lastTemp=lastPulse=SystemClock.elapsedRealtime();
            clearMotion("等待三轴数据");
            heartStatus.setText("等待脉搏数据");
            tempStatus.setText("等待温度数据");
            clock.postDelayed(watch,1000);
        }
    }

    public void ended(String message) {
        clock.removeCallbacks(watch);
        link=null;
        syncBuffer.clear();
        lastEnv.clear();
        state("未连接",message,false);
        clearPulse("等待连接");
        clearMotion("等待连接");
        temp.setText("—");
        tempStatus.setText("等待连接");
        environment.setText("等待连接查看板载缓存");
    }

    private void clearPulse(String message) {
        pulse.reset(message);
        rate.setText("—");
        oxygen.setText("—");
        heartStatus.setText(message);
        raw.setText("红外脉搏波  ·  最近 6 秒");
        wave.invalidate();
    }

    private final Runnable watch=new Runnable(){
        public void run() {
            if (!live) return;
            if (link != null && link.isSyncing()) {
                clock.postDelayed(this, 1000);
                return;
            }
            long now=SystemClock.elapsedRealtime();
            if (now-lastTemp>5000) { oxygen.setText("—"); temp.setText("—"); tempStatus.setText("温度数据超时"); environment.setText("环境数据超时"); }
            if (now-lastPulse>2000) clearPulse("脉搏数据超时");
            if (now-lastMotion>2000) clearMotion("三轴数据超时，请检查固件版本");
            if (now-Math.max(lastMotion,Math.max(lastPulse,lastTemp))>10000) { link.stop("未收到数据，请检查固件后重连"); return; }
            clock.postDelayed(this,1000);
        }
    };

    public void beacon(int pct) {
        pill.setText("监听中");
        heartStatus.setText("仅监听血氧");
        tempStatus.setText("仅监听血氧");
        clearMotion("仅监听血氧");
        button.setText("停止监听");
        info.setText("仅接收公开广播 · 未建立连接");
        showOxygen(pct);
    }

    private void showOxygen(int pct) {
        oxygen.setText(pct>0 ? Integer.toString(pct) : "—");
    }

    public void temperature(byte[] bytes) {
        showOxygen(pulse.bpm>0 ? Pulse.oxygen(bytes) : 0);
        lastTemp=SystemClock.elapsedRealtime();
        lastEnv.accept(bytes);
        int pending = pendingCount();
        environment.setText(lastEnv.summaryWithPending(pending));
        refreshSyncUi();
        if (pulse.bpm == 0 && lastEnv.chipBpm > 0) {
            rate.setText(String.valueOf(lastEnv.chipBpm));
            heartStatus.setText("DA14531 片上心率");
        }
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

    public void motion(byte[] bytes) {
        lastMotion=SystemClock.elapsedRealtime();
        acc.packet(bytes);
        axes.setText(acc.axes);
        motionStatus.setText(acc.status);
    }

    public void optical(byte[] bytes) {
        lastPulse=SystemClock.elapsedRealtime();
        pulse.packet(bytes);
        if (pulse.bpm==0 || pulse.red<2000 || pulse.red>=260000) showOxygen(0);
        int shownBpm = pulse.bpm > 0 ? pulse.bpm : lastEnv.chipBpm;
        rate.setText(shownBpm>0 ? String.valueOf(shownBpm) : "—");
        heartStatus.setText(pulse.bpm>0 ? pulse.status : (lastEnv.chipBpm>0 ? "DA14531 片上心率" : pulse.status));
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
            NightService s=NightService.current;
            int n=(s==null?pulse:s.pulse).waveform(y);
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
