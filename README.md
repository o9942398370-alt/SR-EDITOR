# SR-EDITOR

Reconstructed Android project for the supplied SR-EDITOR 1.0.0 APK. The original APK was inspected and its available behavior was used as the reference. It did not contain recoverable Java source files, so this is a source reconstruction, not a byte-for-byte decompilation.

## Current implementation

- Android package: `dev.servers.app`
- App label and version: `SR-EDITOR` / `5.0.0`
- Minimum Android version: API 26
- No Termux dependency at runtime
- Server folders are stored in app-private storage
- Server discovery checks for `start.sh` recursively (up to eight directory levels), then `bedrock_server`, then a `.jar`; directly detected x86-64 Bedrock binaries are launched with Box64, while AArch64 binaries run natively
- Nested launcher folders are used as the server working directory
- Each running server has its own console output and command input
- Each server has a separate PRoot process, temporary and hard-link emulation storage, `/tmp`, and `/dev/shm`
- PRoot runs with process cleanup, SysV IPC support, symlink hard-link emulation and the standard `/dev/fd`/`/dev/random` compatibility binds
- The guest process receives a clean Linux environment instead of inheriting Android process variables
- Android DNS settings are copied to a per-server resolver file when available
- A partial wake lock is held only while server start/run tasks are active
- Server logs rotate after 4 MiB
- ZIP extraction rejects path traversal entries and safely accepts common `./` root entries
- Bedrock `.mcpack`, `.mcaddon` bundles containing folders or embedded `.mcpack` archives, and ZIP packs are imported and installed into the selected world's behavior/resource pack folders and index files
- Server ZIP updates are staged and rolled back to the original server folder if replacement fails
- Server ZIP/folder/pack imports run away from the UI thread with progress feedback; server state cards refresh automatically
- Java archive fallback prioritizes common server filenames and ignores dependency, plugin, and world folders
- Box64 installs the upstream Ubuntu x86/x86_64 compatibility library bundle and verifies its checksums before packaging
- Runtime installation is performed off the UI thread, validated, and swapped transactionally so a failed install does not discard the previously installed runtime
- Rootfs extraction preserves sticky directory permissions (for example `/tmp`) while stripping setuid/setgid bits

The visual layout is a reconstruction using a dark monochrome style and the same main areas (Servers, Linux, Packs, Settings). Buttons include press feedback and console refresh preserves manual scroll position. Pixel-for-pixel identity with the APK has not been verified because the APK did not provide original layout source or screenshots of the full interface. See `APPEARANCE-AUDIT.md` and `GENERAL-AUDIT-STAGE5.md`.

## Runtime design

The runtime is built in two separate artifacts:

1. **Android APK:** a native ARM64 PRoot executable and its loader are built for Android and packaged in the APK's native library directory. The app starts PRoot directly; it does not start Termux.
2. **Linux runtime ZIP:** an ARM64 Debian root filesystem with Box64, the upstream Ubuntu x86-64 compatibility library bundle (SHA-256 checked), and Temurin Java 17, 21, and 25. Java 21 is the default. The ZIP contains `rootfs.tar.xz` and a format-3 manifest with a SHA-256 checksum and runtime component metadata.

When a server starts, SR-EDITOR starts PRoot, enters the app-managed root filesystem, binds the selected server directory, and invokes the detected launcher. Directly detected x86-64 Bedrock executables are started explicitly through `/usr/bin/box64`, with the bundled x86-64 library path exported. Java bytecode servers run on the ARM64 Java runtime. The `binfmt_misc` rule inside the rootfs is not registered with the Android host kernel; an ordinary non-root Android app cannot register it. Consequently, a custom `start.sh` that invokes x86-64 ELF files directly must call `box64` explicitly.

## Build outputs

The repository contains two GitHub Actions workflows:

- `.github/workflows/android-build.yml` builds an unsigned APK and runs the server-launcher unit tests.
- `.github/workflows/linux-runtime.yml` builds and validates the ARM64 Linux + Box64 runtime ZIP.

Run each workflow from the Actions tab. Download both artifacts:

- `SR-EDITOR-unsigned-release`
- `SR-EDITOR-Linux-ARM64-Box64-runtime`

Install the APK, open the Linux page, and import the runtime ZIP. Then import server ZIPs or folders on the Servers page. The APK is intentionally unsigned; `scripts/sign-apk.sh` signs it locally with a PKCS#12 or JKS key supplied by the owner through environment variables. No private signing material belongs in this repository. If the key does not match the certificate of an already installed APK, Android requires removing the old app before installing the rebuilt APK.

## Important limits

- The Android and Linux workflows have not yet been executed in this environment. This environment has no Android SDK/NDK or Gradle installation and outbound network access is unavailable, so no APK or runtime build could be completed here. The source-level checks in the audit report are not a substitute for a CI build or physical-device test. The ARM64 runtime ZIP is generated by the Linux workflow and then imported into the app; it is not embedded in the APK.
- A `start.sh` file is detected and launched as authored. A script that invokes x86-64 ELF files directly must call `box64` explicitly; scripts requiring systemd, privileged kernel features, unsupported native libraries, unavailable network permissions, or a different CPU architecture may still fail.
- Bedrock server compatibility depends on the server binary's actual ABI and shared-library requirements. The build includes common native dependencies, but individual server builds still need validation.
- The current console is process-pipe based, not a full terminal emulator with a Linux PTY. It is suitable for standard game-server stdin commands; scripts that insist on terminal ioctls may not behave correctly. A launcher that immediately daemonizes and exits may also outlive the tracked console session or be stopped by PRoot cleanup.
- The app's reconstructed UI is not claimed to be pixel-identical to the original APK.

## Third-party sources

- `external/box64`: Box64 source supplied in the user's project archive; its own license is retained.
- `external/proot-distro`: supplied PRoot-Distro source retained for reference; the Android host runtime uses the separately pinned DroidNative PRoot fork in the Android build workflow.
- `external/cmake-4.5.1.tar.gz`: source archive supplied in the user's project archive.
- `external/DROIDNATIVE-PROOT.md` and `external/THIRD_PARTY.md`: source and license notes.
