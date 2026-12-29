/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * Portions Copyright (C) 2026 Fab (Fabbbrrr) - https://github.com/Fabbbrrr
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm;

import com.kooo.evcam.alarm.ntfy.NtfyChannel;
import com.kooo.evcam.alarm.ntfy.NtfyRisk;
import com.kooo.evcam.alarm.policy.AlertPolicy;

public interface AlertChannel {

    enum Kind {
        OK,
        NOT_CONFIGURED,
        NOT_ACKNOWLEDGED,
        REJECTED,
        NOT_FOUND,
        TOO_LARGE,
        RATE_LIMITED,
        REFUSED,
        TIMEOUT,
        NETWORK
    }

    final class Result {
        public final boolean ok;
        public final Kind kind;
        public final int httpCode;
        public final String detail;

        private Result(boolean ok, Kind kind, int httpCode, String detail) {
            this.ok = ok;
            this.kind = kind == null ? Kind.NETWORK : kind;
            this.httpCode = httpCode;
            this.detail = detail == null ? "" : detail;
        }

        public static Result ok() {
            return new Result(true, Kind.OK, 200, "");
        }

        public static Result fail(Kind kind, int httpCode, String detail) {
            return new Result(false, kind, httpCode, detail);
        }
    }

    String name();

    boolean ready();

    Kind blockedReason();

    Result sendPhoto(String title, String caption, byte[] jpeg);

    /** 发一张带自定义标签、文件名和优先级的图。 */
    default Result sendPhoto(String title, String caption, byte[] jpeg, String tags, String filename, int priority) {
        return sendPhoto(title, caption, jpeg);
    }

    /** 没有图的时候只发一句话。Send one line when there is no picture. */
    Result sendText(String title, String text);

    /** 发一句带自定义标签和优先级的文字。 */
    default Result sendText(String title, String text, String tags, int priority) {
        return sendText(title, text);
    }
}
