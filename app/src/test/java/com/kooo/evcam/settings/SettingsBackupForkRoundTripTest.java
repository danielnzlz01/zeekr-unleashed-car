package com.kooo.evcam.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import com.kooo.evcam.AppConfig;
import com.kooo.evcam.alarm.AlertStore;
import com.kooo.evcam.profile.ProfileStore;
import com.kooo.evcam.sound.DeterAudioStore;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * End-to-end Robolectric verification for fork-extended {@link SettingsBackup}:
 * verifies all fork stores + custom DeterAudioStore WAV clips round-trip cleanly,
 * diagnostics {@link SettingsBackup#snapshot(Context)} excludes audio blobs and AlertStore,
 * and legacy backups containing only app_config + profiles remain importable.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class SettingsBackupForkRoundTripTest {

    private static byte[] buildTinyValidWav() {
        int sampleRate = 48000;
        int numSamples = 480;
        int dataSize = numSamples * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buf.put(new byte[]{'R', 'I', 'F', 'F'});
        buf.putInt(36 + dataSize);
        buf.put(new byte[]{'W', 'A', 'V', 'E'});
        buf.put(new byte[]{'f', 'm', 't', ' '});
        buf.putInt(16);
        buf.putShort((short) 1); // PCM
        buf.putShort((short) 1); // mono
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * 2);
        buf.putShort((short) 2);
        buf.putShort((short) 16);
        buf.put(new byte[]{'d', 'a', 't', 'a'});
        buf.putInt(dataSize);
        for (int i = 0; i < numSamples; i++) {
            buf.putShort((short) (Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 12000));
        }
        return buf.array();
    }

    @Test
    public void exportAndApplyRoundTripAllForkStoresAndDeterAudioWhileProtectingDiagnostics() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();

        ctx.getSharedPreferences(AppConfig.PREF_NAME, Context.MODE_PRIVATE)
                .edit().putString("car_model", "zeekr_7x").commit();
        ctx.getSharedPreferences(ProfileStore.FILE, Context.MODE_PRIVATE)
                .edit().putString("current", "p1").commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_HUD_NAV, Context.MODE_PRIVATE)
                .edit().putFloat("bt_hud_scale", 1.15f).putInt("bt_hud_offset_y", -12).commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_AUTO_SUNSHADE, Context.MODE_PRIVATE)
                .edit().putString("target_mac", "AA:BB:CC:DD:EE:FF").commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_CAR_BRIDGE_CFG, Context.MODE_PRIVATE)
                .edit().putString("rtd_drive_profiles_json", "[{\"name\":\"Sport\"}]").commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_JARVIS_MIC, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", true).putInt("x", 120).commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_TRIP_CHARGE_LOGS, Context.MODE_PRIVATE)
                .edit().putString("trips_json", "[{\"id\":1}]").commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_SPEED_LIMIT_NET, Context.MODE_PRIVATE)
                .edit().putBoolean("wifi_only", true).commit();
        ctx.getSharedPreferences(SettingsBackup.STORE_SITE_SHARE, Context.MODE_PRIVATE)
                .edit().putInt("port", 8089).commit();
        // Secret ntfy topic must NEVER be exported.
        ctx.getSharedPreferences(AlertStore.FILE, Context.MODE_PRIVATE)
                .edit().putString("topic", "secret-ntfy-topic").commit();

        byte[] wav = buildTinyValidWav();
        assertTrue(DeterAudioStore.saveSlot(ctx, DeterAudioStore.SLOT_TIER3, wav));

        // 1. Diagnostics snapshot must NOT include binary deter_audio or AlertStore.
        JSONObject diagSnap = SettingsBackup.snapshot(ctx);
        assertFalse(diagSnap.has(SettingsBackup.KEY_DETER_AUDIO));
        assertFalse(diagSnap.getJSONObject("stores").has(AlertStore.FILE));

        // 2. Full exportSnapshot includes all fork stores + deter_audio.
        JSONObject fullSnap = SettingsBackup.exportSnapshot(ctx);
        assertTrue(fullSnap.has(SettingsBackup.KEY_DETER_AUDIO));
        assertFalse(fullSnap.getJSONObject("stores").has(AlertStore.FILE));

        // 3. Wipe every store and the WAV file to simulate a fresh install on a new package ID.
        for (String store : SettingsBackup.STORES) {
            ctx.getSharedPreferences(store, Context.MODE_PRIVATE).edit().clear().commit();
        }
        File slotFile = DeterAudioStore.slotFile(ctx, DeterAudioStore.SLOT_TIER3);
        assertNotNull(slotFile);
        assertTrue(slotFile.delete());
        assertFalse(DeterAudioStore.hasSlot(ctx, DeterAudioStore.SLOT_TIER3));

        // 4. Parse & apply backup.
        String curVer = fullSnap.getString("app_version");
        SettingsBackup.Backup parsed = SettingsBackup.parseBackup(
                fullSnap.toString(), curVer, new File("zeekr_settings_20261226_120000.json"));
        assertEquals(SettingsBackup.Backup.Status.OK, parsed.status);
        assertTrue(SettingsBackup.apply(ctx, parsed));

        assertEquals("zeekr_7x", ctx.getSharedPreferences(AppConfig.PREF_NAME, Context.MODE_PRIVATE).getString("car_model", ""));
        assertEquals(1.15f, ctx.getSharedPreferences(SettingsBackup.STORE_HUD_NAV, Context.MODE_PRIVATE).getFloat("bt_hud_scale", 0f), 0.001f);
        assertEquals(-12, ctx.getSharedPreferences(SettingsBackup.STORE_HUD_NAV, Context.MODE_PRIVATE).getInt("bt_hud_offset_y", 0));
        assertEquals("AA:BB:CC:DD:EE:FF", ctx.getSharedPreferences(SettingsBackup.STORE_AUTO_SUNSHADE, Context.MODE_PRIVATE).getString("target_mac", ""));
        assertEquals("[{\"name\":\"Sport\"}]", ctx.getSharedPreferences(SettingsBackup.STORE_CAR_BRIDGE_CFG, Context.MODE_PRIVATE).getString("rtd_drive_profiles_json", ""));
        assertTrue(ctx.getSharedPreferences(SettingsBackup.STORE_JARVIS_MIC, Context.MODE_PRIVATE).getBoolean("enabled", false));
        assertEquals("[{\"id\":1}]", ctx.getSharedPreferences(SettingsBackup.STORE_TRIP_CHARGE_LOGS, Context.MODE_PRIVATE).getString("trips_json", ""));
        assertTrue(ctx.getSharedPreferences(SettingsBackup.STORE_SPEED_LIMIT_NET, Context.MODE_PRIVATE).getBoolean("wifi_only", false));
        assertEquals(8089, ctx.getSharedPreferences(SettingsBackup.STORE_SITE_SHARE, Context.MODE_PRIVATE).getInt("port", 0));
        assertTrue(DeterAudioStore.hasSlot(ctx, DeterAudioStore.SLOT_TIER3));
        assertArrayEquals(wav, DeterAudioStore.loadSlot(ctx, DeterAudioStore.SLOT_TIER3));
    }

    @Test
    public void legacyBackupWithoutForkStoresImportsCleanlyAndPreservesExistingForkStores() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences hud = ctx.getSharedPreferences(SettingsBackup.STORE_HUD_NAV, Context.MODE_PRIVATE);
        hud.edit().putInt("keep_me", 42).commit();

        String legacyJson = "{"
                + "\"kind\":\"zeekr_shortcut_settings\","
                + "\"format\":1,"
                + "\"app_version\":\"4.25.5.56-alpha\","
                + "\"exported_at\":1766700000000,"
                + "\"stores\":{"
                + "  \"app_config\":{\"car_model\":{\"type\":\"string\",\"value\":\"zeekr_7x\"}},"
                + "  \"profiles\":{\"current\":{\"type\":\"string\",\"value\":\"legacy\"}}"
                + "}}";

        SettingsBackup.Backup parsed = SettingsBackup.parseBackup(
                legacyJson, "4.25.5.57-alpha", new File("zeekr_settings_20261226_120001.json"));
        assertEquals(SettingsBackup.Backup.Status.OK, parsed.status);
        assertTrue(SettingsBackup.apply(ctx, parsed));

        assertEquals("legacy", ctx.getSharedPreferences(ProfileStore.FILE, Context.MODE_PRIVATE).getString("current", ""));
        assertEquals("Legacy backup must not wipe absent fork stores", 42, hud.getInt("keep_me", 0));
    }
}
