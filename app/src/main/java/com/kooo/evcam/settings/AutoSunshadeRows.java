/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.settings;

import android.content.Context;

import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.R;
import com.kooo.evcam.automation.AutoSunshade;
import com.kooo.evcam.automation.AutoSunshadeStore;
import com.kooo.evcam.automation.CarConfigStore;
import com.kooo.evcam.automation.SolarTimes;
import com.kooo.evcam.hudnav.HudNavConfig;
import com.kooo.evcam.sound.DeterAudioStore;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Settings -> Places & Automation -> "ZeekrUnleashed Synced Settings (Read-Only)" rows.
 * ZeekrUnleashed on the phone is the single source of truth for Auto Sunshade, Ready-to-Drive &
 * Cabin Comfort, Drive Profiles, Offline Auto-Sentry & Trusted Areas, Sentry Deterrence,
 * Offline Valet Guard, and synced AR-HUD/Radxa presets. Every row is non-selectable (no chevron)
 * and renders a live visual confirmation of the currently stored values on the head unit.
 */
final class AutoSunshadeRows {

    static final String KEY_OZ_STATUS = "pref_oz_sync_status";
    static final String KEY_OZ_SUNSHADE = "pref_oz_sync_sunshade";
    static final String KEY_OZ_RTD = "pref_oz_sync_rtd";
    static final String KEY_OZ_PROFILES = "pref_oz_sync_profiles";
    static final String KEY_OZ_SENTRY = "pref_oz_sync_sentry";
    static final String KEY_OZ_DETER = "pref_oz_sync_deter";
    static final String KEY_OZ_VALET = "pref_oz_sync_valet";
    static final String KEY_OZ_HUD = "pref_oz_sync_hud";

    private final PreferenceFragmentCompat fragment;

    AutoSunshadeRows(PreferenceFragmentCompat fragment) {
        this.fragment = fragment;
    }

    void bind() {
        Context context = fragment.getContext();
        if (context == null || fragment.findPreference(KEY_OZ_STATUS) == null) {
            return;
        }
        refresh();
    }

    void refresh() {
        Context context = fragment.getContext();
        if (context == null) {
            return;
        }
        AutoSunshadeStore sunStore = AutoSunshadeStore.of(context);
        CarConfigStore cfg = CarConfigStore.of(context);
        AppConfig appConfig = new AppConfig(context);
        String onText = context.getString(R.string.oz_sync_val_on);
        String offText = context.getString(R.string.oz_sync_val_off);
        long nowSec = System.currentTimeMillis() / 1000L;

        // 1. Last Sync
        Preference syncStatus = fragment.findPreference(KEY_OZ_STATUS);
        if (syncStatus != null) {
            long syncedAt = cfg.syncedAtMs();
            if (syncedAt > 0L) {
                String clock = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(syncedAt));
                syncStatus.setSummary(context.getString(R.string.oz_sync_status_synced, cfg.cfgVersion(), clock));
            } else {
                syncStatus.setSummary(R.string.oz_sync_status_never);
            }
        }

        // 2. Auto Sunshade (solar elevation + covered-zone skip + GPS)
        Preference sunshadeRow = fragment.findPreference(KEY_OZ_SUNSHADE);
        if (sunshadeRow != null) {
            boolean enabled = sunStore.enabled();
            StringBuilder sb = new StringBuilder();
            sb.append(enabled ? onText : offText);
            sb.append(" · Close ≥").append(formatElevDeg(sunStore.amCloseElevDeg(), true));
            sb.append(" · Open ≤").append(formatElevDeg(sunStore.pmOpenElevDeg(), false));
            sb.append(" · Skip covered: ").append(cfg.sunshadeSkipCoveredZones() ? onText : offText);
            if (sunStore.hasCoords()) {
                TimeZone tz = TimeZone.getDefault();
                SolarTimes.Evaluation solar = SolarTimes.evaluateByElevation(
                        System.currentTimeMillis(),
                        sunStore.lat(),
                        sunStore.lon(),
                        tz,
                        sunStore.amCloseElevDeg(),
                        sunStore.pmOpenElevDeg());
                sb.append(" · ").append(SolarTimes.formatTime(solar.todaySunriseMs, tz))
                        .append('/').append(SolarTimes.formatTime(solar.todaySunsetMs, tz));
                sb.append(" · GPS ").append(AutoSunshade.describeCoords(sunStore.lat(), sunStore.lon()));
            }
            String last = sunStore.lastStatus();
            if (last != null && !last.isEmpty()) {
                sb.append(" · ").append(last);
            }
            sunshadeRow.setSummary(sb.toString());
        }

        // 3. Ready-to-Drive & Cabin Comfort
        Preference rtdRow = fragment.findPreference(KEY_OZ_RTD);
        if (rtdRow != null) {
            List<String> parts = new ArrayList<>();
            parts.add("Drive: " + formatDriveMode(cfg.defaultDriveMode(), offText));
            String handoff = cfg.preserveSmartClimateHandoff() ? onText : offText;
            if (cfg.hasActiveClimateHandoff(nowSec)) {
                handoff = String.format(Locale.US, "%s (%.1f°C)", handoff, cfg.handoffTempC());
            }
            parts.add("Climate handoff: " + handoff);
            if (cfg.keepRecircOnAcOff()) {
                parts.add("Recirc on A/C off: " + onText);
            }
            if (cfg.autoSeatVentEnabled()) {
                parts.add("Vent ≥" + cfg.autoSeatVentMinC() + "°C ("
                        + formatSeats(cfg.autoSeatVentSeats()) + ", "
                        + formatLevel(cfg.autoSeatVentLevel()) + ")");
            } else {
                parts.add("Vent: " + offText);
            }
            if (cfg.autoSeatHeatEnabled()) {
                parts.add("Heat ≤" + cfg.autoSeatHeatMaxC() + "°C ("
                        + formatSeats(cfg.autoSeatHeatSeats()) + ", "
                        + formatLevel(cfg.autoSeatHeatLevel()) + ")");
            } else {
                parts.add("Heat: " + offText);
            }
            if (cfg.autoSteerHeatEnabled()) {
                parts.add("Steer heat: " + formatLevel(cfg.autoSteerHeatLevel()));
            } else {
                parts.add("Steer heat: " + offText);
            }
            List<CarConfigStore.MassagePickupZone> pickupZones = cfg.massagePickupZones();
            CarConfigStore.VipMassageSession activeVip = cfg.activeVipMassageSession(System.currentTimeMillis());
            if (cfg.autoDriverMassageEnabled()) {
                parts.add("Massage +" + cfg.autoMassageDelayMin() + "m occ ("
                        + formatSeats(cfg.autoMassageSeats()) + ", L" + cfg.autoMassageLevel() + ")");
            } else if (!pickupZones.isEmpty()) {
                parts.add("Massage: Pickup only (L" + cfg.autoMassageLevel() + ")");
            } else {
                parts.add("Massage: " + offText);
            }
            if (!pickupZones.isEmpty()) {
                int vipCount = 0;
                for (CarConfigStore.MassagePickupZone z : pickupZones) {
                    if (z.isVip()) vipCount++;
                }
                String zp = "Pickup zones: " + pickupZones.size()
                        + (vipCount > 0 ? " (" + vipCount + " VIP)" : "");
                if (activeVip != null) {
                    zp += " [VIP active: " + (activeVip.zoneName.isEmpty() ? "Zone" : activeVip.zoneName) + "]";
                }
                parts.add(zp);
            }
            rtdRow.setSummary(joinBullets(parts));
        }

        // 4. Drive Profiles (Default / Sport / Comfort)
        Preference profilesRow = fragment.findPreference(KEY_OZ_PROFILES);
        if (profilesRow != null) {
            CarConfigStore.DriveProfile defP = cfg.driveProfile("default");
            CarConfigStore.DriveProfile sportP = cfg.driveProfile("sport");
            CarConfigStore.DriveProfile comfP = cfg.driveProfile("comfort");
            profilesRow.setSummary(
                    "Default: " + shortProfile(defP)
                            + " · Sport: " + shortProfile(sportP)
                            + " · Comfort: " + shortProfile(comfP));
        }

        // 5. Offline Auto-Sentry & Trusted Areas
        Preference sentryRow = fragment.findPreference(KEY_OZ_SENTRY);
        if (sentryRow != null) {
            List<CarConfigStore.TrustedZone> zones = cfg.trustedZones();
            int coveredCount = 0;
            List<String> names = new ArrayList<>();
            for (CarConfigStore.TrustedZone z : zones) {
                if (z.covered) coveredCount++;
                if (names.size() < 4) {
                    String label = z.name.isEmpty() ? (z.radiusM + "m") : z.name;
                    names.add(z.covered ? (label + " [covered]") : label);
                }
            }
            StringBuilder sb = new StringBuilder();
            sb.append(cfg.offlineAutoSentryEnabled() ? onText : offText);
            sb.append(" · ").append(zones.size()).append(zones.size() == 1 ? " trusted area" : " trusted areas");
            if (coveredCount > 0) {
                sb.append(" (").append(coveredCount).append(" covered)");
            }
            if (!names.isEmpty()) {
                sb.append(": ").append(joinComma(names));
                if (zones.size() > names.size()) {
                    sb.append(" +").append(zones.size() - names.size());
                }
            }
            sentryRow.setSummary(sb.toString());
        }

        // 6. Sentry Deterrence (Tier 4 Alarm + Tier 3 Alert + custom WAV slots)
        Preference deterRow = fragment.findPreference(KEY_OZ_DETER);
        if (deterRow != null) {
            CarConfigStore.DeterProfile t4 = cfg.tier4DeterProfile();
            CarConfigStore.DeterProfile t3 = cfg.tier3DeterProfile();
            String lang = cfg.voiceLang().toUpperCase(Locale.US);
            boolean hasT3Wav = DeterAudioStore.hasSlot(context, DeterAudioStore.SLOT_TIER3);
            boolean hasT4Wav = DeterAudioStore.hasSlot(context, DeterAudioStore.SLOT_TIER4);
            List<String> parts = new ArrayList<>();
            parts.add("Alarm (T4): " + formatDeterTier(t4, onText, offText));
            parts.add("Alert (T3): " + formatDeterTier(t3, onText, offText));
            parts.add("Lang: " + lang);
            if (hasT3Wav || hasT4Wav) {
                List<String> slots = new ArrayList<>();
                if (hasT3Wav) slots.add("T3");
                if (hasT4Wav) slots.add("T4");
                parts.add("Custom WAV: " + joinComma(slots));
            }
            deterRow.setSummary(joinBullets(parts));
        }

        // 7. Offline Valet Guard
        Preference valetRow = fragment.findPreference(KEY_OZ_VALET);
        if (valetRow != null) {
            String state = cfg.valetActive(nowSec)
                    ? context.getString(R.string.oz_sync_valet_active)
                    : context.getString(R.string.oz_sync_valet_standby);
            String comfort = cfg.valetEnforceComfort() ? onText : offText;
            String cabin = cfg.valetCabinWarnings() ? onText : offText;
            int geoM = cfg.valetGeofenceRadiusM();
            String geoText = geoM > 0 ? (geoM + " m") : offText;
            valetRow.setSummary(context.getString(
                    R.string.oz_sync_valet_summary,
                    state,
                    cfg.valetMaxSpeedKmh(),
                    cfg.valetIdleLockMin(),
                    comfort,
                    cabin,
                    geoText));
        }

        // 8. AR-HUD & Radxa Synced Presets
        Preference hudRow = fragment.findPreference(KEY_OZ_HUD);
        if (hudRow != null) {
            String codec = AppConfig.RADXA_HUD_CODEC_H264.equals(appConfig.getRadxaHudCodec()) ? "H.264" : "JPEG";
            int kbps = appConfig.getRadxaHudBitrateKbps();
            HudNavConfig btCfg = HudNavConfig.loadForBtHud(context);
            HudNavConfig mirrorCfg = HudNavConfig.loadForMirrorHud(context);
            hudRow.setSummary(String.format(
                    Locale.US,
                    "Radxa: %s @ %d kbps · BT HUD: %d×%d%% (zoom %d%%, day %d%% / night %d%%) · Mirror HUD: %d×%d%% (zoom %d%%)",
                    codec, kbps,
                    btCfg.widthPct, btCfg.heightPct, btCfg.mapZoomPct,
                    btCfg.brightnessBoostDayPct, btCfg.brightnessBoostNightPct,
                    mirrorCfg.widthPct, mirrorCfg.heightPct, mirrorCfg.mapZoomPct));
        }
    }

    private static String formatDriveMode(String mode, String offText) {
        if (mode == null || mode.isEmpty() || "off".equals(mode)) {
            return offText;
        }
        return mode.substring(0, 1).toUpperCase(Locale.US) + mode.substring(1);
    }

    private static String formatSeats(int mask) {
        List<String> s = new ArrayList<>();
        if ((mask & CarConfigStore.SEAT_DRIVER) != 0) s.add("D");
        if ((mask & CarConfigStore.SEAT_PASSENGER) != 0) s.add("P");
        if ((mask & CarConfigStore.SEAT_REAR) != 0) s.add("R");
        return s.isEmpty() ? "-" : joinPlus(s);
    }

    private static String formatLevel(int level) {
        return level <= 0 ? "Auto" : ("L" + level);
    }

    private static String shortProfile(CarConfigStore.DriveProfile p) {
        return shortLvl(p.accel) + "/" + shortLvl(p.steer) + "/" + shortLvl(p.damp);
    }

    private static String shortLvl(String raw) {
        if ("sport".equals(raw)) return "Spt";
        if ("comfort".equals(raw)) return "Cmf";
        return "Std";
    }

    private static String formatDeterTier(CarConfigStore.DeterProfile p, String onText, String offText) {
        if (!p.enabled) {
            return offText;
        }
        List<String> items = new ArrayList<>();
        if (!"none".equals(p.sound)) items.add(p.sound);
        if (!"none".equals(p.voice)) items.add("voice:" + p.voice);
        if (p.hasAnyLight()) {
            List<String> l = new ArrayList<>();
            if (p.hazard) l.add("haz");
            if (p.positionLights) l.add("pos");
            if (p.rearFog) l.add("fog");
            if (p.highBeam) l.add("hi");
            items.add("lights:" + joinPlus(l));
        }
        return items.isEmpty() ? onText : (onText + " (" + joinComma(items) + ")");
    }

    private static String formatElevDeg(int deg, boolean morning) {
        if (deg <= 0) {
            return morning ? "0° (Sunrise)" : "0° (Sunset)";
        }
        return deg + "°";
    }

    private static String joinBullets(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String joinComma(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String joinPlus(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append('+');
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
