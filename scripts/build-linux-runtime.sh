#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ROOTFS="${ROOTFS_DIR:-$ROOT/build/linux-rootfs}"
BUILD="${BOX64_BUILD_DIR:-$ROOT/build/box64}"
JAVA_BUILD="${JAVA_BUILD_DIR:-$ROOT/build/java}"
OUTPUT="${OUTPUT_DIR:-$ROOT/build/runtime-output}"
SUITE="${DEBIAN_SUITE:-trixie}"
MIRROR="${DEBIAN_MIRROR:-http://deb.debian.org/debian}"

if [[ "$(dpkg --print-architecture)" != "arm64" ]]; then
    echo "This runtime builder must run on a native ARM64 Linux machine." >&2
    exit 1
fi

command -v debootstrap >/dev/null
command -v cmake >/dev/null
command -v ninja >/dev/null
command -v chroot >/dev/null
command -v curl >/dev/null

mkdir -p "$(dirname "$ROOTFS")" "$OUTPUT" "$(dirname "$BUILD")" "$(dirname "$JAVA_BUILD")"
rm -rf "$ROOTFS" "$BUILD" "$JAVA_BUILD" "$OUTPUT/linux-runtime.zip" "$OUTPUT/rootfs.tar.xz" "$OUTPUT/runtime-manifest.json"

export DEBIAN_FRONTEND=noninteractive
debootstrap --arch=arm64 --variant=minbase "$SUITE" "$ROOTFS" "$MIRROR"

cat > "$ROOTFS/etc/apt/sources.list" <<APT
 deb $MIRROR $SUITE main
 deb $MIRROR $SUITE-updates main
APT
sed -i 's/^ //' "$ROOTFS/etc/apt/sources.list"

chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive /usr/bin/apt-get update
chroot "$ROOTFS" /usr/bin/env DEBIAN_FRONTEND=noninteractive /usr/bin/apt-get install -y --no-install-recommends \
    bash coreutils ca-certificates tzdata tar xz-utils procps util-linux \
    findutils grep sed gawk gzip bzip2 unzip zip curl wget git screen tmux sudo jq \
    iproute2 netcat-openbsd python3 perl \
    libcurl4t64 libssl3t64 libstdc++6 libgcc-s1 zlib1g libatomic1 libnuma1 libtinfo6 \
    libicu76 libzstd1 liblz4-1 libunwind8 fontconfig fonts-dejavu-core \
    libfreetype6 libfontconfig1 libasound2t64

install_temurin() {
    local version="$1"
    local api="https://api.adoptium.net/v3/binary/latest/${version}/ga/linux/aarch64/jre/hotspot/normal/eclipse"
    local url archive install_dir
    url="$(curl -fsSL -o /dev/null -w '%{url_effective}' "$api")"
    archive="$JAVA_BUILD/temurin-jre-${version}.tar.gz"
    install_dir="$JAVA_BUILD/temurin-${version}"
    mkdir -p "$install_dir" "$ROOTFS/opt/java/temurin-${version}"
    curl -fL --retry 5 --retry-delay 2 "$url" -o "$archive"
    curl -fsSL "${url}.sha256.txt" -o "$archive.sha256.txt"
    local expected
    expected="$(awk '{print $1}' "$archive.sha256.txt")"
    printf '%s  %s\n' "$expected" "$archive" | sha256sum -c -
    tar -xzf "$archive" -C "$install_dir" --strip-components=1
    cp -a "$install_dir/." "$ROOTFS/opt/java/temurin-${version}/"
    ln -sfn "/opt/java/temurin-${version}/bin/java" "$ROOTFS/usr/bin/java${version}"
    rm -f "$archive" "$archive.sha256.txt"
}

for version in 17 21 25; do
    install_temurin "$version"
done
ln -sfn /opt/java/temurin-21/bin/java "$ROOTFS/usr/bin/java"
mkdir -p "$ROOTFS/etc/profile.d"
cat > "$ROOTFS/etc/profile.d/sr-editor-java.sh" <<'PROFILE'
export JAVA_HOME=/opt/java/temurin-21
export JAVA17_HOME=/opt/java/temurin-17
export JAVA21_HOME=/opt/java/temurin-21
export JAVA25_HOME=/opt/java/temurin-25
PROFILE

cmake -S "$ROOT/external/box64" -B "$BUILD" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX=/usr \
    -DARM64=ON \
    -DARM_DYNAREC=ON \
    -DBAD_SIGNAL=ON \
    -DNOGIT=ON \
    -DNO_CONF_INSTALL=OFF \
    -DNO_LIB_INSTALL=OFF \
    -DBOX32=OFF \
    -DBOX32_BINFMT=OFF \
    -DBUNDLE_X86_LIBS=OFF
cmake --build "$BUILD" --parallel "${BUILD_JOBS:-2}"
DESTDIR="$ROOTFS" cmake --install "$BUILD"
# Install the reproducible Ubuntu x86/x86_64 compatibility library set.
# The upstream installer verifies every installed file against its release SHA-256 list.
DESTDIR="$ROOTFS" bash "$ROOT/external/box64/bundle/box64-bundle-x86-libs.sh" --install --variant ubuntu

test -x "$ROOTFS/usr/bin/box64"
test -d "$ROOTFS/usr/lib/box64-x86_64-linux-gnu"
X86_LIB_COUNT="$(find "$ROOTFS/usr/lib/box64-x86_64-linux-gnu" -type f -o -type l | wc -l)"
if [[ "$X86_LIB_COUNT" -lt 10 ]]; then
    echo "Box64 x86_64 compatibility library bundle is incomplete" >&2
    exit 1
fi
test -x "$ROOTFS/opt/java/temurin-17/bin/java"
test -x "$ROOTFS/opt/java/temurin-21/bin/java"
test -x "$ROOTFS/opt/java/temurin-25/bin/java"
test -x "$ROOTFS/usr/bin/java"
mkdir -p "$ROOTFS/dev/shm" "$ROOTFS/srv/server" "$ROOTFS/tmp"
chmod 1777 "$ROOTFS/dev/shm" "$ROOTFS/tmp"

chroot "$ROOTFS" /usr/bin/apt-get clean
rm -rf "$ROOTFS/var/lib/apt/lists"/* "$ROOTFS/var/cache/apt"/*
mkdir -p "$OUTPUT"

tar --hard-dereference --numeric-owner --xattrs --acls -C "$ROOTFS" -cJf "$OUTPUT/rootfs.tar.xz" .
ROOTFS_SHA="$(sha256sum "$OUTPUT/rootfs.tar.xz" | awk '{print $1}')"
BOX64_MAJOR="$(awk '/#define BOX64_MAJOR / {print $3}' "$ROOT/external/box64/src/box64version.h")"
BOX64_MINOR="$(awk '/#define BOX64_MINOR / {print $3}' "$ROOT/external/box64/src/box64version.h")"
BOX64_REVISION="$(awk '/#define BOX64_REVISION / {print $3}' "$ROOT/external/box64/src/box64version.h")"
BOX64_VERSION="${BOX64_MAJOR}.${BOX64_MINOR}.${BOX64_REVISION}"
cat > "$OUTPUT/runtime-manifest.json" <<MANIFEST
{
  "format": 3,
  "architecture": "arm64",
  "distribution": "Debian ${SUITE}",
  "box64_source": "bundled Box64 source tree",
  "box64_version": "${BOX64_VERSION}",
  "x86_library_bundle": "Box64 Ubuntu variant (upstream release, SHA-256 verified)",
  "java_versions": [17, 21, 25],
  "default_java": 21,
  "rootfs_file": "rootfs.tar.xz",
  "rootfs_sha256": "${ROOTFS_SHA}"
}
MANIFEST
python3 - "$OUTPUT/rootfs.tar.xz" "$OUTPUT/runtime-manifest.json" "$OUTPUT/linux-runtime.zip" <<'PY'
import sys
import zipfile
rootfs, manifest, target = sys.argv[1:]
with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_STORED, allowZip64=True) as archive:
    archive.write(rootfs, "rootfs.tar.xz")
    archive.write(manifest, "runtime-manifest.json")
PY

printf 'Runtime archive: %s\n' "$OUTPUT/linux-runtime.zip"
sha256sum "$OUTPUT/linux-runtime.zip"
