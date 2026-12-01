# Supplied APK inspection

The supplied `SR-EDITOR_1.0.0.apk` was inspected directly from the uploaded archive.

- Application ID: `dev.servers.app`
- Application label: `SR-EDITOR`
- Version name: `1.0.0`
- Version code: `1`
- Minimum Android API: `26`
- Target Android API: `34`
- Launcher activity: `dev.servers.app.MainActivity`
- Main compiled classes include `MainActivity`, `Packs`, `Prefs`, `Saf`, `Servers`, `Shells`, and `Ui`.
- The APK contains no bundled Android PRoot executable, PRoot loader, Box64 executable, or Linux root filesystem.

The APK's DEX strings confirm server folder discovery, server ZIP import/update, `start.sh`, Bedrock executable and JAR launch fallbacks, pack import/install, per-server logs, command input, start-all/stop-all controls, and automatic start/restart preferences.

This project is a source reconstruction from the compiled APK, not the original source code. The reconstructed UI follows the original application's dark monochrome visual direction and main navigation but has not been verified pixel-for-pixel against the original APK.
