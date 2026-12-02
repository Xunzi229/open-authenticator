package app.openauthenticator.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class UpdateChecker {
    static final String PROJECT_URL = "https://github.com/Xunzi229/open-authenticator";
    static final String LICENSE_URL = "https://opensource.org/license/mit/";
    static final String MIRROR_GH_PROXY = "https://gh-proxy.com/";
    static final String MIRROR_GHFAST = "https://ghfast.top/";
    static final String MIRROR_GHPROXY_NET = "https://ghproxy.net/";
    static final String DEFAULT_MIRROR = MIRROR_GH_PROXY;
    static final String[] BUILTIN_MIRRORS = {
            MIRROR_GH_PROXY,
            MIRROR_GHFAST,
            MIRROR_GHPROXY_NET,
    };

    private static final String LATEST_API = "https://api.github.com/repos/Xunzi229/open-authenticator/releases/latest";
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final Pattern VERSION = Pattern.compile("^[vV]?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([0-9A-Za-z.-]+))?(?:\\+.*)?$");
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build();

    static final class Result {
        final String latestVersion;
        final String releaseUrl;
        final String apkUrl;
        final String apkName;
        final boolean newer;

        Result(String latestVersion, String releaseUrl, String apkUrl, String apkName, boolean newer) {
            this.latestVersion = latestVersion;
            this.releaseUrl = releaseUrl;
            this.apkUrl = apkUrl == null ? "" : apkUrl;
            this.apkName = apkName == null ? "" : apkName;
            this.newer = newer;
        }
    }

    static Result check(String currentVersion) throws Exception {
        okhttp3.Request request = new okhttp3.Request.Builder()
                .url(LATEST_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "OpenAuthenticator-Android/" + currentVersion)
                .get()
                .build();
        try (okhttp3.Response response = CLIENT.newCall(request).execute()) {
            int status = response.code();
            if (status != 200) throw new IllegalStateException("GitHub 检查失败（HTTP " + status + "）");
            okhttp3.ResponseBody body = response.body();
            if (body == null) throw new IllegalStateException("更新信息为空");
            if (body.contentLength() > MAX_RESPONSE_BYTES) throw new IllegalStateException("更新信息过大");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (InputStream input = body.byteStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > MAX_RESPONSE_BYTES) throw new IllegalStateException("更新信息过大");
                    output.write(buffer, 0, count);
                }
            }
            return parseReleaseJson(currentVersion, output.toString(StandardCharsets.UTF_8.name()));
        }
    }

    static Result parseReleaseJson(String currentVersion, String rawJson) throws Exception {
        JSONObject release = new JSONObject(rawJson);
        String latest = release.getString("tag_name");
        String url = release.getString("html_url");
        URI target = new URI(url);
        if (!"https".equalsIgnoreCase(target.getScheme())
                || !"github.com".equalsIgnoreCase(target.getHost())
                || !target.getPath().startsWith("/Xunzi229/open-authenticator/releases/tag/"))
            throw new IllegalStateException("Release 地址无效");

        String apkUrl = "";
        String apkName = "";
        JSONArray assets = release.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String name = asset.optString("name");
                String download = asset.optString("browser_download_url");
                if (!name.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                if (!isValidDownloadUrl(download)) continue;
                boolean isDebug = name.toLowerCase(Locale.ROOT).contains("debug");
                if (apkUrl.isEmpty() || !isDebug) {
                    apkUrl = download;
                    apkName = name;
                    if (!isDebug) break;
                }
            }
        }
        return new Result(latest, url, apkUrl, apkName, compare(latest, currentVersion) > 0);
    }

    static boolean isSafeExternalUrl(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return false;
        try {
            URI uri = new URI(trimmed);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && !uri.getHost().isEmpty();
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isValidDownloadUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "github.com".equalsIgnoreCase(uri.getHost())
                    && uri.getPath() != null
                    && uri.getPath().startsWith("/Xunzi229/open-authenticator/releases/download/");
        } catch (Exception ignored) {
            return false;
        }
    }

    static String normalizeMirrorPrefix(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return "";
        String candidate = trimmed.contains("{url}") ? trimmed.replace("{url}", "https://github.com/") : trimmed;
        URI uri;
        try { uri = new URI(candidate); }
        catch (Exception error) { throw new IllegalArgumentException("镜像地址格式无效"); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty())
            throw new IllegalArgumentException("镜像地址需以 https:// 开头");
        if (trimmed.contains("{url}")) return trimmed;
        return trimmed.endsWith("/") ? trimmed : trimmed + "/";
    }

    static String downloadUrl(String apkUrl, boolean useMirror, String mirrorPrefix) {
        if (!isValidDownloadUrl(apkUrl)) throw new IllegalArgumentException("安装包地址无效");
        if (!useMirror) return apkUrl;
        String normalized = normalizeMirrorPrefix(mirrorPrefix);
        if (normalized.isEmpty()) return apkUrl;
        if (normalized.contains("{url}")) return normalized.replace("{url}", apkUrl);
        return normalized + apkUrl;
    }

    static String mirrorDisplayName(String prefix) {
        if (prefix == null || prefix.trim().isEmpty()) return "GitHub 官方源";
        String normalized;
        try { normalized = normalizeMirrorPrefix(prefix); }
        catch (Exception ignored) { return prefix.trim(); }
        if (MIRROR_GH_PROXY.equals(normalized)) return "GitHub 镜像 · gh-proxy.com";
        if (MIRROR_GHFAST.equals(normalized)) return "GitHub 镜像 · ghfast.top";
        if (MIRROR_GHPROXY_NET.equals(normalized)) return "GitHub 镜像 · ghproxy.net";
        try {
            String host = new URI(normalized.replace("{url}", "https://github.com/")).getHost();
            if (host != null && !host.isEmpty()) return "自定义镜像 · " + host;
        } catch (Exception ignored) {}
        return normalized;
    }

    static int compare(String first, String second) {
        Matcher a = versionMatch(first), b = versionMatch(second);
        for (int i = 1; i <= 3; i++) {
            int result = Long.compare(Long.parseLong(a.group(i)), Long.parseLong(b.group(i)));
            if (result != 0) return result;
        }
        boolean aPre = a.group(4) != null && !a.group(4).isEmpty();
        boolean bPre = b.group(4) != null && !b.group(4).isEmpty();
        if (aPre != bPre) return aPre ? -1 : 1;
        return 0;
    }

    private static Matcher versionMatch(String version) {
        Matcher match = VERSION.matcher(version.trim());
        if (!match.matches()) throw new IllegalArgumentException("版本号格式无效：" + version);
        return match;
    }
}
