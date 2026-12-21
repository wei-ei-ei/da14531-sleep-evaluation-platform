package dev.sleep.monitor;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.UUID;

/** Single foreground session. Queue exactly one GATT operation at a time. */
@SuppressLint("MissingPermission")
@SuppressWarnings("deprecation")
final class BleLink extends BluetoothGattCallback {
    static final UUID SERVICE = UUID.fromString("18424398-7cbc-11e9-8f9e-2a86e4085a59");
    static final UUID CONTROL = UUID.fromString("2d86686a-53dc-25b3-0c4a-f0e10c8dee20");
    static final UUID TEMP = UUID.fromString("15005991-b131-3396-014c-664c9867b917");
    static final UUID ACC = UUID.fromString("772ae377-b3d2-4f8e-4042-5481d1e0098c");
    static final UUID PPG = UUID.fromString("6c290d2e-1c03-aca1-ab48-a9b908bae79e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final MainActivity ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattService service;
    private boolean closed;
    private final Runnable timeout = () -> stop("连接超时，请确认设备已上电且未被占用");

    BleLink(MainActivity ui) { this.ui = ui; }

    private void attempt(Runnable action) {
        if (closed) return;
        try { action.run(); }
        catch (SecurityException e) { stop("请在系统设置中允许蓝牙权限"); }
        catch (IllegalStateException | IllegalArgumentException e) { stop("蓝牙不可用，请检查后重试"); }
    }
    void start() {
        attempt(() -> {
            BluetoothManager manager = ui.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled() || (scanner = adapter.getBluetoothLeScanner()) == null) {
                stop("请先打开手机蓝牙");
                return;
            }
            ui.state("搜索中", "正在寻找附近的 DA-SLEEP", false);
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), discovery);
            handler.postDelayed(timeout, 15000);
        });
    }
    private final ScanCallback discovery = new ScanCallback() {
        @Override public void onScanFailed(int errorCode) {
            handler.post(() -> { if (scanner != null) stop("扫描失败 (" + errorCode + ")，请稍后重试"); });
        }
        @Override public void onScanResult(int type, ScanResult result) {
            ScanRecord record = result.getScanRecord();
            if (record == null || !"DA-SLEEP".equals(record.getDeviceName())) return;
            handler.post(() -> attempt(() -> {
                if (scanner == null) return;
                scanner.stopScan(discovery);
                scanner = null;
                handler.removeCallbacks(timeout);
                handler.postDelayed(timeout, 15000);
                ui.state("连接中", "已找到 DA-SLEEP，正在连接", false);
                gatt = result.getDevice().connectGatt(ui.getApplicationContext(), false, BleLink.this,
                        BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) stop("无法建立蓝牙连接");
            }));
        }
    };
    void stop(String message) {
        if (closed) return;
        closed = true;
        handler.removeCallbacksAndMessages(null);
        try { if (scanner != null) scanner.stopScan(discovery); } catch (RuntimeException ignored) {}
        scanner = null;
        // The board stops both sensors in its GAP disconnect handler.
        if (gatt != null) {
            try { gatt.disconnect(); } catch (RuntimeException ignored) {}
            try { gatt.close(); } catch (RuntimeException ignored) {}
            gatt = null;
        }
        ui.ended(message);
    }
    private void dispatch(BluetoothGatt connection, Runnable action) {
        handler.post(() -> { if (connection == gatt) attempt(action); });
    }
    @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
        dispatch(g, () -> {
            if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) {
                stop("设备已断开，请重新连接");
            } else if (state == BluetoothProfile.STATE_CONNECTED) {
                ui.state("连接中", "正在订阅温度、脉搏和三轴数据", false);
                if (!g.discoverServices()) stop("无法发现蓝牙服务");
            }
        });
    }
    @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
        dispatch(g, () -> {
            service = g.getService(SERVICE);
            if (status != 0 || service == null || service.getCharacteristic(CONTROL) == null ||
                    service.getCharacteristic(TEMP) == null || service.getCharacteristic(PPG) == null ||
                    service.getCharacteristic(ACC) == null) {
                stop("服务不匹配，请检查 DA-SLEEP 固件");
                return;
            }
            subscribe(TEMP);
        });
    }
    private void subscribe(UUID id) {
        BluetoothGattCharacteristic ch = service.getCharacteristic(id);
        BluetoothGattDescriptor d = ch.getDescriptor(CCCD);
        if (d == null || !gatt.setCharacteristicNotification(ch, true)) {
            stop("无法开启通知");
            return;
        }
        byte[] value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
        boolean ok = Build.VERSION.SDK_INT >= 33 ? gatt.writeDescriptor(d, value) == 0
                : d.setValue(value) && gatt.writeDescriptor(d);
        if (!ok) stop("无法写入通知配置");
    }
    @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        dispatch(g, () -> {
            if (status != 0) { stop("订阅失败，请断开后重试"); return; }
            if (TEMP.equals(d.getCharacteristic().getUuid())) {
                subscribe(PPG);
            } else if (PPG.equals(d.getCharacteristic().getUuid())) {
                subscribe(ACC);
            } else if (ACC.equals(d.getCharacteristic().getUuid())) {
                BluetoothGattCharacteristic ch = service.getCharacteristic(CONTROL);
                byte[] start = {1};
                int type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                boolean ok;
                if (Build.VERSION.SDK_INT >= 33) ok = g.writeCharacteristic(ch, start, type) == 0;
                else {
                    ch.setWriteType(type);
                    ok = ch.setValue(start) && g.writeCharacteristic(ch);
                }
                if (!ok) stop("无法发送采集命令");
            }
        });
    }
    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
        dispatch(g, () -> {
            if (status != 0) { stop("启动采集失败"); return; }
            handler.removeCallbacks(timeout);
            ui.state("已连接", "DA-SLEEP  ·  实时采集中", true);
        });
    }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
        if (Build.VERSION.SDK_INT < 33 && ch.getValue() != null) receive(g, ch, ch.getValue().clone());
    }
    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] data) {
        receive(g, ch, data);
    }
    private void receive(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] bytes) {
        UUID id = ch.getUuid();
        dispatch(g, () -> {
            if (TEMP.equals(id)) ui.temperature(bytes);
            else if (PPG.equals(id)) ui.optical(bytes);
            else if (ACC.equals(id)) ui.motion(bytes);
        });
    }
}
