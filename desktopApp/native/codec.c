// SPDX-License-Identifier: GPL-3.0-or-later
// The JVM has no video decoder. This is the desktop app's: FFmpeg, on the computer's hardware
// where it has one, behind the few calls in core:ui's Codec.kt.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include <libavcodec/avcodec.h>
#include <libavutil/hwcontext.h>
#include <libswscale/swscale.h>

#define EXPORT(type, name) JNIEXPORT type JNICALL Java_io_github_tiper_vigil_ui_feed_Codec_##name

typedef struct {
    AVCodecContext *codec;
    AVPacket *packet;
    AVFrame *decoded;
    AVFrame *newest;
    AVFrame *software; // newest, out of the hardware's memory
    struct SwsContext *scaler;
    enum AVPixelFormat hardware;
} Video;

typedef struct {
    AVCodecContext *codec;
    AVPacket *packet;
    AVFrame *decoded;
} Audio;

static enum AVPixelFormat pick_format(AVCodecContext *codec, const enum AVPixelFormat *offered) {
    const Video *video = codec->opaque;
    for (const enum AVPixelFormat *format = offered; *format != AV_PIX_FMT_NONE; format++) {
        if (*format == video->hardware) return *format;
    }
    return avcodec_default_get_format(codec, offered);
}

// swscale rewrites the deprecated YUVJ formats in its context, so its cache never matches one and it
// would start over for every picture. The plain format scales the same values; color_range says their range.
static enum AVPixelFormat without_j(enum AVPixelFormat format) {
    switch (format) {
    case AV_PIX_FMT_YUVJ420P: return AV_PIX_FMT_YUV420P;
    case AV_PIX_FMT_YUVJ422P: return AV_PIX_FMT_YUV422P;
    case AV_PIX_FMT_YUVJ444P: return AV_PIX_FMT_YUV444P;
    case AV_PIX_FMT_YUVJ440P: return AV_PIX_FMT_YUV440P;
    default: return format;
    }
}

/** Decodes on the first hardware that opens. Without one, or if it refuses a stream, FFmpeg decodes in software. */
static void use_hardware(Video *video, const AVCodec *codec) {
    const AVCodecHWConfig *config;
    for (int i = 0; (config = avcodec_get_hw_config(codec, i)) != NULL; i++) {
        if (!(config->methods & AV_CODEC_HW_CONFIG_METHOD_HW_DEVICE_CTX)) continue;
        AVBufferRef *device = NULL;
        if (av_hwdevice_ctx_create(&device, config->device_type, NULL, NULL, 0) < 0) continue;
        video->codec->hw_device_ctx = device;
        video->hardware = config->pix_fmt;
        video->codec->opaque = video;
        video->codec->get_format = pick_format;
        return;
    }
}

static void video_free(Video *video) {
    if (video == NULL) return;
    sws_freeContext(video->scaler);
    av_frame_free(&video->software);
    av_frame_free(&video->newest);
    av_frame_free(&video->decoded);
    av_packet_free(&video->packet);
    avcodec_free_context(&video->codec);
    free(video);
}

EXPORT(jlong, videoOpen)(JNIEnv *env, jobject self, jboolean hevc) {
    const AVCodec *codec = avcodec_find_decoder(hevc ? AV_CODEC_ID_HEVC : AV_CODEC_ID_H264);
    Video *video = calloc(1, sizeof(Video));
    if (codec == NULL || video == NULL) return 0;
    video->hardware = AV_PIX_FMT_NONE;
    video->codec = avcodec_alloc_context3(codec);
    video->packet = av_packet_alloc();
    video->decoded = av_frame_alloc();
    video->newest = av_frame_alloc();
    video->software = av_frame_alloc();
    if (video->codec == NULL || video->packet == NULL || video->decoded == NULL || video->newest == NULL || video->software == NULL) {
        video_free(video);
        return 0;
    }
    // Live: a picture as soon as its frame arrives, which rules out decoding frames in parallel.
    video->codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
    video->codec->thread_type = FF_THREAD_SLICE;
    video->codec->thread_count = 0;
    use_hardware(video, codec);
    if (avcodec_open2(video->codec, codec, NULL) < 0) {
        video_free(video);
        return 0;
    }
    return (jlong)(intptr_t)video;
}

// The first size bytes of bytes, which may be longer.
static int send(JNIEnv *env, AVCodecContext *codec, AVPacket *packet, jbyteArray bytes, jsize size) {
    int sent = av_new_packet(packet, size);
    if (sent < 0) return sent;
    (*env)->GetByteArrayRegion(env, bytes, 0, size, (jbyte *)packet->data);
    sent = avcodec_send_packet(codec, packet);
    av_packet_unref(packet);
    return sent;
}

/** Whether a new picture came out, kept as newest. */
static int take_pictures(Video *video) {
    int taken = 0;
    while (avcodec_receive_frame(video->codec, video->decoded) == 0) {
        av_frame_unref(video->newest);
        av_frame_move_ref(video->newest, video->decoded);
        taken = 1;
    }
    return taken;
}

// The picture's size as width << 16 | height, or 0 if this frame gave none: a damaged frame only
// costs the pictures up to the next keyframe. The frame is the first length bytes of annexB, a
// buffer the caller reuses. With last set, nothing follows it.
EXPORT(jint, videoDecode)(JNIEnv *env, jobject self, jlong handle, jbyteArray annexB, jint length, jboolean last) {
    Video *video = (Video *)(intptr_t)handle;
    int taken = send(env, video->codec, video->packet, annexB, length) < 0 ? 0 : take_pictures(video);
    if (last) {
        avcodec_send_packet(video->codec, NULL);
        taken |= take_pictures(video);
    }
    return taken ? (video->newest->width << 16) | video->newest->height : 0;
}

// The newest picture, as BGRA at width by height, into native memory. False if there's none to give.
EXPORT(jboolean, videoPixels)(JNIEnv *env, jobject self, jlong handle, jlong pixels, jint rowBytes, jint width, jint height) {
    Video *video = (Video *)(intptr_t)handle;
    AVFrame *picture = video->newest;
    if (picture->format == AV_PIX_FMT_NONE) return JNI_FALSE;
    if (picture->format == video->hardware) {
        av_frame_unref(video->software);
        if (av_hwframe_transfer_data(video->software, picture, 0) < 0) return JNI_FALSE;
        video->software->color_range = picture->color_range;
        video->software->colorspace = picture->colorspace;
        picture = video->software;
    }
    video->scaler = sws_getCachedContext(
        video->scaler, picture->width, picture->height, without_j(picture->format),
        width, height, AV_PIX_FMT_BGRA, SWS_BILINEAR, NULL, NULL, NULL);
    if (video->scaler == NULL) return JNI_FALSE;
    const int *coefficients = sws_getCoefficients(picture->colorspace == AVCOL_SPC_UNSPECIFIED ? SWS_CS_ITU709 : picture->colorspace);
    sws_setColorspaceDetails(video->scaler, coefficients, picture->color_range == AVCOL_RANGE_JPEG, coefficients, 1, 0, 1 << 16, 1 << 16);
    uint8_t *planes[] = {(uint8_t *)(intptr_t)pixels};
    sws_scale(video->scaler, (const uint8_t *const *)picture->data, picture->linesize, 0, picture->height, planes, &rowBytes);
    return JNI_TRUE;
}

EXPORT(void, videoClose)(JNIEnv *env, jobject self, jlong handle) {
    video_free((Video *)(intptr_t)handle);
}

static void audio_free(Audio *audio) {
    if (audio == NULL) return;
    av_frame_free(&audio->decoded);
    av_packet_free(&audio->packet);
    avcodec_free_context(&audio->codec);
    free(audio);
}

// Sound: AAC, described by its AudioSpecificConfig, or, without one, stereo Opus.
EXPORT(jlong, audioOpen)(JNIEnv *env, jobject self, jbyteArray config) {
    const AVCodec *codec = avcodec_find_decoder(config == NULL ? AV_CODEC_ID_OPUS : AV_CODEC_ID_AAC);
    Audio *audio = calloc(1, sizeof(Audio));
    if (codec == NULL || audio == NULL) return 0;
    audio->codec = avcodec_alloc_context3(codec);
    audio->packet = av_packet_alloc();
    audio->decoded = av_frame_alloc();
    if (audio->codec == NULL || audio->packet == NULL || audio->decoded == NULL) {
        audio_free(audio);
        return 0;
    }
    if (config != NULL) {
        jsize size = (*env)->GetArrayLength(env, config);
        audio->codec->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
        if (audio->codec->extradata == NULL) {
            audio_free(audio);
            return 0;
        }
        (*env)->GetByteArrayRegion(env, config, 0, size, (jbyte *)audio->codec->extradata);
        audio->codec->extradata_size = size;
    }
    if (avcodec_open2(audio->codec, codec, NULL) < 0) {
        audio_free(audio);
        return 0;
    }
    return (jlong)(intptr_t)audio;
}

static int16_t to_16_bits(float sample) {
    float scaled = sample * 32767.0f;
    return scaled > 32767.0f ? 32767 : scaled < -32768.0f ? -32768 : (int16_t)scaled;
}

// One AAC frame or Opus packet as 16-bit little-endian samples, channels interleaved; null if it gave none.
EXPORT(jbyteArray, audioDecode)(JNIEnv *env, jobject self, jlong handle, jbyteArray frame) {
    Audio *audio = (Audio *)(intptr_t)handle;
    if (send(env, audio->codec, audio->packet, frame, (*env)->GetArrayLength(env, frame)) < 0 || avcodec_receive_frame(audio->codec, audio->decoded) < 0) return NULL;
    AVFrame *decoded = audio->decoded;
    int channels = decoded->ch_layout.nb_channels;
    int bytes = decoded->nb_samples * channels * 2;
    jbyteArray pcm = (*env)->NewByteArray(env, bytes);
    int16_t *samples = malloc(bytes);
    if (pcm != NULL && samples != NULL) {
        for (int channel = 0; channel < channels; channel++) { // Both decoders give planar floats.
            const float *plane = (const float *)decoded->extended_data[channel];
            for (int i = 0; i < decoded->nb_samples; i++) samples[i * channels + channel] = to_16_bits(plane[i]);
        }
        (*env)->SetByteArrayRegion(env, pcm, 0, bytes, (const jbyte *)samples);
    }
    free(samples);
    av_frame_unref(decoded);
    return pcm;
}

EXPORT(jint, audioSampleRate)(JNIEnv *env, jobject self, jlong handle) {
    return ((Audio *)(intptr_t)handle)->codec->sample_rate;
}

EXPORT(jint, audioChannels)(JNIEnv *env, jobject self, jlong handle) {
    return ((Audio *)(intptr_t)handle)->codec->ch_layout.nb_channels;
}

EXPORT(void, audioClose)(JNIEnv *env, jobject self, jlong handle) {
    audio_free((Audio *)(intptr_t)handle);
}
