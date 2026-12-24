package dev.sleep.monitor;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.io.*;
import java.text.SimpleDateFormat;

public final class NightActivity extends Activity {
    static final int BG=0xfff1f5f3, INK=0xff153b43, SOFT=0xff526f70, TEAL=0xff12685d, WHITE=Color.WHITE;
    final Handler clock=new Handler(Looper.getMainLooper());
    LinearLayout page;
    ScrollView scroll;
    Records db;
    long exportId;
    int epoch;
    boolean history, pending;
    TextView timer,status,stats,values;
    Button toggle;
    int dp(int i){return Math.round(i*getResources().getDisplayMetrics().density);}
    GradientDrawable panel(int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(20));return d;
    }
    void add(View v,int h){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,h);
        p.topMargin=dp(12); page.addView(v,p);
    }
    TextView text(String s,int size,int c){
        TextView v=new TextView(this);
        v.setText(s);v.setTextColor(c);v.setTextSize(size);v.setLineSpacing(dp(4),1);
        add(v,-2);return v;
    }
    Button action(String s,boolean primary,Runnable click){
        Button b=new Button(this);
        b.setText(s);b.setAllCaps(false);b.setTextSize(16);b.setMinHeight(dp(52));
        b.setPadding(dp(14),dp(12),dp(14),dp(12));
        b.setBackground(panel(primary?TEAL:WHITE));b.setTextColor(primary?WHITE:TEAL);
        b.setOnClickListener(v->click.run());add(b,-2);return b;
    }
    static String duration(long ms){
        long t=ms/1000;
        return String.format(Locale.US,"%02d:%02d:%02d",t/3600,t/60%60,t%60);
    }
    static String date(long ms){return new SimpleDateFormat("yyyy-MM-dd  HH:mm:ss",Locale.US).format(new Date(ms));}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    public void onCreate(Bundle b){
        super.onCreate(b);db=Records.db(this);
        if(b!=null)exportId=b.getLong("export");
        scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        scroll.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());return i;
        });
        page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20),dp(10),dp(20),dp(30));
        scroll.addView(page);setContentView(scroll);
        history=b!=null?b.getBoolean("history"):getIntent().getBooleanExtra("history",false);
        if(history) list(); else dashboard();
    }
    protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putLong("export",exportId);b.putBoolean("history",history);
    }
    void header(String name,Runnable back){
        epoch++;
        page.removeAllViews();scroll.scrollTo(0,0);
        TextView v=text("‹   "+name,25,INK);
        v.setTypeface(Typeface.DEFAULT_BOLD);v.setGravity(Gravity.CENTER_VERTICAL);
        v.setMinHeight(dp(48));v.setOnClickListener(x->back.run());
    }
    void sensors(){
        startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
    CheckBox external;
    void dashboard(){
        history=false;
        header("睡眠监测",this::sensors);
        text("本次记录时长",15,SOFT);
        timer=text("00:00:00",42,WHITE);timer.setGravity(Gravity.CENTER);
        timer.setBackground(panel(INK));timer.setPadding(0,dp(32),0,dp(32));
        status=text("",16,TEAL);
        values=text("",19,INK);values.setPadding(dp(18),dp(20),dp(18),dp(20));values.setBackground(panel(WHITE));
        stats=text("",15,SOFT);
        external=new CheckBox(this);
        external.setText("同时写入外接 W25Q（仅环境数据，请使用专用空片）");
        external.setTextColor(INK);
        add(external,-2);
        toggle=action("开始监测",true,()->{
            NightService s=NightService.current;
            if(s!=null){s.finishNight();refresh();}
            else request();
        });
        action("查看实时传感器",false,this::sensors);
        action("历史曲线与 CSV 导出",false,this::list);
        text("开始后可锁屏，通知栏可结束记录。每秒保存一次，断线期间留空。请允许后台运行，避免强行停止应用。",14,SOFT);
        text("时长指记录时间。血氧未标定，仅供实验。",13,SOFT);
        refresh();
    }
    void refresh(){
        if(history)return;
        NightService s=NightService.current;
        external.setEnabled(s==null && !pending);
        if(s!=null)external.setChecked(s.logEnvironment);
        toggle.setEnabled(!pending);
        toggle.setText(s!=null?"结束监测":pending?"正在启动…":"开始监测");
        timer.setText(duration(s==null?0:SystemClock.elapsedRealtime()-s.start));
        status.setText(s==null?NightService.last:s.message);
        stats.setText(s==null?"默认仅保存在手机":"已保存 "+s.saved+" 条    ·    断线 "+s.drops+" 次");
        values.setText(s==null?"等待开始监测\n请将 DA-SLEEP-LP 放在手机附近":
            "心率   "+(s.pulse.bpm==0?"—":s.pulse.bpm)+" bpm       血氧   "+(s.oxygen==0?"—":s.oxygen)+" %\n温度   "+
            (s.temp==null?"—":String.format(Locale.US,"%.2f",s.temp))+" °C\n"+s.motion.axes+" g\n"+s.env.summary());
    }
    final Runnable update=new Runnable(){ public void run(){refresh();clock.postDelayed(this,1000);} };
    protected void onStart(){super.onStart();clock.post(update);}
    protected void onStop(){clock.removeCallbacks(update);super.onStop();}
    void request(){
        ArrayList<String> needed=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31){
            needed.add(Manifest.permission.BLUETOOTH_CONNECT);needed.add(Manifest.permission.BLUETOOTH_SCAN);
        }else needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if(Build.VERSION.SDK_INT>=33)needed.add(Manifest.permission.POST_NOTIFICATIONS);
        needed.removeIf(p->checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED);
        if(!needed.isEmpty()) requestPermissions(needed.toArray(new String[0]),7);
        else start();
    }
    public void onRequestPermissionsResult(int code,String[] perms,int[] results){
        super.onRequestPermissionsResult(code,perms,results);
        if(code!=7 || results.length==0)return;
        for(int i=0;i<results.length;i++)if(results[i]!=0 && !perms[i].equals(Manifest.permission.POST_NOTIFICATIONS)){
            toast("请允许附近设备或定位权限");return;
        }
        start();
    }
    void start(){
        if(Build.VERSION.SDK_INT<31 && android.provider.Settings.Secure.getInt(getContentResolver(),"location_mode",0)==0){
            toast("请先打开系统定位");return;
        }
        try{
            startForegroundService(new Intent(this,NightService.class).putExtra("logEnvironment",external.isChecked()));
            pending=true;refresh();clock.postDelayed(()->{pending=false;refresh();},600);
        }catch(RuntimeException e){toast("无法启动监测，请检查蓝牙和后台权限");}
    }
    void list(){
        history=true; header("历史记录",this::dashboard);
        action("返回睡眠监测",false,this::dashboard);
        int token=epoch;
        TextView empty=text("读取中…",15,SOFT);
        Records.io.execute(()->{
            ArrayList<String> names=new ArrayList<>();ArrayList<Long> ids=new ArrayList<>();
            try(Cursor c=db.nights()){
                while(c.moveToNext()){
                    ids.add(c.getLong(0));
                    names.add(date(c.getLong(1))+"\n"+duration(c.getLong(4))+"  ·  已连接 "+c.getInt(5)+"/"+c.getInt(3)+" 条"+(c.isNull(2)?"  ·  未结束":""));
                }
            }catch(Exception e){runOnUiThread(()->empty.setText("读取失败"));return;}
            runOnUiThread(()->{
                if(token!=epoch || isDestroyed())return;
                empty.setText(ids.isEmpty()?"暂无记录，请先开始一次睡眠监测":"选择记录查看曲线和导出数据");
                for(int i=0;i<ids.size();i++){
                    long id=ids.get(i); String name=names.get(i);
                    action(name,false,()->detail(id,name));
                }
            });
        });
    }
    void detail(long id,String name){
        header("历史曲线",this::list);
        text(name,16,SOFT);
        action("导出本次记录 CSV",true,()->{
            exportId=id;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/csv")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"SleepLP-"+id+".csv"),9);
        });
        TextView hint=text("正在读取…",14,SOFT);
        int token=epoch;
        Records.io.execute(()->{
            ArrayList<float[]> data=new ArrayList<>();
            try(Cursor c=db.rows(id)){
                while(c.moveToNext()){
                    float[] point=new float[10];point[0]=c.getLong(1)/1000f;
                    for(int i=1;i<10;i++){
                        int col=i<=6?i+2:i+4;
                        point[i]=c.isNull(col)?Float.NaN:c.getFloat(col);
                    }
                    data.add(point);
                }
            }catch(Exception e){runOnUiThread(()->hint.setText("读取失败"));return;}
            runOnUiThread(()->{
                if(token!=epoch || isDestroyed())return;
                hint.setText(data.isEmpty()?"本次没有采样":"横轴为记录时长，空白表示无有效读数。CSV 含健康数据，请妥善保存。");
                if(data.isEmpty())return;
                addReportCard(data);
                String[] labels={"","心率 · bpm","血氧估算 · %","皮肤温度 · °C","体动强度 / X 轴 · g","Y 轴 · g","Z 轴 · g","卧室光照 · lx","环境温度 · °C","相对湿度 · %RH"};
                for(int i=1;i<10;i++){
                    text(labels[i],17,INK);
                    add(new Trend(data,i),dp(165));
                }
            });
        });
    }
    protected void onActivityResult(int req,int result,Intent i){
        super.onActivityResult(req,result,i);
        if(req!=9 || result!=RESULT_OK || i==null || i.getData()==null)return;
        long id=exportId;
        Records.io.execute(()->{
            try(OutputStream out=getContentResolver().openOutputStream(i.getData(),"wt")){
                db.export(id,out);
            }catch(Exception e){runOnUiThread(()->toast("导出失败，请检查存储空间"));return;}
            runOnUiThread(()->toast("CSV 已保存"));
        });
    }
    private void addReportCard(ArrayList<float[]> data) {
        double bpmSum = 0, bpmMin = 999, bpmMax = 0; int bpmN = 0;
        double spo2Sum = 0, spo2Min = 999; int spo2N = 0, lowSpo2 = 0;
        double tempSum = 0; int tempN = 0;
        double luxSum = 0, airSum = 0, rhSum = 0; int luxN = 0, airN = 0, rhN = 0;
        int moveEvents = 0;
        for (float[] r : data) {
            if (!Float.isNaN(r[1]) && r[1] > 0) {
                bpmSum += r[1]; bpmMin = Math.min(bpmMin, r[1]); bpmMax = Math.max(bpmMax, r[1]); bpmN++;
            }
            if (!Float.isNaN(r[2]) && r[2] > 0) {
                spo2Sum += r[2]; spo2Min = Math.min(spo2Min, r[2]); spo2N++;
                if (r[2] < 95f) lowSpo2++;
            }
            if (!Float.isNaN(r[3])) { tempSum += r[3]; tempN++; }
            if (!Float.isNaN(r[4]) && Math.abs(r[4]) >= 0.12f) moveEvents++;
            if (!Float.isNaN(r[7])) { luxSum += r[7]; luxN++; }
            if (!Float.isNaN(r[8])) { airSum += r[8]; airN++; }
            if (!Float.isNaN(r[9])) { rhSum += r[9]; rhN++; }
        }
        float avgBpm = bpmN > 0 ? (float) (bpmSum / bpmN) : 70f;
        int[] stages = new int[data.size()]; // 0=未佩戴, 1=清醒/活动, 2=浅睡/静息, 3=深睡
        int[] stageCnt = new int[4];
        for (int i = 0; i < data.size(); i++) {
            float[] r = data.get(i);
            boolean hasBpm = !Float.isNaN(r[1]) && r[1] > 0;
            float mot = Float.isNaN(r[4]) ? 0f : Math.abs(r[4]);
            int st;
            if (!hasBpm && mot < 0.05f) st = 0;
            else if (mot >= 0.12f || (hasBpm && r[1] >= avgBpm + 10f)) st = 1;
            else if (hasBpm && mot < 0.04f && r[1] <= avgBpm - 3f) st = 3;
            else st = 2;
            stages[i] = st;
            stageCnt[st]++;
        }

        int envScore = 100;
        StringBuilder advice = new StringBuilder();
        if (luxN > 0) {
            double lux = luxSum / luxN;
            if (lux > 50) { envScore -= 25; advice.append(String.format(Locale.US, "光照过亮(%.0f lx) ", lux)); }
            else if (lux > 10) { envScore -= 10; advice.append(String.format(Locale.US, "光照偏亮(%.0f lx) ", lux)); }
        }
        if (airN > 0) {
            double air = airSum / airN;
            if (air < 16 || air > 26) { envScore -= 20; advice.append(String.format(Locale.US, "室温不适(%.1f°C) ", air)); }
            else if (air < 18 || air > 24) { envScore -= 8; advice.append(String.format(Locale.US, "室温略偏(%.1f°C) ", air)); }
        }
        if (rhN > 0) {
            double rh = rhSum / rhN;
            if (rh < 35) { envScore -= 15; advice.append(String.format(Locale.US, "空气偏干(%.0f%%RH) ", rh)); }
            else if (rh > 65) { envScore -= 15; advice.append(String.format(Locale.US, "空气偏湿(%.0f%%RH) ", rh)); }
        }
        if (envScore < 0) envScore = 0;
        String envAdvice = advice.length() == 0 ? "卧室光温湿均处于理想睡眠区间" : advice.toString().trim() + "，建议改善睡眠环境";

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(panel(WHITE));
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        page.addView(card, lp);

        TextView title = new TextView(this);
        title.setText("睡眠与卧室微环境分析报告");
        title.setTextColor(INK); title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        StringBuilder body = new StringBuilder();
        body.append(bpmN > 0
                ? String.format(Locale.US, "心率  均值 %.0f bpm · 最低 %.0f · 最高 %.0f\n", avgBpm, bpmMin, bpmMax)
                : "心率  本次未检测到有效脉搏\n");
        body.append(spo2N > 0
                ? String.format(Locale.US, "血氧  均值 %.1f%% · 最低 %.0f%%（<95%% 共 %d 次）\n", spo2Sum / spo2N, spo2Min, lowSpo2)
                : "血氧  暂无有效估算\n");
        if (tempN > 0) body.append(String.format(Locale.US, "皮温  均值 %.2f °C   ·   显著体动 %d 次\n", tempSum / tempN, moveEvents));
        else body.append(String.format(Locale.US, "显著体动  %d 次\n", moveEvents));
        body.append(String.format(Locale.US, "卧室环境评分  %d / 100\n%s", envScore, envAdvice));

        TextView statsView = new TextView(this);
        statsView.setText(body.toString());
        statsView.setTextColor(SOFT); statsView.setTextSize(14);
        statsView.setLineSpacing(dp(4), 1);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(10);
        card.addView(statsView, sp);

        TextView hTitle = new TextView(this);
        int tot = Math.max(1, data.size());
        hTitle.setText(String.format(Locale.US,
                "睡眠阶段估算（深睡 %d%% · 浅睡 %d%% · 清醒 %d%% · 未佩戴 %d%%）",
                stageCnt[3] * 100 / tot, stageCnt[2] * 100 / tot,
                stageCnt[1] * 100 / tot, stageCnt[0] * 100 / tot));
        hTitle.setTextColor(INK); hTitle.setTextSize(13);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = dp(12);
        card.addView(hTitle, hp);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(28));
        bp.topMargin = dp(8);
        card.addView(new Hypnogram(stages), bp);
    }

    final class Hypnogram extends View {
        final int[] stages;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] colors = {0xffcbd5d2, 0xffd97a38, 0xff5ec4b1, 0xff154b54};
        Hypnogram(int[] s) { super(NightActivity.this); stages = s; }
        protected void onDraw(Canvas c) {
            if (stages.length == 0) return;
            float w = getWidth(), h = getHeight(), step = w / stages.length;
            for (int i = 0; i < stages.length; i++) {
                p.setColor(colors[stages[i] & 3]);
                c.drawRect(i * step, 0, (i + 1) * step + 0.5f, h, p);
            }
        }
    }

    final class Trend extends View{
        final ArrayList<float[]> rows;
        final int col;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;
        Trend(ArrayList<float[]> r,int i){
            super(NightActivity.this);rows=r;col=i;setBackground(panel(WHITE));
            for(float[] v:r)if(!Float.isNaN(v[i])){min=Math.min(min,v[i]);max=Math.max(max,v[i]);}
            if(min==max){min-=1;max+=1;}
        }
        protected void onDraw(Canvas c){
            p.setTextSize(dp(12));p.setColor(SOFT);
            if(min>max){c.drawText("暂无有效数据",dp(18),dp(82),p);return;}
            float x0=dp(64),x1=getWidth()-dp(14),y0=dp(20),y1=getHeight()-dp(34);
            float end=Math.max(1,rows.get(rows.size()-1)[0]);
            for(int i=0;i<=2;i++){
                float y=y0+(y1-y0)*i/2;
                p.setColor(SOFT);c.drawText(String.format(Locale.US,"%.2f",max-(max-min)*i/2),dp(7),y+dp(4),p);
                p.setColor(0xffdfebe7);c.drawLine(x0,y,x1,y,p);
            }
            p.setColor(SOFT);c.drawText("00:00:00",x0,getHeight()-dp(10),p);
            c.drawText(duration(Math.round(end*1000)),x1-dp(58),getHeight()-dp(10),p);
            p.setStrokeWidth(dp(2));p.setColor(col==3?0xffad6129:TEAL);
            float prev=-10,px=0,py=0;
            for(float[] v:rows){
                if(Float.isNaN(v[col])){prev=-10;continue;}
                float x=x0+v[0]/end*(x1-x0), y=y1-(v[col]-min)/(max-min)*(y1-y0);
                if(v[0]-prev<2)c.drawLine(px,py,x,y,p);else c.drawPoint(x,y,p);
                px=x;py=y;prev=v[0];
            }
        }
    }
}
