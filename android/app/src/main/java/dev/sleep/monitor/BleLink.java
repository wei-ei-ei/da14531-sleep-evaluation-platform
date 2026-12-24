package dev.sleep.monitor;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.UUID;

/** Single foreground session. Queue GATT operations safely and support incremental Flash sync. */
@SuppressLint("MissingPermission")
@SuppressWarnings("deprecation")
final class BleLink extends BluetoothGattCallback {
    static final UUID SERVICE = UUID.fromString("18424398-7cbc-11e9-8f9e-2a86e4085a59");
    static final UUID CONTROL = UUID.fromString("2d86686a-53dc-25b3-0c4a-f0e10c8dee20");
    static final UUID TEMP = UUID.fromString("15005991-b131-3396-014c-664c9867b917");
    static final UUID ACC = UUID.fromString("772ae377-b3d2-4f8e-4042-5481d1e0098c");
    static final UUID PPG = UUID.fromString("6c290d2e-1c03-aca1-ab48-a9b908bae79e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    interface Sink {
        void state(String title, String message, boolean connected);
        void ended(String message);
        void optical(byte[] data);
        void temperature(byte[] data);
        void motion(byte[] data);
        default void beacon(int pct) {}
        default void syncRecord(byte[] rec) {}
        default void syncDone(int totalOnFlash, int syncedNow) {}
    }

    private final Context context;
    private final Sink ui;
    boolean logEnvironment;
    String address;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattService service;
    private boolean closed;
    private boolean connectedReady;
    private boolean syncing;
    private String beaconAddress;
    private final Runnable timeout = () -> stop(beaconAddress != null ? "广播已结束或信号中断" : "搜索超时，请检查设备和模式");

    private final boolean broadcast, listen;

    BleLink(Context context, Sink ui, boolean broadcast, boolean listen) {
        this.context = context.getApplicationContext();
        this.ui = ui;
        this.broadcast = broadcast;
        this.listen = listen;
    }

    static boolean checkCrc8(byte[] b) {
        if (b == null || b.length != 20) return false;
        int c = 255;
        for (int i = 0; i < 19; i++) {
            c ^= (b[i] & 255);
            for (int bit = 0; bit < 8; bit++) {
                c = ((c << 1) ^ ((c & 128) != 0 ? 0x31 : 0)) & 255;
            }
        }
        return c == (b[19] & 255);
    }

    private static int u32(byte[] b, int i) {
        return (b[i] & 255) | ((b[i + 1] & 255) << 8)
                | ((b[i + 2] & 255) << 16) | ((b[i + 3] & 255) << 24);
    }

    boolean isSyncing() { return syncing; }

    boolean syncFrom(int startSeq) {
        if (!connectedReady || gatt == null || service == null) return false;
        syncing = true;
        byte[] cmd = new byte[]{
            (byte) 0xB1,
            (byte) (startSeq & 255),
            (byte) ((startSeq >> 8) & 255),
            (byte) ((startSeq >> 16) & 255),
            (byte) ((startSeq >> 24) & 255)
        };
        return writeControl(cmd);
    }

    boolean eraseFlash() {
        if (!connectedReady || gatt == null || service == null) return false;
        syncing = false;
        return writeControl(new byte[]{(byte) 0xB2});
    }

    boolean enterDeepSleep() {
        if (!connectedReady || gatt == null || service == null) return false;
        syncing = false;
        return writeControl(new byte[]{(byte) 0xB4});
    }

    private boolean writeControl(byte[] payload) {
        BluetoothGattCharacteristic ch = service.getCharacteristic(CONTROL);
        if (ch == null || gatt == null) return false;
        int type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        if (Build.VERSION.SDK_INT >= 33) return gatt.writeCharacteristic(ch, payload, type) == 0;
        ch.setWriteType(type);
        return ch.setValue(payload) && gatt.writeCharacteristic(ch);
    }

    private void attempt(Runnable action) {
        if (closed) return;
        try { action.run(); }
        catch (SecurityException e) { stop("请在系统设置中允许蓝牙权限"); }
        catch (IllegalStateException | IllegalArgumentException e) { stop("蓝牙不可用，请检查后重试"); }
    }

    void start() {
        attempt(() -> {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled() || (scanner = adapter.getBluetoothLeScanner()) == null) {
                stop("请先打开手机蓝牙");
                return;
            }
            ui.state("搜索中", listen ? "正在监听公开血氧广播" : "正在寻找附近的 DA-SLEEP-LP", false);
            scanner.startScan(java.util.Collections.singletonList(
                    new ScanFilter.Builder().setDeviceName("DA-SLEEP-LP").build()),
                    new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                    discovery);
            handler.postDelayed(timeout, 15000);
        });
    }

    private final ScanCallback discovery = new ScanCallback() {
        @Override public void onScanFailed(int errorCode) {
            handler.post(() -> { if (scanner != null) stop("扫描失败 (" + errorCode + ")，请稍后重试"); });
        }
        @Override public void onScanResult(int type, ScanResult result) {
            ScanRecord record = result.getScanRecord();
            if (record == null || !"DA-SLEEP-LP".equals(record.getDeviceName())) return;
            handler.post(() -> attempt(() -> {
                if (scanner == null) return;
                if (listen) {
                    byte[] data = record.getManufacturerSpecificData(0xABCD);
                    if (data == null || data.length != 2 || (data[0] & 255) != 0xB1) return;
                    String addr = result.getDevice().getAddress();
                    if (beaconAddress != null && !beaconAddress.equals(addr)) return;
                    beaconAddress = addr;
                    handler.removeCallbacks(timeout);
                    handler.postDelayed(timeout, 5000);
                    ui.beacon(Pulse.broadcastOxygen(data));
                    return;
                }
                String found = result.getDevice().getAddress();
                if (address != null && !address.equals(found)) return;
                address = found;
                scanner.stopScan(discovery);
                scanner = null;
                handler.removeCallbacks(timeout);
                handler.postDelayed(timeout, 15000);
                ui.state("连接中", "已找到 DA-SLEEP-LP，正在连接", false);
                gatt = result.getDevice().connectGatt(context, false, BleLink.this,
                        BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) stop("无法建立蓝牙连接");
            }));
        }
    };

    void stop(String message) {
        if (closed) return;
        closed = true;
        connectedReady = false;
        syncing = false;
        handler.removeCallbacksAndMessages(null);
        try { if (scanner != null) scanner.stopScan(discovery); } catch (RuntimeException ignored) {}
        scanner = null;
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
                stop("设备已断开，板子仍在离线记录中");
            } else if (state == BluetoothProfile.STATE_CONNECTED) {
                ui.state("连接中", "正在订阅传感器与同步通道", false);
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
                stop("服务不匹配，请检查 DA-SLEEP-LP 固件");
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
                byte[] start = {(byte) (broadcast ? 0xA2 : logEnvironment ? 0xA3 : 1)};
                if (!writeControl(start)) stop("无法发送采集命令");
            }
        });
    }

    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
        dispatch(g, () -> {
            if (!connectedReady) {
                if (status != 0) { stop("启动采集失败"); return; }
                connectedReady = true;
                handler.removeCallbacks(timeout);
                ui.state("已连接", "DA-SLEEP-LP · 实时预览 & 离线同步就绪", true);
            }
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
            if (TEMP.equals(id)) {
                ui.temperature(bytes);
            } else if (PPG.equals(id)) {
                if (!syncing) ui.optical(bytes);
            } else if (ACC.equals(id)) {
                if (syncing && bytes.length == 20 && checkCrc8(bytes)) {
                    int tag = bytes[0] & 255;
                    if (tag == 0xE4) {
                        ui.syncRecord(bytes);
                        return;
                    } else if (tag == 0xE5) {
                        syncing = false;
                        ui.syncDone(u32(bytes, 1), u32(bytes, 5));
                        return;
                    }
                }
                if (!syncing) ui.motion(bytes);
            }
        });
    }
}
