package app.openauthenticator.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

public final class UpdateCheckerTest {
    @Test public void comparesGitHubTagsToInstalledVersion() {
        assertTrue(UpdateChecker.compare("v1.0.9", "1.0.8") > 0);
        assertEquals(0, UpdateChecker.compare("v1.0.8", "1.0.8"));
        assertTrue(UpdateChecker.compare("v1.0.7", "1.0.8") < 0);
        assertTrue(UpdateChecker.compare("v1.1.0", "1.0.9") > 0);
        assertTrue(UpdateChecker.compare("v1.0.10", "1.0.10-1") > 0);
        assertTrue(UpdateChecker.compare("1.0.10-1", "v1.0.10") < 0);
    }

    @Test public void parsesApkAssetAndPrefersReleaseApk() throws Exception {
        String json = "{"
                + "\"tag_name\":\"v1.0.10\","
                + "\"html_url\":\"https://github.com/Xunzi229/open-authenticator/releases/tag/v1.0.10\","
                + "\"assets\":["
                + "{\"name\":\"Authenticator_1.0.10_windows_x64.msi\",\"browser_download_url\":\"https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.10/Authenticator_1.0.10_windows_x64.msi\"},"
                + "{\"name\":\"Authenticator_1.0.10_android_debug.apk\",\"browser_download_url\":\"https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.10/Authenticator_1.0.10_android_debug.apk\"},"
                + "{\"name\":\"Authenticator_1.0.10_android.apk\",\"browser_download_url\":\"https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.10/Authenticator_1.0.10_android.apk\"}"
                + "]}";
        UpdateChecker.Result result = UpdateChecker.parseReleaseJson("1.0.9", json);
        assertTrue(result.newer);
        assertEquals("v1.0.10", result.latestVersion);
        assertEquals("Authenticator_1.0.10_android.apk", result.apkName);
        assertEquals("https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.10/Authenticator_1.0.10_android.apk", result.apkUrl);
        assertFalse(UpdateChecker.parseReleaseJson("1.0.10", json).newer);
    }

    @Test public void buildsMirrorAndOfficialDownloadUrls() {
        String apk = "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.10/Authenticator_1.0.10_android.apk";
        assertEquals(apk, UpdateChecker.downloadUrl(apk, false, UpdateChecker.MIRROR_GH_PROXY));
        assertEquals("https://gh-proxy.com/" + apk, UpdateChecker.downloadUrl(apk, true, "https://gh-proxy.com"));
        assertEquals("https://ghfast.top/" + apk, UpdateChecker.downloadUrl(apk, true, UpdateChecker.MIRROR_GHFAST));
        assertEquals("https://mirror.example.com/?target=" + apk,
                UpdateChecker.downloadUrl(apk, true, "https://mirror.example.com/?target={url}"));
        try {
            UpdateChecker.normalizeMirrorPrefix("http://insecure.example.com/");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("镜像地址需以 https:// 开头", expected.getMessage());
        }
    }

    @Test public void validatesSafeExternalUrls() {
        assertTrue(UpdateChecker.isSafeExternalUrl("https://github.com/Xunzi229/open-authenticator"));
        assertTrue(UpdateChecker.isSafeExternalUrl(" https://opensource.org/license/mit/ "));
        assertFalse(UpdateChecker.isSafeExternalUrl("http://example.com/"));
        assertFalse(UpdateChecker.isSafeExternalUrl("javascript:alert(1)"));
        assertFalse(UpdateChecker.isSafeExternalUrl(""));
        assertFalse(UpdateChecker.isSafeExternalUrl(null));
    }
}
