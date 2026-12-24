package dev.sleep.monitor;
import android.app.*;
import android.content.*;
import android.os.*;

public final class NightService extends Service implements BleLink.Sink {
    static NightService current;
    static String last="连接 DA-SLEEP-LP 后每秒保存一条记录";
    final Pulse pulse=new Pulse();
    final Motion motion=new Motion();
    final Handler main=new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private BleLink link;
    private String address;
    private Records db;
    private long id, lastTemp,lastPpg,lastMotion,latest;
    long start;
    int oxygen, saved, drops;
    final EnvironmentFrame env=new EnvironmentFrame();
    boolean logEnvironment;
    Double temp;
    private double[] xyz;
    boolean live;
    String message="正在启动";
    public IBinder onBind(Intent i){return null;}

    private Notification notification(){
        int flags=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent show=PendingIntent.getActivity(this,1,new Intent(this,NightActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),flags);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,NightService.class).setAction("stop"),flags);
        return new Notification.Builder(this,"night")
                .setSmallIcon(R.drawable.ic_moon).setContentTitle("眠测 LP · 睡眠监测")
                .setContentText(message).setContentIntent(show).setOngoing(true)
                .setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null,"结束监测",stop).build()).build();
    }
    public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null || "stop".equals(intent.getAction())){finishNight();return START_NOT_STICKY;}
        if(current!=null) return START_NOT_STICKY;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("night","睡眠监测",NotificationManager.IMPORTANCE_LOW));
        try{
            startForeground(27,notification());
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"SleepLP:record");
            lock.acquire();
        }catch(RuntimeException error){
            last="无法启动后台服务，请检查蓝牙权限";
            stopSelf(); return START_NOT_STICKY;
        }
        logEnvironment=intent!=null && intent.getBooleanExtra("logEnvironment",false);
        current=this;
        db=Records.db(this);
        start=SystemClock.elapsedRealtime();
        long wall=System.currentTimeMillis();
        write(()->id=db.begin(wall));
        reset();
        main.postDelayed(tick,1000);
        connect();
        return START_NOT_STICKY;
    }
    private void write(Runnable work){
        Records.io.execute(()->{
            try { work.run(); }
            catch(RuntimeException ex){ main.post(()->{
                if(current==this)finishNight();
                last="存储失败，请检查剩余空间和历史记录";
            }); }
        });
    }
    private void connect(){
        if(current!=this)return;
        link=new BleLink(this,this,false,false);
        link.address=address;
        link.logEnvironment=logEnvironment;
        link.start();
    }
    public void state(String title,String text,boolean connected){
        if(current!=this)return;
        live=connected;
        message=text;
        if(live){
            latest=SystemClock.elapsedRealtime();
            address=link.address;
        }
        getSystemService(NotificationManager.class).notify(27,notification());
    }
    private void reset(){
        pulse.reset("等待脉搏数据");
        motion.reset("等待三轴数据");
        xyz=null; env.clear(); temp=null; oxygen=0;
        lastTemp=lastPpg=lastMotion=0;
    }
    public void ended(String reason){
        if(current!=this)return;
        if(live)drops++;
        link=null;
        reset();
        state("",reason+" · 5 秒后重试",false);
        main.postDelayed(this::connect,5000);
    }
    public void temperature(byte[] b){
        lastTemp=latest=SystemClock.elapsedRealtime();
        env.accept(b);
        int c=Pulse.temperature(b);
        temp=c>=-5500 && c<=15000?Double.valueOf(c/100.0):null;
        oxygen=pulse.bpm>0?Pulse.oxygen(b):0;
    }
    public void optical(byte[] b){
        latest=SystemClock.elapsedRealtime();
        pulse.packet(b);
        if(b.length>2)lastPpg=latest;
        if(pulse.bpm==0 || pulse.red<2000 || pulse.red>=260000)oxygen=0;
    }
    public void motion(byte[] b){
        lastMotion=latest=SystemClock.elapsedRealtime();
        motion.packet(b);
        int i=b.length-6;
        xyz=i>=2 && b.length==2+6*(b[1]&255) && b.length<=20?
            new double[]{Motion.gravity(b,i),Motion.gravity(b,i+2),Motion.gravity(b,i+4)}:null;
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(current!=NightService.this)return;
            long now=SystemClock.elapsedRealtime();
            if(live && now-latest>10000)link.stop("数据超时");
            if(now-lastTemp>5000){env.clear();temp=null; oxygen=0;}
            if(now-lastPpg>2000 && (pulse.ir!=0 || pulse.bpm!=0)){pulse.reset("等待脉搏数据");oxygen=0;}
            if(now-lastMotion>2000 && xyz!=null){motion.reset("三轴超时");xyz=null;}
            ContentValues row=new ContentValues();
            row.put("stamp",System.currentTimeMillis());
            row.put("elapsed",now-start);
            row.put("connected",live?1:0);
            if(live){
                if(pulse.bpm>0)row.put("bpm",pulse.bpm);
                if(oxygen>0)row.put("spo2",oxygen);
                if(temp!=null)row.put("temp",temp);
                if(env.lux!=null)row.put("lux",env.lux);
                if(env.air!=null)row.put("air",env.air);
                if(env.rh!=null)row.put("rh",env.rh);
                if(xyz!=null){row.put("x",xyz[0]);row.put("y",xyz[1]);row.put("z",xyz[2]);}
                if(pulse.ir>0){row.put("ir",pulse.ir);row.put("red",pulse.red);}
            }
            write(()->{db.add(id,row);main.post(()->saved++);});
            main.postDelayed(this,1000);
        }
    };
    void finishNight(){
        if(current==this){
            current=null;
            main.removeCallbacksAndMessages(null);
            if(link!=null)link.stop("结束监测");
            long end=System.currentTimeMillis();
            write(()->db.finish(id,end));
            last="监测已结束，请在历史曲线中查看记录";
        }
        if(lock!=null && lock.isHeld())lock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    public void onDestroy(){ finishNight(); super.onDestroy(); }
}
