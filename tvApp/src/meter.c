/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* What a connection receives, as the other apps' stream stats show it: counted on the reading
 * thread, described on the main one. */
#include "vigil.h"
#include <libavcodec/avcodec.h>
#include <stdio.h>
#include <string.h>

const char *meter_codec(int codec_id, int protocol) {
    switch (codec_id) {
    case AV_CODEC_ID_H264: return "H.264";
    case AV_CODEC_ID_HEVC: return "H.265";
    case AV_CODEC_ID_MJPEG: return protocol == PROTO_SNAPSHOT ? "JPEG" : "MJPEG";
    default: return avcodec_get_name(codec_id);
    }
}

void meter_start(Meter *m, const char *codec, int w, int h) {
    m->codec = codec;
    if (w > 0 && h > 0) { m->w = w; m->h = h; }
}

/* The first picture only starts the clock, so a camera that sends one every few seconds reports
 * its real rate; after that, a report about once a second. */
void meter_add(Meter *m, int size) {
    double now = now_ms();
    if (!m->since) { m->since = now; return; }
    m->frames++;
    m->bytes += size;
    double elapsed = now - m->since;
    if (elapsed < 1000) return;
    m->fps = m->frames * 1000.0 / elapsed;
    m->rate = m->bytes * 1000.0 / elapsed;
    m->frames = 0;
    m->bytes = 0;
    m->since = now;
}

/* "0.2", "7.5", "25": decimals only where they matter */
static void decimal(char *out, size_t n, double v) {
    if (v >= 10) { snprintf(out, n, "%.0f", v); return; }
    int tenths = (int)(v * 10 + 0.5);
    if (tenths % 10) snprintf(out, n, "%d.%d", tenths / 10, tenths % 10);
    else snprintf(out, n, "%d", tenths / 10);
}

void meter_describe(const Meter *m, char *out, size_t n) {
    *out = 0;
    const char *codec = m->codec;
    double fps = m->fps, kb = m->rate / 1024;
    int w = m->w, h = m->h;
    if (!codec || fps <= 0) return;
    char size[32] = "", rate[24], frames[16];
    if (w > 0 && h > 0) snprintf(size, sizeof size, " \xc2\xb7 %d\xc3\x97%d", w, h);
    decimal(frames, sizeof frames, fps);
    if (kb < 1024) snprintf(rate, sizeof rate, "%.0f KB/s", kb);
    else { decimal(rate, sizeof rate - 5, kb / 1024); strcat(rate, " MB/s"); }
    snprintf(out, n, "%s%s \xc2\xb7 %s fps \xc2\xb7 %s", codec, size, frames, rate);
}
