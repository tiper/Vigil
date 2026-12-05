/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* Vigil for LG webOS TVs: one window drawn straight on the GPU with SDL2 and OpenGL ES 2, live
 * camera grids decoded by FFmpeg on the CPU, a camera full screen on the TV's own decoder, and
 * the cameras themselves synced from Vigil on other devices through the app's service. */
#include "vigil.h"
#include <libavformat/avformat.h>
#include <string.h>

int ui_key(int key);
void ui_pointer(float x, float y, int click);
void ui_press(float x, float y);
void ui_wheel(int notches);
void ui_draw(void);
int ui_transparent(void);
void ui_pause(void);
void ui_open_camera(const char *name);
#define LOCALE_WAIT_MS 500
enum { K_LEFT, K_RIGHT, K_UP, K_DOWN, K_OK, K_BACK, K_PAGE_UP, K_PAGE_DOWN, K_DIGIT0 };

/* Whether the TV has said which language it's in. */
static int locale_known;

static void on_locale(cJSON *r, void *ctx) {
    (void)ctx;
    locale_known = 1;
    cJSON *ui = cJSON_GetObjectItem(cJSON_GetObjectItem(cJSON_GetObjectItem(r, "settings"), "localeInfo"), "locales");
    ui = cJSON_GetObjectItem(ui, "UI");
    if (cJSON_IsString(ui)) { strings_set_language(ui->valuestring); logf_("language %s", ui->valuestring); }
}

static int is_back(const SDL_Event *ev) {
    /* the remote's Back arrives from LG's SDL as scancode 482 with no keysym */
    return ev->key.keysym.sym == SDLK_ESCAPE || ev->key.keysym.scancode == SDL_SCANCODE_AC_BACK || ev->key.keysym.scancode == 482;
}

static int key_of(const SDL_Event *ev) {
    SDL_Keycode k = ev->key.keysym.sym;
    if (is_back(ev)) return K_BACK;
    switch (k) {
    case SDLK_LEFT: return K_LEFT;
    case SDLK_RIGHT: return K_RIGHT;
    case SDLK_UP: return K_UP;
    case SDLK_DOWN: return K_DOWN;
    case SDLK_RETURN: case SDLK_KP_ENTER: return K_OK;
    case SDLK_PAGEUP: return K_PAGE_UP;
    case SDLK_PAGEDOWN: return K_PAGE_DOWN;
    }
    if (k >= SDLK_0 && k <= SDLK_9) return K_DIGIT0 + (k - SDLK_0);
    if (k >= SDLK_KP_1 && k <= SDLK_KP_9) return K_DIGIT0 + 1 + (k - SDLK_KP_1);
    if (k == SDLK_KP_0) return K_DIGIT0;
    logf_("key sym=%d scan=%d", k, ev->key.keysym.scancode);
    return -1;
}

int main(int argc, char **argv) {
    log_init();
    logf_("start");
    /* webOS passes the launch as JSON, its parameters inside: {"camera": name or id} opens it full screen */
    if (argc > 1) {
        cJSON *params = cJSON_Parse(argv[1]);
        const cJSON *camera = cJSON_GetObjectItem(cJSON_GetObjectItem(params, "parameters"), "camera");
        if (cJSON_IsString(camera) && *camera->valuestring) ui_open_camera(camera->valuestring);
        cJSON_Delete(params);
    }
    avformat_network_init();
    /* its warnings come many times a second from a poor stream, and only logf_ keeps the log short */
    av_log_set_level(AV_LOG_ERROR);

    setenv("SDL_WEBOS_ACCESS_POLICY_KEYS_BACK", "true", 1);
    SDL_SetHint(SDL_HINT_VIDEO_ALLOW_SCREENSAVER, "0");
    if (SDL_Init(SDL_INIT_VIDEO) != 0) { logf_("SDL_Init: %s", SDL_GetError()); return 1; }
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 2);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 0);
    SDL_GL_SetAttribute(SDL_GL_RED_SIZE, 8); SDL_GL_SetAttribute(SDL_GL_GREEN_SIZE, 8);
    SDL_GL_SetAttribute(SDL_GL_BLUE_SIZE, 8); SDL_GL_SetAttribute(SDL_GL_ALPHA_SIZE, 8);
    SDL_Window *win = SDL_CreateWindow(APP_ID, 0, 0, (int)W, (int)H, SDL_WINDOW_OPENGL | SDL_WINDOW_SHOWN);
    if (!win) { logf_("SDL_CreateWindow: %s", SDL_GetError()); return 1; }
    SDL_GLContext gl = SDL_GL_CreateContext(win);
    if (!gl) { logf_("GL context: %s", SDL_GetError()); return 1; }
    SDL_GL_SetSwapInterval(1);
    int ww, wh;
    SDL_GetWindowSize(win, &ww, &wh);
    logf_("window %dx%d, GL %s / %s", ww, wh, glGetString(GL_VERSION), glGetString(GL_RENDERER));
    float sx = W / (float)ww, sy = H / (float)wh;
    gfx_init();
    text_init();

    /* first frame before anything else, so the window shows at once */
    gfx_begin(0);
    gfx_end();
    SDL_GL_SwapWindow(win);

    luna_init();
    luna_call("luna://com.webos.settingsservice/getSystemSettings", "{\"keys\":[\"localeInfo\"]}", on_locale, NULL);
    /* the answer takes a moment: nothing is written before it, or it would show in English first */
    for (double until = now_ms() + LOCALE_WAIT_MS; !locale_known && now_ms() < until; SDL_Delay(5)) luna_poll();
    store_init();

    int running = 1, on_screen = 1;
    double last_sweep = now_ms();
    while (running) {
        luna_poll();
        store_poll();
        SDL_Event ev;
        int have = on_screen ? SDL_PollEvent(&ev) : SDL_WaitEventTimeout(&ev, 100);
        while (have) {
            switch (ev.type) {
            case SDL_QUIT: running = 0; break;
            case SDL_KEYDOWN: {
                int k = key_of(&ev);
                if (k >= 0 && !ui_key(k)) running = 0;
                break;
            }
            case SDL_MOUSEMOTION: ui_pointer(ev.motion.x * sx, ev.motion.y * sy, 0); break;
            case SDL_MOUSEBUTTONDOWN: if (ev.button.button == SDL_BUTTON_LEFT) ui_press(ev.button.x * sx, ev.button.y * sy); break;
            case SDL_MOUSEBUTTONUP: if (ev.button.button == SDL_BUTTON_LEFT) ui_pointer(ev.button.x * sx, ev.button.y * sy, 1); break;
            case SDL_MOUSEWHEEL: ui_wheel(ev.wheel.y); break;
            case SDL_WINDOWEVENT:
                if (ev.window.event == SDL_WINDOWEVENT_HIDDEN || ev.window.event == SDL_WINDOWEVENT_MINIMIZED) {
                    if (on_screen) { logf_("hidden"); ui_pause(); }
                    on_screen = 0;
                }
                if (ev.window.event == SDL_WINDOWEVENT_SHOWN || ev.window.event == SDL_WINDOWEVENT_RESTORED || ev.window.event == SDL_WINDOWEVENT_EXPOSED) {
                    if (!on_screen) logf_("shown");
                    on_screen = 1;
                }
                break;
            }
            have = SDL_PollEvent(&ev);
        }
        if (!on_screen) continue;
        /* cameras move all the time, so every frame is drawn */
        gfx_begin(ui_transparent());
        ui_draw();
        gfx_end();
        SDL_GL_SwapWindow(win);
        if (now_ms() - last_sweep > 2000) { text_sweep(); last_sweep = now_ms(); }
    }
    logf_("exit");
    ui_pause();
    SDL_GL_DeleteContext(gl);
    SDL_DestroyWindow(win);
    player_settle();
    SDL_Quit();
    return 0;
}
