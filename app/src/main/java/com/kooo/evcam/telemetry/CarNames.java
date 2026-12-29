/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.telemetry;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

public final class CarNames {

    static final String BASE = "com.ecarx.xui.adaptapi.car.";
    static final String[] PACKAGES = {"hvac.", "vehicle.", "base.", "charging.", "hev.", "energy.", ""};
    static final String ZONE_CLASS = "com.ecarx.xui.adaptapi.vehicle.VehicleZone";

    public static final String ALL = "ALL";
    public static final String DRIVER = "ROW_1_LEFT";
    public static final String PASSENGER = "ROW_1_RIGHT";
    public static final String ROW_1_CENTER = "ROW_1_CENTER";
    public static final String ROW_1 = "ROW_1_ALL";
    public static final String ROW_2_LEFT = "ROW_2_LEFT";
    public static final String ROW_2_RIGHT = "ROW_2_RIGHT";
    public static final String ROW_2 = "ROW_2_ALL";
    static final String WINDOW_CLASS = "com.ecarx.xui.adaptapi.vehicle.VehicleWindow";
    public static final String WINDOW_ROW_1_LEFT = "WINDOW_ROW_1_LEFT";
    public static final String WINDOW_ROW_1_RIGHT = "WINDOW_ROW_1_RIGHT";
    public static final String WINDOW_ROW_2_LEFT = "WINDOW_ROW_2_LEFT";
    public static final String WINDOW_ROW_2_RIGHT = "WINDOW_ROW_2_RIGHT";
    public static final String WINDOW_ROOF_ABAT_VENT = "WINDOW_ROOF_ABAT_VENT";
    public static final String WINDOW_SUNROOF_CURTAIN = "WINDOW_SUNROOF_CURTAIN";
    public static final String WINDOW_ROOF_ABOVE_1 = "WINDOW_ROOF_ABOVE_1";

    private static final Map<String, Integer> FALLBACK_ZONES = new HashMap<>();
    private static final Map<String, Integer> FALLBACK_WINDOWS = new HashMap<>();

    static {
        FALLBACK_ZONES.put(DRIVER, 0x1);
        FALLBACK_ZONES.put(ROW_1_CENTER, 0x2);
        FALLBACK_ZONES.put(PASSENGER, 0x4);
        FALLBACK_ZONES.put(ROW_1, 0x8);
        FALLBACK_ZONES.put(ROW_2_LEFT, 0x10);
        FALLBACK_ZONES.put(ROW_2_RIGHT, 0x40);
        FALLBACK_ZONES.put(ROW_2, 0x80);
        FALLBACK_ZONES.put(ALL, 0x80000000);
        FALLBACK_WINDOWS.put(WINDOW_ROW_1_LEFT, 0x10);
        FALLBACK_WINDOWS.put(WINDOW_ROW_1_RIGHT, 0x20);
        FALLBACK_WINDOWS.put(WINDOW_ROW_2_LEFT, 0x100);
        FALLBACK_WINDOWS.put(WINDOW_ROW_2_RIGHT, 0x200);
        FALLBACK_WINDOWS.put(WINDOW_ROOF_ABAT_VENT, 0x8);
        FALLBACK_WINDOWS.put(WINDOW_SUNROOF_CURTAIN, 0x8);
        FALLBACK_WINDOWS.put(WINDOW_ROOF_ABOVE_1, 0x8);
    }

    private static final Map<String, Integer> FOUND = new HashMap<>();

    private CarNames() {
    }

    public static synchronized Integer function(String iface, String field) {
        String key = iface + "." + field;
        if (FOUND.containsKey(key)) {
            return FOUND.get(key);
        }
        Integer value = null;
        for (String candidate : candidates(iface)) {
            value = constant(candidate, field);
            if (value != null) {
                break;
            }
        }
        FOUND.put(key, value);
        return value;
    }

    public static synchronized int zone(String name) {
        String key = "VehicleZone." + name;
        if (!FOUND.containsKey(key)) {
            FOUND.put(key, constant(ZONE_CLASS, name));
        }
        Integer value = FOUND.get(key);
        if (value != null) {
            return value;
        }
        Integer fallback = FALLBACK_ZONES.get(name);
        return fallback == null ? 0 : fallback;
    }

    public static synchronized int window(String name) {
        String key = "VehicleWindow." + name;
        if (!FOUND.containsKey(key)) {
            FOUND.put(key, constant(WINDOW_CLASS, name));
        }
        Integer value = FOUND.get(key);
        if (value != null) {
            return value;
        }
        Integer fallback = FALLBACK_WINDOWS.get(name);
        return fallback == null ? 0 : fallback;
    }

    /** 天窗遮阳帘在 {@code VehicleWindow} 里的区域号（优先查车机类里的常量，落回 7X 实测确认的 {@code 0x8}）。 */
    public static synchronized int sunroofShadeWindow() {
        for (String name : new String[]{WINDOW_ROOF_ABAT_VENT, WINDOW_SUNROOF_CURTAIN, WINDOW_ROOF_ABOVE_1}) {
            String key = "VehicleWindow." + name;
            if (!FOUND.containsKey(key)) {
                FOUND.put(key, constant(WINDOW_CLASS, name));
            }
            Integer v = FOUND.get(key);
            if (v != null && v != 0) {
                return v;
            }
        }
        return Signal.SUNROOF_SHADE.zone;
    }

    /** 接口可能的全名，按 {@link #PACKAGES} 的次序（纯逻辑，{@code CarNamesTest}）。 */
    static String[] candidates(String iface) {
        String[] out = new String[PACKAGES.length];
        for (int i = 0; i < PACKAGES.length; i++) {
            out[i] = BASE + PACKAGES[i] + iface;
        }
        return out;
    }

    private static Integer constant(String className, String field) {
        try {
            Field f = Class.forName(className).getField(field);
            if (!Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) {
                return null;
            }
            return f.getInt(null);
        } catch (Throwable e) {
            return null;
        }
    }
}
