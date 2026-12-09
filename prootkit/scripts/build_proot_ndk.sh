#!/usr/bin/env bash
set -euo pipefail

# Reproducible build & 16 KB ELF alignment verification script for :prootkit binaries (arm64-v8a + x86_64).
# Usage: NDK_DIR=/path/to/android-ndk-r29 ./prootkit/scripts/build_proot_ndk.sh

NDK_DIR="${NDK_DIR:-/home/ark/Work/sdk/android/ndk/29.0.13113456}"
TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64"
READELF="$TOOLCHAIN/bin/llvm-readelf"
STRIP="$TOOLCHAIN/bin/llvm-strip"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MOD_DIR="$(dirname "$SCRIPT_DIR")"
JNILIBS="$MOD_DIR/src/main/jniLibs"
ASSETS="$MOD_DIR/src/main/assets/proot"
CPP_DIR="$MOD_DIR/src/main/cpp"

# Pinned upstream revisions for GPL-2.0 Section 3 reproducibility
TERMUX_PROOT_COMMIT="c0b2d098469a64a88c0a7e240b1a1dc252988cdb"
TALLOC_VERSION="2.4.3"

build_fastio() {
    local abi="$1"
    local cc="$2"
    mkdir -p "$ASSETS/$abi"
    echo "==> Rebuilding guest $abi/libfastio.so (freestanding, 16 KB aligned, stripped)..."
    "$cc" -shared -fPIC -O2 -nostdlib \
        -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-z,now \
        "$CPP_DIR/fastio.c" -o "$ASSETS/$abi/libfastio.so"
    "$STRIP" --strip-unneeded "$ASSETS/$abi/libfastio.so"
}

build_fastio "arm64-v8a" "$TOOLCHAIN/bin/aarch64-linux-android29-clang"
build_fastio "x86_64" "$TOOLCHAIN/bin/x86_64-linux-android29-clang"
cp "$ASSETS/arm64-v8a/libfastio.so" "$ASSETS/libfastio.so"

echo "==> Checking 16 KB PT_LOAD alignment on bundled ELFs..."
for abi in arm64-v8a x86_64; do
    for elf in "$JNILIBS/$abi/libproot.so" "$JNILIBS/$abi/libproot-loader.so" "$ASSETS/$abi/libfastio.so"; do
        echo "Checking $elf:"
        "$READELF" -l "$elf" | grep -E 'LOAD|0x4000|0x10000'
    done
done

echo ""
echo "==> To rebuild termux/proot + talloc ($TALLOC_VERSION) from pinned source ($TERMUX_PROOT_COMMIT):"
echo "    1. git clone https://github.com/termux/proot.git /tmp/termux-proot && git -C /tmp/termux-proot checkout $TERMUX_PROOT_COMMIT"
echo "    2. Build static libtalloc.a ($TALLOC_VERSION) for aarch64-linux-android29 / x86_64-linux-android29"
echo "    3. make -C /tmp/termux-proot/src CC=\"\$TOOLCHAIN/bin/<triple>29-clang\" \\"
echo "         LDFLAGS=\"-L/path/to/talloc -ltalloc -Wl,-z,noexecstack -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384\" loader/loader proot"
echo "    4. cp /tmp/termux-proot/src/proot \"$JNILIBS/<abi>/libproot.so\""
echo "       cp /tmp/termux-proot/src/loader/loader \"$JNILIBS/<abi>/libproot-loader.so\""
