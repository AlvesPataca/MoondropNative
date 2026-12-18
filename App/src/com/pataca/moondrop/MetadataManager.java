package com.pataca.moondrop;
import android.bluetooth.*;import android.content.*;import android.util.Log;import java.nio.charset.StandardCharsets;import java.util.*;
final class MetadataManager {
 static String read(Context c,String address){
  try{BluetoothDevice d=c.getSystemService(BluetoothManager.class).getAdapter().getRemoteDevice(address);byte[] b=(byte[])BluetoothDevice.class.getMethod("getMetadata",int.class).invoke(d,25);return b==null?"<null>":Base64.getEncoder().encodeToString(b)+" | "+new String(b,StandardCharsets.UTF_8);}
  catch(Throwable e){return "<ERROR "+e+">";}
 }
 static void log(Context c,String address,String event){String value=read(c,address);long now=System.currentTimeMillis();Log.i("MoondropDiag","event="+event+" address="+address+" time="+now+" metadata25="+value);}
}
