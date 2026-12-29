/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * Portions Copyright (C) 2026 Fab (Fabbbrrr) - https://github.com/Fabbbrrr
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm.ntfy;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.regex.Pattern;

public final class NtfyRequest {

    public static final String DEFAULT_SERVER = "https://ntfy.sh";

    public static final String TAGS = "car,warning";

    /** 哨兵警戒（3）与哨兵报警（4）的细分标签，供手机端区分普通风吹草动与破窗/入侵报警。 */
    public static final String TAGS_ALERT = "car,warning,alert";
    public static final String TAGS_ALARM = "car,warning,alarm";

    /** 手机主动抓拍 / 增强 / 历史事件原图回复的基础标签。 */
    public static final String TAGS_MANUAL = "car,camera,manual";

    /** 手机联动本机天窗遮阳帘开关的静默回执标签。 */
    public static final String TAGS_SUNSHADE_ACK = "car,sunshade,ack";

    /** 手机下发统一车机配置（car_cfg / sunshade_cfg）的确认回执标签。 */
    public static final String TAGS_CFG_ACK = "car,cfg,ack";

    /** 车机实时状态（温度、电量、门窗、遮阳帘步进、哨兵档位）回传标签。 */
    public static final String TAGS_STATUS = "car,status";

    /** 一键关窗关门落锁（secure_all）确认回执标签。 */
    public static final String TAGS_SECURE_ACK = "car,secure,ack";

    /** 远程寻车闪灯（find_lights）确认回执标签。 */
    public static final String TAGS_FIND_ACK = "car,find,ack";

    /** 远程喊话 / 声光威慑（warn / warn_audio）确认回执标签。 */
    public static final String TAGS_WARN_ACK = "car,warn,ack";

    /** 车机离线代客泊车守护（ValetGuard）告警与自动闭锁通知标签。 */
    public static final String TAGS_VALET = "car,valet,warning";

    /** 远程车控快捷动作（car_action）确认回执标签。 */
    public static final String TAGS_ACTION_ACK = "car,action,ack";

    /** 车机 U 盘历史哨兵照片列表（usb_list）回复标签。 */
    public static final String TAGS_USB_LIST = "car,usb,list";

    /** 车机 U 盘历史哨兵原图（usb_photo）回复标签。 */
    public static final String TAGS_USB_PHOTO = "car,usb,photo";

    /** 车机离线行程与充电日志（sync_logs）增量同步回复标签。 */
    public static final String TAGS_LOGS_SYNC = "car,logs,sync";

    /** 命令副通道后缀（{@code TOPIC-cmd}）。 */
    public static final String COMMAND_SUFFIX = "-cmd";

    /** 高优先级：手机锁着也弹出来。High priority: it pops up even with the phone locked. */
    public static final int PRIORITY = 4;
    public static final int PRIORITY_MAX = 5;
    public static final int PRIORITY_DEFAULT = 3;
    public static final int PRIORITY_LOW = 2;
    public static final int PRIORITY_MIN = 1;

    private static final String ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private static final int MAX_TOPIC_LENGTH = 64;

    private static final String PREFIX = "zeekrsc_";

    private static final int SUFFIX_LENGTH = 40;

    private static final int SEED_RANDOM_BYTES = 16;

    private static final int MIN_GENERATED_LENGTH = 32;

    private static final Pattern HOST = Pattern.compile(
            "[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*(?::[0-9]{1,5})?");

    private static final SecureRandom RANDOM = new SecureRandom();

    private NtfyRequest() {
    }

    public static String generateTopic(long nowMillis, long installMillis, int round, String buildSalt) {
        StringBuilder seed = new StringBuilder(64);
        seed.append(nowMillis).append('|').append(installMillis).append('|').append(round)
                .append('|').append(buildSalt == null ? "" : buildSalt).append('|');
        byte[] random = new byte[SEED_RANDOM_BYTES];
        RANDOM.nextBytes(random);
        seed.append(hex(random));
        return PREFIX + tail(sha256(seed.toString()));
    }

    private static String tail(byte[] digest) {
        StringBuilder out = new StringBuilder(SUFFIX_LENGTH);
        long acc = 0;
        int bits = 0;
        int at = 0;
        byte[] block = digest;
        while (out.length() < SUFFIX_LENGTH) {
            while (bits < 6) {
                if (at >= block.length) {
                    block = sha256(block);
                    at = 0;
                }
                acc = (acc << 8) | (block[at++] & 0xFFL);
                bits += 8;
            }
            int six = (int) ((acc >>> (bits - 6)) & 0x3FL);
            bits -= 6;
            if (six < ALPHABET.length()) {
                out.append(ALPHABET.charAt(six));
            }
        }
        return out.toString();
    }

    private static byte[] sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    public static boolean looksLikeTopic(String topic) {
        if (topic == null) {
            return false;
        }
        String value = topic.trim();
        if (value.length() < MIN_GENERATED_LENGTH || value.length() > MAX_TOPIC_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (ALPHABET.indexOf(value.charAt(i)) < 0 && value.charAt(i) != '_' && value.charAt(i) != '-') {
                return false;
            }
        }
        return true;
    }

    public static String normalizeServer(String server) {
        if (server == null) {
            return "";
        }
        String value = server.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (lower.contains("://")) {
            return "";
        }
        if (value.isEmpty() || !HOST.matcher(value).matches()) {
            return "";
        }
        int colon = value.indexOf(':');
        if (colon >= 0) {
            int port = Integer.parseInt(value.substring(colon + 1));
            if (port < 1 || port > 65535) {
                return "";
            }
        }
        return "https://" + value.toLowerCase(java.util.Locale.ROOT);
    }

    public static boolean wrongScheme(String server) {
        if (server == null) {
            return false;
        }
        String lower = server.trim().toLowerCase(java.util.Locale.ROOT);
        return lower.contains("://") && !lower.startsWith("https://");
    }

    public static String server(String stored) {
        if (stored == null || stored.trim().isEmpty()) {
            return DEFAULT_SERVER;
        }
        return normalizeServer(stored);
    }

    public static String host(String stored) {
        String base = server(stored);
        return base.isEmpty() ? "" : base.substring("https://".length());
    }

    public static String deepLink(String server, String topic, String display) {
        String host = host(server);
        if (host.isEmpty() || !looksLikeTopic(topic)) {
            return "";
        }
        StringBuilder out = new StringBuilder("ntfy://").append(host).append('/').append(topic.trim());
        if (display != null && !display.trim().isEmpty()) {
            out.append("?display=").append(encode(display.trim()));
        }
        return out.toString();
    }

    /**
     * ZeekrUnleashed pairing QR URI: extends {@link #deepLink(String, String, String)} with the
     * 256-bit E2E key ({@code k=...}) so scanning the QR pairs both topic and cryptographic key.
     */
    public static String deepLinkWithKey(String server, String topic, String display, String e2eKey) {
        String base = deepLink(server, topic, display);
        if (base.isEmpty() || !NtfyCrypto.isValidKey(e2eKey)) {
            return base;
        }
        return base + (base.indexOf('?') >= 0 ? "&k=" : "?k=") + encode(e2eKey.trim());
    }

    /**
     * 派生手机命令副通道名（{@code <topic>-cmd}，保证不超过 64 字符上限）。
     */
    public static String commandTopic(String topic) {
        if (!looksLikeTopic(topic)) {
            return "";
        }
        String trimmed = topic.trim();
        int maxBase = MAX_TOPIC_LENGTH - COMMAND_SUFFIX.length();
        String base = trimmed.length() <= maxBase ? trimmed : trimmed.substring(0, maxBase);
        return base + COMMAND_SUFFIX;
    }

    /**
     * Command sub-topic long-lived stream URL ({@code GET https://<server>/<topic-cmd>/json?since=120s}):
     * looks back 120 seconds so wakeups and brief carrier reconnects never miss freshly sent commands
     * (deduplicated by reqId & age inside {@code SnapshotCommands}).
     */
    public static String commandStreamUrl(String server, String topic) {
        String cmdTopic = commandTopic(topic);
        if (cmdTopic.isEmpty()) {
            return "";
        }
        String base = topicUrl(server, cmdTopic);
        return base.isEmpty() ? "" : base + "/json?since=120s";
    }

    /**
     * 发文字：POST 到话题地址，文字就是请求体，标题、优先级、标签在查询串里。服务器、话题不认时返回空串。
     *
     * Send text: POST to the topic with the text as the body; title, priority and tags in the query.
     * Empty when the server or the topic does not parse.
     */
    public static String textUrl(String server, String topic, String title) {
        return textUrl(server, topic, title, TAGS, PRIORITY);
    }

    public static String textUrl(String server, String topic, String title, String tags, int priority) {
        String base = topicUrl(server, topic);
        if (base.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(base).append('?');
        appendCommon(out, title, tags, priority);
        return out.toString();
    }

    public static String photoUrl(String server, String topic, String title, String caption,
                                  String filename) {
        return photoUrl(server, topic, title, caption, filename, TAGS, PRIORITY);
    }

    public static String photoUrl(String server, String topic, String title, String caption,
                                  String filename, String tags, int priority) {
        String base = topicUrl(server, topic);
        if (base.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(base).append('?');
        out.append("message=").append(encode(caption == null ? "" : caption)).append('&');
        if (filename != null && !filename.isEmpty()) {
            out.append("filename=").append(encode(filename)).append('&');
        }
        appendCommon(out, title, tags, priority);
        return out.toString();
    }

    private static String topicUrl(String server, String topic) {
        String base = server(server);
        if (base.isEmpty() || !looksLikeTopic(topic)) {
            return "";
        }
        return base + "/" + topic.trim();
    }

    private static void appendCommon(StringBuilder out, String title, String tags, int priority) {
        if (title != null && !title.isEmpty()) {
            out.append("title=").append(encode(title)).append('&');
        }
        int p = (priority >= 1 && priority <= 5) ? priority : PRIORITY;
        String effectiveTags = (tags == null || tags.trim().isEmpty()) ? TAGS : tags.trim();
        out.append("priority=").append(p).append("&tags=").append(encode(effectiveTags));
    }

    static String encode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            return value;
        }
    }
}
