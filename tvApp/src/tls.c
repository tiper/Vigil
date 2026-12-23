/* SPDX-License-Identifier: GPL-3.0-or-later */
/* Which certificate a camera may show. FFmpeg can only be given authorities to trust, which a camera's
 * own certificate, perhaps long expired, wouldn't pass as. So the linker hands its SSL_CTX_new to the
 * wrapper here (-Wl,--wrap in the Makefile), which puts this check in place of OpenSSL's. */
#include <stdio.h>
#include <string.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>
#include <openssl/x509v3.h>
#include "vigil.h"

/* FFmpeg shakes hands on the thread that opens the stream */
static __thread const char *allowed;
static __thread int turned_down;

static int check(X509_STORE_CTX *store, void *unused) {
    (void)unused;
    int ok;
    if (allowed && *allowed) {
        unsigned char sum[32];
        char hex[sizeof sum * 2 + 1];
        unsigned n = 0;
        ok = X509_digest(X509_STORE_CTX_get0_cert(store), EVP_sha256(), sum, &n) && n == sizeof sum;
        for (unsigned i = 0; ok && i < n; i++) sprintf(hex + i * 2, "%02x", sum[i]);
        ok = ok && !strcmp(hex, allowed);
        if (!ok) X509_STORE_CTX_set_error(store, X509_V_ERR_CERT_REJECTED);
    } else {
        /* An authority's word only says the certificate is someone's; FFmpeg 9 names the camera's
         * host for it to be checked against, and without that name any site's certificate passes. */
        X509_VERIFY_PARAM *param = X509_STORE_CTX_get0_param(store);
        char *ip = X509_VERIFY_PARAM_get1_ip_asc(param);
        ok = (X509_VERIFY_PARAM_get0_host(param, 0) || ip) && X509_verify_cert(store) == 1;
        OPENSSL_free(ip);
    }
    if (!ok) turned_down = 1;
    return ok;
}

/* Without SSL_VERIFY_PEER OpenSSL finishes the handshake whatever check says, and RTSP sends the
 * camera's password next. FFmpeg 9 asks for it by default and FFmpeg 7 didn't, so it's asked for
 * here, whichever FFmpeg the app is built with. FFmpeg 7 didn't load the system's authorities
 * either, without which check turns down an unpinned camera whose authority the TV trusts. */
SSL_CTX *__real_SSL_CTX_new(const SSL_METHOD *method);
SSL_CTX *__wrap_SSL_CTX_new(const SSL_METHOD *method) {
    SSL_CTX *ctx = __real_SSL_CTX_new(method);
    if (ctx) {
        SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER, NULL);
        SSL_CTX_set_default_verify_paths(ctx);
        SSL_CTX_set_cert_verify_callback(ctx, check, NULL);
    }
    return ctx;
}

void tls_expect(const char *certificate) {
    allowed = certificate;
    turned_down = 0;
}

int tls_turned_down(void) { return turned_down; }
