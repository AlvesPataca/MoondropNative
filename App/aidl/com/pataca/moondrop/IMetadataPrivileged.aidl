package com.pataca.moondrop;

interface IMetadataPrivileged {
    int getUid();
    byte[] readMetadata(int key, String address);
    boolean writeMetadata(int key, String address, in byte[] value);
    byte[] backupMetadata(String address);
    boolean verifyBackup(String address, in byte[] backup);
    boolean restoreBackup(String address, in byte[] backup);
    boolean enableIntegration(String address, in byte[] backup);
    boolean setBatteryLevels(String address, int left, int right, int chargingCase);
}
