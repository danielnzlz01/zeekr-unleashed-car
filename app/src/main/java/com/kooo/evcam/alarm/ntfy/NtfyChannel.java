/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * Portions Copyright (C) 2026 Fab (Fabbbrrr) - https://github.com/Fabbbrrr
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm.ntfy;

import com.kooo.evcam.alarm.AlertChannel;

public final class NtfyChannel implements AlertChannel {

    private final String server;
    private final String topic;
    private final String riskAck;
    private final String e2eKey;
    private final boolean e2eEncryptOutgoing;

    public NtfyChannel(String server, String topic, String riskAck) {
        this(server, topic, riskAck, "", false);
    }

    public NtfyChannel(String server, String topic, String riskAck, String e2eKey, boolean e2eEncryptOutgoing) {
        this.server = server == null ? "" : server.trim();
        this.topic = topic == null ? "" : topic.trim();
        this.riskAck = riskAck == null ? "" : riskAck.trim();
        this.e2eKey = e2eKey == null ? "" : e2eKey.trim();
        this.e2eEncryptOutgoing = e2eEncryptOutgoing && NtfyCrypto.isValidKey(this.e2eKey);
    }

    @Override
    public String name() {
        return "ntfy";
    }

    @Override
    public boolean ready() {
        return blockedReason() == Kind.OK;
    }

    @Override
    public Kind blockedReason() {
        if (!NtfyRequest.looksLikeTopic(topic) || NtfyRequest.server(server).isEmpty()) {
            return Kind.NOT_CONFIGURED;
        }
        if (!NtfyRisk.accepted(topic, riskAck)) {
            return Kind.NOT_ACKNOWLEDGED;
        }
        return Kind.OK;
    }

    @Override
    public Result sendPhoto(String title, String caption, byte[] jpeg) {
        return sendPhoto(title, caption, jpeg, NtfyRequest.TAGS, null, NtfyRequest.PRIORITY);
    }

    @Override
    public Result sendPhoto(String title, String caption, byte[] jpeg, String tags, String filename, int priority) {
        Kind blocked = blockedReason();
        if (blocked != Kind.OK) {
            return Result.fail(blocked, 0, blocked.name());
        }
        byte[] payloadBytes = jpeg;
        String effectiveCaption = caption;
        if (e2eEncryptOutgoing && jpeg != null && jpeg.length > 0) {
            byte[] enc = NtfyCrypto.encryptMedia(e2eKey, topic, jpeg);
            if (enc != null) {
                payloadBytes = enc;
            }
            if (caption != null && !caption.isEmpty()) {
                String encCap = NtfyCrypto.encryptReply(e2eKey, topic, caption);
                if (encCap != null) {
                    effectiveCaption = encCap;
                }
            }
        }
        return NtfySender.sendPhoto(server, topic, title, effectiveCaption, payloadBytes, tags, filename, priority);
    }

    @Override
    public Result sendText(String title, String text) {
        return sendText(title, text, NtfyRequest.TAGS, NtfyRequest.PRIORITY);
    }

    @Override
    public Result sendText(String title, String text, String tags, int priority) {
        Kind blocked = blockedReason();
        if (blocked != Kind.OK) {
            return Result.fail(blocked, 0, blocked.name());
        }
        String effectiveText = text;
        if (e2eEncryptOutgoing && text != null && !text.isEmpty()) {
            String enc = NtfyCrypto.encryptReply(e2eKey, topic, text);
            if (enc != null) {
                effectiveText = enc;
            }
        }
        return NtfySender.sendText(server, topic, title, effectiveText, tags, priority);
    }
}
