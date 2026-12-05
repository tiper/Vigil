/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 tiper */
/* This TV in sync. The service runs the sync engine, but Developer Mode lets it write only its own
 * install directory, which an update replaces, so the app keeps what lasts in its storage
 * directory (identity, group key, records, settings) and hands it to the service on start. The
 * service answers with its state whenever it changes: the cameras, and the records and key to
 * keep. */
#include "vigil.h"
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define STORAGE "/media/developer/apps/" APP_ID ".storage"
#define SERVICE "luna://" SERVICE_ID "/"
#define MAX_CAMERAS 128

static char dir[PATH_MAX] = STORAGE;
static char id[64], name[96] = "LG TV", group_key[96];
static char *records_json; /* the records as last received, kept as the service sent them */
static double saved_version = -1;

static SyncState sync_state;
static Camera cameras[MAX_CAMERAS];
static int ncameras;
static char *cameras_json; /* to tell a change from the same list sent again */
int cameras_version;

int setting_layout = LAYOUT_AUTO;
char setting_group[96];
int setting_stats;

/* ---------- files ---------- */

static char *read_file(const char *file) {
    char path[PATH_MAX + 64];
    snprintf(path, sizeof path, "%s/%s", dir, file);
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    char *s = n >= 0 ? malloc((size_t)n + 1) : NULL;
    if (s) { size_t got = fread(s, 1, (size_t)n, f); s[got] = 0; }
    fclose(f);
    return s;
}

/* written whole, then renamed over the old file, so a power cut never leaves half a file */
static void write_file(const char *file, const char *text) {
    char path[PATH_MAX + 64], tmp[PATH_MAX + 64];
    snprintf(path, sizeof path, "%s/%s", dir, file);
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) { logf_("write %s: %s", tmp, strerror(errno)); return; }
    size_t n = strlen(text);
    int ok = write(fd, text, n) == (ssize_t)n && fsync(fd) == 0;
    close(fd);
    if (!ok || rename(tmp, path) != 0) logf_("write %s: %s", path, strerror(errno));
}

static void remove_file(const char *file) {
    char path[PATH_MAX + 64];
    snprintf(path, sizeof path, "%s/%s", dir, file);
    unlink(path);
}

static void new_id(char *out, size_t n) {
    unsigned char b[16] = {0};
    int fd = open("/dev/urandom", O_RDONLY);
    if (fd < 0 || read(fd, b, sizeof b) != (ssize_t)sizeof b) {
        for (int i = 0; i < 16; i++) b[i] = (unsigned char)(rand() ^ (int)(now_ms() * 1000));
    }
    if (fd >= 0) close(fd);
    b[6] = (unsigned char)((b[6] & 0x0F) | 0x40);
    b[8] = (unsigned char)((b[8] & 0x3F) | 0x80);
    snprintf(out, n, "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
             b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7], b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]);
}

/* Proves calls to the service come from this app: the bus can't say so for an anonymous client, and
 * webOS has already given this process the app's own name. Kept where only this app can read it. */
static char caller_key[40];

static void load_caller_key(void) {
    char *s = read_file("caller.key");
    if (s) { s[strcspn(s, "\r\n ")] = 0; scpy(caller_key, sizeof caller_key, s); free(s); }
    if (strlen(caller_key) < 32) {
        new_id(caller_key, sizeof caller_key);
        write_file("caller.key", caller_key);
    }
}

/* a payload for the service's other methods, which only need the key */
static void call_service(const char *method, json_cb cb) {
    char uri[96], payload[96];
    snprintf(uri, sizeof uri, SERVICE "%s", method);
    snprintf(payload, sizeof payload, "{\"callerKey\":\"%s\"}", caller_key);
    luna_call(uri, payload, cb, NULL);
}

static void save_identity(void) {
    cJSON *o = cJSON_CreateObject();
    cJSON_AddStringToObject(o, "id", id);
    cJSON_AddStringToObject(o, "name", name);
    char *s = cJSON_PrintUnformatted(o);
    write_file("identity.json", s);
    free(s);
    cJSON_Delete(o);
}

void settings_save(void) {
    cJSON *o = cJSON_CreateObject();
    cJSON_AddNumberToObject(o, "layout", setting_layout);
    cJSON_AddStringToObject(o, "group", setting_group);
    cJSON_AddBoolToObject(o, "stats", setting_stats);
    char *s = cJSON_PrintUnformatted(o);
    write_file("settings.json", s);
    free(s);
    cJSON_Delete(o);
}

static const char *jstr(const cJSON *o, const char *k) {
    const cJSON *v = cJSON_GetObjectItemCaseSensitive(o, k);
    return cJSON_IsString(v) ? v->valuestring : "";
}

/* ---------- cameras ---------- */

/* userinfo for a URL: everything but unreserved characters percent-encoded */
static void url_encode(char *out, size_t n, const char *s) {
    size_t o = 0;
    for (; *s && o + 4 < n; s++) {
        unsigned char c = (unsigned char)*s;
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~') out[o++] = (char)c;
        else o += (size_t)snprintf(out + o, n - o, "%%%02X", c);
    }
    out[o] = 0;
}

static void with_credentials(char *out, size_t n, const char *url, const char *user, const char *pass) {
    const char *scheme = strstr(url, "://");
    const char *host = scheme ? scheme + 3 : NULL;
    const char *end = host ? host + strcspn(host, "/?#") : NULL;
    int has_userinfo = host && memchr(host, '@', (size_t)(end - host)) != NULL;
    if (!host || !*user || has_userinfo) { scpy(out, n, url); return; }
    char u[256], p[256];
    url_encode(u, sizeof u, user);
    url_encode(p, sizeof p, pass);
    snprintf(out, n, "%.*s%s:%s@%s", (int)(host - url), url, u, p, host);
}

static void parse_cameras(const cJSON *list) {
    char *json = cJSON_PrintUnformatted(list);
    if (json && cameras_json && !strcmp(json, cameras_json)) { free(json); return; }
    free(cameras_json);
    cameras_json = json;
    ncameras = 0;
    const cJSON *o;
    cJSON_ArrayForEach(o, list) {
        if (ncameras >= MAX_CAMERAS) break;
        Camera *c = &cameras[ncameras];
        memset(c, 0, sizeof *c);
        scpy(c->id, sizeof c->id, jstr(o, "id"));
        scpy(c->name, sizeof c->name, jstr(o, "name"));
        scpy(c->group, sizeof c->group, jstr(o, "group"));
        scpy(c->certificate, sizeof c->certificate, jstr(o, "certificate"));
        const char *proto = jstr(o, "protocol");
        c->protocol = !strcmp(proto, "mjpeg") ? PROTO_MJPEG : !strcmp(proto, "snapshot") ? PROTO_SNAPSHOT : PROTO_RTSP;
        with_credentials(c->url, sizeof c->url, jstr(o, "url"), jstr(o, "username"), jstr(o, "password"));
        /* the service fills in the brand's usual grid stream for cameras saved without one */
        if (*jstr(o, "previewUrl")) with_credentials(c->sub_url, sizeof c->sub_url, jstr(o, "previewUrl"), jstr(o, "username"), jstr(o, "password"));
        else scpy(c->sub_url, sizeof c->sub_url, c->url);
        const cJSON *ms = cJSON_GetObjectItem(o, "refreshIntervalMs");
        c->refresh_ms = cJSON_IsNumber(ms) && ms->valuedouble >= 100 ? (int)ms->valuedouble : 1000;
        const cJSON *orient = cJSON_GetObjectItem(o, "orientation");
        const cJSON *rot = cJSON_GetObjectItem(orient, "rotation");
        c->rotation = cJSON_IsNumber(rot) ? ((int)rot->valuedouble % 360 + 360) % 360 / 90 * 90 : 0;
        c->mirrored = cJSON_IsTrue(cJSON_GetObjectItem(orient, "mirrored"));
        c->ptz = cJSON_IsTrue(cJSON_GetObjectItem(cJSON_GetObjectItem(o, "onvif"), "supportsPtz"));
        if (c->id[0] && c->url[0]) ncameras++;
    }
    cameras_version++;
    logf_("cameras: %d", ncameras);
}

const Camera *store_cameras(int *n) { *n = ncameras; return cameras; }
const SyncState *store_sync(void) { return &sync_state; }

/* ---------- the service ---------- */

static double resubscribe_at;
static int backoff_s;

static void on_state(cJSON *s, void *ctx) {
    (void)ctx;
    if (!s) {
        /* the service went away (it restarts after a crash or an update): start it again soon */
        sync_state.running = 0;
        backoff_s = backoff_s ? (backoff_s * 2 > 30 ? 30 : backoff_s * 2) : 1;
        resubscribe_at = now_ms() + backoff_s * 1000.0;
        logf_("service gone; again in %d s", backoff_s);
        return;
    }
    backoff_s = 0;
    sync_state.running = cJSON_IsTrue(cJSON_GetObjectItem(s, "running"));
    sync_state.paired = cJSON_IsTrue(cJSON_GetObjectItem(s, "paired"));
    scpy(sync_state.code, sizeof sync_state.code, jstr(s, "code"));
    scpy(sync_state.name, sizeof sync_state.name, name);
    sync_state.nconnected = 0;
    const cJSON *p;
    cJSON_ArrayForEach(p, cJSON_GetObjectItem(s, "connected")) {
        if (sync_state.nconnected < 8 && cJSON_IsString(p)) scpy(sync_state.connected[sync_state.nconnected++], 96, p->valuestring);
    }
    const cJSON *list = cJSON_GetObjectItem(s, "cameras");
    if (cJSON_IsArray(list)) parse_cameras(list);

    const char *key = jstr(s, "groupKey");
    if (strcmp(key, group_key)) {
        scpy(group_key, sizeof group_key, key);
        if (*key) write_file("group.key", key); else remove_file("group.key");
    }
    const cJSON *v = cJSON_GetObjectItem(s, "version");
    const cJSON *records = cJSON_GetObjectItem(s, "records");
    if (cJSON_IsNumber(v) && v->valuedouble != saved_version && cJSON_IsArray(records)) {
        char *json = cJSON_PrintUnformatted(records);
        if (json && (!records_json || strcmp(json, records_json))) {
            write_file("records.json", json);
            free(records_json);
            records_json = json;
        } else {
            free(json);
        }
        saved_version = v->valuedouble;
    }
}

void store_start(void) {
    resubscribe_at = 0;
    saved_version = -1;
    cJSON *o = cJSON_CreateObject();
    cJSON_AddBoolToObject(o, "subscribe", 1);
    cJSON_AddStringToObject(o, "callerKey", caller_key);
    cJSON_AddStringToObject(o, "id", id);
    cJSON_AddStringToObject(o, "name", name);
    if (group_key[0]) cJSON_AddStringToObject(o, "groupKey", group_key);
    cJSON *records = records_json ? cJSON_Parse(records_json) : NULL;
    cJSON_AddItemToObject(o, "records", records ? records : cJSON_CreateArray());
    char *payload = cJSON_PrintUnformatted(o);
    cJSON_Delete(o);
    luna_subscribe(SERVICE "start", payload, on_state, NULL);
    free(payload);
}

void store_turn(const char *camera_id, float x, float y, json_cb cb) {
    cJSON *o = cJSON_CreateObject();
    cJSON_AddStringToObject(o, "callerKey", caller_key);
    cJSON_AddStringToObject(o, "camera", camera_id);
    cJSON_AddNumberToObject(o, "x", x);
    cJSON_AddNumberToObject(o, "y", y);
    char *payload = cJSON_PrintUnformatted(o);
    cJSON_Delete(o);
    luna_call(SERVICE "turn", payload, cb, NULL);
    free(payload);
}

/* polled by the main loop: a service that went away gets started again */
void store_poll(void) {
    if (resubscribe_at > 0 && now_ms() >= resubscribe_at) store_start();
}

static void on_device_name(cJSON *r, void *ctx) {
    (void)ctx;
    const char *n = jstr(cJSON_GetObjectItem(r, "settings"), "deviceName");
    if (*n) scpy(name, sizeof name, n);
    save_identity();
    store_start();
}

void store_init(void) {
    if (mkdir(dir, 0700) != 0 && errno != EEXIST) {
        /* no storage directory: the app's own, which an update replaces, is better than nothing */
        char exe[PATH_MAX];
        ssize_t n = readlink("/proc/self/exe", exe, sizeof exe - 1);
        if (n > 0) { exe[n] = 0; char *sl = strrchr(exe, '/'); if (sl) *sl = 0; snprintf(dir, sizeof dir, "%s/data", exe); }
        mkdir(dir, 0700);
        logf_("storage: %s (fallback)", dir);
    } else {
        logf_("storage: %s", dir);
    }
    char *s = read_file("settings.json");
    cJSON *o = cJSON_Parse(s ? s : "");
    const cJSON *layout = cJSON_GetObjectItem(o, "layout");
    if (cJSON_IsNumber(layout) && layout->valueint >= 0 && layout->valueint < NLAYOUTS) setting_layout = layout->valueint;
    scpy(setting_group, sizeof setting_group, jstr(o, "group"));
    setting_stats = cJSON_IsTrue(cJSON_GetObjectItem(o, "stats"));
    cJSON_Delete(o);
    free(s);

    load_caller_key();
    s = read_file("group.key");
    if (s) { s[strcspn(s, "\r\n ")] = 0; scpy(group_key, sizeof group_key, s); free(s); }
    records_json = read_file("records.json");
    /* the cameras show at once, before the service answers */
    cJSON *records = records_json ? cJSON_Parse(records_json) : NULL;
    if (records) {
        cJSON *order = NULL, *list = cJSON_CreateArray(), *r;
        cJSON_ArrayForEach(r, records) {
            const char *k = jstr(r, "key"), *v = jstr(r, "value");
            if (!strcmp(k, "order")) order = cJSON_Parse(v);
            else if (!strncmp(k, "camera/", 7) && *v) { cJSON *c = cJSON_Parse(v); if (c) cJSON_AddItemToArray(list, c); }
        }
        /* in the synced order, unknown ones last */
        cJSON *sorted = cJSON_CreateArray(), *oid;
        cJSON_ArrayForEach(oid, order) {
            if (!cJSON_IsString(oid)) continue;
            for (int i = 0; i < cJSON_GetArraySize(list); i++) {
                cJSON *c = cJSON_GetArrayItem(list, i);
                if (!strcmp(jstr(c, "id"), oid->valuestring)) { cJSON_AddItemToArray(sorted, cJSON_DetachItemFromArray(list, i)); break; }
            }
        }
        while (cJSON_GetArraySize(list) > 0) cJSON_AddItemToArray(sorted, cJSON_DetachItemFromArray(list, 0));
        parse_cameras(sorted);
        cJSON_Delete(sorted);
        cJSON_Delete(list);
        cJSON_Delete(order);
        cJSON_Delete(records);
    }

    s = read_file("identity.json");
    o = cJSON_Parse(s ? s : "");
    free(s);
    scpy(id, sizeof id, jstr(o, "id"));
    if (*jstr(o, "name")) scpy(name, sizeof name, jstr(o, "name"));
    cJSON_Delete(o);
    if (!id[0]) {
        /* first run: this TV's id, and its name as the TV's own settings give it */
        new_id(id, sizeof id);
        luna_call("luna://com.webos.service.settings/getSystemSettings", "{\"category\":\"network\",\"keys\":[\"deviceName\"]}", on_device_name, NULL);
        return;
    }
    store_start();
}

static void on_done(cJSON *r, void *ctx) { (void)r; (void)ctx; }
void store_wait(int on) { call_service(on ? "wait" : "stopWaiting", on_done); }
void store_leave(void) { call_service("leave", on_done); }

void store_remove(const char *camera_id) {
    cJSON *o = cJSON_CreateObject();
    cJSON_AddStringToObject(o, "callerKey", caller_key);
    cJSON_AddStringToObject(o, "camera", camera_id);
    char *payload = cJSON_PrintUnformatted(o);
    cJSON_Delete(o);
    luna_call(SERVICE "remove", payload, on_done, NULL);
    free(payload);
}
