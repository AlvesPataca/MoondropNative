package com.pataca.moondrop;
import android.content.Context;
import android.os.Binder;
import android.content.pm.PackageManager;
final class CallerGuard {
 static void enforce(Context context){
 int uid=Binder.getCallingUid();
 if(uid==android.os.Process.myUid())return;
 PackageManager pm=context.getPackageManager();
 String[] packages=pm.getPackagesForUid(uid);
 if(packages!=null)for(String name:packages){
 if((name.equals("com.android.settings")||name.equals("com.android.systemui"))
 &&pm.checkSignatures("android",name)==PackageManager.SIGNATURE_MATCH)return;
 }
 throw new SecurityException("MoondropNative: unauthorized UID "+uid);
 }
}
