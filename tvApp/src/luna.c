/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* Luna calls, answered on the main thread through glib's default context, polled each frame. */
#include "vigil.h"
#include <glib.h>
#include <luna-service2/lunaservice.h>
#include <stdlib.h>
#include <string.h>

static LSHandle *ls;

typedef struct { json_cb cb; void *ctx; int sub; char uri[160]; } Call;

void luna_init(void) {
    LSError e;
    LSErrorInit(&e);
    /* webOS gives the app's own name to this process before main() runs, so this usually falls back to
     * an anonymous client, which the service can't tell from any other: store.c's caller key does that */
    if (!LSRegister(APP_ID, &ls, &e)) {
        logf_("LSRegister(%s): %s; registering anonymously", APP_ID, e.message);
        LSErrorFree(&e);
        LSErrorInit(&e);
        if (!LSRegister(NULL, &ls, &e)) { logf_("LSRegister: %s", e.message); LSErrorFree(&e); ls = NULL; return; }
    }
    if (!LSGmainContextAttach(ls, g_main_context_default(), &e)) { logf_("LSGmainContextAttach: %s", e.message); LSErrorFree(&e); }
}

static bool on_reply(LSHandle *h, LSMessage *msg, void *data) {
    (void)h;
    Call *c = data;
    const char *raw = LSMessageGetPayload(msg);
    cJSON *root = cJSON_Parse(raw ? raw : "");
    cJSON *rv = cJSON_GetObjectItem(root, "returnValue");
    int ok = root && (!rv || cJSON_IsTrue(rv));
    if (!ok) logf_("luna %s -> %.300s", c->uri, raw ? raw : "");
    if (c->sub && !ok) {
        /* the subscription is over: its owner decides whether to subscribe again */
        if (c->cb) c->cb(NULL, c->ctx);
        cJSON_Delete(root);
        free(c);
        return true;
    }
    if (c->cb) c->cb(ok ? root : NULL, c->ctx);
    cJSON_Delete(root);
    if (!c->sub) free(c);
    return true;
}

static void start(const char *uri, const char *payload, json_cb cb, void *ctx, int sub) {
    Call *c = calloc(1, sizeof *c);
    c->cb = cb; c->ctx = ctx; c->sub = sub;
    scpy(c->uri, sizeof c->uri, uri);
    LSError e;
    LSErrorInit(&e);
    int ok = ls && (sub ? LSCall(ls, uri, payload, on_reply, c, NULL, &e) : LSCallOneReply(ls, uri, payload, on_reply, c, NULL, &e));
    if (!ok) {
        logf_("luna %s: %s", uri, ls ? e.message : "not registered");
        if (ls) LSErrorFree(&e);
        if (cb) cb(NULL, ctx);
        free(c);
    }
}

void luna_call(const char *uri, const char *payload, json_cb cb, void *ctx) { start(uri, payload, cb, ctx, 0); }
void luna_subscribe(const char *uri, const char *payload, json_cb cb, void *ctx) { start(uri, payload, cb, ctx, 1); }

void luna_poll(void) {
    for (int k = 0; k < 16 && g_main_context_iteration(NULL, FALSE); k++) {}
}
