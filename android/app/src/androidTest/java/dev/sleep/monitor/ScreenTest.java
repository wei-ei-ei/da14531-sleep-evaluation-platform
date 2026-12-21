package dev.sleep.monitor;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Test APK only. Feed synthetic packets to the same callbacks used after BLE reception. */
public final class ScreenTest extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private static boolean contains(View view, String text) {
        if (view instanceof TextView tv && tv.getText().toString().equals(text)) return true;
        if (view instanceof ViewGroup group) {
            for (int i=0;i<group.getChildCount();i++) if (contains(group.getChildAt(i),text)) return true;
        }
        return false;
    }
    private void check(View root, String text) {
        boolean[] ok = new boolean[1];
        runOnMainSync(() -> ok[0]=contains(root,text));
        if (!ok[0]) throw new AssertionError("Missing UI text: "+text);
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Intent intent = new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            MainActivity app = (MainActivity)startActivitySync(intent);
            View root = app.getWindow().getDecorView();
            check(root,"连接设备");
            runOnMainSync(() -> {
                app.state("已连接","模拟数据  ·  仅用于界面测试",true);
                app.temperature(new byte[]{75,9});
                app.motion(new byte[]{0,1,0,0,0,0,0,64});
                for(int i=0;i<200;i++) {
                    double x=2*Math.PI*i*72/1500;
                    int ir=110000+(int)(700*Math.sin(x)+200*Math.sin(2*x));
                    app.optical(new byte[]{(byte)i,1,1,2,3,(byte)(ir>>16),(byte)(ir>>8),(byte)ir});
                }
            });
            waitForIdleSync();
            check(root,"23.79");
            check(root,"X +0.00    Y +0.00    Z +1.00");
            check(root,"72");
            android.os.SystemClock.sleep(400);
            try (java.io.OutputStream out = app.openFileOutput("synthetic.png",0)) {
                getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
            }
            runOnMainSync(() -> {
                app.temperature(new byte[]{0,-128});
                app.optical(new byte[]{0,-128});
            });
            check(root,"温度传感器未响应");
            check(root,"MAX30102 未响应");
            runOnMainSync(() -> app.ended("已断开"));
            check(root,"未连接");
            check(root,"等待连接");
            runOnMainSync(app::finish);
            result.putString("result","PASS: launched, temperature, pulse, sensor errors, disconnect");
            finish(Activity.RESULT_OK,result);
        } catch (Throwable error) {
            result.putString("failure",error.toString());
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
