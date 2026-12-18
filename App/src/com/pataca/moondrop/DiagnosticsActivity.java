package com.pataca.moondrop;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;
import android.view.Window;
import android.widget.*;
import android.bluetooth.*;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Base64;
import rikka.shizuku.Shizuku;

public final class DiagnosticsActivity extends Activity {
    private TextView status;
    private PrivilegeManager privileges;
    private IMetadataPrivileged metadataService;
    private final Shizuku.OnBinderReceivedListener binderReceived = () -> runOnUiThread(this::refreshStatus);
    private final Shizuku.OnBinderDeadListener binderDead = () -> runOnUiThread(this::refreshStatus);
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (code, result) -> runOnUiThread(this::refreshStatus);
    private final ServiceConnection metadataConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            metadataService = IMetadataPrivileged.Stub.asInterface(binder);
            new Thread(() -> {
                try {
                    int uid = metadataService.getUid();
                    runOnUiThread(() -> status.setText(uid == 2000
                            ? privileges.state() + "\\nUserService UID=2000"
                            : "UserService UID inesperado=" + uid + "; operacao recusada"));
                } catch (Exception e) { runOnUiThread(() -> status.setText("UserService falhou: " + e)); }
            }, "metadata-status").start();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            metadataService = null; refreshStatus();
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        privileges = new PrivilegeManager(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        TextView title = new TextView(this);
        title.setText("Moondrop Native"); title.setTextSize(26);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView details = new TextView(this);
        details.setText("Space Travel 2 · Integracao nativa"); details.setTextSize(16);
        root.addView(details, new LinearLayout.LayoutParams(-1, -2));
        status = new TextView(this); status.setTextSize(14); status.setPadding(0, 20, 0, 20);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        Button authorize = new Button(this); authorize.setText("Autorizar acesso privilegiado");
        root.addView(authorize, new LinearLayout.LayoutParams(-1, -2));
        authorize.setOnClickListener(v -> {
            if (privileges.needsNightzukuApiPermission()) { privileges.requestAuthorization(this); return; }
            if (!privileges.hasBinder()) { refreshStatus(); return; }
            if (privileges.authorizedShell()) bindUserService();
            else privileges.requestAuthorization(this);
        });
        Button openManager = new Button(this); openManager.setText("Abrir Nightzuku / Shizuku");
        root.addView(openManager, new LinearLayout.LayoutParams(-1, -2));
        openManager.setOnClickListener(v -> {
            String pkg = privileges.installedManager();
            Intent launch = pkg == null ? null : getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) startActivity(launch); else status.setText("Nightzuku/Shizuku nao encontrado.");
        });
        Button read = new Button(this); read.setText("Ler metadado 25 via shell");
        root.addView(read, new LinearLayout.LayoutParams(-1, -2));
        read.setOnClickListener(v -> {
            if (metadataService == null) { bindUserService(); return; }
            new Thread(() -> readMetadata25(), "metadata-read").start();
        });
        Button backup = new Button(this); backup.setText("Criar backup dos metadados");
        root.addView(backup, new LinearLayout.LayoutParams(-1, -2));
        backup.setOnClickListener(v -> runMetadataAction("backup", () -> {
            byte[] bytes = metadataService.backupMetadata(findHeadsetAddress());
            File dir = getExternalFilesDir(null); if (dir == null) throw new IllegalStateException("Armazenamento indisponivel");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Nao foi possivel criar diretorio de backup");
            File file = new File(dir, "metadata-backup-" + System.currentTimeMillis() + ".bin");
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); }
            File original = new File(dir, "metadata-original-20261216.bin");
            if (!original.exists()) {
                String address = findHeadsetAddress();
                byte[] current25 = metadataService.readMetadata(25, address);
                String xml = current25 == null ? "" : new String(current25, java.nio.charset.StandardCharsets.UTF_8);
                if (current25 == null || xml.contains("com.pataca.moondrop.ConfigService"))
                    throw new IllegalStateException("Backup salvo, mas metadado 25 indica integração ativa ou ausente; backup original não foi criado.");
                if (!metadataService.verifyBackup(address, bytes))
                    throw new IllegalStateException("Backup salvo, mas a verificação de metadados falhou.");
                try (FileOutputStream out = new FileOutputStream(original)) { out.write(bytes); }
                return "Backup original criado e verificado; cópia adicional: " + file.getName();
            }
            return "Backup adicional salvo: " + file.getName() + ". O backup original existente foi preservado.";
        }));
        Button enable = new Button(this); enable.setText("Ativar integração nativa (metadado 25)");
        root.addView(enable, new LinearLayout.LayoutParams(-1, -2));
        enable.setOnClickListener(v -> runMetadataAction("enable", () -> {
            byte[] bytes = loadOriginalBackup();
            boolean ok = metadataService.enableIntegration(findHeadsetAddress(), bytes);
            return ok ? "Metadado 25 confirmado; demais metadados preservados." : "Ativacao recusada: metadado 25 nao corresponde ao backup original.";
        }));
        Button clearBattery = new Button(this); clearBattery.setText("Remover metadados antigos de bateria (backup preservado)");
        root.addView(clearBattery, new LinearLayout.LayoutParams(-1, -2));
        clearBattery.setOnClickListener(v -> runMetadataAction("battery-cleanup", () -> {
            boolean ok = metadataService.setBatteryLevels(findHeadsetAddress(), -1, -1, -1);
            if (!ok) throw new IllegalStateException("Bluetooth framework recusou uma ou mais chaves 10-15; o backup original permanece intacto.");
            return "Baterias/estados desconhecidos limpos; backup original preservado.";
        }));
        Button batteryDiag = new Button(this); batteryDiag.setText("Diagnosticar metadados de bateria");
        root.addView(batteryDiag, new LinearLayout.LayoutParams(-1, -2));
        batteryDiag.setOnClickListener(v -> runMetadataAction("battery-metadata", () -> {
            StringBuilder report = new StringBuilder();
            for (int key=10; key<=15; key++) { byte[] value=metadataService.readMetadata(key,findHeadsetAddress()); report.append(key).append('=').append(value==null?"<null>":Base64.getEncoder().encodeToString(value)).append(' '); }
            return report.toString();
        }));
        Button batteryState = new Button(this); batteryState.setText("Últimas baterias reais via GAIA");
        root.addView(batteryState, new LinearLayout.LayoutParams(-1, -2));
        batteryState.setOnClickListener(v -> {
            android.content.SharedPreferences p=getSharedPreferences("gaia_battery",MODE_PRIVATE);
            long at=p.getLong("read_at",0); if(at==0){status.setText("Sem resposta GAIA real registrada ainda.");return;}
            int l=p.getInt("left",-1),r=p.getInt("right",-1);
            String ls=l>=1&&l<=100?l+"%":"desconhecida",rs=r>=1&&r<=100?r+"%":"desconhecida";
            status.setText("GAIA L="+ls+" · R="+rs+" · estojo não reportado\nLeitura: "+new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(new java.util.Date(at)));
        });
        Button connectGaia = new Button(this); connectGaia.setText("Consultar ANC e baterias agora");
        root.addView(connectGaia, new LinearLayout.LayoutParams(-1, -2));
        connectGaia.setOnClickListener(v -> {try{String address=findHeadsetAddress();Intent i=new Intent(this,DeviceSettingsService.class);i.putExtra("diagnostic_refresh_address",address);startService(i);status.setText("Sessão GAIA aberta por até 15 s; confirme os RX no Logcat.");}catch(Exception e){status.setText("RFCOMM não iniciado: "+e);}});
        Button restore = new Button(this); restore.setText("Restaurar backup original");
        root.addView(restore, new LinearLayout.LayoutParams(-1, -2));
        restore.setOnClickListener(v -> runMetadataAction("restore", () -> {
            boolean ok = metadataService.restoreBackup(findHeadsetAddress(), loadOriginalBackup());
            return ok ? "Backup restaurado e verificado." : "Restauracao recusada; confirme valores nulos/backup.";
        }));
        ScrollView scroll = new ScrollView(this); scroll.addView(root);
        setContentView(scroll);
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        refreshStatus();
        String scenario = getIntent().getStringExtra("diagnostic_capture_scenario");
        if (scenario != null) {
            try {
                String address = findHeadsetAddress();
                android.content.SharedPreferences cache = getSharedPreferences("gaia_battery", MODE_PRIVATE);
                long readAt = cache.getLong("read_at", 0L);
                long age = readAt == 0 ? -1 : Math.max(0, System.currentTimeMillis() - readAt);
                Log.i("MoondropBattery", "DIAG_CACHE_BEFORE scenario=" + scenario + " left=" + cache.getInt("left", -1) + " right=" + cache.getInt("right", -1) + " readAtMs=" + readAt + " ageMs=" + age);
                Intent service = new Intent(this, DeviceSettingsService.class);
                service.putExtra("diagnostic_battery_scenario", scenario);
                service.putExtra("diagnostic_battery_address", address);
                startService(service);
                status.setText("Captura " + scenario + ": leituras GAIA em 0, 2, 5 e 10 s; confira Logcat.");
            } catch (Exception e) { Log.e("MoondropBattery", "DIAG start failed scenario=" + scenario, e); }
        }
        String armReconnect = getIntent().getStringExtra("diagnostic_arm_reconnect_scenario");
        if (armReconnect != null) {
            getSharedPreferences("gaia_diagnostic", MODE_PRIVATE).edit().putString("next_reconnect_scenario", armReconnect).apply();
            Log.i("MoondropBattery", "DIAG_ARMED_NEXT_RECONNECT scenario=" + armReconnect);
            status.setText("Captura armada para a próxima reconexão: baseline e 2/5/10 s.");
        }
    }

    private void bindUserService() {
        try { privileges.bindMetadata(metadataConnection); status.setText(privileges.state() + "\\nConectando UserService..."); }
        catch (Throwable e) { status.setText("Nao foi possivel iniciar UserService: " + e); }
    }

    private void refreshStatus() { if (status != null) status.setText(privileges.state()); }
    private void readMetadata25() {
        try {
            String address = null;
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                String name = device.getName();
                if (name != null && name.equalsIgnoreCase("Space Travel 2")) { address = device.getAddress(); break; }
            }
            if (address == null) { runOnUiThread(() -> status.setText("Space Travel 2 nao esta pareado.")); return; }
            byte[] value = metadataService.readMetadata(25, address);
            String encoded = value == null ? "<null>" : Base64.getEncoder().encodeToString(value);
            String finalAddress = address;
            runOnUiThread(() -> status.setText(privileges.state() + "\\nEndereco=" + finalAddress + "\\nmetadata25(base64)=" + encoded));
        } catch (Exception e) { runOnUiThread(() -> status.setText("Falha lendo metadado via shell: " + e)); }
    }

    private String findHeadsetAddress() throws Exception {
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            String name = device.getName();
            if (name != null && name.equalsIgnoreCase("Space Travel 2")) return device.getAddress();
        }
        throw new IllegalStateException("Space Travel 2 nao esta pareado");
    }
    private byte[] loadOriginalBackup() throws Exception {
        File dir = getExternalFilesDir(null);
        File file = dir == null ? null : new File(dir, "metadata-original-20261216.bin");
        if (file == null || !file.isFile()) throw new IllegalStateException("Backup original ausente no armazenamento do app");
        return java.nio.file.Files.readAllBytes(file.toPath());
    }
    private interface MetadataAction { String run() throws Exception; }
    private void runMetadataAction(String label, MetadataAction action) {
        if (metadataService == null) { status.setText("Autorize e conecte o UserService shell primeiro."); return; }
        new Thread(() -> {
            try { String result = action.run(); runOnUiThread(() -> status.setText(label + ": " + result)); }
            catch (Exception e) { runOnUiThread(() -> status.setText(label + " falhou: " + e)); }
        }, "metadata-" + label).start();
    }

    @Override protected void onResume() { super.onResume(); refreshStatus(); }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == PrivilegeManager.REQUEST_CODE + 1) {
            refreshStatus();
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                status.setText("Permissao Nightzuku API concedida. Aguarde o Binder e toque em Autorizar novamente.");
        }
    }
    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permissionResult);
        privileges.unbind();
        super.onDestroy();
    }
}
