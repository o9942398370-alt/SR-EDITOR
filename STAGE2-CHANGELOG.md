# Stage 2

## Server execution

- Detects `start.sh` inside the server folder tree up to eight nested levels, with `start.sh` taking priority over a direct executable or Java archive.
- Supports nested Bedrock executables and Java archives when no start script exists.
- Keeps the server's own launcher directory as the guest working directory.
- Adds a stop request queue for the race where Stop is pressed while PRoot is still starting.
- Sends commands only to the matching server process.
- Rotates oversized server logs.
- Separates server PRoot temporary, hard-link emulation, `/tmp`, and shared-memory paths.
- Supplies guest DNS configuration from Android's active network when available.
- Aligns the PRoot option set and base binds with the pinned Android PRoot fork: `--kill-on-exit`, `--link2symlink`, `--sysvipc`, `-L`, standard file-descriptor binds and `/dev/random` compatibility.
- Clears inherited Android process variables and passes a defined Linux guest environment to each server.
- Holds a partial wake lock while a user-started server is running.

## Linux runtime

- Checks the ARM64 ELF type of the installed Box64 binary.
- Checks that the Box64 binfmt rule and Java runtime exist.
- Verifies the runtime ZIP manifest and SHA-256 checksum before extraction.
- Activates a new runtime using a backup-and-swap process.
- Performs runtime extraction on a background thread.
- Builds Temurin Java 17, 21, and 25, with Java 21 as the default.
- Installs the upstream Box64 Ubuntu x86/x86_64 library bundle and checks its per-file SHA-256 list.
- Bumps the runtime archive manifest to format 3 and requires the bundled x86_64 compatibility libraries before the app marks Linux ready.
- Adds common server utilities and shared libraries to the Linux root filesystem.

## Pack and archive handling

- Rejects unsafe ZIP paths instead of silently skipping malformed traversal paths.
- Searches deeper pack folders consistently when listing imported packs.
- Imports multi-manifest `.mcaddon` bundles as separate behavior/resource packs.
- Extracts embedded `.mcpack` archives inside `.mcaddon` files before scanning manifests.
- Uses a staged pack copy and replacement of the Bedrock world pack index, restoring the previous pack if a replacement fails.
- Accepts standard `./` ZIP root entries while continuing to reject traversal paths.
- Uses rollback-safe server ZIP updates and restores interrupted updates on next app start.
- Prioritizes named Java server JARs and avoids dependency/plugin/world folders during fallback detection.
- Removes unused TLS test key material from the bundled PRoot-Distro reference source.
- Uses the recursive server launcher detector when validating imported or updated server folders.

## Verification status

- Shell syntax checked for `scripts/build-linux-runtime.sh`.
- Server launcher source has standalone JDK compilation and behavior tests, including deep script discovery and quoted JAR names.
- Added ZIP archive tests for conventional `./` entries and path-traversal rejection.
- Added a local APK signing helper that reads keystore passwords from environment variables and keeps signing material out of the project.
- Android Gradle build and device runtime have not yet been executed in this environment.


## Stage 3 pre-build audit fixes

- Linux rootfs extraction now rejects archive entries that attempt to write through a previously created symbolic-link parent.
- Linux file and directory mode restoration now fails the install with a useful error instead of silently ignoring chmod failures.
- Server ZIP updates now run off the Android UI thread with progress feedback, avoiding long main-thread extraction and update operations.
- Android CI now runs clean, unit tests, release lint, debug assembly, and release assembly.
- Android CI path filters now include build scripts.

These are source-level fixes. A full Android APK build, native PRoot build, Linux rootfs build, and physical-device runtime test remain pending because this environment does not have the Android SDK/NDK or Gradle and cannot access external package repositories.

## Stage 4 — visual and general audit

- Added pressed-state ripple feedback to action buttons while keeping the existing dark monochrome palette.
- Improved console refresh so it follows new output only when the user is already at the bottom; older log lines remain readable when the user scrolls upward.
- Made log-tail reading tolerate short reads instead of assuming one `read()` fills the requested buffer, and made file seeking robust if `skip()` advances only part of the requested distance.
- Prevented reserved update/rollback folder prefixes from being accepted as server names.
- Added x86_64 ELF detection for a directly launched `bedrock_server`; such binaries are started explicitly through `/usr/bin/box64`, rather than relying on `binfmt_misc` registration (which an ordinary Android app cannot register without elevated kernel permissions). AArch64 Bedrock remains native.
- Added `BOX64_LD_LIBRARY_PATH` so Box64 can find the bundled x86_64 compatibility libraries.
- Removed `binfmt_misc` configuration-file presence as an install/readiness requirement because the Android host kernel registration is unavailable to this unprivileged app; directly detected Bedrock executables are now started explicitly with Box64.
- Improved generic Java JAR fallback by preferring larger unrecognized JARs after known server names. Added JVM unit-test cases for x86_64 Box64 launch selection, native ARM64 Bedrock launch selection, Java JAR selection, and reserved server-folder names.
- Remaining limitation: a user-supplied `start.sh` is still executed as written. If it directly executes an x86_64 ELF using `./program`, that script must explicitly invoke `box64`; this project cannot silently register host-kernel `binfmt_misc` from an ordinary app.

## Stage 5 — final source audit pass

- Made server ZIP, server folder and pack imports asynchronous with progress feedback.
- Added automatic refresh of server Starting/Running/Stopped status cards.
- Preserved the sticky bit on Linux rootfs directories such as `/tmp` and `/dev/shm` during extraction, without retaining setuid/setgid bits.
- Rejected server names containing a PRoot bind separator (`:`) or control characters.
- Added lifecycle cleanup for UI refresh callbacks.
- Rechecked original launcher icon resources byte-for-byte and ran source-level smoke checks.
- See `APPEARANCE-AUDIT.md` and `GENERAL-AUDIT-STAGE5.md` for actual checks and remaining build/device gates.

## Stage 6 — app version update
- Updated Android `versionName` to `5.0.0`.
- Increased Android `versionCode` to `500` for upgrade ordering.
- Updated the version shown in the app UI to `5.0.0`.
- Updated README app version metadata. Original APK inspection records remain unchanged as historical source facts.
