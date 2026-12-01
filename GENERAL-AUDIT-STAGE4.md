# SR-EDITOR General Audit — Stage 4

## Fixes applied

1. **Box64 launch selection:** directly detected x86_64 `bedrock_server` executables now use `/usr/bin/box64`. AArch64 ELF Bedrock executables remain native.
2. **Android binfmt handling:** removed the misleading requirement that a rootfs `binfmt_misc` configuration file be present; the app launches detected x86_64 Bedrock binaries explicitly with Box64 instead.
3. **Box64 library lookup:** the runtime process now exports `BOX64_LD_LIBRARY_PATH` for the bundled x86_64 library directory and the standard guest library paths.
4. **Server folder name safety:** update/rollback metadata prefixes are rejected as user server names to prevent collisions with recovery markers.
5. **Console log reading:** seeking and reading now tolerate partial I/O operations.
6. **Console usability:** periodic refresh preserves a user's scroll position when they are reading older output.
7. **Button feedback:** action buttons now show a ripple on press.

## Checks actually run in this environment

- Java 21 compilation of the standalone `ServerLauncher` class.
- Executable smoke tests for x86_64 Bedrock → Box64, AArch64 Bedrock native selection, Java JAR selection, and `start.sh` priority.
- `bash -n` validation of both shell build/signing scripts.
- XML parsing of the Android manifest and app theme resources.
- Static inspection of the original APK's strings/resources and the reconstructed app sources.

## Checks not run

- Android Gradle build, Android Lint, emulator run, real-device installation or runtime tests.
- Native PRoot compilation and ARM64 Debian/Box64 rootfs generation.
- End-to-end Bedrock and Java server launches on the target phone.

This environment has no Gradle executable, Android SDK/NDK or Android emulator, and outbound access for fetching the missing build dependencies is unavailable. Therefore this ZIP is still a project source package, **not a verified or installable APK**.

## Remaining known limitations

- A custom `start.sh` is executed as authored. If it invokes x86_64 executables directly (for example `./bedrock_server`), it must call `box64` explicitly because an ordinary Android app cannot register host-kernel `binfmt_misc` without elevated permissions.
- The original APK contains settings strings for automatic start/restart and per-server command customization. Those options are not yet fully recreated in this reconstruction.
- Exact visual matching is unverified because no original app screenshots were provided.
- The uploaded keystore's signing certificate did not match the original APK certificate during the earlier inspection. Installing a newly signed build over the original may therefore require uninstalling the old app first; that can remove app-private data.
