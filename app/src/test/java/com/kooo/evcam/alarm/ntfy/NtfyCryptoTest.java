package com.kooo.evcam.alarm.ntfy;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.kooo.evcam.alarm.SnapshotCommands;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Unit tests for ZUE2 AES-256-GCM ntfy E2E crypto, deterministic cross-app test vectors
 * (verified identically in ZeekrUnleashed Kotlin tests), strict command auth, and Layer 2
 * safety interlocks for remote physical entry actions.
 */
public class NtfyCryptoTest {

    // Deterministic 32-byte key (0x00..0x1F) and 12-byte IV (0x10..0x1B) mirrored in Kotlin NtfyCryptoTest
    static final String FIXED_KEY_B64 = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[]{
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F,
            0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17,
            0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x1E, 0x1F
    });
    static final byte[] FIXED_IV = new byte[]{
            0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B
    };
    static final String TOPIC = "zeekrsc_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static final String CMD_TOPIC = NtfyRequest.commandTopic(TOPIC);

    @Test
    public void commandAndReplyRoundTripAndDomainSeparation() {
        String key = NtfyCrypto.generateKey();
        assertTrue(NtfyCrypto.isValidKey(key));
        assertEquals(43, key.length());

        String cmdPlain = "{\"cmd\":\"car_action\",\"action\":\"open_driver_door\",\"reqId\":\"abc123\",\"ts\":1798340000}";
        String encCmd = NtfyCrypto.encryptCommand(key, CMD_TOPIC, cmdPlain);
        assertNotNull(encCmd);
        assertTrue(NtfyCrypto.isEncryptedEnvelope(encCmd));
        assertFalse(encCmd.contains("open_driver_door"));

        assertEquals(cmdPlain, NtfyCrypto.decryptCommand(key, CMD_TOPIC, encCmd));
        // Wrong domain (reply vs cmd) MUST fail authentication
        assertNull(NtfyCrypto.decryptReply(key, CMD_TOPIC, encCmd));
        // Wrong topic AAD MUST fail authentication
        assertNull(NtfyCrypto.decryptCommand(key, "zeekrsc_other-cmd", encCmd));
        // Wrong key MUST fail authentication
        assertNull(NtfyCrypto.decryptCommand(NtfyCrypto.generateKey(), CMD_TOPIC, encCmd));
    }

    @Test
    public void mediaBinaryRoundTripAndTamperRejection() {
        byte[] fakeJpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4, 5, 6};
        byte[] enc = NtfyCrypto.encryptMediaWithIv(FIXED_KEY_B64, TOPIC, fakeJpeg, FIXED_IV);
        assertNotNull(enc);
        assertTrue(NtfyCrypto.isEncryptedMedia(enc));
        assertArrayEquals(fakeJpeg, NtfyCrypto.decryptMedia(FIXED_KEY_B64, TOPIC, enc));

        // Flip 1 bit in ciphertext -> GCM auth tag MUST reject
        byte[] tampered = enc.clone();
        tampered[tampered.length - 1] ^= 0x01;
        assertNull(NtfyCrypto.decryptMedia(FIXED_KEY_B64, TOPIC, tampered));

        // Wrong topic AAD -> MUST reject
        assertNull(NtfyCrypto.decryptMedia(FIXED_KEY_B64, "zeekrsc_wrong", enc));
    }

    @Test
    public void parseNtfyLineEnforcesStrictAuthAndEntryWindow() {
        long now = 1_798_340_000L;
        String key = NtfyCrypto.generateKey();

        // 1. Valid encrypted open_driver_door within 30s -> authenticatedE2e = true
        String inner = "{\"cmd\":\"car_action\",\"action\":\"open_driver_door\",\"reqId\":\"r1\",\"ts\":" + (now - 10) + "}";
        String enc = NtfyCrypto.encryptCommand(key, CMD_TOPIC, inner);
        JsonObject outer = new JsonObject();
        outer.addProperty("event", "message");
        outer.addProperty("time", now - 10);
        outer.addProperty("message", enc);

        SnapshotCommands.AuthStatus[] auth = new SnapshotCommands.AuthStatus[1];
        SnapshotCommands.CommandSpec spec = SnapshotCommands.CommandSpec.parseNtfyLine(
                outer.toString(), now, key, CMD_TOPIC, true, auth);
        assertNotNull(spec);
        assertTrue(spec.authenticatedE2e);
        assertEquals(SnapshotCommands.AuthStatus.AUTHENTICATED, auth[0]);

        // 2. Same valid encrypted open_driver_door delayed by 45s (> 30s entry window) -> dropped!
        JsonObject staleOuter = new JsonObject();
        staleOuter.addProperty("event", "message");
        staleOuter.addProperty("time", now - 45);
        staleOuter.addProperty("message", enc);
        assertNull(SnapshotCommands.CommandSpec.parseNtfyLine(
                staleOuter.toString(), now, key, CMD_TOPIC, true, auth));

        // 3. Unsigned plaintext command when strictAuth = true -> REJECTED_UNSIGNED
        JsonObject plainOuter = new JsonObject();
        plainOuter.addProperty("event", "message");
        plainOuter.addProperty("time", now);
        plainOuter.addProperty("message", "{\"cmd\":\"status\",\"reqId\":\"r2\",\"ts\":" + now + "}");
        assertNull(SnapshotCommands.CommandSpec.parseNtfyLine(
                plainOuter.toString(), now, key, CMD_TOPIC, true, auth));
        assertEquals(SnapshotCommands.AuthStatus.REJECTED_UNSIGNED, auth[0]);

        // 4. Tampered/wrong-key encrypted command -> REJECTED_BAD_SIG
        JsonObject badSigOuter = new JsonObject();
        badSigOuter.addProperty("event", "message");
        badSigOuter.addProperty("time", now);
        badSigOuter.addProperty("message", NtfyCrypto.encryptCommand(NtfyCrypto.generateKey(), CMD_TOPIC, inner));
        assertNull(SnapshotCommands.CommandSpec.parseNtfyLine(
                badSigOuter.toString(), now, key, CMD_TOPIC, false, auth));
        assertEquals(SnapshotCommands.AuthStatus.REJECTED_BAD_SIG, auth[0]);
    }

    @Test
    public void layer2PolicyAllowsRemoteParkedEntryAndBlocksUnsignedOrDriving() {
        // Parked + authenticated -> ALLOWED (supports Jarvis remote open door while locked w/ Sentry!)
        assertNull(SnapshotCommands.evaluateNtfyCarActionPolicy("open_driver_door", true, false));
        assertNull(SnapshotCommands.evaluateNtfyCarActionPolicy("window_vent", true, false));

        // Unsigned entry action over ntfy -> ALWAYS BLOCKED
        assertNotNull(SnapshotCommands.evaluateNtfyCarActionPolicy("open_driver_door", false, false));
        assertNotNull(SnapshotCommands.evaluateNtfyCarActionPolicy("window_open", false, false));

        // Driving + entry action over ntfy -> BLOCKED
        assertNotNull(SnapshotCommands.evaluateNtfyCarActionPolicy("open_driver_door", true, true));
        assertNotNull(SnapshotCommands.evaluateNtfyCarActionPolicy("open_frunk", true, true));

        // Non-entry action (e.g. close_doors / mirror_fold) -> allowed
        assertNull(SnapshotCommands.evaluateNtfyCarActionPolicy("close_doors", true, true));
    }

    @Test
    public void deepLinkWithKeyAppendsKeyParamWithoutBreakingPlainDeepLink() {
        String plain = NtfyRequest.deepLink("https://ntfy.sh", TOPIC, "ZeekrUnleashed Car");
        assertFalse(plain.contains("k="));

        String withKey = NtfyRequest.deepLinkWithKey("https://ntfy.sh", TOPIC, "ZeekrUnleashed Car", FIXED_KEY_B64);
        assertTrue(withKey.contains("&k=" + FIXED_KEY_B64));
    }
}
