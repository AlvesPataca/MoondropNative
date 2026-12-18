package com.pataca.moondrop;
import android.app.Service;
import android.content.Intent;
import android.os.*;
import android.util.Log;
public class ConfigService extends Service {
 static final String PREFIX="com.android.settingslib.bluetooth.devicesettings.";
 static void device(Parcel p){if(p.readInt()!=0){p.readString();p.readBundle();}}
 static void builtin(Parcel p,int id,String key){p.writeInt(1);p.writeInt(id);p.writeString(null);p.writeString(null);p.writeString(null);p.writeBoolean(false);p.writeString(key);p.writeBundle(Bundle.EMPTY);}
 public IBinder onBind(Intent i){return new Binder(){protected boolean onTransact(int c,Parcel d,Parcel r,int f)throws RemoteException{
 if(c==INTERFACE_TRANSACTION){r.writeString(PREFIX+"IDeviceSettingsConfigProviderService");return true;}
 if(c!=2)return super.onTransact(c,d,r,f);
 CallerGuard.enforce(ConfigService.this);d.enforceInterface(PREFIX+"IDeviceSettingsConfigProviderService");device(d);IBinder cb=d.readStrongBinder();if(d.readInt()!=0)d.readBundle();d.enforceNoDataAvail();
 Parcel p=Parcel.obtain();try{p.writeInterfaceToken(PREFIX+"IGetDeviceSettingsConfigCallback");p.writeInt(1);p.writeBoolean(true);p.writeBundle(Bundle.EMPTY);p.writeInt(1);
 p.writeInt(5);builtin(p,1,"general_bluetooth_device_header");builtin(p,2,"advanced_bluetooth_device_header");builtin(p,6,"action_buttons");
 p.writeInt(1);p.writeInt(100);p.writeString(getPackageName());p.writeString(DeviceSettingsService.class.getName());p.writeString("com.pataca.moondrop.SETTINGS");p.writeBoolean(false);p.writeString(null);p.writeBundle(Bundle.EMPTY);
 builtin(p,14,"bluetooth_profiles");
 p.writeInt(0);p.writeParcelable(null,0);p.writeBundle(Bundle.EMPTY);cb.transact(1,p,null,IBinder.FLAG_ONEWAY);Log.i("MoondropNative","Config delivered");}finally{p.recycle();}r.writeNoException();return true;
 }};}
}
