package com.pataca.moondrop;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import java.io.File;
import java.nio.file.Files;
import rikka.shizuku.Shizuku;

/** Short, event-driven shell operation: capture metadata and repair key 25 on ACL connect. */
public final class BluetoothEventReceiver extends BroadcastReceiver {
    private static final String TAG = "MoondropReconnect";
    private static volatile boolean active;

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        Log.i(TAG,"BROADCAST_IN action="+action);
        if (action == null || (!BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                && !BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action))) return;
        final BluetoothDevice device;
        try { device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE); }
        catch (Throwable e) { Log.e(TAG,"EXTRA_DEVICE decode failed for "+action,e); return; }
        if (device == null) { Log.w(TAG,"received="+action+" without EXTRA_DEVICE"); return; }
        final String name, address;
        try { name = device.getName(); address = device.getAddress(); }
        catch (SecurityException e) { Log.e(TAG, "BLUETOOTH_CONNECT denied", e); return; }
        Log.i(TAG,"RECEIVED action="+action+" address="+address+" name="+name);
        boolean match=name!=null&&name.toLowerCase(java.util.Locale.ROOT).contains("space travel 2");
        if(!match)try{for(BluetoothDevice bonded:context.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter().getBondedDevices()){String bondedName=bonded.getName();if(address.equalsIgnoreCase(bonded.getAddress())&&bondedName!=null&&bondedName.toLowerCase(java.util.Locale.ROOT).contains("space travel 2")){match=true;break;}}}catch(Throwable e){Log.w(TAG,"bonded-device fallback failed",e);}
        if (!match) { Log.i(TAG,"SKIPPED unmatched Bluetooth device"); return; }
        final PendingResult pending = goAsync();
        synchronized (BluetoothEventReceiver.class) {
            if (active) { Log.i(TAG, "event skipped; shell operation already active"); pending.finish(); return; }
            active = true;
        }
        new Operation(context.getApplicationContext(), address, action, pending).start();
    }

    private static final class Operation {
        final Context context; final String address, action; final PendingResult pending;
        final Handler handler = new Handler(Looper.getMainLooper());
        final Shizuku.UserServiceArgs args;
        IMetadataPrivileged api;
        ServiceConnection connection;
        boolean privilegeTransferred;
        boolean done;
        final Runnable timeout = () -> finish("TIMEOUT awaiting Nightzuku/Shizuku UserService");

        Operation(Context context, String address, String action, PendingResult pending) {
            this.context=context; this.address=address; this.action=action; this.pending=pending;
            args = new Shizuku.UserServiceArgs(new ComponentName(context, MetadataUserService.class))
                    .tag("moondrop-metadata-v1").version(1).processNameSuffix("metadata").daemon(false);
        }
        void start() {
            Log.i(TAG, "event="+action+" address="+address+" stage=EVENT_RECEIVED");
            handler.postDelayed(timeout, 20000);
            try {
                if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission()!=0 || Shizuku.getUid()!=2000) {
                    finish("PRIVILEGE_UNAVAILABLE binder/permission/shell UID check failed"); return;
                }
                connection = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName n, IBinder binder) {
                        api=IMetadataPrivileged.Stub.asInterface(binder);
                        new Thread(() -> runShellOperation(), "metadata-reconnect").start();
                    }
                    @Override public void onServiceDisconnected(ComponentName n) { finish("UserService disconnected"); }
                };
                Shizuku.bindUserService(args, connection);
            } catch (Throwable e) { finish("PRIVILEGE_BIND_FAILED "+e); }
        }
        void runShellOperation() {
            try {
                if (api.getUid()!=2000) throw new SecurityException("UserService UID is not shell");
                byte[] atDelivery=api.readMetadata(25,address);
                logValue("AT_BROADCAST", atDelivery);
                Thread.sleep(1500);
                byte[] settled=api.readMetadata(25,address);
                logValue("AFTER_DELAY", settled);
                if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                    File f=new File(context.getExternalFilesDir(null), "metadata-original-20261216.bin");
                    if (!f.isFile()) throw new IllegalStateException("Original metadata backup missing");
                    boolean changed=api.enableIntegration(address, Files.readAllBytes(f.toPath()));
                    byte[] after=api.readMetadata(25,address);
                    logValue("AFTER_REPAIR", after);
                    Log.i(TAG, "repair="+(changed?"VERIFIED":"NOT_NEEDED_OR_REFUSED")+
                            " changed="+(!java.util.Arrays.equals(settled,after)));
                    if (!changed && !java.util.Arrays.equals(settled,after)) throw new IllegalStateException("metadata 25 did not verify");
                    requestQuickGaiaRefresh();
                } else {
                    Log.i(TAG, "event="+action+" stage=FINAL metadata25="+encode(settled));
                }
                finish("OK");
            } catch (Throwable e) { Log.e(TAG, "shell metadata operation failed", e); finish("FAILED "+e); }
        }
        void requestQuickGaiaRefresh() {
            try {
                Intent service=new Intent(context,DeviceSettingsService.class);
                service.putExtra("diagnostic_refresh_address",address);
                String capture=context.getSharedPreferences("gaia_diagnostic",Context.MODE_PRIVATE).getString("next_reconnect_scenario",null);
                if(capture!=null){service.putExtra("diagnostic_battery_scenario",capture);service.putExtra("diagnostic_battery_address",address);}
                DeviceSettingsService.adoptPrivilege(api,args,connection);
                ComponentName started=context.startService(service);
                privilegeTransferred=started!=null;
                if(started!=null&&capture!=null)context.getSharedPreferences("gaia_diagnostic",Context.MODE_PRIVATE).edit().remove("next_reconnect_scenario").apply();
                Log.i(TAG, "quick GAIA refresh="+(started==null?"NOT_STARTED":"STARTED "+started.flattenToShortString())+" privilegeSessionTransferred="+privilegeTransferred+" delayedCapture="+(capture==null?"none":capture));
            } catch (Throwable e) { Log.w(TAG,"quick GAIA refresh could not start; battery remains last-known",e); }
        }
        void logValue(String stage, byte[] value) {
            Log.i(TAG, "event="+action+" address="+address+" stage="+stage+
                    " metadata25="+encode(value)+" utf8="+(value==null?"<null>":new String(value, java.nio.charset.StandardCharsets.UTF_8)));
        }
        String encode(byte[] value) { return value==null?"<null>":Base64.encodeToString(value,Base64.NO_WRAP); }
        synchronized void finish(String result) {
            if(done)return; done=true; handler.removeCallbacks(timeout);
            Log.i(TAG, "event="+action+" address="+address+" result="+result);
            if(connection!=null&&!privilegeTransferred)try{Shizuku.unbindUserService(args,connection,true);}catch(Throwable ignored){}
            synchronized (BluetoothEventReceiver.class) { active=false; }
            pending.finish();
        }
    }
}
