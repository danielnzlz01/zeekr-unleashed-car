/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.telemetry;

public final class Sentry {

    public static final int OFF = 0;
    public static final int ON = 1;
    public static final int ARMED = 2;
    public static final int ALERT = 3;
    public static final int ALARM = 4;

    private Sentry() {
    }

    /**
     * 做判断的地方看到的哨兵读数：警戒（3）、报警（4）当成「布防着」（2），让熄屏持续录制在触发期间继续录。
     */
    public static Integer forDecisions(Integer reading) {
        if (reading == null) {
            return null;
        }
        return reading == ALERT || reading == ALARM ? Integer.valueOf(ARMED) : reading;
    }

    public static boolean triggered(Integer reading) {
        return reading != null && (reading == ALERT || reading == ALARM);
    }

    public static String token(Integer reading) {
        if (reading == null) {
            return "?";
        }
        switch (reading) {
            case OFF:
                return "off";
            case ON:
                return "on";
            case ARMED:
                return "armed";
            case ALERT:
                return "alert";
            case ALARM:
                return "alarm";
            default:
                return String.valueOf(reading);
        }
    }
}
