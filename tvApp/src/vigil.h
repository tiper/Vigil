/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* Vigil for LG webOS TVs: what the parts share. */
#pragma once

#include <SDL2/SDL.h>
#include <GLES2/gl2.h>
#include <stdint.h>
#include "cJSON.h"

#define APP_ID "io.github.tiper.vigil"
#define SERVICE_ID APP_ID ".service"
#define W 1920.0f
#define H 1080.0f

/* ---------- log.c ---------- */

double now_ms(void);
void log_init(void);
void logf_(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
void scpy(char *d, size_t n, const char *s);
/* how long to wait before connecting again */
int retry_wait_ms(int failures, int refused);
/* sleeps ms, or less once *watched stops being value */
void nap(const volatile int *watched, int value, int ms);

/* ---------- gfx.c ---------- */

typedef struct { GLuint id; int w, h; } Tex;
typedef struct { float r, g, b, a; } Col;

Col rgba(float r, float g, float b, float a);
void gfx_init(void);
void gfx_begin(int transparent);
void gfx_end(void);
void fill(float x, float y, float w, float h, float radius, Col c);
void stroke(float x, float y, float w, float h, float radius, float width, Col c);
void draw_tex(const Tex *t, float x, float y, float w, float h, Col tint);
void tex_free(Tex *t);

enum { FONT_SMALL, FONT_BODY, FONT_TITLE, FONT_HUGE, NFONTS };
void text_init(void);
/* text as a texture, cached by font and string until text_sweep() finds it unused */
const Tex *text(int font, const char *s, int maxw);
float text_draw(int font, const char *s, float x, float y, int maxw, Col c);
void text_sweep(void);

/* A frame's three planes, uploaded as luminance textures. */
typedef struct { GLuint tex[3]; int w, h, full_range; } Planes;
void planes_upload(Planes *p, const uint8_t *const data[3], const int linesize[3], int w, int h, int full_range);
void planes_free(Planes *p);
/* draws p fitted inside the rect, turned by rotation (0, 90, 180, 270) and mirrored */
void planes_draw(const Planes *p, float x, float y, float w, float h, int rotation, int mirrored);

/* ---------- luna.c ---------- */

typedef void (*json_cb)(cJSON *reply, void *ctx);
void luna_init(void);
void luna_call(const char *uri, const char *payload, json_cb cb, void *ctx);
/* a subscription: cb runs on every reply, with NULL when it ends (then call again to resubscribe) */
void luna_subscribe(const char *uri, const char *payload, json_cb cb, void *ctx);
void luna_poll(void);

/* ---------- cameras ---------- */

enum { PROTO_RTSP, PROTO_MJPEG, PROTO_SNAPSHOT };
typedef struct {
    char id[64], name[128], group[96];
    char url[1024];     /* with the credentials in it, ready for FFmpeg */
    char sub_url[1024]; /* the camera's smaller stream, when its brand has a known one; else url */
    int protocol, refresh_ms, rotation, mirrored;
    int ptz;            /* it can be turned, over ONVIF */
    char certificate[65]; /* the SHA-256 of the one its owner trusted, in hex; empty to go by the TV's authorities */
} Camera;

/* ---------- store.c: this TV in sync, through the service ---------- */

typedef struct {
    int running, paired;
    char code[16];
    char connected[8][96];
    int nconnected;
    char name[96];
} SyncState;

void store_init(void);
void store_start(void);
void store_poll(void);
const SyncState *store_sync(void);
/* the cameras, in order; changes bumps cameras_version */
const Camera *store_cameras(int *n);
/* has the service move camera_id's picture by (x, y), fractions of it; cb gets NULL if that failed */
void store_turn(const char *camera_id, float x, float y, json_cb cb);
extern int cameras_version;
void store_wait(int on);
void store_leave(void);
/* removes the camera here and from every device in sync */
void store_remove(const char *camera_id);

/* settings kept on the TV */
enum { LAYOUT_AUTO, LAYOUT_1, LAYOUT_4, LAYOUT_9, LAYOUT_16, NLAYOUTS };
extern int setting_layout;
extern char setting_group[96]; /* "" = all */
extern int setting_stats; /* stream stats on the pictures */
void settings_save(void);

/* ---------- meter.c: stream stats ---------- */

/* Counted on a connection's thread, read on the main one. */
typedef struct {
    const char *volatile codec;
    volatile int w, h;
    volatile double fps, rate; /* pictures and bytes a second */
    double since;
    int frames;
    long bytes;
} Meter;
/* "H.264", "H.265", "MJPEG", "JPEG", as the other apps name them */
/* each refused sign-in counts towards locking the camera's account */
#define REFUSED_WAIT_MS 300000

const char *meter_codec(int codec_id, int protocol);
void meter_start(Meter *m, const char *codec, int w, int h);
void meter_add(Meter *m, int size);
/* "H.264 · 1920×1080 · 25 fps · 512 KB/s"; empty before the first report */
void meter_describe(const Meter *m, char *out, size_t n);

/* ---------- decoder.c: one camera on the CPU ---------- */

typedef struct Decoder Decoder;
/* max_w: frames wider than this are scaled down (0 = keep); threads: decoding threads */
Decoder *decoder_open(const Camera *c, int use_sub, int max_w, int threads);
/* a Decoder without a connection of its own: decoder_feed gives it another's video packets */
Decoder *decoder_fed(int max_w, int threads);
struct AVPacket;
struct AVCodecParameters;
struct AVDictionary;
/* the options every connection opens with; rtsp adds those of an RTSP one */
void open_options(struct AVDictionary **opts, int rtsp);
void decoder_feed(Decoder *d, const struct AVPacket *pkt, const struct AVCodecParameters *par);
/* asks d to stop without waiting: stopping many first keeps closing them from adding up */
void decoder_stop(Decoder *d);
void decoder_close(Decoder *d);
/* uploads the newest frame if there is one; returns its planes (or NULL before the first) */
const Planes *decoder_frame(Decoder *d);
enum { DEC_CONNECTING, DEC_PLAYING, DEC_RECONNECTING, DEC_FAILED, DEC_UNTRUSTED };
/* Why a camera couldn't be connected to, as far as FFmpeg's error says: nothing listening on the
 * port, no answer at the address, a login or an address the camera turned down. */
enum { WHY_UNKNOWN, WHY_REFUSED, WHY_SILENT, WHY_SIGN_IN, WHY_NOT_FOUND };
int why_failed(int averror);
/* whether trying again soon is pointless: the camera answered, and won't answer otherwise */
int why_is_final(int why);

/* the certificate to accept from what this thread opens next (see Camera), and whether it was refused */
void tls_expect(const char *certificate);
int tls_turned_down(void);
int decoder_status(Decoder *d);
/* with DEC_FAILED, a WHY_ */
int decoder_why(Decoder *d);
const Meter *decoder_meter(Decoder *d);
int decoder_reads(const Decoder *d, const Camera *c);

/* ---------- player.c: one camera full screen on the hardware decoder ---------- */

int player_available(void);
/* starts c on the TV's video plane; 0 if the hardware can't (then use a Decoder) */
int player_open(const Camera *c);
void player_close(void);
void player_settle(void);
/* gives up on a player stuck in NDL, which then isn't used again */
void player_abandon(void);
/* also sends the stream to d, without opening another connection to the camera; NULL stops it */
void player_tap(Decoder *d);
int player_status(void);
/* a WHY_ once the camera has plainly failed to connect, which the status doesn't say: DEC_FAILED there is the hardware's refusal */
int player_failing(int *why);
int player_stuck(int ms);
const Meter *player_meter(void);

/* ---------- strings.c ---------- */

enum {
    S_APP, S_ALL, S_SYNC, S_EMPTY_TITLE, S_EMPTY_BODY, S_PAIR, S_CONNECTING, S_RECONNECTING, S_FAILED, S_UNTRUSTED,
    S_FAILED_REFUSED, S_FAILED_SILENT, S_FAILED_SIGN_IN, S_FAILED_NOT_FOUND,
    S_PAGE, S_SYNC_TITLE, S_NOT_PAIRED, S_PAIRED_WITH, S_PAIRED_NOBODY, S_PAIR_TITLE, S_PAIR_BODY,
    S_STOP_SYNC, S_STOP_SYNC_Q, S_STOP_SYNC_BODY, S_CANCEL, S_LAYOUT, S_LAYOUT_AUTO, S_STATS, S_ON,
    S_OFF, S_VIEWER_HINT, S_VIEWER_HINT_PTZ, S_TURN_FAILED, S_ZOOM_HINT, S_GRID_HINT, S_STARTING, S_DONE,
    S_REMOVE, S_REMOVE_Q, S_REMOVE_BODY, S_REMOVE_YES, NSTR
};
void strings_set_language(const char *lang);
const char *S(int k);
