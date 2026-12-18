package com.pataca.moondrop;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import rikka.shizuku.Shizuku;

/** API V3 privilege adapter shared by Nightzuku and upstream Shizuku. */
final class PrivilegeManager {
    static final int REQUEST_CODE = 41;
    static final String NIGHTZUKU = "kerneldroid.nightzuku";
    static final String NIGHTZUKU_API = "kerneldroid.nightzuku.permission.API";
    static final String SHIZUKU = "moe.shizuku.privileged.api";
    private final Context context;
    private IMetadataPrivileged metadata;
    private ServiceConnection connection;

    PrivilegeManager(Context context) { this.context = context.getApplicationContext(); }

    String installedManager() {
        if (installed(NIGHTZUKU)) return NIGHTZUKU;
        if (installed(SHIZUKU)) return SHIZUKU;
        return null;
    }

    private boolean installed(String packageName) {
        try { context.getPackageManager().getPackageInfo(packageName, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    boolean hasBinder() { try { return Shizuku.pingBinder(); } catch (Throwable e) { return false; } }
    boolean authorizedShell() {
        try { return hasBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED && Shizuku.getUid() == 2000; }
        catch (Throwable e) { return false; }
    }
    boolean needsNightzukuApiPermission() {
        return NIGHTZUKU.equals(installedManager()) && context.checkSelfPermission(NIGHTZUKU_API) != PackageManager.PERMISSION_GRANTED;
    }
    String state() {
        String manager = installedManager();
        if (manager == null) return "Nightzuku/Shizuku nao instalado";
        if (needsNightzukuApiPermission()) return "Nightzuku instalado; permissao API do Nightzuku ainda nao autorizada";
        if (!hasBinder()) return manager + " instalado; Binder nao recebido pelo Moondrop";
        try {
            int uid = Shizuku.getUid();
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return manager + " ativo (UID " + uid + "); autorizacao pendente";
            return manager + " autorizado; UID=" + uid + (uid == 2000 ? " (shell)" : " (UID inesperado; operacoes bloqueadas)");
        } catch (Throwable e) { return manager + " Binder presente, verificacao falhou: " + e.getClass().getSimpleName(); }
    }
    void requestAuthorization(Activity activity) {
        if (needsNightzukuApiPermission()) { activity.requestPermissions(new String[]{NIGHTZUKU_API}, REQUEST_CODE + 1); return; }
        if (hasBinder()) Shizuku.requestPermission(REQUEST_CODE);
    }

    synchronized void bindMetadata(ServiceConnection callback) {
        if (!authorizedShell()) throw new SecurityException("Exige autorizacao Shizuku e UID shell 2000");
        if (connection != null) return;
        connection = callback;
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context, MetadataUserService.class))
                .tag("moondrop-metadata-v1").version(1).processNameSuffix("metadata").daemon(false);
        Shizuku.bindUserService(args, connection);
    }
    synchronized IMetadataPrivileged metadata() { return metadata; }
    synchronized void accept(IBinder binder) { metadata = IMetadataPrivileged.Stub.asInterface(binder); }
    synchronized void unbind() {
        if (connection == null) return;
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context, MetadataUserService.class))
                .tag("moondrop-metadata-v1").version(1).processNameSuffix("metadata").daemon(false);
        try { Shizuku.unbindUserService(args, connection, true); } catch (Throwable ignored) {}
        connection = null; metadata = null;
    }
}
