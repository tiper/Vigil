/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* One RTSP camera full screen on the TV's own decoder, through LG's NDL DirectMedia (webOS 5+,
 * the low-latency path game-streaming clients use): FFmpeg reads the camera's H.264 or H.265,
 * turns it into an Annex B stream with the parameter sets before every keyframe, and NDL decodes
 * it onto the video plane under our window. Sound is decoded here and played as PCM.
 *
 * NDL is looked up at run time, so the app still starts on TVs without it; there, and for streams
 * NDL refuses, the viewer decodes on the CPU instead. */
#define NDL_DIRECTMEDIA_API_VERSION 2
#include "vigil.h"
#include <NDL_directmedia.h>
#include <dlfcn.h>
#include <libavcodec/avcodec.h>
#include <libavcodec/bsf.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define RATE 48000

/* Camera microphones are quiet, and a TV's volume is set for films, so sound goes out GAIN times
 * louder, rounded off above KNEE rather than clipped. */
#define GAIN 4.0f
#define KNEE 0.7f

static void louder(int16_t *samples, int n) {
    for (int i = 0; i < n; i++) {
        float v = fabsf(samples[i] * GAIN / 32768.f);
        if (v > KNEE) v = KNEE + (1 - KNEE) * tanhf((v - KNEE) / (1 - KNEE));
        samples[i] = (int16_t)(samples[i] < 0 ? -v * 32767 : v * 32767);
    }
}

static struct {
    int (*init)(const char *, ResourceReleased);
    int (*load)(NDL_DIRECTMEDIA_DATA_INFO_T *, NDLMediaLoadCallback);
    int (*unload)(void);
    int (*video)(void *, unsigned int, long long);
    int (*audio)(void *, unsigned int, long long);
    const char *(*error)(void);
} ndl;
static int ndl_state; /* 0 unknown, 1 ready, -1 missing */

#define CLOSE_WAIT_MS 5000

/* What one connection needs. Closing never waits, so a run can outlive the screen that started it. */
typedef struct {
    int gen;
    Camera cam;
    volatile double deadline;
} Run;

static int opened;
static volatile int status;
static volatile int failing, failed_why; /* whether the camera has plainly failed to connect, and a WHY_ */
static Meter meter;
/* Which run is current: any other is on its way out, and may be stuck in NDL, so it must neither
 * touch the next one's state nor carry on once it comes back. */
static volatile int generation;
static int alive; /* runs that haven't ended, the current one included */
static SDL_mutex *tap_lock;
static Decoder *tap;

static void on_released(const char *type) {
    logf_("NDL released %s", type ? type : "?");
    status = DEC_FAILED;
}

int player_available(void) {
    if (ndl_state) return ndl_state > 0;
    void *h = dlopen("libNDL_directmedia.so.1", RTLD_NOW);
    if (h) {
        ndl.init = dlsym(h, "NDL_DirectMediaInit");
        ndl.load = dlsym(h, "NDL_DirectMediaLoad");
        ndl.unload = dlsym(h, "NDL_DirectMediaUnload");
        ndl.video = dlsym(h, "NDL_DirectVideoPlay");
        ndl.audio = dlsym(h, "NDL_DirectAudioPlay");
        ndl.error = dlsym(h, "NDL_DirectMediaGetError");
    }
    if (!h || !ndl.init || !ndl.load || !ndl.unload || !ndl.video || !ndl.audio) {
        logf_("NDL DirectMedia 2 not available: CPU decoding full screen");
        ndl_state = -1;
        return 0;
    }
    if (ndl.init(APP_ID, on_released) != 0) {
        logf_("NDL_DirectMediaInit: %s", ndl.error ? ndl.error() : "?");
        ndl_state = -1;
        return 0;
    }
    ndl_state = 1;
    return 1;
}

/* when this connection was made, while the TV's decoder hasn't shown anything of it */
static volatile double connected_at;

static int over(int gen) { return gen != generation; }

static int interrupted(void *p) {
    Run *r = p;
    return over(r->gen) || now_ms() > r->deadline;
}

static void on_loaded(int type, long long num, const char *msg) {
    logf_("NDL load event %d %lld %s", type, num, msg ? msg : "");
}

/* the current run's status; an abandoned one's is nobody's business */
#define SET_STATUS(v) do { if (gen == generation) status = (v); } while (0)

/* NDL plays one thing at a time, so a run starts once the ones before it have let go of it. If one
 * doesn't, it's stuck in NDL, which isn't trusted again, and the CPU takes over. */
static int ndl_is_free(int gen) {
    for (int waited = 0; __atomic_load_n(&alive, __ATOMIC_ACQUIRE) > 1; waited += 20) {
        if (over(gen)) return 0;
        if (waited >= CLOSE_WAIT_MS) {
            logf_("the player before %d won't stop", gen);
            ndl_state = -1;
            return 0;
        }
        SDL_Delay(20);
    }
    return 1;
}

static int run(void *p) {
    Run *r = p;
    int gen = r->gen;
    const Camera *c = &r->cam;
    logf_("%s full screen: player %d starting", c->name, gen);
    int loaded = 0, lw = 0, lh = 0, laudio = 0, failures = 0;
    int free_to_play = ndl_is_free(gen);
    SET_STATUS(free_to_play ? DEC_CONNECTING : DEC_FAILED);
    enum AVCodecID lcodec = AV_CODEC_ID_NONE;
    while (free_to_play && !over(gen)) {
        AVFormatContext *fc = avformat_alloc_context();
        AVCodecContext *ac = NULL;
        AVBSFContext *bsf = NULL;
        SwrContext *swr = NULL;
        AVPacket *pkt = av_packet_alloc();
        AVFrame *frame = av_frame_alloc();
        AVDictionary *opts = NULL;
        uint8_t *pcm = NULL;
        int pcm_cap = 0, played = 0, refused = 0, why = WHY_UNKNOWN, connected = 0, has_sound = 0, untrusted = 0;
        fc->interrupt_callback.callback = interrupted;
        fc->interrupt_callback.opaque = r;
        open_options(&opts, 1);
        r->deadline = now_ms() + 10000;
        double began = now_ms();
        tls_expect(c->certificate);
        int err = avformat_open_input(&fc, c->url, NULL, &opts);
        untrusted = tls_turned_down();
        if (err < 0) { fc = NULL; why = why_failed(err); logf_("%s full screen: can't connect: %s", c->name, av_err2str(err)); goto next; }
        connected = 1;
        logf_("%s full screen: connected in %.0f ms", c->name, now_ms() - began);
        if (gen == generation) connected_at = now_ms();
        if ((err = avformat_find_stream_info(fc, NULL)) < 0) { logf_("%s full screen: no stream info: %s", c->name, av_err2str(err)); goto next; }
        logf_("%s full screen: stream read in %.0f ms", c->name, now_ms() - began);
        int vi = av_find_best_stream(fc, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
        int ai = av_find_best_stream(fc, AVMEDIA_TYPE_AUDIO, -1, vi, NULL, 0);
        if (vi < 0) { logf_("%s full screen: no video", c->name); goto next; }
        AVCodecParameters *vp = fc->streams[vi]->codecpar;
        if (vp->codec_id != AV_CODEC_ID_H264 && vp->codec_id != AV_CODEC_ID_HEVC) {
            logf_("%s full screen: %s isn't for the TV's decoder", c->name, avcodec_get_name(vp->codec_id));
            refused = 1;
            goto next;
        }

        const char *filters = vp->codec_id == AV_CODEC_ID_H264 ? "h264_mp4toannexb,dump_extra=freq=keyframe" : "hevc_mp4toannexb,dump_extra=freq=keyframe";
        if ((err = av_bsf_list_parse_str(filters, &bsf)) < 0) { logf_("%s full screen: filters %s: %s", c->name, filters, av_err2str(err)); goto next; }
        avcodec_parameters_copy(bsf->par_in, vp);
        bsf->time_base_in = fc->streams[vi]->time_base;
        if ((err = av_bsf_init(bsf)) < 0) { logf_("%s full screen: filters %s: %s", c->name, filters, av_err2str(err)); goto next; }

        for (unsigned i = 0; i < fc->nb_streams; i++) {
            AVCodecParameters *p = fc->streams[i]->codecpar;
            logf_("%s full screen: stream %u %s %s %d Hz %d ch", c->name, i, av_get_media_type_string(p->codec_type), avcodec_get_name(p->codec_id), p->sample_rate, p->ch_layout.nb_channels);
        }
        if (ai >= 0) {
            const AVCodec *codec = avcodec_find_decoder(fc->streams[ai]->codecpar->codec_id);
            ac = codec ? avcodec_alloc_context3(codec) : NULL;
            if (!ac || avcodec_parameters_to_context(ac, fc->streams[ai]->codecpar) < 0 || (err = avcodec_open2(ac, codec, NULL)) < 0) {
                logf_("%s full screen: no sound decoder for %s: %s", c->name, avcodec_get_name(fc->streams[ai]->codecpar->codec_id), codec ? av_err2str(err) : "not built in");
                avcodec_free_context(&ac);
                ai = -1;
            }
        }
        has_sound = ai >= 0;
        for (unsigned i = 0; i < fc->nb_streams; i++) fc->streams[i]->discard = ((int)i == vi || (int)i == ai) ? AVDISCARD_DEFAULT : AVDISCARD_ALL;

        if (loaded && (vp->width != lw || vp->height != lh || vp->codec_id != lcodec || has_sound != laudio)) { ndl.unload(); loaded = 0; }
        if (!loaded) {
            NDL_DIRECTMEDIA_DATA_INFO_T info;
            memset(&info, 0, sizeof info);
            info.video.width = vp->width;
            info.video.height = vp->height;
            info.video.type = vp->codec_id == AV_CODEC_ID_H264 ? NDL_VIDEO_TYPE_H264 : NDL_VIDEO_TYPE_H265;
            /* Sound always goes out as 48 kHz stereo, whatever the camera sends. NDL keeps the
             * picture in time with it, so a camera without sound is loaded without any. */
            if (has_sound) {
                info.audio.pcm.type = NDL_AUDIO_TYPE_PCM;
                info.audio.pcm.format = NDL_DIRECTMEDIA_AUDIO_PCM_FORMAT_S16LE;
                info.audio.pcm.layout = "interleaved";
                info.audio.pcm.channelMode = NDL_DIRECTMEDIA_AUDIO_PCM_MODE_STEREO;
                info.audio.pcm.sampleRate = NDL_DIRECTMEDIA_AUDIO_PCM_SAMPLE_RATE_48KHZ;
            }
            logf_("%s full screen: NDL loading %s %dx%d", c->name, avcodec_get_name(vp->codec_id), vp->width, vp->height);
            int loaded_ok = ndl.load(&info, on_loaded) == 0;
            if (gen != generation) {
                /* given up on while NDL took its time */
                logf_("NDL load came back after %s was given up on", c->name);
                if (loaded_ok) ndl.unload();
                goto next;
            }
            if (!loaded_ok) {
                logf_("NDL_DirectMediaLoad %dx%d: %s", vp->width, vp->height, ndl.error ? ndl.error() : "?");
                refused = 1;
                goto next;
            }
            meter_start(&meter, meter_codec(vp->codec_id, PROTO_RTSP), vp->width, vp->height);
            loaded = 1; lw = vp->width; lh = vp->height; lcodec = vp->codec_id; laudio = has_sound;
            logf_("NDL playing %s %dx%d%s", avcodec_get_name(vp->codec_id), lw, lh, has_sound ? " with sound" : "");
        }

        while (!over(gen)) {
            r->deadline = now_ms() + 10000;
            if ((err = av_read_frame(fc, pkt)) < 0) {
                logf_("%s full screen: stream ended: %s", c->name, av_err2str(err));
                break;
            }
            if (pkt->stream_index == vi) {
                meter_add(&meter, pkt->size);
                SDL_LockMutex(tap_lock);
                if (tap && gen == generation) decoder_feed(tap, pkt, vp);
                SDL_UnlockMutex(tap_lock);
                if (av_bsf_send_packet(bsf, pkt) >= 0) {
                    while (av_bsf_receive_packet(bsf, pkt) >= 0) {
                        if (ndl.video(pkt->data, (unsigned)pkt->size, 0) != 0 && !played) logf_("NDL_DirectVideoPlay failed");
                        else if (!played) { played = 1; failures = 0; if (gen == generation) connected_at = 0; SET_STATUS(DEC_PLAYING); logf_("%s full screen: playing", c->name); }
                        av_packet_unref(pkt);
                    }
                }
            } else if (pkt->stream_index == ai && avcodec_send_packet(ac, pkt) >= 0) {
                while (avcodec_receive_frame(ac, frame) >= 0) {
                    if (!swr) {
                        AVChannelLayout stereo = AV_CHANNEL_LAYOUT_STEREO;
                        if (swr_alloc_set_opts2(&swr, &stereo, AV_SAMPLE_FMT_S16, RATE, &frame->ch_layout, frame->format, frame->sample_rate, 0, NULL) < 0 || swr_init(swr) < 0) {
                            swr_free(&swr);
                            break;
                        }
                    }
                    int out = swr_get_out_samples(swr, frame->nb_samples);
                    if (out * 4 > pcm_cap) { pcm_cap = out * 4; free(pcm); pcm = malloc((size_t)pcm_cap); }
                    if (!pcm) break;
                    uint8_t *o[1] = {pcm};
                    int n = swr_convert(swr, o, out, (const uint8_t **)frame->extended_data, frame->nb_samples);
                    if (n > 0) {
                        louder((int16_t *)pcm, n * 2);
                        ndl.audio(pcm, (unsigned)(n * 4), 0);
                    }
                }
            }
            av_packet_unref(pkt);
        }
    next:
        free(pcm);
        swr_free(&swr);
        av_bsf_free(&bsf);
        avcodec_free_context(&ac);
        av_frame_free(&frame);
        av_packet_free(&pkt);
        if (fc) avformat_close_input(&fc);
        av_dict_free(&opts);
        if (gen == generation) connected_at = 0;
        if (over(gen)) break;
        if (refused) { SET_STATUS(DEC_FAILED); break; } /* the CPU takes over */
        failures++;
        SET_STATUS(untrusted ? DEC_UNTRUSTED : played || status == DEC_RECONNECTING ? DEC_RECONNECTING : DEC_CONNECTING);
        if (gen == generation) {
            failed_why = why;
            failing = !connected && (failures >= 3 || why_is_final(why));
        }
        /* each refused login counts towards locking the camera's account */
        nap(&generation, gen, retry_wait_ms(failures, why == WHY_SIGN_IN));
    }
    if (loaded) ndl.unload();
    logf_("player %d done (current %d)", gen, generation);
    free(r);
    __atomic_sub_fetch(&alive, 1, __ATOMIC_RELEASE);
    return 0;
}

#undef SET_STATUS

int player_open(const Camera *c) {
    player_close();
    /* NDL can't turn the picture, and only RTSP carries what it decodes */
    if (c->protocol != PROTO_RTSP || c->rotation || c->mirrored || !player_available()) return 0;
    Run *r = calloc(1, sizeof *r);
    if (!r) return 0;
    r->cam = *c;
    r->gen = ++generation;
    if (!tap_lock) tap_lock = SDL_CreateMutex();
    memset(&meter, 0, sizeof meter);
    connected_at = 0;
    status = DEC_CONNECTING;
    failing = 0;
    __atomic_add_fetch(&alive, 1, __ATOMIC_RELEASE);
    SDL_Thread *thread = SDL_CreateThread(run, "player", r);
    if (!thread) {
        __atomic_sub_fetch(&alive, 1, __ATOMIC_RELEASE);
        free(r);
        return 0;
    }
    SDL_DetachThread(thread);
    opened = 1;
    return 1;
}

/* Tells the run to stop and doesn't wait: letting go of NDL takes a moment, and all of it if NDL
 * is stuck, and the screen has better things to do. */
void player_close(void) {
    if (!opened) return;
    opened = 0;
    generation++;
}

void player_abandon(void) {
    player_close();
    ndl_state = -1;
}

/* NDL needs letting go of before the app exits */
void player_settle(void) {
    for (int waited = 0; __atomic_load_n(&alive, __ATOMIC_ACQUIRE) && waited < CLOSE_WAIT_MS; waited += 20) SDL_Delay(20);
}

/* waits for the packet being decoded, so that d can be closed afterwards */
void player_tap(Decoder *d) {
    if (!tap_lock) return;
    SDL_LockMutex(tap_lock);
    tap = d;
    SDL_UnlockMutex(tap_lock);
}

int player_status(void) { return opened ? status : DEC_FAILED; }

int player_failing(int *why) {
    *why = failed_why;
    return opened && failing && status == DEC_CONNECTING;
}

/* A camera that can't be reached isn't the decoder's fault: only a connection counts. */
int player_stuck(int ms) { return opened && connected_at > 0 && now_ms() - connected_at > ms; }
const Meter *player_meter(void) { return &meter; }
