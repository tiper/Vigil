#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds vigilcodec, the one native library the desktop app carries: codec.c, with the H.264, H.265,
# AAC and Opus decoders of a stripped-down FFmpeg linked in. Everything enabled here is LGPL.
#
#   desktopApp/native/build.sh <output dir> [ffmpeg source dir]
#
# Without a source dir it downloads FFmpeg's source. Needs a C compiler, pkg-config and
# a JDK; on Windows, an MSYS2 MinGW shell; on x86, nasm. Linux decodes in software for now.
set -eu

VERSION=9.0
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$1"
OUT=$(cd "$1" && pwd)
WORK=$HERE/../build/codec
PREFIX=$WORK/ffmpeg

case $(uname -s) in
    Darwin)
        LIBRARY=libvigilcodec.dylib
        PLATFORM=darwin
        HARDWARE='--enable-videotoolbox --enable-hwaccel=h264_videotoolbox,hevc_videotoolbox'
        LINK='-dynamiclib -Wl,-dead_strip -Wl,-exported_symbols_list,/dev/stdin'
        export MACOSX_DEPLOYMENT_TARGET=11.0
        ;;
    Linux)
        LIBRARY=libvigilcodec.so
        PLATFORM=linux
        HARDWARE=
        LINK='-shared -Wl,--gc-sections -Wl,--exclude-libs,ALL'
        ;;
    MINGW* | MSYS*)
        LIBRARY=vigilcodec.dll
        PLATFORM=win32
        HARDWARE='--enable-d3d11va --enable-hwaccel=h264_d3d11va,h264_d3d11va2,hevc_d3d11va,hevc_d3d11va2'
        LINK='-shared -static -Wl,--gc-sections -Wl,--exclude-libs,ALL'
        ;;
    *)
        echo "No build of vigilcodec for $(uname -s)" >&2
        exit 1
        ;;
esac

mkdir -p "$WORK"
if [ ! -f "$PREFIX/lib/libavcodec.a" ]; then
    if [ $# -gt 1 ]; then
        SRC=$2
    else
        SRC=$WORK/FFmpeg-n$VERSION
        if [ ! -d "$SRC" ]; then
            curl -fL --retry 5 --retry-all-errors "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n$VERSION.tar.gz" -o "$WORK/ffmpeg.tar.gz"
            tar -xzf "$WORK/ffmpeg.tar.gz" -C "$WORK"
        fi
    fi
    mkdir -p "$WORK/obj"
    cd "$WORK/obj"
    # shellcheck disable=SC2086
    "$SRC/configure" \
        --prefix="$PREFIX" \
        --enable-pic --enable-static --disable-shared \
        --disable-doc --disable-debug --disable-programs \
        --disable-everything --disable-autodetect \
        --disable-network --disable-avformat --disable-avdevice --disable-avfilter \
        --enable-swscale --enable-swresample \
        --enable-decoder='h264,hevc,aac,opus' \
        $HARDWARE
    make -j"$(sysctl -n hw.ncpu 2>/dev/null || nproc)"
    make install
fi

cd "$HERE"
export PKG_CONFIG_PATH=$PREFIX/lib/pkgconfig
# Android Studio's JDK leaves its headers out, and any JDK's will do: JNI doesn't change.
JNI=$(find "$JAVA_HOME/" "$HOME/.gradle/jdks/" -name jni.h 2>/dev/null | head -n 1)
[ -n "$JNI" ] || { echo "No JDK with jni.h: set JAVA_HOME to one" >&2; exit 1; }
JNI=$(dirname "$JNI")
# shellcheck disable=SC2046,SC2086
echo '_Java_*' | cc -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections \
    -I"$JNI" -I"$JNI/$PLATFORM" \
    $(pkg-config --cflags libavcodec) \
    codec.c $LINK -o "$OUT/$LIBRARY" \
    $(pkg-config --static --libs libavcodec libswscale libavutil)
echo "vigilcodec in $OUT/$LIBRARY"
