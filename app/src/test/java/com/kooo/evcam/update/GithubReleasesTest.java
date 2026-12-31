package com.kooo.evcam.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GithubReleasesTest {

    @Test
    public void prefersZeekrUnleashedCarApkOverLegacyZeekrShortcutApk() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject()
                        .put("name", "radxa-bt-hud-arm64")
                        .put("browser_download_url", "https://example.com/radxa-bt-hud-arm64")
                        .put("size", 2186008L))
                .put(new JSONObject()
                        .put("name", "ZeekrShortcut-dev.apk")
                        .put("browser_download_url", "https://example.com/ZeekrShortcut-dev.apk")
                        .put("size", 25736384L))
                .put(new JSONObject()
                        .put("name", "ZeekrUnleashedCar-dev.apk")
                        .put("browser_download_url", "https://example.com/ZeekrUnleashedCar-dev.apk")
                        .put("size", 25768458L));

        JSONObject releaseJson = new JSONObject()
                .put("tag_name", "dev-latest")
                .put("html_url", "https://github.com/danielnzlz01/zeekr-unleashed-car/releases/tag/dev-latest")
                .put("body", "notes")
                .put("assets", assets);

        GithubReleases.Release release = GithubReleases.toRelease(releaseJson);
        assertNotNull(release);
        assertEquals("ZeekrUnleashedCar-dev.apk", release.apkName);
        assertEquals("https://example.com/ZeekrUnleashedCar-dev.apk", release.apkUrl);
    }

    @Test
    public void fallsBackToFirstApkWhenOnlyLegacyNameExists() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject()
                        .put("name", "ZeekrShortcut-4.25.5.56-alpha.apk")
                        .put("browser_download_url", "https://example.com/ZeekrShortcut-4.25.5.56-alpha.apk")
                        .put("size", 25000000L));

        JSONObject releaseJson = new JSONObject()
                .put("tag_name", "v4.25.5.56-alpha")
                .put("assets", assets);

        GithubReleases.Release release = GithubReleases.toRelease(releaseJson);
        assertNotNull(release);
        assertEquals("ZeekrShortcut-4.25.5.56-alpha.apk", release.apkName);
    }

    @Test
    public void returnsNullWhenNoApkAssetExists() throws Exception {
        JSONArray assets = new JSONArray()
                .put(new JSONObject()
                        .put("name", "radxa-bt-hud-arm64")
                        .put("browser_download_url", "https://example.com/radxa-bt-hud-arm64"));

        JSONObject releaseJson = new JSONObject()
                .put("tag_name", "dev-latest")
                .put("assets", assets);

        assertNull(GithubReleases.toRelease(releaseJson));
    }
}
