/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* One camera decoded on the CPU, on its own thread: FFmpeg reads RTSP, MJPEG or JPEG snapshots,
 * decodes, and hands over the newest picture as packed YUV 4:2:0 planes. The main thread uploads
 * them to the GPU when it draws. A camera that drops out keeps its last picture while the thread
 * reconnects, waiting longer after each failure. */
#include "vigil.h"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/imgutils.h>
#include <libswscale/swscale.h>
#include <stdlib.h>
#include <string.h>

#define OPEN_TIMEOUT_MS 10000
#define READ_TIMEOUT_MS 10000

typedef struct { uint8_t *data[3]; int linesize[3], w, h, full; size_t size; } Picture;

struct Decoder {
    Camera cam;
    int use_sub, max_w, threads;
    SDL_Thread *thread;
    volatile int stop;
    int why; /* a WHY_: what the last connection that couldn't be made failed with */
    int untrusted; /* its certificate was turned down */
    volatile double deadline;
    volatile int status;
    SDL_mutex *lock;
    Picture back, front; /* the thread fills back, then swaps it with front under the lock */
    int seq, shown;
    Planes planes;
    Meter meter;
    /* fed from another connection, rather than reading its own */
    AVCodecContext *fed;
    AVFrame *fed_frame;
    struct SwsContext *fed_sws;
};

static int interrupted(void *p) {
    Decoder *d = p;
    return d->stop || now_ms() > d->deadline;
}

static int picture_fit(Picture *p, int w, int h) {
    int cw = (w + 1) / 2, ch = (h + 1) / 2;
    size_t need = (size_t)w * h + 2 * (size_t)cw * ch;
    if (need > p->size) {
        free(p->data[0]);
        p->data[0] = malloc(need);
        if (!p->data[0]) { p->size = 0; return 0; }
        p->size = need;
    }
    p->data[1] = p->data[0] + (size_t)w * h;
    p->data[2] = p->data[1] + (size_t)cw * ch;
    p->linesize[0] = w; p->linesize[1] = cw; p->linesize[2] = cw;
    p->w = w; p->h = h;
    return 1;
}

/* swscale rewrites the deprecated YUVJ formats in its context, so its cache never matches one and it
 * would start over for every frame. The plain format scales the same values, and full says their range. */
static enum AVPixelFormat without_j(enum AVPixelFormat fmt) {
    switch (fmt) {
    case AV_PIX_FMT_YUVJ420P: return AV_PIX_FMT_YUV420P;
    case AV_PIX_FMT_YUVJ422P: return AV_PIX_FMT_YUV422P;
    case AV_PIX_FMT_YUVJ444P: return AV_PIX_FMT_YUV444P;
    case AV_PIX_FMT_YUVJ440P: return AV_PIX_FMT_YUV440P;
    default: return fmt;
    }
}

static void publish(Decoder *d, const AVFrame *f, struct SwsContext **sws) {
    int w = f->width, h = f->height;
    if (w <= 0 || h <= 0) return;
    if (d->max_w > 0 && w > d->max_w) { h = (int)((long)h * d->max_w / w) & ~1; w = d->max_w & ~1; }
    if (!picture_fit(&d->back, w, h)) return;
    enum AVPixelFormat fmt = f->format;
    d->back.full = fmt == AV_PIX_FMT_YUVJ420P || fmt == AV_PIX_FMT_YUVJ422P || fmt == AV_PIX_FMT_YUVJ444P || f->color_range == AVCOL_RANGE_JPEG;
    if ((fmt == AV_PIX_FMT_YUV420P || fmt == AV_PIX_FMT_YUVJ420P) && w == f->width && h == f->height) {
        int cw = (w + 1) / 2, ch = (h + 1) / 2;
        for (int y = 0; y < h; y++) memcpy(d->back.data[0] + (size_t)y * w, f->data[0] + (size_t)y * f->linesize[0], (size_t)w);
        for (int y = 0; y < ch; y++) {
            memcpy(d->back.data[1] + (size_t)y * cw, f->data[1] + (size_t)y * f->linesize[1], (size_t)cw);
            memcpy(d->back.data[2] + (size_t)y * cw, f->data[2] + (size_t)y * f->linesize[2], (size_t)cw);
        }
    } else {
        /* other layouts (MJPEG's 4:2:2) and pictures larger than the tile: scaled to 4:2:0 */
        *sws = sws_getCachedContext(*sws, f->width, f->height, without_j(fmt), w, h, AV_PIX_FMT_YUV420P, SWS_FAST_BILINEAR, NULL, NULL, NULL);
        if (!*sws) return;
        sws_scale(*sws, (const uint8_t *const *)f->data, f->linesize, 0, f->height, d->back.data, d->back.linesize);
    }
    SDL_LockMutex(d->lock);
    Picture t = d->front;
    d->front = d->back;
    d->back = t;
    d->seq++;
    SDL_UnlockMutex(d->lock);
    d->status = DEC_PLAYING;
    meter_start(&d->meter, d->meter.codec, f->width, f->height);
}

static AVCodecContext *open_codec(const AVCodecParameters *par, int threads, int max_w) {
    const AVCodec *codec = avcodec_find_decoder(par->codec_id);
    AVCodecContext *cc = codec ? avcodec_alloc_context3(codec) : NULL;
    if (!cc || avcodec_parameters_to_context(cc, par) < 0) goto failed;
    cc->thread_count = threads;
    cc->thread_type = threads > 1 ? FF_THREAD_FRAME | FF_THREAD_SLICE : FF_THREAD_SLICE;
    /* low delay rules out decoding frames in parallel, which is what extra threads are for */
    if (threads == 1) cc->flags |= AV_CODEC_FLAG_LOW_DELAY;
    /* a small tile can't show what the loop filter smooths, and skipping it saves a quarter of the work */
    if (max_w > 0 && max_w <= 960) cc->skip_loop_filter = AVDISCARD_ALL;
    if (avcodec_open2(cc, codec, NULL) < 0) goto failed;
    return cc;
failed:
    avcodec_free_context(&cc);
    return NULL;
}

/* How far behind live a picture may fall before the rest of the keyframe's frames are skipped. */
#define BEHIND_LIMIT_MS 1000
#define CAUGHT_UP_MS 250

/* A TV that can't decode a stream in time would otherwise show it later and later, for good. How
 * late is measured from the closest the stream has been to the clock. */
static void keep_up(AVCodecContext *cc, const AVStream *stream, const AVPacket *pkt, int64_t *closest) {
    if (pkt->pts == AV_NOPTS_VALUE) return;
    int64_t lead = now_ms() - av_rescale_q(pkt->pts, stream->time_base, (AVRational){1, 1000});
    if (*closest == INT64_MAX || lead < *closest) *closest = lead;
    int64_t behind = lead - *closest;
    if (behind > BEHIND_LIMIT_MS) cc->skip_frame = AVDISCARD_NONKEY;
    else if (behind < CAUGHT_UP_MS) cc->skip_frame = AVDISCARD_DEFAULT;
}

int why_failed(int err) {
    switch (err) {
    case AVERROR(ECONNREFUSED): return WHY_REFUSED;
    case AVERROR(ETIMEDOUT): case AVERROR(EHOSTUNREACH): case AVERROR(ENETUNREACH): case AVERROR(EHOSTDOWN):
    case AVERROR_EXIT: /* the deadline for connecting passed */
        return WHY_SILENT;
    case AVERROR_HTTP_UNAUTHORIZED: case AVERROR_HTTP_FORBIDDEN: return WHY_SIGN_IN;
    case AVERROR_HTTP_NOT_FOUND: return WHY_NOT_FOUND;
    default: return WHY_UNKNOWN;
    }
}

int why_is_final(int why) { return why == WHY_SIGN_IN || why == WHY_NOT_FOUND; }

void open_options(AVDictionary **opts, int rtsp) {
    if (rtsp) {
        av_dict_set(opts, "rtsp_transport", "tcp", 0);
        av_dict_set(opts, "fflags", "nobuffer", 0);
    }
    av_dict_set(opts, "probesize", "500000", 0);
    av_dict_set(opts, "analyzeduration", "1000000", 0);
}

/* One connection: returns whether a picture came through. */
static int session(Decoder *d, const char *url) {
    AVFormatContext *fc = avformat_alloc_context();
    AVCodecContext *cc = NULL;
    AVPacket *pkt = av_packet_alloc();
    AVFrame *frame = av_frame_alloc();
    struct SwsContext *sws = NULL;
    AVDictionary *opts = NULL;
    int got = 0;
    if (!fc || !pkt || !frame) goto done;
    fc->interrupt_callback.callback = interrupted;
    fc->interrupt_callback.opaque = d;
    const AVInputFormat *fmt = NULL;
    if (d->cam.protocol != PROTO_RTSP) fmt = av_find_input_format(d->cam.protocol == PROTO_MJPEG ? "mpjpeg" : "jpeg_pipe");
    open_options(&opts, d->cam.protocol == PROTO_RTSP);
    d->deadline = now_ms() + OPEN_TIMEOUT_MS;
    tls_expect(d->cam.certificate);
    int err = avformat_open_input(&fc, url, fmt, &opts);
    d->untrusted = tls_turned_down();
    /* set only once it's known, as the screen reads it while the next try is under way */
    d->why = err < 0 ? why_failed(err) : WHY_UNKNOWN;
    if (err < 0) { fc = NULL; goto done; }
    if (avformat_find_stream_info(fc, NULL) < 0) goto done;
    int idx = av_find_best_stream(fc, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (idx < 0) goto done;
    for (unsigned i = 0; i < fc->nb_streams; i++) fc->streams[i]->discard = (int)i == idx ? AVDISCARD_DEFAULT : AVDISCARD_ALL;
    cc = open_codec(fc->streams[idx]->codecpar, d->threads, d->max_w);
    if (!cc) goto done;
    AVCodecParameters *par = fc->streams[idx]->codecpar;
    meter_start(&d->meter, meter_codec(par->codec_id, d->cam.protocol), par->width, par->height);
    int64_t closest = INT64_MAX;
    while (!d->stop) {
        d->deadline = now_ms() + READ_TIMEOUT_MS;
        if (av_read_frame(fc, pkt) < 0) break;
        if (pkt->stream_index == idx) {
            meter_add(&d->meter, pkt->size);
            keep_up(cc, fc->streams[idx], pkt, &closest);
        }
        if (pkt->stream_index == idx && avcodec_send_packet(cc, pkt) >= 0) {
            while (avcodec_receive_frame(cc, frame) >= 0) { publish(d, frame, &sws); got = 1; }
        }
        av_packet_unref(pkt);
        if (d->cam.protocol == PROTO_SNAPSHOT && got) break; /* one picture per request */
    }
done:
    sws_freeContext(sws);
    av_frame_free(&frame);
    av_packet_free(&pkt);
    avcodec_free_context(&cc);
    if (fc) avformat_close_input(&fc);
    av_dict_free(&opts);
    return got;
}

static int run(void *p) {
    Decoder *d = p;
    int failures = 0, sub_ok = 0;
    const char *url = d->use_sub ? d->cam.sub_url : d->cam.url;
    while (!d->stop) {
        int got = session(d, url);
        if (d->stop) break;
        if (d->cam.protocol == PROTO_SNAPSHOT && got) { failures = 0; nap(&d->stop, 0, d->cam.refresh_ms); continue; }
        if (got) { failures = 0; sub_ok = 1; }
        else failures++;
        /* a guessed sub-stream that never worked: the camera's own address instead, and at once
         * when the camera says it has no such stream, before that's shown as the camera's failure.
         * Not at once after a refused login: the next one waits, as each counts towards a lock. */
        if (!sub_ok && (failures >= 2 || d->why == WHY_NOT_FOUND) && url != d->cam.url && strcmp(url, d->cam.url)) {
            logf_("%s: no sub-stream, using the main one", d->cam.name); /* the address carries the password */
            url = d->cam.url;
            failures = 0;
            continue;
        }
        d->status = d->untrusted ? DEC_UNTRUSTED : d->seq ? DEC_RECONNECTING : failures >= 3 || why_is_final(d->why) ? DEC_FAILED : DEC_CONNECTING;
        /* each refused login counts towards locking the camera's account */
        nap(&d->stop, 0, retry_wait_ms(failures, d->why == WHY_SIGN_IN));
    }
    return 0;
}

Decoder *decoder_open(const Camera *c, int use_sub, int max_w, int threads) {
    Decoder *d = calloc(1, sizeof *d);
    if (!d) return NULL;
    d->cam = *c;
    d->use_sub = use_sub;
    d->max_w = max_w;
    d->threads = threads;
    d->lock = SDL_CreateMutex();
    d->status = DEC_CONNECTING;
    d->thread = SDL_CreateThread(run, "decoder", d);
    return d;
}

Decoder *decoder_fed(int max_w, int threads) {
    Decoder *d = calloc(1, sizeof *d);
    if (!d) return NULL;
    d->max_w = max_w;
    d->threads = threads;
    d->lock = SDL_CreateMutex();
    d->status = DEC_CONNECTING;
    return d;
}

void decoder_feed(Decoder *d, const struct AVPacket *pkt, const struct AVCodecParameters *par) {
    if (!d->fed) d->fed = open_codec(par, d->threads, d->max_w);
    if (!d->fed_frame) d->fed_frame = av_frame_alloc();
    if (!d->fed || !d->fed_frame || avcodec_send_packet(d->fed, pkt) < 0) return;
    while (avcodec_receive_frame(d->fed, d->fed_frame) >= 0) publish(d, d->fed_frame, &d->fed_sws);
}

void decoder_stop(Decoder *d) { if (d) d->stop = 1; }

/* Called on the main thread, which owns the GL textures. */
void decoder_close(Decoder *d) {
    if (!d) return;
    d->stop = 1;
    SDL_WaitThread(d->thread, NULL);
    sws_freeContext(d->fed_sws);
    av_frame_free(&d->fed_frame);
    avcodec_free_context(&d->fed);
    planes_free(&d->planes);
    free(d->back.data[0]);
    free(d->front.data[0]);
    SDL_DestroyMutex(d->lock);
    free(d);
}

const Planes *decoder_frame(Decoder *d) {
    if (!d) return NULL;
    SDL_LockMutex(d->lock);
    if (d->seq != d->shown && d->front.data[0]) {
        planes_upload(&d->planes, (const uint8_t *const *)d->front.data, d->front.linesize, d->front.w, d->front.h, d->front.full);
        d->shown = d->seq;
    }
    SDL_UnlockMutex(d->lock);
    return d->planes.tex[0] ? &d->planes : NULL;
}

int decoder_status(Decoder *d) { return d ? d->status : DEC_FAILED; }
int decoder_why(Decoder *d) { return d ? d->why : WHY_UNKNOWN; }

/* Whether d still reads what c says: sync can change a camera's address, password or certificate. */
int decoder_reads(const Decoder *d, const Camera *c) {
    return !strcmp(d->cam.url, c->url) && !strcmp(d->cam.sub_url, c->sub_url)
        && !strcmp(d->cam.certificate, c->certificate);
}

const Meter *decoder_meter(Decoder *d) { return d ? &d->meter : NULL; }
