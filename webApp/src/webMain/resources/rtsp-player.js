// Plays RTSP cameras through Vigil's relay (webApp/webos-service, run with Node.js), which
// repackages them as fragmented MP4 for Media Source Extensions. Browsers can't open RTSP
// connections themselves, so the relay comes in the address: ?rtspRelay=http://127.0.0.1:8555
(function () {
    'use strict';

    var LIVE_LAG = 1.0; // seconds behind the newest frame before jumping ahead
    var KEEP = 10; // seconds of played video to keep buffered
    var UNTRUSTED = 495; // from the relay, with the certificate the camera showed
    var REFUSED = 401; // from the relay: each try would count towards locking the camera's account
    var FORBIDDEN = 403; // from the relay, to a page it wasn't started for: trying again won't change that
    var RETRY_FIRST = 1000; // ms before connecting again, doubling after each failure
    var RETRY_MOST = 5000;

    var LOOPBACK = /^https?:\/\/(localhost|127(\.\d{1,3}){3}|\[::1\])(:\d+)?$/i;
    var TRUSTED_RELAY = 'vigil.rtspRelay'; // in localStorage: the one other relay the user said yes to
    var trusted = {}; // this page's answers, so it asks once

    function relayParameter() {
        var match = /[?&]rtspRelay=([^&]+)/.exec(location.search);
        return match ? decodeURIComponent(match[1]).replace(/\/$/, '') : null;
    }

    function remembered(relay) {
        try { return localStorage.getItem(TRUSTED_RELAY) === relay; } catch (e) { return false; }
    }

    function confirmed(relay) {
        var portuguese = /^pt\b/i.test(navigator.language || '');
        var yes = window.confirm(portuguese
            ? 'Enviar as passwords das câmaras para o relay RTSP em ' + relay + '? Só se fores tu a corrê-lo.'
            : 'Send camera passwords to the RTSP relay at ' + relay + '? Only if you run it yourself.');
        if (yes) try { localStorage.setItem(TRUSTED_RELAY, relay); } catch (e) { /* asked again next time */ }
        return yes;
    }

    // Camera passwords go to the relay, so a link mustn't choose it: one on this machine is taken
    // as given, any other only once the user has said yes to it.
    function relayUrl() {
        var relay = relayParameter();
        if (!relay || !/^https?:\/\//i.test(relay)) return Promise.reject(new Error('No RTSP relay: add ?rtspRelay= to the address'));
        if (!(relay in trusted)) trusted[relay] = LOOPBACK.test(relay) || remembered(relay) || confirmed(relay);
        if (trusted[relay]) return Promise.resolve(relay);
        var error = new Error('Not using the RTSP relay at ' + relay);
        error.refused = true; // so a relay the user turned down isn't tried again
        return Promise.reject(error);
    }

    // With withAudio, the relay adds the camera's sound when it has some, and onAudio is called;
    // the video stays muted until the page unmutes it. Only a camera showing certificate is accepted,
    // when there is one; a refused one gives onUntrusted what it showed. onError gets what went wrong
    // and, when the relay knows, which kind of failure it was (X-Failure), or null.
    function play(video, rtspUrl, certificate, withAudio, onAudio, onError, onUntrusted) {
        var closed = false;
        var reader = null;
        var abort = typeof AbortController !== 'undefined' ? new AbortController() : null;
        var objectUrl = null;
        var retry = null;
        var wait = RETRY_FIRST;
        video.muted = true;
        video.autoplay = true;
        video.setAttribute('playsinline', '');

        // Each connection gets its own source, set only once it answers: until then the last picture stays.
        function attach() {
            var source = new MediaSource();
            if (objectUrl) URL.revokeObjectURL(objectUrl);
            objectUrl = URL.createObjectURL(source);
            video.src = objectUrl;
            return new Promise(function (resolve) {
                source.addEventListener('sourceopen', function () { resolve(source); }, { once: true });
            });
        }

        function fail(error) {
            if (closed) return;
            onError(String((error && error.message) || error), (error && error.failure) || null);
            if (reader) reader.cancel()['catch'](function () {});
            reader = null;
            if (error && error.refused) return;
            retry = setTimeout(function () { start(withAudio); }, wait);
            wait = Math.min(wait * 2, RETRY_MOST);
        }

        function start(audio) {
            relayUrl().then(function (base) {
                // The address carries the password, so it goes where nothing logs it.
                var options = { method: 'POST', body: rtspUrl };
                if (abort) options.signal = abort.signal;
                var query = (audio ? ['audio=1'] : []).concat(certificate ? ['certificate=' + certificate] : []);
                return fetch(base + '/stream' + (query.length ? '?' + query.join('&') : ''), options);
            }).then(function (response) {
                if (response.status === UNTRUSTED) {
                    return response.text().then(function (shown) { if (!closed) onUntrusted(shown); });
                }
                if (!response.ok) {
                    return response.text().then(function (text) {
                        var error = new Error(text || ('HTTP ' + response.status));
                        error.refused = response.status === REFUSED || response.status === FORBIDDEN;
                        error.failure = response.headers.get('X-Failure');
                        throw error;
                    });
                }
                var codec = response.headers.get('X-Codec') || 'avc1.42e01e';
                var type = 'video/mp4; codecs="' + codec + '"';
                if (codec.indexOf(',') >= 0) {
                    if (!MediaSource.isTypeSupported(type)) {
                        // This browser can't play the camera's sound: show the picture without it.
                        response.body.cancel()['catch'](function () {});
                        if (!closed) start(false);
                        return;
                    }
                    onAudio();
                }
                return attach().then(function (source) {
                    if (closed) return;
                    var buffer = source.addSourceBuffer(type);
                    reader = response.body.getReader();
                    pump(buffer);
                });
            })['catch'](fail);
        }
        start(withAudio);

        function pump(buffer) {
            var queue = [];
            var started = false;

            function next() {
                if (closed || buffer.updating) return;
                var time = video.currentTime;
                if (buffer.buffered.length && time - buffer.buffered.start(0) > KEEP * 2) {
                    buffer.remove(0, time - KEEP);
                    return;
                }
                if (queue.length) buffer.appendBuffer(queue.shift());
            }

            buffer.addEventListener('updateend', function () {
                if (closed) return;
                if (buffer.buffered.length) {
                    var end = buffer.buffered.end(buffer.buffered.length - 1);
                    if (!started) {
                        started = true;
                        wait = RETRY_FIRST;
                        video.currentTime = buffer.buffered.start(0);
                        var playing = video.play();
                        if (playing && playing['catch']) playing['catch'](function () {});
                    } else if (end - video.currentTime > LIVE_LAG) {
                        video.currentTime = end - 0.2;
                    }
                }
                next();
            });

            function read() {
                reader.read().then(function (chunk) {
                    if (closed) return;
                    if (chunk.done) {
                        fail(new Error('The camera stopped streaming'));
                        return;
                    }
                    queue.push(chunk.value);
                    next();
                    read();
                })['catch'](fail);
            }
            read();
        }

        return {
            close: function () {
                if (closed) return;
                closed = true;
                clearTimeout(retry);
                if (abort) abort.abort();
                if (reader) reader.cancel()['catch'](function () {});
                video.removeAttribute('src');
                video.load();
                if (objectUrl) URL.revokeObjectURL(objectUrl);
            }
        };
    }

    window.vigilRtsp = {
        /** Whether this page can play RTSP: with ?rtspRelay= in the address. */
        available: function () {
            return typeof MediaSource !== 'undefined' && relayParameter() !== null;
        },
        play: play
    };
})();
