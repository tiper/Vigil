/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
#include "vigil.h"
#include <stdarg.h>
#include <stdio.h>
#include <time.h>

/* The log lives in /tmp, which is RAM: it starts over past LOG_MAX. */
#define LOG_PATH "/tmp/vigil.log"
#define LOG_MAX (512 * 1024)

static Uint64 t0;
static SDL_mutex *lock;

double now_ms(void) {
    return (double)(SDL_GetPerformanceCounter() - t0) * 1000.0 / (double)SDL_GetPerformanceFrequency();
}

void log_init(void) {
    t0 = SDL_GetPerformanceCounter();
    lock = SDL_CreateMutex();
    if (!freopen(LOG_PATH, "w", stderr)) { /* no log is no reason not to run */ }
}

void logf_(const char *fmt, ...) {
    if (lock) SDL_LockMutex(lock);
    if (ftell(stderr) > LOG_MAX && freopen(LOG_PATH, "w", stderr)) fprintf(stderr, "(log restarted)\n");
    va_list ap;
    va_start(ap, fmt);
    fprintf(stderr, "[%9.1f] ", t0 ? now_ms() : 0.0);
    vfprintf(stderr, fmt, ap);
    fputc('\n', stderr);
    fflush(stderr);
    va_end(ap);
    if (lock) SDL_UnlockMutex(lock);
}

void scpy(char *d, size_t n, const char *s) { snprintf(d, n, "%s", s ? s : ""); }

int retry_wait_ms(int failures, int refused) {
    return refused ? REFUSED_WAIT_MS : failures <= 1 ? 1000 : failures == 2 ? 2000 : failures == 3 ? 4000 : 5000;
}

void nap(const volatile int *watched, int value, int ms) {
    for (int t = 0; t < ms && *watched == value; t += 50) SDL_Delay(50);
}
