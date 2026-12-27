/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.alarm.ntfy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end authenticated encryption (AES-256-GCM) for the ZeekrUnleashed <-> ZeekrUnleashed Car
 * ntfy bridge (protocol {@code ZUE2}).
 *
 * <p>Wire format matches Kotlin {@code com.openzeekr.app.sentryntfy.NtfyCrypto} byte-for-byte:
 * <ul>
 *   <li>Master pairing key: 32 random bytes encoded as 43-char URL-safe Base64 without padding.</li>
 *   <li>Domain-separated 256-bit subkeys: {@code HMAC-SHA256(masterKey, domain)} for
 *       {@code "zue2:cmd"}, {@code "zue2:reply"}, and {@code "zue2:media"}.</li>
 *   <li>Text envelopes: {@code {"zue":2,"iv":"<b64url 12B>","ct":"<b64url ct+16B tag>"}} with
 *       AAD {@code "<domain>|<topic>"}.</li>
 *   <li>Binary media (Sentry JPEG / USB photo / WAV): {@code "ZUE2" (4B) || iv (12B) || ct+16B tag}
 *       with AAD {@code "zue2:media|<topic>"}.</li>
 * </ul>
 */
public final class NtfyCrypto {

    public static final int KEY_BYTES = 32;
    public static final int IV_BYTES = 12;
    public static final int GCM_TAG_BITS = 128;
    public static final int GCM_TAG_BYTES = 16;

    public static final String DOMAIN_CMD = "zue2:cmd";
    public static final String DOMAIN_REPLY = "zue2:reply";
    public static final String DOMAIN_MEDIA = "zue2:media";

    public static final byte[] MEDIA_MAGIC = new byte[]{'Z', 'U', 'E', '2'};

    private static final SecureRandom RANDOM = new SecureRandom();

    private NtfyCrypto() {
    }

    /** Generates a fresh 256-bit random pairing key encoded as unpadded base64url (43 chars). */
    public static String generateKey() {
        byte[] raw = new byte[KEY_BYTES];
        RANDOM.nextBytes(raw);
        return b64UrlEncode(raw);
    }

    /** True iff {@code keyB64} decodes cleanly to exactly 32 raw key bytes. */
    public static boolean isValidKey(String keyB64) {
        return decodeKey(keyB64) != null;
    }

    /** True if {@code text} looks like a {@code {"zue":2,...}} encrypted JSON envelope. */
    public static boolean isEncryptedEnvelope(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (!t.startsWith("{") || !t.contains("\"zue\"")) return false;
        try {
            JsonElement el = JsonParser.parseString(t);
            if (!el.isJsonObject()) return false;
            JsonObject obj = el.getAsJsonObject();
            JsonElement ver = obj.get("zue");
            return ver != null && ver.isJsonPrimitive() && ver.getAsInt() == 2
                    && obj.has("iv") && obj.has("ct");
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** True if {@code bytes} starts with the 4-byte {@code "ZUE2"} encrypted media header. */
    public static boolean isEncryptedMedia(byte[] bytes) {
        return bytes != null && bytes.length >= MEDIA_MAGIC.length + IV_BYTES + GCM_TAG_BYTES
                && bytes[0] == MEDIA_MAGIC[0]
                && bytes[1] == MEDIA_MAGIC[1]
                && bytes[2] == MEDIA_MAGIC[2]
                && bytes[3] == MEDIA_MAGIC[3];
    }

    public static String encryptCommand(String keyB64, String cmdTopic, String plainJson) {
        return encryptText(keyB64, DOMAIN_CMD, cmdTopic, plainJson, randomIv());
    }

    public static String decryptCommand(String keyB64, String cmdTopic, String wireJson) {
        return decryptText(keyB64, DOMAIN_CMD, cmdTopic, wireJson);
    }

    public static String encryptReply(String keyB64, String topic, String plainText) {
        return encryptText(keyB64, DOMAIN_REPLY, topic, plainText, randomIv());
    }

    public static String decryptReply(String keyB64, String topic, String wireText) {
        return decryptText(keyB64, DOMAIN_REPLY, topic, wireText);
    }

    public static byte[] encryptMedia(String keyB64, String topic, byte[] plainBytes) {
        return encryptMediaWithIv(keyB64, topic, plainBytes, randomIv());
    }

    public static byte[] decryptMedia(String keyB64, String topic, byte[] wireBytes) {
        if (!isEncryptedMedia(wireBytes)) return null;
        byte[] master = decodeKey(keyB64);
        if (master == null || topic == null || topic.trim().isEmpty()) return null;
        try {
            byte[] subkey = deriveSubkey(master, DOMAIN_MEDIA);
            byte[] iv = Arrays.copyOfRange(wireBytes, MEDIA_MAGIC.length, MEDIA_MAGIC.length + IV_BYTES);
            int ctOffset = MEDIA_MAGIC.length + IV_BYTES;
            int ctLen = wireBytes.length - ctOffset;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(subkey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(DOMAIN_MEDIA, topic));
            return cipher.doFinal(wireBytes, ctOffset, ctLen);
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    /** Deterministic helper exposed for cross-platform (Java <-> Kotlin) test vectors. */
    public static String encryptTextWithIv(String keyB64, String domain, String topic, String plainText, byte[] iv) {
        return encryptText(keyB64, domain, topic, plainText, iv);
    }

    /** Deterministic helper exposed for cross-platform (Java <-> Kotlin) test vectors. */
    public static byte[] encryptMediaWithIv(String keyB64, String topic, byte[] plainBytes, byte[] iv) {
        byte[] master = decodeKey(keyB64);
        if (master == null || plainBytes == null || topic == null || topic.trim().isEmpty()
                || iv == null || iv.length != IV_BYTES) {
            return null;
        }
        try {
            byte[] subkey = deriveSubkey(master, DOMAIN_MEDIA);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(subkey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(DOMAIN_MEDIA, topic));
            byte[] ct = cipher.doFinal(plainBytes);
            byte[] out = new byte[MEDIA_MAGIC.length + IV_BYTES + ct.length];
            System.arraycopy(MEDIA_MAGIC, 0, out, 0, MEDIA_MAGIC.length);
            System.arraycopy(iv, 0, out, MEDIA_MAGIC.length, IV_BYTES);
            System.arraycopy(ct, 0, out, MEDIA_MAGIC.length + IV_BYTES, ct.length);
            return out;
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    private static String encryptText(String keyB64, String domain, String topic, String plainText, byte[] iv) {
        byte[] master = decodeKey(keyB64);
        if (master == null || plainText == null || topic == null || topic.trim().isEmpty()
                || iv == null || iv.length != IV_BYTES) {
            return null;
        }
        try {
            byte[] subkey = deriveSubkey(master, domain);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(subkey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(domain, topic));
            byte[] ct = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            JsonObject env = new JsonObject();
            env.addProperty("zue", 2);
            env.addProperty("iv", b64UrlEncode(iv));
            env.addProperty("ct", b64UrlEncode(ct));
            return env.toString();
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    private static String decryptText(String keyB64, String domain, String topic, String wireJson) {
        byte[] master = decodeKey(keyB64);
        if (master == null || wireJson == null || topic == null || topic.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement el = JsonParser.parseString(wireJson.trim());
            if (!el.isJsonObject()) return null;
            JsonObject env = el.getAsJsonObject();
            JsonElement ver = env.get("zue");
            if (ver == null || !ver.isJsonPrimitive() || ver.getAsInt() != 2) return null;
            JsonElement ivEl = env.get("iv");
            JsonElement ctEl = env.get("ct");
            if (ivEl == null || ctEl == null || !ivEl.isJsonPrimitive() || !ctEl.isJsonPrimitive()) return null;
            byte[] iv = b64UrlDecode(ivEl.getAsString());
            byte[] ct = b64UrlDecode(ctEl.getAsString());
            if (iv == null || iv.length != IV_BYTES || ct == null || ct.length < GCM_TAG_BYTES) return null;

            byte[] subkey = deriveSubkey(master, domain);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(subkey, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(aadBytes(domain, topic));
            byte[] plain = cipher.doFinal(ct);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    static byte[] deriveSubkey(byte[] masterKey, String domain) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(masterKey, "HmacSHA256"));
        return mac.doFinal(domain.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] aadBytes(String domain, String topic) {
        return (domain + "|" + topic.trim()).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] randomIv() {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        return iv;
    }

    private static byte[] decodeKey(String keyB64) {
        if (keyB64 == null) return null;
        String trimmed = keyB64.trim();
        if (trimmed.isEmpty()) return null;
        byte[] raw = b64UrlDecode(trimmed);
        return (raw != null && raw.length == KEY_BYTES) ? raw : null;
    }

    private static String b64UrlEncode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] b64UrlDecode(String s) {
        try {
            return Base64.getUrlDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
