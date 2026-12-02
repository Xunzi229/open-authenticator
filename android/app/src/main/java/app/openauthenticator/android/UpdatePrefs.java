package app.openauthenticator.android;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Persists update check results and download mirror preferences. */
final class UpdatePrefs {
    private static final String KEY_USE_MIRROR = "update_use_mirror";
    private static final String KEY_MIRROR_PREFIX = "update_mirror_prefix";
    private static final String KEY_CUSTOM_MIRRORS = "update_custom_mirrors";
    private static final String KEY_LATEST_VERSION = "update_latest_version";
    private static final String KEY_RELEASE_URL = "update_release_url";
    private static final String KEY_APK_URL = "update_apk_url";
    private static final String KEY_APK_NAME = "update_apk_name";

    boolean useMirror = false;
    String mirrorPrefix = UpdateChecker.DEFAULT_MIRROR;
    final List<String> customMirrors = new ArrayList<>();
    UpdateChecker.Result result;
    String message = "";
    boolean checking;
    boolean autoChecked;

    boolean hasAvailableUpdate() {
        return result != null && result.newer;
    }

    boolean isBuiltinMirror(String prefix) {
        for (String item : UpdateChecker.BUILTIN_MIRRORS) {
            if (item.equals(prefix)) return true;
        }
        return false;
    }

    void load(SharedPreferences prefs, String currentVersion) {
        useMirror = prefs.getBoolean(KEY_USE_MIRROR, false);
        String savedMirror = prefs.getString(KEY_MIRROR_PREFIX, UpdateChecker.DEFAULT_MIRROR);
        try {
            String normalized = UpdateChecker.normalizeMirrorPrefix(savedMirror);
            mirrorPrefix = normalized.isEmpty() ? UpdateChecker.DEFAULT_MIRROR : normalized;
        } catch (Exception ignored) {
            mirrorPrefix = UpdateChecker.DEFAULT_MIRROR;
        }
        customMirrors.clear();
        String savedCustom = prefs.getString(KEY_CUSTOM_MIRRORS, "");
        for (String line : savedCustom.split("\n")) {
            try {
                String normalized = UpdateChecker.normalizeMirrorPrefix(line);
                if (!normalized.isEmpty() && !isBuiltinMirror(normalized) && !customMirrors.contains(normalized)) {
                    customMirrors.add(normalized);
                }
            } catch (Exception ignored) {}
        }
        String cachedVersion = prefs.getString(KEY_LATEST_VERSION, "");
        String cachedReleaseUrl = prefs.getString(KEY_RELEASE_URL, "");
        String cachedApkUrl = prefs.getString(KEY_APK_URL, "");
        String cachedApkName = prefs.getString(KEY_APK_NAME, "");
        if (!cachedVersion.isEmpty() && !cachedReleaseUrl.isEmpty()) {
            try {
                if (UpdateChecker.compare(cachedVersion, currentVersion) > 0) {
                    result = new UpdateChecker.Result(cachedVersion, cachedReleaseUrl, cachedApkUrl, cachedApkName, true);
                    message = "发现新版本 " + cachedVersion;
                } else {
                    clearCache(prefs);
                }
            } catch (Exception ignored) {
                clearCache(prefs);
            }
        }
    }

    void saveMirrorPrefs(SharedPreferences prefs) {
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < customMirrors.size(); i++) {
            if (i > 0) joined.append('\n');
            joined.append(customMirrors.get(i));
        }
        prefs.edit()
                .putBoolean(KEY_USE_MIRROR, useMirror)
                .putString(KEY_MIRROR_PREFIX, mirrorPrefix)
                .putString(KEY_CUSTOM_MIRRORS, joined.toString())
                .apply();
    }

    String addCustomMirror(SharedPreferences prefs, String raw) {
        String normalized = UpdateChecker.normalizeMirrorPrefix(raw);
        if (!normalized.isEmpty() && !isBuiltinMirror(normalized) && !customMirrors.contains(normalized)) {
            customMirrors.add(normalized);
        }
        mirrorPrefix = normalized;
        useMirror = true;
        saveMirrorPrefs(prefs);
        return normalized;
    }

    void cacheResult(SharedPreferences prefs, UpdateChecker.Result found) {
        if (found != null && found.newer) {
            prefs.edit()
                    .putString(KEY_LATEST_VERSION, found.latestVersion)
                    .putString(KEY_RELEASE_URL, found.releaseUrl)
                    .putString(KEY_APK_URL, found.apkUrl)
                    .putString(KEY_APK_NAME, found.apkName)
                    .apply();
        } else {
            clearCache(prefs);
        }
    }

    void clearCache(SharedPreferences prefs) {
        prefs.edit()
                .remove(KEY_LATEST_VERSION)
                .remove(KEY_RELEASE_URL)
                .remove(KEY_APK_URL)
                .remove(KEY_APK_NAME)
                .apply();
    }
}
