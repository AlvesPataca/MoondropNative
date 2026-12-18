# MoondropNative

MoondropNative adds native Android device settings for the Moondrop Space Travel 2. It exposes ANC controls in the system Bluetooth device page and synchronizes real left/right earbud battery readings through the headset's GAIA protocol.

## Features

- Native Android device settings for Normal, ANC, and Transparency modes.
- GAIA v4 over Bluetooth Classic RFCOMM/SPP; state is read from the headset and each ANC change is confirmed by a device response.
- Real left and right battery readings, including single-ear use. A short retry handles the TWS synchronization window after reconnect.
- Reconnection monitoring repairs only the required Bluetooth metadata when the system replaces it.
- Backup and restore controls for the original Bluetooth metadata.
- User-authorized shell operations through the Shizuku API, with Nightzuku used on the tested Android 17 device. No root is required.

The charging case battery is unavailable and is not displayed as a real reading.

## What has been tested

Physically validated on a Google Pixel 9 Pro running Android 17 (API 37), paired with a Moondrop Space Travel 2 (MD-TWS-046), using Nightzuku 13.7.1.r67.6a91229. Tests included all three ANC modes, bilateral and single-ear battery reads, swapping the active earbud, repeated case/reconnect cycles, Android restarts, and recovery after an Android update. The user confirmed native controls and battery values on the device.

The manifest declares Android API 33 as the minimum and API 37 as the target. Other Android versions, devices, headset variants, Shizuku distributions, and firmware versions have not been validated. Their compatibility is unconfirmed. In particular, Shizuku is integrated through its documented API, but Nightzuku is the privileged service actually validated on the test device.

## Requirements

- Android 13 or later (declared minimum; only the device above is physically tested).
- A paired Moondrop Space Travel 2 using the tested GAIA v4 SPP behavior.
- Nightzuku or a compatible Shizuku service running and explicitly authorized by the user. The service must provide an authorized shell UserService (UID 2000); the app checks the UID and blocks privileged operations otherwise.
- Bluetooth Connect permission when requested by Android.

Metadata writes require privileged shell access. `BLUETOOTH_CONNECT` alone is not sufficient. The app does not use root, LSPosed, Xposed, modified system APKs, or disabled Android protections.

## Install

Download the signed `MoondropNative-v1.0.0.apk` from the GitHub release and install it on the phone. Open the app, start/authorize Nightzuku (or a compatible Shizuku service), grant the requested app/API permissions, and confirm that the displayed service UID is shell (2000). Pair/connect the headset. Before enabling integration for the first time, use **Create metadata backup** while the original device metadata is still present, then choose **Enable native integration**. The original backup is saved privately on the phone and is not distributed.

Android may require enabling installation from the chosen file source. The app does not need a computer for normal reconnection recovery after setup.

## App controls and recovery

The app shows privilege service status, metadata 25, headset connection and ANC state, recent GAIA battery results, diagnostics, backup, enable, and restore actions. The first backup operation creates the private original snapshot only when metadata 25 is not already the Moondrop integration; subsequent backups do not overwrite that original. Battery values are only updated from valid headset responses; unknown or offline earbud values are cleared instead of being treated as current. The case battery remains unavailable.

To disable the integration and return to the saved original settings, open MoondropNative, authorize the privileged service, and choose **Restore original backup**. Keep the app's private backup until restoration has completed and been verified. The **Enable native integration** action can reapply the integration from that saved original metadata. If the privileged service is unavailable, restore is unavailable until it is running and authorized again; do not substitute root or direct privileged writes from an unprivileged shell.

## Build (Windows)

The checked-in `App/build.ps1` reads `ANDROID_HOME` and `JAVA_HOME` from the local environment. Install Android SDK platform 37/build-tools 36.0.0 and Java 21, set those paths plus `MOONDROP_KEYSTORE_PASSWORD` and `MOONDROP_KEY_PASSWORD` in the local PowerShell session, then run:

```powershell
./App/build.ps1
```

The build requires the original signing keystore at `App/build/debug.jks`; that file and its passwords are intentionally excluded from Git. Keep a secure backup of the keystore and use it for all future updates. A different key cannot update an installation signed with the original key. If you do not have the original keystore and credentials, you can build a separately signed copy, but it will not be update-compatible with the existing installation.

## Privacy and diagnostics

The source repository excludes device captures, Logcat, metadata backups, APK build output, signing keys, and Android reverse-engineering artifacts. Metadata backups are device-specific and must be kept private. Diagnostic logs can include Bluetooth addresses; review and redact them before sharing.

## Third-party components and license

The app includes Shizuku API, AIDL, and provider classes from RikkaApps, distributed under Apache License 2.0; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). MoonEar, MoonPair, and Gadgetbridge were consulted as protocol/architecture references. Those projects use GPL-3.0; no code from them is included in this app or source release, so their source license is not being applied to this project. This project does not currently grant a general license to reuse its own code; no project license has been declared.

## Credits and scope

MoondropNative is an independent community project and is not affiliated with Moondrop or Google. Space Travel 2 and Android are trademarks of their respective owners. The app implements only the validated native ANC and earbud battery integration described above; equalization and case battery reporting are not included.
