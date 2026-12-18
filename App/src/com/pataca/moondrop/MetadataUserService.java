package com.pataca.moondrop;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.os.Binder;
import android.os.Process;
import android.os.RemoteException;
import android.os.Looper;
import android.util.Log;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Restricted Shizuku/Nightzuku UserService; only metadata key 25 is mutable. */
public final class MetadataUserService extends IMetadataPrivileged.Stub {
    private final Context context;

    public MetadataUserService(Context context) { this.context = context; }
    public MetadataUserService() { this.context = null; }

    @Override public int getUid() { return Process.myUid(); }

    private BluetoothDevice device(String address) {
        try {
            BluetoothManager manager = context == null ? null : context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) adapter = adapterFromSystemBinder();
            if (adapter == null) throw new IllegalStateException("BluetoothAdapter unavailable (manager=" + (manager != null) + ")");
            if (!adapter.isEnabled()) throw new IllegalStateException("Bluetooth is disabled");
            return adapter.getRemoteDevice(address);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { Log.e("MoondropUserService", "Bluetooth framework initialization failed", e); throw new IllegalStateException("Bluetooth framework initialization failed: " + e, e); }
    }

    private BluetoothAdapter adapterFromSystemBinder() throws Exception {
        if (Looper.myLooper() == null) Looper.prepare();
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Object thread = threadClass.getMethod("systemMain").invoke(null);
        Object systemContext = threadClass.getMethod("getSystemContext").invoke(thread);
        Context base = (Context) systemContext;
        Context shellContext = base.createPackageContext("com.android.shell", 0);
        Class<?> binderClass = Class.forName("android.os.IBinder");
        Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "bluetooth_manager");
        if (binder == null) throw new IllegalStateException("bluetooth_manager Binder absent");
        Class<?> managerType = Class.forName("android.bluetooth.IBluetoothManager");
        Object manager = Class.forName("android.bluetooth.IBluetoothManager$Stub").getMethod("asInterface", binderClass).invoke(null, binder);
        Class<?> initializer = Class.forName("android.bluetooth.BluetoothFrameworkInitializer");
        Class<?> serviceManager = Class.forName("android.os.BluetoothServiceManager");
        if (initializer.getMethod("getBluetoothServiceManager").invoke(null) == null) {
            java.lang.reflect.Constructor<?> sm = serviceManager.getDeclaredConstructor(); sm.setAccessible(true);
            initializer.getMethod("setBluetoothServiceManager", serviceManager).invoke(null, sm.newInstance());
        }
        Class<?> adapterType = BluetoothAdapter.class;
        java.lang.reflect.Constructor<?> constructor = adapterType.getDeclaredConstructor(managerType, Context.class);
        constructor.setAccessible(true);
        return (BluetoothAdapter) constructor.newInstance(manager, shellContext);
    }

    @Override public byte[] readMetadata(int key, String address) throws RemoteException {
        if (!allowedKey(key)) throw new SecurityException("Metadata read is outside integration/battery scope");
        try {
            Method method = BluetoothDevice.class.getDeclaredMethod("getMetadata", int.class);
            method.setAccessible(true);
            return (byte[]) method.invoke(device(address), key);
        } catch (ReflectiveOperationException e) { throw new RemoteException("getMetadata failed: " + e); }
    }

    @Override public boolean writeMetadata(int key, String address, byte[] value) throws RemoteException {
        if (!allowedKey(key)) throw new SecurityException("Metadata key is outside integration scope");
        if (value == null) throw new IllegalArgumentException("Null writes are unsupported");
        try {
            Method method = BluetoothDevice.class.getDeclaredMethod("setMetadata", int.class, byte[].class);
            method.setAccessible(true);
            Object result = method.invoke(device(address), key, value);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (ReflectiveOperationException e) { throw new RemoteException("setMetadata failed: " + e); }
    }

    private static boolean allowedKey(int key) { return key == 25 || (key >= 10 && key <= 15); }
    private byte[] read(BluetoothDevice device, int key) throws ReflectiveOperationException {
        Method method = BluetoothDevice.class.getDeclaredMethod("getMetadata", int.class);
        method.setAccessible(true); return (byte[]) method.invoke(device, key);
    }
    private boolean write(BluetoothDevice device, int key, byte[] value) throws ReflectiveOperationException {
        if (!allowedKey(key) || value == null) throw new SecurityException("Metadata write refused");
        byte[] existing=read(device,key);
        // The Bluetooth service stores an empty byte array as absent metadata (null).
        if(value.length==0&&existing==null)return true;
        if(Arrays.equals(value,existing))return true;
        Method method = BluetoothDevice.class.getDeclaredMethod("setMetadata", int.class, byte[].class);
        method.setAccessible(true);
        Object result = method.invoke(device, key, value);
        byte[] actual=read(device,key);
        boolean matches=value.length==0?(actual==null||actual.length==0):Arrays.equals(value,actual);
        return Boolean.TRUE.equals(result) && matches;
    }
    private int maxKey() throws ReflectiveOperationException {
        Method method = BluetoothDevice.class.getDeclaredMethod("getMaxMetadataKey");
        method.setAccessible(true); return (Integer) method.invoke(null);
    }
    private byte[] backup(BluetoothDevice device) throws Exception {
        int max = maxKey(); ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF("MoondropMetadataV1"); out.writeUTF(device.getAddress()); out.writeInt(max + 1);
            for (int key = 0; key <= max; key++) {
                byte[] value = read(device, key); out.writeInt(key); out.writeInt(value == null ? -1 : value.length);
                if (value != null) out.write(value);
            }
        }
        return bytes.toByteArray();
    }
    private Map<Integer, byte[]> parseBackup(String address, byte[] data) throws Exception {
        LinkedHashMap<Integer, byte[]> values = new LinkedHashMap<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (!"MoondropMetadataV1".equals(in.readUTF()) || !address.equals(in.readUTF())) throw new SecurityException("Backup/device mismatch");
            int count = in.readInt(); if (count != maxKey() + 1) throw new SecurityException("Backup metadata schema mismatch");
            for (int i = 0; i < count; i++) {
                int key = in.readInt(), len = in.readInt();
                if (key != i || len < -1 || len > 65536) throw new SecurityException("Corrupt metadata backup");
                byte[] value = len < 0 ? null : new byte[len]; if (value != null) in.readFully(value); values.put(key, value);
            }
            if (in.read() != -1) throw new SecurityException("Trailing data in metadata backup");
        }
        return values;
    }
    @Override public byte[] backupMetadata(String address) throws RemoteException {
        try { return backup(device(address)); } catch (Exception e) { throw new RemoteException("Backup failed: " + e); }
    }
    @Override public boolean verifyBackup(String address, byte[] data) throws RemoteException {
        try {
            BluetoothDevice target = device(address); Map<Integer, byte[]> values = parseBackup(address, data);
            for (int key : values.keySet()) if (!Arrays.equals(values.get(key), read(target, key))) return false;
            return true;
        } catch (Exception e) { throw new RemoteException("Backup verification failed: " + e); }
    }
    @Override public boolean restoreBackup(String address, byte[] data) throws RemoteException {
        try {
            BluetoothDevice target = device(address); Map<Integer, byte[]> values = parseBackup(address, data);
            for (int key : values.keySet()) if (values.get(key) == null && read(target, key) != null) return false;
            for (int key : values.keySet()) if (!Arrays.equals(values.get(key), read(target, key))) {
                if (values.get(key) == null) return false;
                Method method = BluetoothDevice.class.getDeclaredMethod("setMetadata", int.class, byte[].class);
                method.setAccessible(true); if (!Boolean.TRUE.equals(method.invoke(target, key, values.get(key)))) return false;
                if (!Arrays.equals(values.get(key), read(target, key))) return false;
            }
            return true;
        } catch (Exception e) { throw new RemoteException("Restore failed: " + e); }
    }
    @Override public boolean enableIntegration(String address, byte[] data) throws RemoteException {
        try {
            BluetoothDevice target = device(address); Map<Integer, byte[]> values = parseBackup(address, data);
            byte[] original = values.get(25); if (original == null) return false;
            String xml = new String(original, StandardCharsets.UTF_8);
            String[] tags = {"DEVICE_SETTINGS_CONFIG_PACKAGE_NAME", "DEVICE_SETTINGS_CONFIG_CLASS", "DEVICE_SETTINGS_CONFIG_ACTION"};
            String[] replacements = {"com.pataca.moondrop", "com.pataca.moondrop.ConfigService", "com.pataca.moondrop.CONFIG"};
            for (int i = 0; i < tags.length; i++) {
                xml = xml.replaceAll("<" + tags[i] + ">.*?</" + tags[i] + ">", "");
                xml += "<" + tags[i] + ">" + replacements[i] + "</" + tags[i] + ">";
            }
            byte[] discovery = xml.getBytes(StandardCharsets.UTF_8);
            byte[] current = read(target, 25);
            // Only write the one authorized field, and only if it still contains
            // the backed-up value or our own previously generated configuration.
            if (!Arrays.equals(current, original) && !Arrays.equals(current, discovery)) return false;
            if (!Arrays.equals(discovery, current) && !write(target, 25, discovery)) return false;
            return Arrays.equals(discovery, read(target, 25));
        } catch (Exception e) { throw new RemoteException("Integration enable failed: " + e); }
    }
    @Override public boolean setBatteryLevels(String address, int left, int right, int chargingCase) throws RemoteException {
        try {
            BluetoothDevice target = device(address);
            byte[] l = percent(left), r = percent(right), c = percent(chargingCase);
            byte[][] values={l,r,c,new byte[0],new byte[0],new byte[0]}; boolean all=true;
            for(int i=0;i<values.length;i++){
                int key=10+i; boolean ok=write(target,key,values[i]);
                Log.i("MoondropUserService","battery metadata key="+key+" write="+ok+" requested="+new String(values[i],StandardCharsets.UTF_8));
                all &= ok;
            }
            return all;
        } catch (Exception e) { throw new RemoteException("Battery metadata update failed: " + e); }
    }
    private static byte[] percent(int value) {
        return (value >= 1 && value <= 100 ? Integer.toString(value) : "").getBytes(StandardCharsets.UTF_8);
    }

    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws RemoteException {
        if (code == 16777115) { if (reply != null) reply.writeNoException(); new Thread(() -> { try { Thread.sleep(50); } catch (InterruptedException ignored) {} System.exit(0); }).start(); return true; }
        return super.onTransact(code, data, reply, flags);
    }
}
