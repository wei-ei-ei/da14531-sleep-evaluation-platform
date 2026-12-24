package dev.sleep.monitor;
import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class Records extends SQLiteOpenHelper {
    static final ExecutorService io=Executors.newSingleThreadExecutor();
    private static Records instance;
    static synchronized Records db(Context c){
        if(instance==null) instance=new Records(c.getApplicationContext());
        return instance;
    }
    Records(Context c){super(c,"nights.db",null,2);}
    public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE nights(id INTEGER PRIMARY KEY,start INTEGER NOT NULL,finish INTEGER)");
        db.execSQL("CREATE TABLE samples(night INTEGER,stamp INTEGER,elapsed INTEGER,connected INTEGER,bpm INTEGER,spo2 INTEGER,temp REAL,x REAL,y REAL,z REAL,red INTEGER,ir INTEGER,lux REAL,air REAL,rh REAL)");
        db.execSQL("CREATE INDEX timeline ON samples(night,elapsed)");
    }
    public void onUpgrade(SQLiteDatabase d,int a,int b){if(a<2){
        for(String col:new String[]{"lux","air","rh"}) d.execSQL("ALTER TABLE samples ADD COLUMN "+col+" REAL");
    }}
    long begin(long now){
        ContentValues row=new ContentValues();
        row.put("start",now);
        return getWritableDatabase().insertOrThrow("nights",null,row);
    }
    void add(long id,ContentValues row){
        row.put("night",id);
        getWritableDatabase().insertOrThrow("samples",null,row);
    }
    void finish(long id,long now){
        getWritableDatabase().execSQL("UPDATE nights SET finish=? WHERE id=?",new Object[]{now,id});
    }
    Cursor nights(){
        return getReadableDatabase().rawQuery("SELECT n.id,n.start,n.finish,count(s.night),max(s.elapsed),sum(s.connected) FROM nights n LEFT JOIN samples s ON n.id=s.night GROUP BY n.id ORDER BY n.id DESC",null);
    }
    Cursor rows(long id){
        return getReadableDatabase().rawQuery("SELECT stamp,elapsed,connected,bpm,spo2,temp,x,y,z,red,ir,lux,air,rh FROM samples WHERE night=? ORDER BY elapsed",new String[]{Long.toString(id)});
    }
    void export(long id,OutputStream out) throws IOException{
        try(Writer w=new BufferedWriter(new OutputStreamWriter(out,"UTF-8")); Cursor c=rows(id)){
            w.write("\uFEFFtime_local,unix_ms,elapsed_ms,connected,heart_bpm,spo2_est_pct,temp_c,x_g,y_g,z_g,red,ir,lux,ambient_c,rh_pct\r\n");
            java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z",Locale.US);
            while(c.moveToNext()){
                w.write(fmt.format(new Date(c.getLong(0))));
                for(int i=0;i<c.getColumnCount();i++){
                    w.write(',');
                    if(!c.isNull(i)) w.write(c.getString(i));
                }
                w.write("\r\n");
            }
        }
    }
}
