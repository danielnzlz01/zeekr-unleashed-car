/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * Portions Copyright (C) 2026 Fab (Fabbbrrr) - https://github.com/Fabbbrrr
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm.ntfy;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import com.kooo.evcam.alarm.AlertChannel;
import com.kooo.evcam.alarm.net.HttpCall;

public final class NtfySender {

    private NtfySender() {
    }

    public static AlertChannel.Result sendText(String server, String topic, String title, String text) {
        return sendText(server, topic, title, text, NtfyRequest.TAGS, NtfyRequest.PRIORITY);
    }

    public static AlertChannel.Result sendText(String server, String topic, String title, String text,
                                               String tags, int priority) {
        String url = NtfyRequest.textUrl(server, topic, title, tags, priority);
        if (url.isEmpty()) {
            return AlertChannel.Result.fail(AlertChannel.Kind.NOT_CONFIGURED, 0, "server or topic not usable");
        }
        byte[] body = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        return publish("POST", url, body, "text/plain; charset=utf-8");
    }

    public static AlertChannel.Result sendPhoto(String server, String topic, String title, String caption,
                                                byte[] jpeg) {
        return sendPhoto(server, topic, title, caption, jpeg, NtfyRequest.TAGS, null, NtfyRequest.PRIORITY);
    }

    public static AlertChannel.Result sendPhoto(String server, String topic, String title, String caption,
                                                byte[] jpeg, String tags, String filename, int priority) {
        if (jpeg == null || jpeg.length == 0) {
            return AlertChannel.Result.fail(AlertChannel.Kind.NOT_CONFIGURED, 0, "no picture");
        }
        boolean encrypted = NtfyCrypto.isEncryptedMedia(jpeg);
        String effectiveName = (filename == null || filename.trim().isEmpty())
                ? "alert_" + System.currentTimeMillis() + (encrypted ? ".zue" : ".jpg")
                : filename.trim();
        if (encrypted && effectiveName.toLowerCase(java.util.Locale.ROOT).endsWith(".jpg")) {
            effectiveName = effectiveName.substring(0, effectiveName.length() - 4) + ".zue";
        }
        String url = NtfyRequest.photoUrl(server, topic, title, caption, effectiveName, tags, priority);
        if (url.isEmpty()) {
            return AlertChannel.Result.fail(AlertChannel.Kind.NOT_CONFIGURED, 0, "server or topic not usable");
        }
        return publish("PUT", url, jpeg, encrypted ? "application/octet-stream" : "image/jpeg");
    }

    private static final int PHOTO_READ_TIMEOUT_MS = 45_000;

    private static AlertChannel.Result publish(String method, String url, byte[] body, String type) {
        try {
            HttpCall.Request req = HttpCall.request(method, url)
                    .header("Accept", "application/json")
                    .header("Content-Type", type)
                    .body(body)
                    .noRedirects()
                    .noCaches();
            if ("PUT".equals(method)) {
                req.readTimeoutMs(PHOTO_READ_TIMEOUT_MS);
            }
            HttpCall.Reply reply = req.send();
            if (reply.code == 200) {
                return AlertChannel.Result.ok();
            }
            return AlertChannel.Result.fail(kind(reply.code), reply.code, "");
        } catch (SocketTimeoutException e) {
            return AlertChannel.Result.fail(AlertChannel.Kind.TIMEOUT, 0, detail(e));
        } catch (IOException | RuntimeException e) {
            return AlertChannel.Result.fail(AlertChannel.Kind.NETWORK, 0, detail(e));
        }
    }

    static AlertChannel.Kind kind(int code) {
        if (code == 200) {
            return AlertChannel.Kind.OK;
        }
        if (code == 401 || code == 403) {
            return AlertChannel.Kind.REJECTED;
        }
        if (code == 404) {
            return AlertChannel.Kind.NOT_FOUND;
        }
        if (code == 413) {
            return AlertChannel.Kind.TOO_LARGE;
        }
        if (code == 429) {
            return AlertChannel.Kind.RATE_LIMITED;
        }
        return AlertChannel.Kind.REFUSED;
    }

    static String detail(Throwable e) {
        return e.getClass().getSimpleName();
    }
}
