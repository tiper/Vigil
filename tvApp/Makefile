# SPDX-License-Identifier: GPL-3.0-or-later
# Vigil for LG webOS TVs, cross-compiled with the webosbrew NDK.
#   make ffmpeg   once: the static FFmpeg it links (scripts/build-ffmpeg.sh)
#   make ipk      the app and its service, in one package
WEBOS_SDK ?= $(HOME)/webos-ndk/arm-webos-linux-gnueabi_sdk-buildroot
SYSROOT    = $(WEBOS_SDK)/arm-webos-linux-gnueabi/sysroot
CC         = $(WEBOS_SDK)/bin/arm-webos-linux-gnueabi-gcc
STRIP      = $(WEBOS_SDK)/bin/arm-webos-linux-gnueabi-strip
FFMPEG     = build/ffmpeg
CFLAGS     = --sysroot=$(SYSROOT) -O2 -Wall -Wextra -std=gnu11 -Ivendor -I$(FFMPEG)/include \
             -I$(SYSROOT)/usr/include/glib-2.0 -I$(SYSROOT)/usr/lib/glib-2.0/include \
             -I$(SYSROOT)/usr/include/libndl-media
LIBS       = -L$(FFMPEG)/lib -lavformat -lavcodec -lswscale -lswresample -lavutil -lssl -lcrypto \
             -lSDL2 -lSDL2_ttf -lGLESv2 -lluna-service2 -lglib-2.0 -lpthread -ldl -lm
SOURCES    = $(wildcard src/*.c) vendor/cJSON.c
SERVICE    = ../webApp/build/dist/webos-service

build/pkg/vigil: $(SOURCES) src/vigil.h $(FFMPEG)/lib/libavcodec.a
	mkdir -p build/pkg
	$(CC) $(CFLAGS) -o $@ $(SOURCES) $(LIBS) -Wl,--as-needed -Wl,--wrap=SSL_CTX_new
	$(STRIP) $@

$(FFMPEG)/lib/libavcodec.a:
	scripts/build-ffmpeg.sh

ffmpeg: $(FFMPEG)/lib/libavcodec.a

service:
	cd .. && ./gradlew -q :webApp:webos-service:assembleService

ipk: build/pkg/vigil service
	python3 scripts/mkipk.py build/pkg $(SERVICE)

clean:
	rm -rf build/pkg build/*.ipk

.PHONY: ffmpeg service ipk clean
