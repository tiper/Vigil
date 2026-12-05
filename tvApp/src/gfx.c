/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* Drawing, straight on OpenGL ES 2 (as in HomeNative): every rounded rectangle, outline and
 * text texture goes through one batched shader (a signed distance field per rect), and camera
 * pictures through a second one that turns their YUV planes into colour. */
#include "vigil.h"
#include <SDL2/SDL_ttf.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>

Col rgba(float r, float g, float b, float a) { Col c = {r, g, b, a}; return c; }

/* ---------- shapes ---------- */

static const char *VS =
    "attribute vec2 a_pos; attribute vec4 a_local; attribute vec3 a_shape; attribute vec4 a_color; attribute vec4 a_uvr;\n"
    "uniform vec2 u_screen;\n"
    "varying vec2 v_local; varying vec2 v_size; varying vec3 v_shape; varying vec4 v_color; varying vec4 v_uvr;\n"
    "void main(){\n"
    "  v_local = a_local.xy; v_size = a_local.zw; v_shape = a_shape; v_color = a_color; v_uvr = a_uvr;\n"
    "  gl_Position = vec4(a_pos.x/u_screen.x*2.0-1.0, 1.0-a_pos.y/u_screen.y*2.0, 0.0, 1.0);\n"
    "}\n";

/* v_shape: radius, outline width (0 = filled), textured (1) */
static const char *FS =
    "precision mediump float;\n"
    "uniform sampler2D u_tex;\n"
    "varying vec2 v_local; varying vec2 v_size; varying vec3 v_shape; varying vec4 v_color; varying vec4 v_uvr;\n"
    "void main(){\n"
    "  vec2 uv = v_local / v_size + 0.5;\n"
    "  vec4 c = v_color;\n"
    "  if (v_shape.z > 0.5) c *= texture2D(u_tex, v_uvr.xy + clamp(uv, 0.0, 1.0) * v_uvr.zw);\n"
    "  vec2 q = abs(v_local) - 0.5*v_size + vec2(v_shape.x);\n"
    "  float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - v_shape.x;\n"
    "  float a = 1.0 - smoothstep(-0.75, 0.75, d);\n"
    "  if (v_shape.y > 0.0) a *= smoothstep(-0.75, 0.75, d + v_shape.y);\n"
    "  gl_FragColor = vec4(c.rgb, c.a * a);\n"
    "}\n";

static const char *VS_YUV =
    "attribute vec2 a_pos; attribute vec2 a_uv; uniform vec2 u_screen; varying vec2 v_uv;\n"
    "void main(){ v_uv = a_uv;\n"
    "  gl_Position = vec4(a_pos.x/u_screen.x*2.0-1.0, 1.0-a_pos.y/u_screen.y*2.0, 0.0, 1.0); }\n";
/* BT.601, which camera streams use; studio range unless the stream says full (MJPEG) */
static const char *FS_YUV =
    "precision mediump float;\n"
    "uniform sampler2D u_y; uniform sampler2D u_u; uniform sampler2D u_v; uniform float u_full;\n"
    "varying vec2 v_uv;\n"
    "void main(){\n"
    "  float y = texture2D(u_y, v_uv).r, u = texture2D(u_u, v_uv).r - 0.5, v = texture2D(u_v, v_uv).r - 0.5;\n"
    "  if (u_full < 0.5) { y = (y - 0.0625) * 1.164; u *= 1.138; v *= 1.138; }\n"
    "  gl_FragColor = vec4(y + 1.402*v, y - 0.344*u - 0.714*v, y + 1.772*u, 1.0);\n"
    "}\n";

static GLuint prog, prog_yuv, batch_vbo, batch_ibo, yuv_vbo;
static GLint yuv_full;

static GLuint shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char b[1024]; glGetShaderInfoLog(s, sizeof b, NULL, b); logf_("shader: %s", b); }
    return s;
}
static GLuint program(const char *vs, const char *fs, const char *const *attrs, int nattrs) {
    GLuint p = glCreateProgram();
    glAttachShader(p, shader(GL_VERTEX_SHADER, vs));
    glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs));
    for (int i = 0; i < nattrs; i++) glBindAttribLocation(p, (GLuint)i, attrs[i]);
    glLinkProgram(p);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) { char b[1024]; glGetProgramInfoLog(p, sizeof b, NULL, b); logf_("link: %s", b); }
    return p;
}

#define MAXQ 2048
typedef struct { float x, y, lx, ly, sw, sh, rad, line, textured, r, g, b, a, u0, v0, us, vs; } Vert;
static Vert batch[MAXQ * 4];
static int nquads;
static GLuint batch_tex;

void gfx_init(void) {
    static const char *const attrs[] = {"a_pos", "a_local", "a_shape", "a_color", "a_uvr"};
    prog = program(VS, FS, attrs, 5);
    glUseProgram(prog);
    glUniform1i(glGetUniformLocation(prog, "u_tex"), 0);
    glUniform2f(glGetUniformLocation(prog, "u_screen"), W, H);
    static GLushort idx[MAXQ * 6];
    for (int q = 0; q < MAXQ; q++) {
        GLushort v = (GLushort)(q * 4), *o = &idx[q * 6];
        o[0] = v; o[1] = v + 1; o[2] = v + 2; o[3] = v + 2; o[4] = v + 1; o[5] = v + 3;
    }
    glGenBuffers(1, &batch_ibo);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, batch_ibo);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, sizeof idx, idx, GL_STATIC_DRAW);
    glGenBuffers(1, &batch_vbo);

    static const char *const yattrs[] = {"a_pos", "a_uv"};
    prog_yuv = program(VS_YUV, FS_YUV, yattrs, 2);
    glUseProgram(prog_yuv);
    glUniform1i(glGetUniformLocation(prog_yuv, "u_y"), 0);
    glUniform1i(glGetUniformLocation(prog_yuv, "u_u"), 1);
    glUniform1i(glGetUniformLocation(prog_yuv, "u_v"), 2);
    glUniform2f(glGetUniformLocation(prog_yuv, "u_screen"), W, H);
    yuv_full = glGetUniformLocation(prog_yuv, "u_full");
    glGenBuffers(1, &yuv_vbo);

    /* keep destination alpha as drawn: where the window stays clear, the video plane shows */
    glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glEnable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
}

static void flush(void) {
    if (!nquads) return;
    glUseProgram(prog);
    glBindBuffer(GL_ARRAY_BUFFER, batch_vbo);
    glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(sizeof(Vert) * 4 * (size_t)nquads), batch, GL_STREAM_DRAW);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, batch_ibo);
    static const struct { int n, off; } at[5] = {{2, 0}, {4, 2}, {3, 6}, {4, 9}, {4, 13}};
    for (int i = 0; i < 5; i++) {
        glEnableVertexAttribArray((GLuint)i);
        glVertexAttribPointer((GLuint)i, at[i].n, GL_FLOAT, GL_FALSE, sizeof(Vert), (const void *)(sizeof(float) * (size_t)at[i].off));
    }
    glActiveTexture(GL_TEXTURE0);
    if (batch_tex) glBindTexture(GL_TEXTURE_2D, batch_tex);
    glDrawElements(GL_TRIANGLES, nquads * 6, GL_UNSIGNED_SHORT, 0);
    nquads = 0;
}

static void quad(float x, float y, float w, float h, float radius, float line, Col c, GLuint tex) {
    if (tex && tex != batch_tex) { flush(); batch_tex = tex; }
    if (nquads >= MAXQ) flush();
    float x0 = x - 1, y0 = y - 1, x1 = x + w + 1, y1 = y + h + 1, cx = x + w * 0.5f, cy = y + h * 0.5f;
    Vert *v = &batch[nquads * 4];
    for (int k = 0; k < 4; k++) {
        float px = (k & 1) ? x1 : x0, py = (k & 2) ? y1 : y0;
        v[k] = (Vert){px, py, px - cx, py - cy, w, h, radius, line, tex ? 1.f : 0.f, c.r, c.g, c.b, c.a, 0, 0, 1, 1};
    }
    nquads++;
}

void gfx_begin(int transparent) {
    glViewport(0, 0, (GLsizei)W, (GLsizei)H);
    if (transparent) glClearColor(0, 0, 0, 0);
    else glClearColor(0.067f, 0.067f, 0.067f, 1);
    glClear(GL_COLOR_BUFFER_BIT);
}
void gfx_end(void) { flush(); }

void fill(float x, float y, float w, float h, float radius, Col c) { quad(x, y, w, h, radius, 0, c, 0); }
void stroke(float x, float y, float w, float h, float radius, float width, Col c) { quad(x, y, w, h, radius, width, c, 0); }
void draw_tex(const Tex *t, float x, float y, float w, float h, Col tint) { if (t && t->id) quad(x, y, w, h, 0, 0, tint, t->id); }
void tex_free(Tex *t) { if (t->id) glDeleteTextures(1, &t->id); t->id = 0; }

/* ---------- text ---------- */

static TTF_Font *fonts[NFONTS];

void text_init(void) {
    TTF_Init();
    static const struct { int px, bold; } spec[NFONTS] = {{26, 0}, {32, 0}, {44, 1}, {120, 1}};
    for (int i = 0; i < NFONTS; i++) {
        const char *path = spec[i].bold ? "/usr/share/fonts/LG_Smart_UI-SemiBold.ttf" : "/usr/share/fonts/LG_Smart_UI-Regular.ttf";
        fonts[i] = TTF_OpenFont(path, spec[i].px);
        if (!fonts[i]) logf_("font %s: %s", path, TTF_GetError());
    }
}

static Tex upload_surface(SDL_Surface *s) {
    Tex t = {0, 0, 0};
    SDL_Surface *c = s ? SDL_ConvertSurfaceFormat(s, SDL_PIXELFORMAT_ABGR8888, 0) : NULL;
    if (!c) return t;
    glGenTextures(1, &t.id);
    glBindTexture(GL_TEXTURE_2D, t.id);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    unsigned char *px = c->pixels, *packed = NULL;
    if (c->pitch != c->w * 4) {
        packed = malloc((size_t)c->w * c->h * 4);
        for (int y = 0; y < c->h; y++) memcpy(packed + (size_t)y * c->w * 4, px + (size_t)y * c->pitch, (size_t)c->w * 4);
        px = packed;
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, c->w, c->h, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
    free(packed);
    t.w = c->w; t.h = c->h;
    SDL_FreeSurface(c);
    return t;
}

/* The cache: a string's texture lives while it's drawn, and a few seconds after. */
#define TCACHE 512
typedef struct { char *key; Tex t; double used; } Cached;
static Cached cache[TCACHE];

const Tex *text(int font, const char *s, int maxw) {
    static const Tex none = {0, 0, 0};
    if (!s || !*s || font < 0 || font >= NFONTS || !fonts[font]) return &none;
    char key[600];
    snprintf(key, sizeof key, "%d/%d/%s", font, maxw, s);
    int free_slot = -1;
    for (int i = 0; i < TCACHE; i++) {
        if (cache[i].key && !strcmp(cache[i].key, key)) { cache[i].used = now_ms(); return &cache[i].t; }
        if (!cache[i].key && free_slot < 0) free_slot = i;
    }
    if (free_slot < 0) { /* full: the least recently drawn one goes */
        free_slot = 0;
        for (int i = 1; i < TCACHE; i++) if (cache[i].used < cache[free_slot].used) free_slot = i;
        flush();
        tex_free(&cache[free_slot].t);
        free(cache[free_slot].key);
        cache[free_slot].key = NULL;
    }
    /* shortened with an ellipsis until it fits maxw */
    char buf[512];
    scpy(buf, sizeof buf, s);
    int w = 0, h = 0;
    TTF_SizeUTF8(fonts[font], buf, &w, &h);
    if (maxw > 0 && w > maxw) {
        size_t n = strlen(buf);
        while (n > 0) {
            do n--; while (n > 0 && ((unsigned char)buf[n] & 0xC0) == 0x80);
            while (n > 0 && buf[n - 1] == ' ') n--;
            memcpy(buf + n, "\xE2\x80\xA6", 4);
            TTF_SizeUTF8(fonts[font], buf, &w, &h);
            if (w <= maxw) break;
        }
    }
    SDL_Color white = {255, 255, 255, 255};
    SDL_Surface *surf = TTF_RenderUTF8_Blended(fonts[font], buf, white);
    cache[free_slot].t = upload_surface(surf);
    SDL_FreeSurface(surf);
    cache[free_slot].key = strdup(key);
    cache[free_slot].used = now_ms();
    return &cache[free_slot].t;
}

float text_draw(int font, const char *s, float x, float y, int maxw, Col c) {
    const Tex *t = text(font, s, maxw);
    draw_tex(t, x, y, (float)t->w, (float)t->h, c);
    return (float)t->w;
}

void text_sweep(void) {
    double cutoff = now_ms() - 5000;
    for (int i = 0; i < TCACHE; i++) {
        if (cache[i].key && cache[i].used < cutoff) {
            flush(); /* a texture still queued for this frame must not go */
            tex_free(&cache[i].t);
            free(cache[i].key);
            cache[i].key = NULL;
        }
    }
}

/* ---------- camera pictures ---------- */

static void plane(GLuint *id, const uint8_t *data, int linesize, int w, int h, int realloc_) {
    if (!*id) {
        glGenTextures(1, id);
        glBindTexture(GL_TEXTURE_2D, *id);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        realloc_ = 1;
    } else {
        glBindTexture(GL_TEXTURE_2D, *id);
    }
    /* ES 2 has no row length: the decoder hands planes over packed, so this is the rare case */
    static uint8_t *packed;
    static size_t packed_size;
    if (linesize != w) {
        size_t need = (size_t)w * h;
        if (need > packed_size) { free(packed); packed = malloc(need); packed_size = need; }
        for (int y = 0; y < h; y++) memcpy(packed + (size_t)y * w, data + (size_t)y * linesize, (size_t)w);
        data = packed;
    }
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    if (realloc_) glTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE, w, h, 0, GL_LUMINANCE, GL_UNSIGNED_BYTE, data);
    else glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_LUMINANCE, GL_UNSIGNED_BYTE, data);
}

void planes_upload(Planes *p, const uint8_t *const data[3], const int linesize[3], int w, int h, int full_range) {
    int resized = p->w != w || p->h != h;
    int cw = (w + 1) / 2, ch = (h + 1) / 2;
    plane(&p->tex[0], data[0], linesize[0], w, h, resized);
    plane(&p->tex[1], data[1], linesize[1], cw, ch, resized);
    plane(&p->tex[2], data[2], linesize[2], cw, ch, resized);
    p->w = w; p->h = h; p->full_range = full_range;
}

void planes_free(Planes *p) {
    for (int i = 0; i < 3; i++) if (p->tex[i]) glDeleteTextures(1, &p->tex[i]);
    memset(p, 0, sizeof *p);
}

void planes_draw(const Planes *p, float x, float y, float w, float h, int rotation, int mirrored) {
    if (!p || !p->tex[0] || p->w <= 0 || p->h <= 0) return;
    flush();
    int sideways = rotation == 90 || rotation == 270;
    float pw = (float)(sideways ? p->h : p->w), ph = (float)(sideways ? p->w : p->h);
    float s = fminf(w / pw, h / ph), dw = pw * s, dh = ph * s;
    float dx = x + (w - dw) / 2, dy = y + (h - dh) / 2;
    /* the picture's corners shown at top-left, top-right, bottom-left, bottom-right */
    static const float uv[4][8] = {
        {0, 0, 1, 0, 0, 1, 1, 1},  /* 0 */
        {0, 1, 0, 0, 1, 1, 1, 0},  /* 90 clockwise */
        {1, 1, 0, 1, 1, 0, 0, 0},  /* 180 */
        {1, 0, 1, 1, 0, 0, 0, 1},  /* 270 */
    };
    const float *u = uv[(rotation / 90) & 3];
    int order[4] = {0, 1, 2, 3};
    if (mirrored) { order[0] = 1; order[1] = 0; order[2] = 3; order[3] = 2; }
    float v[16];
    for (int k = 0; k < 4; k++) {
        v[k * 4] = (k & 1) ? dx + dw : dx;
        v[k * 4 + 1] = (k & 2) ? dy + dh : dy;
        v[k * 4 + 2] = u[order[k] * 2];
        v[k * 4 + 3] = u[order[k] * 2 + 1];
    }
    glUseProgram(prog_yuv);
    glUniform1f(yuv_full, p->full_range ? 1.f : 0.f);
    for (int i = 0; i < 3; i++) {
        glActiveTexture(GL_TEXTURE0 + i);
        glBindTexture(GL_TEXTURE_2D, p->tex[i]);
    }
    glActiveTexture(GL_TEXTURE0);
    batch_tex = 0;
    glBindBuffer(GL_ARRAY_BUFFER, yuv_vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof v, v, GL_STREAM_DRAW);
    for (int i = 2; i < 5; i++) glDisableVertexAttribArray((GLuint)i);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (const void *)0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (const void *)8);
    glDisable(GL_BLEND);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glEnable(GL_BLEND);
}
