# Changelog

## 1.0.0 â€” 2026-12-17

First official release.

- Adds native Android settings for Normal, ANC, and Transparency on Moondrop Space Travel 2.
- Uses GAIA v4 over RFCOMM/SPP and confirms ANC state from headset responses.
- Reads real left and right earbud battery levels, including single-ear states and TWS reconnect recovery.
- Repairs the required native Bluetooth metadata after reconnect and supports backup and restore.
- Uses an explicitly authorized Shizuku-compatible shell UserService; Nightzuku was validated on the test device.
- Charging-case battery is unavailable.
