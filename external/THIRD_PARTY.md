# Third-party source components

- Box64 source is retained in `box64/` with its upstream `LICENSE` file.
- PRoot-Distro source is retained in `proot-distro/` with its upstream `LICENSE` file. It is reference/source material and is not the PRoot host executable used by the Android app.
- CMake 4.5.1 source archive was supplied in the input ZIP and is retained as `cmake-4.5.1.tar.gz`.
- Android PRoot host binaries are built from the pinned DroidNative PRoot fork at commit `4ac94ecbb567608725e1d68d5ea617800a76c9c4`, using its `DroidNativeApp` Android build script pinned at commit `fa591010d6e33adbf5a79178b874fd4abdc58931`.

Refer to each upstream source tree's license and notices before redistributing binaries.
