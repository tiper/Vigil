/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* The screens: the camera grid, a camera full screen, Sync & settings, pairing, the question
 * before leaving sync, and removing a camera. Drawing is immediate: every frame lays the screen out again and lists
 * what can take focus, and the remote's arrows move to the nearest of those in their direction,
 * as the Magic Remote's pointer moves to the one under it. */
#include "vigil.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int ui_key(int key);
void ui_pointer(float x, float y, int click);
void ui_press(float x, float y);
void ui_wheel(int notches);
void ui_draw(void);
void ui_open_camera(const char *name);
int ui_transparent(void);
void ui_pause(void);

enum { K_LEFT, K_RIGHT, K_UP, K_DOWN, K_OK, K_BACK, K_PAGE_UP, K_PAGE_DOWN, K_DIGIT0 };
enum { SCR_GRID, SCR_VIEWER, SCR_SYNC, SCR_PAIR, SCR_LEAVE, SCR_REMOVE, SCR_REMOVE_Q };
enum { ID_SYNC = 1, ID_PAIR, ID_LAYOUT, ID_STATS, ID_LEAVE, ID_CONFIRM, ID_CANCEL, ID_REMOVE, ID_REMOVE_YES, ID_REMOVE_NO,
       ID_CHIP = 1000, ID_TILE = 2000, ID_ROW = 3000 };

#define ACCENT rgba(1.0f, 0.70f, 0.0f, 1)
#define SURFACE rgba(0.12f, 0.12f, 0.12f, 1)
#define TEXT rgba(1, 1, 1, 0.92f)
#define DIM rgba(1, 1, 1, 0.6f)

static int screen = SCR_GRID;
static void go(int to, int focus_id);

/* ---------- focus ---------- */

typedef struct { float x, y, w, h; int id; } Item;
#define MAXITEMS 200
static Item items[MAXITEMS], shown[MAXITEMS];
static int nitems, nshown, focus = -1;

static int item(int id, float x, float y, float w, float h) {
    if (nitems < MAXITEMS) items[nitems++] = (Item){x, y, w, h, id};
    return id == focus;
}

static const Item *focused_item(void) {
    for (int i = 0; i < nshown; i++) if (shown[i].id == focus) return &shown[i];
    return NULL;
}

/* the nearest item in the direction (dx, dy), preferring ones in line with the focused one */
static int move_focus(int dx, int dy) {
    const Item *f = focused_item();
    if (!f) { if (nshown) { focus = shown[0].id; return 1; } return 0; }
    float fx = f->x + f->w / 2, fy = f->y + f->h / 2, best = 1e9f;
    int best_id = -1;
    for (int i = 0; i < nshown; i++) {
        const Item *c = &shown[i];
        if (c->id == focus) continue;
        float cx = c->x + c->w / 2, cy = c->y + c->h / 2;
        float along = dx ? (cx - fx) * dx : (cy - fy) * dy;
        if (along <= 1) continue;
        float across = dx ? fabsf(cy - fy) : fabsf(cx - fx);
        float score = along + across * 2.5f;
        if (score < best) { best = score; best_id = c->id; }
    }
    if (best_id < 0) return 0;
    focus = best_id;
    return 1;
}

/* ---------- text ---------- */

/* s across as many lines as it takes at maxw, centred on cx when centred; returns the height */
static float wrap(int font, const char *s, float x, float y, int maxw, float line_h, Col c, int centred) {
    char line[512] = "", trial[512];
    float yy = y;
    const char *p = s;
    while (*p) {
        const char *sp = strchr(p, ' ');
        size_t n = sp ? (size_t)(sp - p) : strlen(p);
        snprintf(trial, sizeof trial, "%s%s%.*s", line, *line ? " " : "", (int)n, p);
        if (*line && text(font, trial, 0)->w > maxw) {
            const Tex *t = text(font, line, maxw);
            draw_tex(t, centred ? x - t->w / 2.f : x, yy, (float)t->w, (float)t->h, c);
            yy += line_h;
            snprintf(line, sizeof line, "%.*s", (int)n, p);
        } else {
            scpy(line, sizeof line, trial);
        }
        p += n;
        while (*p == ' ') p++;
    }
    if (*line) {
        const Tex *t = text(font, line, maxw);
        draw_tex(t, centred ? x - t->w / 2.f : x, yy, (float)t->w, (float)t->h, c);
        yy += line_h;
    }
    return yy - y;
}

static void button(int id, const char *label, float x, float y, float w, float h) {
    int f = item(id, x, y, w, h);
    fill(x, y, w, h, h / 2, f ? ACCENT : SURFACE);
    const Tex *t = text(FONT_BODY, label, (int)w - 40);
    draw_tex(t, x + (w - t->w) / 2, y + (h - t->h) / 2, (float)t->w, (float)t->h, f ? rgba(0, 0, 0, 0.9f) : TEXT);
}

/* ---------- cameras on screen ---------- */

static const Camera *visible[128];
static int nvisible, page;
static char groups[16][96];
static int ngroups;

static void collect(void) {
    int n;
    const Camera *all = store_cameras(&n);
    ngroups = 0;
    for (int i = 0; i < n; i++) {
        if (!all[i].group[0]) continue;
        int known = 0;
        for (int g = 0; g < ngroups; g++) if (!strcmp(groups[g], all[i].group)) known = 1;
        if (!known && ngroups < 16) scpy(groups[ngroups++], 96, all[i].group);
    }
    int group_exists = !setting_group[0];
    for (int g = 0; g < ngroups; g++) if (!strcmp(groups[g], setting_group)) group_exists = 1;
    if (!group_exists) setting_group[0] = 0;
    nvisible = 0;
    for (int i = 0; i < n && nvisible < 128; i++) {
        if (!setting_group[0] || !strcmp(all[i].group, setting_group)) visible[nvisible++] = &all[i];
    }
}

static int per_page(void) {
    switch (setting_layout) {
    case LAYOUT_1: return 1;
    case LAYOUT_4: return 4;
    case LAYOUT_9: return 9;
    case LAYOUT_16: return 16;
    default: return nvisible <= 1 ? 1 : nvisible <= 4 ? 4 : nvisible <= 9 ? 9 : 16;
    }
}

static int pages(void) { int pp = per_page(); return nvisible ? (nvisible + pp - 1) / pp : 1; }

/* Tile decoders, kept while their tile is on screen. Their size follows the tiles': small tiles
 * take the cameras' smaller streams, scaled no larger than they show. */
typedef struct { char id[64]; int per; Decoder *d; int used; } Slot;
static Slot slots[16];

static Decoder *tile_decoder(const Camera *c, int per) {
    for (int i = 0; i < 16; i++) {
        if (slots[i].d && slots[i].per == per && !strcmp(slots[i].id, c->id) && decoder_reads(slots[i].d, c)) { slots[i].used = 1; return slots[i].d; }
    }
    for (int i = 0; i < 16; i++) {
        if (slots[i].d) continue;
        int max_w = per == 1 ? 1920 : per == 4 ? 960 : 640, threads = per == 1 ? 4 : per == 4 ? 2 : 1;
        slots[i] = (Slot){.per = per, .used = 1, .d = decoder_open(c, per > 1, max_w, threads)};
        scpy(slots[i].id, sizeof slots[i].id, c->id);
        return slots[i].d;
    }
    return NULL;
}

static void sweep_slots(void) {
    for (int i = 0; i < 16; i++) if (slots[i].d && !slots[i].used) decoder_stop(slots[i].d);
    for (int i = 0; i < 16; i++) {
        if (slots[i].d && !slots[i].used) { decoder_close(slots[i].d); slots[i].d = NULL; }
        slots[i].used = 0;
    }
}

/* why: with DEC_FAILED, the WHY_ that says what to check */
static const char *status_text(int status, int why) {
    static const int failed[] = {
        [WHY_UNKNOWN] = S_FAILED, [WHY_REFUSED] = S_FAILED_REFUSED, [WHY_SILENT] = S_FAILED_SILENT,
        [WHY_SIGN_IN] = S_FAILED_SIGN_IN, [WHY_NOT_FOUND] = S_FAILED_NOT_FOUND,
    };
    return status == DEC_UNTRUSTED ? S(S_UNTRUSTED) : status == DEC_RECONNECTING ? S(S_RECONNECTING)
        : status == DEC_FAILED ? S(failed[why]) : S(S_CONNECTING);
}

/* the stream stats, when they're turned on, as a small label with its bottom-left corner at (x, bottom) */
static void draw_stats(const Meter *m, float x, float bottom) {
    char line[96];
    if (!setting_stats || !m) return;
    meter_describe(m, line, sizeof line);
    if (!*line) return;
    const Tex *t = text(FONT_SMALL, line, 0);
    float y = bottom - t->h - 8;
    fill(x, y, t->w + 24.f, t->h + 8.f, 8, rgba(0, 0, 0, 0.6f));
    draw_tex(t, x + 12, y + 4, (float)t->w, (float)t->h, TEXT);
}

/* ---------- the grid ---------- */

static void draw_tile(const Camera *c, int id, int per, float x, float y, float w, float h) {
    int f = item(id, x, y, w, h);
    fill(x, y, w, h, 12, SURFACE);
    Decoder *d = tile_decoder(c, per);
    const Planes *p = decoder_frame(d);
    if (p) planes_draw(p, x, y, w, h, c->rotation, c->mirrored);
    else {
        const Tex *t = text(FONT_SMALL, status_text(decoder_status(d), decoder_why(d)), (int)w - 40);
        draw_tex(t, x + (w - t->w) / 2, y + (h - t->h) / 2, (float)t->w, (float)t->h, DIM);
    }
    float label_h = per >= 9 ? 44 : 56;
    fill(x, y + h - label_h, w, label_h, 0, rgba(0, 0, 0, 0.55f));
    const Tex *t = text(per >= 9 ? FONT_SMALL : FONT_BODY, c->name, (int)w - 36);
    draw_tex(t, x + 18, y + h - label_h + (label_h - t->h) / 2, (float)t->w, (float)t->h, TEXT);
    if (p && decoder_status(d) == DEC_RECONNECTING) {
        const Tex *r = text(FONT_SMALL, S(S_RECONNECTING), 0);
        fill(x + 12, y + 12, r->w + 24.f, r->h + 8.f, (r->h + 8.f) / 2, rgba(0, 0, 0, 0.6f));
        draw_tex(r, x + 24, y + 16, (float)r->w, (float)r->h, TEXT);
    }
    if (p) draw_stats(decoder_meter(d), x + 12, y + h - label_h - 12);
    if (f) stroke(x - 6, y - 6, w + 12, h + 12, 18, 5, ACCENT);
}

static void draw_grid(void) {
    float tx = 60;
    tx += text_draw(FONT_TITLE, S(S_APP), 60, 34, 0, TEXT) + 48;
    if (ngroups) {
        for (int g = -1; g < ngroups; g++) {
            const char *label = g < 0 ? S(S_ALL) : groups[g];
            const Tex *t = text(FONT_SMALL, label, 300);
            float w = t->w + 44.f, h = 52;
            int selected = g < 0 ? !setting_group[0] : !strcmp(setting_group, groups[g]);
            int f = item(ID_CHIP + g + 1, tx, 38, w, h);
            fill(tx, 38, w, h, h / 2, selected ? ACCENT : SURFACE);
            draw_tex(t, tx + 22, 38 + (h - t->h) / 2, (float)t->w, (float)t->h, selected ? rgba(0, 0, 0, 0.9f) : TEXT);
            if (f) stroke(tx - 5, 33, w + 10, h + 10, (h + 10) / 2, 4, selected ? TEXT : ACCENT);
            tx += w + 14;
        }
    }
    const Tex *st = text(FONT_SMALL, S(S_SYNC), 0);
    float sw = st->w + 48.f;
    int sf = item(ID_SYNC, 1860 - sw, 38, sw, 52);
    fill(1860 - sw, 38, sw, 52, 26, sf ? ACCENT : SURFACE);
    draw_tex(st, 1860 - sw + 24, 38 + (52 - st->h) / 2, (float)st->w, (float)st->h, sf ? rgba(0, 0, 0, 0.9f) : TEXT);

    int n;
    store_cameras(&n);
    if (!n) {
        float y = 380;
        const Tex *t = text(FONT_TITLE, S(S_EMPTY_TITLE), 0);
        draw_tex(t, (W - t->w) / 2, y, (float)t->w, (float)t->h, TEXT);
        y += 90;
        y += wrap(FONT_BODY, S(S_EMPTY_BODY), W / 2, y, 1100, 46, DIM, 1) + 50;
        button(ID_PAIR, S(S_PAIR), (W - 560) / 2, y, 560, 76);
        return;
    }

    int per = per_page(), cols = (int)lroundf(sqrtf((float)per)), np = pages();
    if (page >= np) page = np - 1;
    if (page < 0) page = 0;
    float left = 60, top = 128, right = 1860, bottom = 1000, gap = per >= 9 ? 18 : 24;
    float cw = (right - left - gap * (cols - 1)) / cols, ch = (bottom - top - gap * (cols - 1)) / cols;
    float tw = fminf(cw, ch * 16 / 9), th = tw * 9 / 16;
    for (int k = 0; k < per; k++) {
        int i = page * per + k;
        if (i >= nvisible) break;
        int r = k / cols, cl = k % cols;
        float x = left + cl * (cw + gap) + (cw - tw) / 2, y = top + r * (ch + gap) + (ch - th) / 2;
        draw_tile(visible[i], ID_TILE + i, per, x, y, tw, th);
    }
    text_draw(FONT_SMALL, S(S_GRID_HINT), 60, 1022, 1200, DIM);
    if (np > 1) {
        char buf[64];
        snprintf(buf, sizeof buf, S(S_PAGE), page + 1, np);
        const Tex *t = text(FONT_SMALL, buf, 0);
        draw_tex(t, 1860 - t->w, 1022, (float)t->w, (float)t->h, DIM);
    }
}

static void turn_page(int delta) {
    int np = pages(), per = per_page();
    int to = page + delta;
    if (to < 0 || to >= np) return;
    page = to;
    int first = page * per, last = first + per - 1;
    if (last >= nvisible) last = nvisible - 1;
    focus = ID_TILE + (delta > 0 ? first : last);
}

/* ---------- full screen ---------- */

static char viewer_id[64];
static Decoder *viewer_dec;
static int viewer_hw;
static double overlay_until;
/* how long the TV's decoder may take to show a picture before the CPU takes over */
#define HW_START_MS 15000

/* Digital zoom: zoom times larger about the screen's centre, then moved by (zoom_x, zoom_y). The
 * TV's decoder can't zoom, so the CPU decodes the same stream as well and draws the picture over
 * it, from the stream's next keyframe, while the sound carries on. */
#define ZOOM_MAX 8.0f
#define ZOOM_STEP 1.25f
#define ZOOM_PAN (H / 4)
static float zoom = 1, zoom_x, zoom_y, pointer_x = W / 2, pointer_y = H / 2;
static Decoder *zoom_dec;
static int zoom_shown;

static float clamped(float v, float low, float high) { return v < low ? low : v > high ? high : v; }

/* zoomed by factor about (fx, fy), then moved by (px, py); the picture never leaves the screen uncovered */
static void zoom_by(float factor, float fx, float fy, float px, float py) {
    float z = clamped(zoom * factor, 1, ZOOM_MAX), k = z / zoom;
    float mx = (z - 1) * W / 2, my = (z - 1) * H / 2;
    float cx = fx - W / 2, cy = fy - H / 2;
    zoom_x = clamped(cx - (cx - zoom_x) * k + px, -mx, mx);
    zoom_y = clamped(cy - (cy - zoom_y) * k + py, -my, my);
    zoom = z;
}

static void zoom_reset(void) {
    zoom = 1;
    zoom_x = zoom_y = 0;
}

static void zoom_decoder_close(void) {
    player_tap(NULL);
    decoder_close(zoom_dec);
    zoom_dec = NULL;
    zoom_shown = 0;
}

/* Holding OK on the picture of a camera that can turn: let go without moving and that spot becomes
 * the middle, or drag and the camera follows as if the picture were being dragged. Turns go to the
 * service one at a time, and what's dragged meanwhile adds up for the next. */
#define HOLD_MS 500
#define HOLD_SLOP 30
#define TURN_LEAST 0.004f
#define TURN_FAILED_MS 3000
static double press_at, turn_failed_until;
static float press_x, press_y, drag_x, drag_y, owed_x, owed_y;
static int holding, dragging, turning;

static void on_turned(cJSON *reply, void *ctx) {
    (void)ctx;
    turning = 0;
    if (!reply) {
        owed_x = owed_y = 0;
        turn_failed_until = now_ms() + TURN_FAILED_MS;
    }
}

static void hold_reset(void) {
    press_at = 0;
    holding = dragging = 0;
    owed_x = owed_y = 0;
}

/* each frame: the press becoming a hold, and turns owed going out */
static void hold_tick(const Camera *c) {
    if (press_at && now_ms() - press_at >= HOLD_MS) {
        press_at = 0;
        holding = 1;
        drag_x = pointer_x;
        drag_y = pointer_y;
    }
    if (turning || (fabsf(owed_x) < TURN_LEAST && fabsf(owed_y) < TURN_LEAST)) return;
    turning = 1;
    store_turn(c->id, owed_x, owed_y, on_turned);
    owed_x = owed_y = 0;
}

static void viewer_stop(void) {
    if (viewer_hw || viewer_dec) logf_("viewer stop");
    hold_reset();
    zoom_decoder_close();
    player_close();
    viewer_hw = 0;
    decoder_close(viewer_dec);
    viewer_dec = NULL;
    zoom_reset();
}

static void viewer_start(const Camera *c) {
    viewer_stop();
    scpy(viewer_id, sizeof viewer_id, c->id);
    viewer_hw = player_open(c);
    logf_("viewer %s on %s", c->name, viewer_hw ? "the TV's decoder" : "the CPU");
    if (!viewer_hw) viewer_dec = decoder_open(c, 0, 1920, 4);
    overlay_until = now_ms() + 4000;
}

static int viewer_index(void) {
    for (int i = 0; i < nvisible; i++) if (!strcmp(visible[i]->id, viewer_id)) return i;
    return -1;
}

static void draw_viewer(void) {
    int i = viewer_index();
    if (i < 0) { viewer_stop(); screen = SCR_GRID; return; } /* the camera went away */
    const Camera *c = visible[i];
    if (viewer_hw && player_stuck(HW_START_MS)) {
        /* connected and never got going; a camera that's away keeps being tried here */
        logf_("%s: the TV's decoder showed nothing in %d s", c->name, HW_START_MS / 1000);
        player_abandon();
        viewer_hw = 0;
        viewer_dec = decoder_open(c, 0, 1920, 4);
    }
    if (viewer_hw && player_status() == DEC_FAILED) {
        /* the hardware refused this stream: the CPU decodes it */
        logf_("%s: decoding on the CPU", c->name);
        player_close();
        viewer_hw = 0;
        viewer_dec = decoder_open(c, 0, 1920, 4);
    }
    if (viewer_hw && zoom > 1 && !zoom_dec) {
        logf_("%s: zoomed, decoding on the CPU too", c->name);
        zoom_dec = decoder_fed(1920, 4);
        player_tap(zoom_dec);
    }
    if (zoom_dec && (!viewer_hw || zoom == 1)) zoom_decoder_close();
    Decoder *cpu = viewer_hw ? zoom_dec : viewer_dec;
    int status = viewer_hw ? player_status() : decoder_status(viewer_dec);
    int why = decoder_why(viewer_dec);
    /* the hardware player keeps trying a camera it can't connect to, which is a failure worth explaining too */
    if (viewer_hw && player_failing(&why)) status = DEC_FAILED;
    zoom_shown = 0;
    if (cpu) {
        const Planes *p = decoder_frame(cpu);
        if (p) {
            float w = W * zoom, h = H * zoom;
            planes_draw(p, (W - w) / 2 + zoom_x, (H - h) / 2 + zoom_y, w, h, c->rotation, c->mirrored);
            zoom_shown = viewer_hw;
        } else if (!viewer_hw) {
            status = status == DEC_PLAYING ? DEC_CONNECTING : status;
        }
    }
    if (status != DEC_PLAYING) {
        const Tex *t = text(FONT_BODY, status_text(status, why), (int)(W * 2 / 3));
        fill((W - t->w) / 2 - 30, (H - t->h) / 2 - 16, t->w + 60.f, t->h + 32.f, 24, rgba(0, 0, 0, 0.6f));
        draw_tex(t, (W - t->w) / 2, (H - t->h) / 2, (float)t->w, (float)t->h, TEXT);
    }
    if (status == DEC_PLAYING) draw_stats(viewer_hw ? player_meter() : decoder_meter(viewer_dec), 60, H - 90 - 12);
    hold_tick(c);
    if (holding) {
        fill(press_x - 28, press_y - 28, 56, 56, 28, rgba(1, 1, 1, 0.25f));
        fill(press_x - 6, press_y - 6, 12, 12, 6, TEXT);
    }
    if (now_ms() < turn_failed_until) {
        const Tex *t = text(FONT_BODY, S(S_TURN_FAILED), 0);
        fill((W - t->w) / 2 - 30, H - 190, t->w + 60.f, t->h + 32.f, 24, rgba(0, 0, 0, 0.6f));
        draw_tex(t, (W - t->w) / 2, H - 174, (float)t->w, (float)t->h, TEXT);
    }
    if (now_ms() < overlay_until) {
        fill(0, 0, W, 120, 0, rgba(0, 0, 0, 0.5f));
        text_draw(FONT_TITLE, c->name, 60, 34, 1800, TEXT);
        fill(0, H - 90, W, 90, 0, rgba(0, 0, 0, 0.5f));
        text_draw(FONT_SMALL, S(zoom > 1 ? S_ZOOM_HINT : c->ptz ? S_VIEWER_HINT_PTZ : S_VIEWER_HINT), 60, H - 62, 1800, DIM);
    }
}

/* ---------- Sync & settings ---------- */

static const char *layout_name(void) {
    switch (setting_layout) {
    case LAYOUT_1: return "1";
    case LAYOUT_4: return "2 \xc3\x97 2";
    case LAYOUT_9: return "3 \xc3\x97 3";
    case LAYOUT_16: return "4 \xc3\x97 4";
    default: return S(S_LAYOUT_AUTO);
    }
}

static void draw_sync(void) {
    const SyncState *s = store_sync();
    text_draw(FONT_TITLE, S(S_SYNC_TITLE), 160, 120, 0, TEXT);
    text_draw(FONT_BODY, s->name, 160, 200, 1600, DIM);
    char buf[512];
    if (!s->paired) scpy(buf, sizeof buf, S(S_NOT_PAIRED));
    else if (!s->nconnected) scpy(buf, sizeof buf, S(S_PAIRED_NOBODY));
    else {
        char names[400] = "";
        for (int i = 0; i < s->nconnected; i++) {
            size_t l = strlen(names);
            snprintf(names + l, sizeof names - l, "%s%s", i ? ", " : "", s->connected[i]);
        }
        snprintf(buf, sizeof buf, S(S_PAIRED_WITH), names);
    }
    float y = 290 + wrap(FONT_BODY, buf, 160, 290, 1600, 46, TEXT, 0) + 50;
    button(ID_PAIR, S(S_PAIR), 160, y, 640, 76);
    y += 100;
    snprintf(buf, sizeof buf, S(S_LAYOUT), layout_name());
    button(ID_LAYOUT, buf, 160, y, 640, 76);
    y += 100;
    snprintf(buf, sizeof buf, S(S_STATS), setting_stats ? S(S_ON) : S(S_OFF));
    button(ID_STATS, buf, 160, y, 640, 76);
    y += 100;
    int n;
    store_cameras(&n);
    if (n) { button(ID_REMOVE, S(S_REMOVE), 160, y, 640, 76); y += 100; }
    if (s->paired) button(ID_LEAVE, S(S_STOP_SYNC), 160, y, 640, 76);
}

static int pair_saw_code;
static double pair_done_at;

static void draw_pair(void) {
    const SyncState *s = store_sync();
    text_draw(FONT_TITLE, S(S_PAIR_TITLE), 160, 120, 0, TEXT);
    char buf[512];
    snprintf(buf, sizeof buf, S(S_PAIR_BODY), s->name);
    float y = 230 + wrap(FONT_BODY, buf, 160, 230, 1600, 46, DIM, 0) + 60;
    if (s->code[0]) {
        pair_saw_code = 1;
        /* in two groups of four, spaced out, to read across the room */
        char spaced[64] = "";
        for (size_t i = 0; s->code[i] && i < 8; i++) {
            size_t l = strlen(spaced);
            snprintf(spaced + l, sizeof spaced - l, "%s%c", i == 0 ? "" : i == 4 ? "   " : " ", s->code[i]);
        }
        const Tex *t = text(FONT_HUGE, spaced, 0);
        fill(160, y, t->w + 120.f, t->h + 80.f, 24, SURFACE);
        draw_tex(t, 220, y + 40, (float)t->w, (float)t->h, ACCENT);
    } else if (pair_saw_code && s->paired) {
        /* the other device took the code: paired */
        if (!pair_done_at) pair_done_at = now_ms();
        text_draw(FONT_TITLE, S(S_DONE), 160, y, 0, ACCENT);
        if (now_ms() - pair_done_at > 2000) { screen = SCR_GRID; focus = -1; }
    } else {
        text_draw(FONT_BODY, S(S_STARTING), 160, y, 0, DIM);
    }
}

static void draw_leave(void) {
    float y = 360;
    const Tex *t = text(FONT_TITLE, S(S_STOP_SYNC_Q), 0);
    draw_tex(t, (W - t->w) / 2, y, (float)t->w, (float)t->h, TEXT);
    y += 90;
    y += wrap(FONT_BODY, S(S_STOP_SYNC_BODY), W / 2, y, 1100, 46, DIM, 1) + 50;
    button(ID_CANCEL, S(S_CANCEL), W / 2 - 460, y, 440, 76);
    button(ID_CONFIRM, S(S_STOP_SYNC), W / 2 + 20, y, 440, 76);
}

/* ---------- removing a camera ---------- */

#define ROWS 8
static char remove_id[64];
static int remove_first;

/* the host in url, without the sign-in, to tell two cameras of the same name apart */
static void url_host(const char *url, char *out, size_t n) {
    const char *p = strstr(url, "://");
    p = p ? p + 3 : url;
    const char *end = p + strcspn(p, "/?#"), *at = p;
    for (const char *q = p; q < end; q++) if (*q == '@') at = q + 1;
    snprintf(out, n, "%.*s", (int)(end - at), at);
}

/* every camera, ROWS at a time; the rows out of view still take focus, so the arrows scroll */
static void draw_remove(void) {
    text_draw(FONT_TITLE, S(S_REMOVE), 160, 120, 0, TEXT);
    int n;
    const Camera *all = store_cameras(&n);
    if (!n) { go(SCR_SYNC, ID_PAIR); return; }
    int f = focus >= ID_ROW && focus < ID_ROW + n ? focus - ID_ROW : 0;
    if (f < remove_first) remove_first = f;
    if (f >= remove_first + ROWS) remove_first = f - ROWS + 1;
    if (remove_first > n - ROWS) remove_first = n - ROWS;
    if (remove_first < 0) remove_first = 0;
    char label[320], host[160];
    for (int i = 0; i < n; i++) {
        float y = 230 + (i - remove_first) * 92.f;
        /* off the screen, in order, where the pointer can't reach them */
        if (i < remove_first) { item(ID_ROW + i, 160, y - 2 * H, 1600, 76); continue; }
        if (i >= remove_first + ROWS) { item(ID_ROW + i, 160, y + 2 * H, 1600, 76); continue; }
        url_host(all[i].url, host, sizeof host);
        snprintf(label, sizeof label, "%s \xc2\xb7 %s", all[i].name, host);
        button(ID_ROW + i, label, 160, y, 1600, 76);
    }
}

static const Camera *remove_camera(int *index) {
    int n;
    const Camera *all = store_cameras(&n);
    for (int i = 0; i < n; i++) if (!strcmp(all[i].id, remove_id)) { if (index) *index = i; return &all[i]; }
    return NULL;
}

static void draw_remove_q(void) {
    const Camera *c = remove_camera(NULL);
    if (!c) { go(SCR_REMOVE, -1); return; } /* it went away meanwhile */
    char buf[256];
    snprintf(buf, sizeof buf, S(S_REMOVE_Q), c->name);
    float y = 360;
    y += wrap(FONT_TITLE, buf, W / 2, y, 1600, 90, TEXT, 1) + 10;
    y += wrap(FONT_BODY, S(S_REMOVE_BODY), W / 2, y, 1100, 46, DIM, 1) + 50;
    button(ID_REMOVE_NO, S(S_CANCEL), W / 2 - 460, y, 440, 76);
    button(ID_REMOVE_YES, S(S_REMOVE_YES), W / 2 + 20, y, 440, 76);
}

/* ---------- actions ---------- */

static void go(int to, int focus_id) {
    if (screen == SCR_PAIR && to != SCR_PAIR) store_wait(0);
    if (screen == SCR_VIEWER && to != SCR_VIEWER) viewer_stop();
    screen = to;
    focus = focus_id;
    if (to == SCR_PAIR) { pair_saw_code = 0; pair_done_at = 0; store_wait(1); }
}

static void activate(int id) {
    if (id >= ID_ROW) {
        int n;
        const Camera *all = store_cameras(&n);
        if (id - ID_ROW < n) { scpy(remove_id, sizeof remove_id, all[id - ID_ROW].id); go(SCR_REMOVE_Q, ID_REMOVE_NO); }
    } else if (id >= ID_TILE) {
        int i = id - ID_TILE;
        if (i < nvisible) { go(SCR_VIEWER, -1); viewer_start(visible[i]); }
    } else if (id >= ID_CHIP) {
        int g = id - ID_CHIP - 1;
        scpy(setting_group, sizeof setting_group, g < 0 ? "" : groups[g]);
        settings_save();
        page = 0;
    } else switch (id) {
    case ID_SYNC: go(SCR_SYNC, ID_PAIR); break;
    case ID_PAIR: go(SCR_PAIR, -1); break;
    case ID_LAYOUT:
        setting_layout = (setting_layout + 1) % NLAYOUTS;
        settings_save();
        page = 0;
        break;
    case ID_STATS:
        setting_stats = !setting_stats;
        settings_save();
        break;
    case ID_LEAVE: go(SCR_LEAVE, ID_CANCEL); break;
    case ID_CONFIRM: store_leave(); go(SCR_SYNC, ID_PAIR); break;
    case ID_CANCEL: go(SCR_SYNC, ID_LEAVE); break;
    case ID_REMOVE: remove_first = 0; go(SCR_REMOVE, ID_ROW); break;
    case ID_REMOVE_YES: {
        int i = 0;
        if (remove_camera(&i)) { logf_("removing a camera"); store_remove(remove_id); }
        go(SCR_REMOVE, ID_ROW + i);
        break;
    }
    case ID_REMOVE_NO: {
        int i = 0;
        remove_camera(&i);
        go(SCR_REMOVE, ID_ROW + i);
        break;
    }
    }
}

static void viewer_step(int delta) {
    int i = viewer_index();
    if (i < 0 || nvisible < 2) return;
    i = (i + delta + nvisible) % nvisible;
    viewer_start(visible[i]);
}

/* returns 0 when Back leaves the app */
int ui_key(int key) {
    if (screen == SCR_VIEWER) {
        overlay_until = now_ms() + 4000;
        /* zoomed in, the arrows move about the picture and Back zooms out first */
        if (zoom > 1) {
            switch (key) {
            case K_LEFT: zoom_by(1, W / 2, H / 2, ZOOM_PAN, 0); return 1;
            case K_RIGHT: zoom_by(1, W / 2, H / 2, -ZOOM_PAN, 0); return 1;
            case K_UP: zoom_by(1, W / 2, H / 2, 0, ZOOM_PAN); return 1;
            case K_DOWN: zoom_by(1, W / 2, H / 2, 0, -ZOOM_PAN); return 1;
            case K_BACK: zoom_reset(); return 1;
            }
        }
        switch (key) {
        case K_LEFT: case K_PAGE_DOWN: viewer_step(-1); break;
        case K_RIGHT: case K_PAGE_UP: viewer_step(1); break;
        case K_BACK: {
            int i = viewer_index();
            go(SCR_GRID, i >= 0 ? ID_TILE + i : -1);
            if (i >= 0) page = i / per_page();
            break;
        }
        }
        return 1;
    }
    switch (key) {
    case K_LEFT: case K_RIGHT:
        if (!move_focus(key == K_LEFT ? -1 : 1, 0) && screen == SCR_GRID && focus >= ID_TILE) turn_page(key == K_LEFT ? -1 : 1);
        break;
    case K_UP: move_focus(0, -1); break;
    case K_DOWN: move_focus(0, 1); break;
    case K_PAGE_UP: if (screen == SCR_GRID) turn_page(-1); break;
    case K_PAGE_DOWN: if (screen == SCR_GRID) turn_page(1); break;
    case K_OK: if (focus >= 0) activate(focus); break;
    case K_BACK:
        if (screen == SCR_GRID) return 0;
        if (screen == SCR_LEAVE) go(SCR_SYNC, ID_LEAVE);
        else if (screen == SCR_REMOVE_Q) activate(ID_REMOVE_NO);
        else if (screen == SCR_REMOVE) go(SCR_SYNC, ID_REMOVE);
        else if (screen == SCR_PAIR) go(SCR_SYNC, ID_PAIR);
        else go(SCR_GRID, ID_SYNC);
        break;
    default:
        if (screen == SCR_GRID && key >= K_DIGIT0 && key <= K_DIGIT0 + 4) {
            /* 0 automatic, 1 one camera, 2 2×2, 3 3×3, 4 4×4 */
            setting_layout = key - K_DIGIT0;
            settings_save();
            page = 0;
        }
    }
    return 1;
}

/* the Magic Remote's OK going down; ui_pointer gets it coming up */
void ui_press(float x, float y) {
    int i = viewer_index();
    if (screen != SCR_VIEWER || zoom > 1 || i < 0 || !visible[i]->ptz) return;
    press_at = now_ms();
    press_x = pointer_x = x;
    press_y = pointer_y = y;
}

void ui_pointer(float x, float y, int click) {
    pointer_x = x;
    pointer_y = y;
    press_at = click ? 0 : press_at;
    if (holding) {
        dragging = dragging || fabsf(x - press_x) > HOLD_SLOP || fabsf(y - press_y) > HOLD_SLOP;
        if (dragging) {
            owed_x += (x - drag_x) / W;
            owed_y += (y - drag_y) / H;
            drag_x = x;
            drag_y = y;
        }
        if (click) {
            if (!dragging) {
                owed_x = (W / 2 - press_x) / W;
                owed_y = (H / 2 - press_y) / H;
            }
            holding = dragging = 0;
        }
        return;
    }
    for (int i = nshown - 1; i >= 0; i--) {
        const Item *c = &shown[i];
        if (x >= c->x && x <= c->x + c->w && y >= c->y && y <= c->y + c->h) {
            focus = c->id;
            if (click) activate(c->id);
            return;
        }
    }
    if (click && screen == SCR_VIEWER) overlay_until = now_ms() + 4000;
}

/* the Magic Remote's wheel: away from you zooms in on what the pointer is at */
void ui_wheel(int notches) {
    if (screen != SCR_VIEWER) return;
    overlay_until = now_ms() + 4000;
    zoom_by(powf(ZOOM_STEP, (float)notches), pointer_x, pointer_y, 0, 0);
}

static char open_asked[128];

void ui_open_camera(const char *name) { scpy(open_asked, sizeof open_asked, name); }

/* the camera asked for at launch, once sync has brought it */
static void open_when_known(void) {
    if (!open_asked[0]) return;
    for (int i = 0; i < nvisible; i++) {
        if (strcmp(visible[i]->name, open_asked) && strcmp(visible[i]->id, open_asked)) continue;
        open_asked[0] = 0;
        go(SCR_VIEWER, -1);
        viewer_start(visible[i]);
        return;
    }
}

int ui_transparent(void) { return screen == SCR_VIEWER && viewer_hw && !zoom_shown && player_status() == DEC_PLAYING; }

/* the app went to the background or the TV to standby: every stream stops, and starts again when it's back */
void ui_pause(void) {
    for (int i = 0; i < 16; i++) decoder_stop(slots[i].d);
    for (int i = 0; i < 16; i++) { decoder_close(slots[i].d); slots[i].d = NULL; slots[i].used = 0; }
    if (screen == SCR_VIEWER) {
        int i = viewer_index();
        viewer_stop();
        if (i >= 0) { screen = SCR_GRID; focus = ID_TILE + i; }
    }
    if (screen == SCR_PAIR) go(SCR_SYNC, ID_PAIR);
}

void ui_draw(void) {
    open_when_known();
    collect();
    nitems = 0;
    switch (screen) {
    case SCR_GRID: draw_grid(); break;
    case SCR_VIEWER: draw_viewer(); break;
    case SCR_SYNC: draw_sync(); break;
    case SCR_PAIR: draw_pair(); break;
    case SCR_LEAVE: draw_leave(); break;
    case SCR_REMOVE: draw_remove(); break;
    case SCR_REMOVE_Q: draw_remove_q(); break;
    }
    sweep_slots();
    memcpy(shown, items, sizeof(Item) * (size_t)nitems);
    nshown = nitems;
    /* focus on something that's there: the first tile, else the main button, else the first item */
    int present = 0;
    for (int i = 0; i < nshown; i++) if (shown[i].id == focus) present = 1;
    if (!present && nshown) {
        focus = shown[0].id;
        for (int i = 0; i < nshown; i++) if (shown[i].id == ID_PAIR) focus = ID_PAIR;
        for (int i = 0; i < nshown; i++) if (shown[i].id >= ID_TILE) { focus = shown[i].id; break; }
    }
}
