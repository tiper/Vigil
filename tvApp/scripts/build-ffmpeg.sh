#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the static FFmpeg the TV app links: RTSP and HTTP in, the video and sound codecs cameras
# use, and nothing else. Everything enabled here is LGPL. Under it goes OpenSSL for rtsps://: the
# NDK's and the TVs' own are old, unsupported and under a licence the GPL can't take.
#
#   scripts/build-ffmpeg.sh [ffmpeg source dir]
#
# Without a source dir it downloads FFmpeg's source. Output: build/ffmpeg/{include,lib}.
set -eu

VERSION=9.0
OPENSSL=3.5.9
OPENSSL_SHA256=603f5602e2eef00d77fbd429d34dcd5822bb301757a1bc9cdb24c670f1eb859a
HERE=$(cd "$(dirname "$0")/.." && pwd)
SDK=${WEBOS_SDK:-$HOME/webos-ndk/arm-webos-linux-gnueabi_sdk-buildroot}
OUT=$HERE/build/ffmpeg
WORK=$HERE/build/ffmpeg-work

JOBS=$(sysctl -n hw.ncpu 2>/dev/null || nproc)

mkdir -p "$WORK"
if [ ! -f "$OUT/lib/libssl.a" ]; then
    TARBALL=$WORK/openssl-$OPENSSL.tar.gz
    [ -f "$TARBALL" ] || curl -fL --retry 5 --retry-all-errors \
        "https://github.com/openssl/openssl/releases/download/openssl-$OPENSSL/openssl-$OPENSSL.tar.gz" \
        -o "$TARBALL"
    echo "$OPENSSL_SHA256  $TARBALL" | shasum -a 256 -c
    tar -xzf "$TARBALL" -C "$WORK"
    cd "$WORK/openssl-$OPENSSL"
    # /etc/ssl is where a TV keeps its authorities, for a camera with a certificate from one of them.
    ./Configure linux-armv4 \
        --prefix="$OUT" --libdir=lib --openssldir=/etc/ssl \
        --cross-compile-prefix="$SDK/bin/arm-webos-linux-gnueabi-" \
        --sysroot="$SDK/arm-webos-linux-gnueabi/sysroot" \
        no-shared no-module no-tests no-apps no-docs no-legacy no-engine no-quic no-async -Os
    make -j"$JOBS"
    make install_sw
fi

if [ $# -gt 0 ]; then
    SRC=$1
else
    SRC=$WORK/FFmpeg-n$VERSION
    if [ ! -d "$SRC" ]; then
        curl -fL --retry 5 --retry-all-errors "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n$VERSION.tar.gz" -o "$WORK/ffmpeg.tar.gz"
        tar -xzf "$WORK/ffmpeg.tar.gz" -C "$WORK"
    fi
fi

mkdir -p "$WORK/obj"
cd "$WORK/obj"
export PKG_CONFIG_LIBDIR=$OUT/lib/pkgconfig
# static_assert: the toolchain's glibc 2.12 headers predate C11's macro.
"$SRC/configure" \
    --prefix="$OUT" \
    --enable-cross-compile --cross-prefix="$SDK/bin/arm-webos-linux-gnueabi-" \
    --arch=arm --cpu=cortex-a9 --target-os=linux \
    --sysroot="$SDK/arm-webos-linux-gnueabi/sysroot" \
    --extra-cflags="-Dstatic_assert=_Static_assert -O2 -I$OUT/include" \
    --extra-ldflags="-L$OUT/lib" \
    --enable-neon --enable-pic --enable-static --disable-shared \
    --disable-doc --disable-debug --disable-programs \
    --disable-everything --disable-autodetect \
    --enable-pthreads --enable-network --enable-openssl \
    --extra-libs='-ldl -lpthread' \
    --disable-avdevice --disable-avfilter \
    --enable-swscale --enable-swresample \
    --enable-protocol='tcp,udp,rtp,http,file,tls' \
    --enable-demuxer='rtsp,rtp,sdp,mjpeg,mpjpeg,image_jpeg_pipe,h264,hevc' \
    --enable-parser='h264,hevc,mjpeg,aac,opus' \
    --enable-decoder='h264,hevc,mjpeg,aac,opus,pcm_mulaw,pcm_alaw,pcm_s16be' \
    --enable-bsf='h264_mp4toannexb,hevc_mp4toannexb,dump_extradata'
make -j"$JOBS"
make install
echo "FFmpeg in $OUT"
