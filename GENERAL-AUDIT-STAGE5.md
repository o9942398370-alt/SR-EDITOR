# SR-EDITOR General Audit — Stage 5 (Final source review)

## Fixes made in this pass

1. Server ZIP import, folder import and add-on import now run on worker threads with progress feedback instead of performing extraction/copying on the UI thread.
2. Server cards now refresh their Starting/Running/Stopped state automatically. This also fixes stale status cards after Start all and Stop all.
3. Linux rootfs extraction now preserves the sticky bit on directories such as `/tmp` and `/dev/shm`, while continuing to strip setuid/setgid bits from extracted entries.
4. Activity lifecycle cleanup now removes both terminal and server-status refresh callbacks.
5. Server folder names containing a colon or control character are rejected because colon is a PRoot bind separator and control characters can corrupt labels/log output.

## Final source checks actually run

- Compiled the standalone `ServerLauncher` Java class using the installed Java compiler.
- Ran four launcher smoke tests: `start.sh` priority, x86_64 Bedrock selecting Box64, AArch64 Bedrock native selection, and named Java server JAR priority.
- `bash -n` passed for `scripts/sign-apk.sh` and `scripts/build-linux-runtime.sh`.
- Parsed the Android manifest and theme XML successfully.
- Parsed both GitHub Actions workflow YAML files successfully.
- Compared all five launcher icon density files with the original APK's extracted icon resources; all five are byte-identical.
- Checked that no `.p12`, `.pfx`, `.jks` or `.keystore` private signing files are included in the project directory.

## Not run / not certified

- No Android Gradle build, Android Lint, unit-test task, APK assembly, emulator install or physical-device install was run.
- No actual PRoot native binary or ARM64 rootfs was built in this environment.
- No Bedrock server or Java server was launched on the target phone.
- No end-to-end test of pack installation, world preservation, network access, process cleanup, sleep/background behavior or automatic restart was possible.
- The Android SDK, NDK and Gradle are not installed in this environment, and external dependency downloads are unavailable. The Android and Linux GitHub Actions workflows therefore remain the required build validation gates.

## Known functional limitations retained

- The original APK's automatic start/restart and per-server custom command settings have not been fully reconstructed.
- A custom `start.sh` that directly invokes an x86_64 Linux executable must call `box64` explicitly; ordinary unrooted Android cannot register host-kernel `binfmt_misc` for the app.
- The console uses process stdin/stdout pipes, not a full PTY terminal. Programs requiring terminal ioctls may not work.
- A launcher that daemonizes and exits immediately may not remain tracked as a running server.
- The app imports the Linux runtime ZIP separately. The root filesystem is not embedded in the APK.
- The supplied keystore's certificate did not match the original APK certificate in the earlier inspection. A rebuilt APK signed with that key may require uninstalling the original package before installation, which can remove app-private data.

## Result

This is the final source-level audit pass requested in this sequence. The ZIP is a reconstructed Android project, not an installable APK. The build and real-device checks above must pass before calling it release-ready.
