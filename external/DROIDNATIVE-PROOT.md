# Android PRoot host runtime source

The Android host-side PRoot executable and loader are built from the DroidNative fork of PRoot:

- Repository: https://github.com/DroidNative/proot
- PRoot commit: `4ac94ecbb567608725e1d68d5ea617800a76c9c4`
- Android build project: https://github.com/DroidNative/DroidNativeApp
- Build project commit: `fa591010d6e33adbf5a79178b874fd4abdc58931`
- Upstream license file: `https://github.com/DroidNative/proot/blob/4ac94ecbb567608725e1d68d5ea617800a76c9c4/COPYING`

The Android host executable is built for Bionic using the Android NDK and shipped as an extracted native-library file. PRoot provides the Linux guest filesystem view and loader support. It does not register `binfmt_misc` with the Android host kernel. This app explicitly invokes Box64 for directly detected x86_64 Bedrock executables; custom scripts that start other x86_64 binaries must invoke `box64` themselves.
