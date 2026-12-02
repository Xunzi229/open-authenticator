package app.openauthenticator.android;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Arrays;

final class VaultStore {
    private static final int MAX_BACKUPS = 20;
    private static final int MAX_ACCOUNTS = 10000;

    static final class MergeResult {
        final int added;
        final int updated;
        final int total;

        MergeResult(int added, int updated, int total) {
            this.added = added;
            this.updated = updated;
            this.total = total;
        }
    }

    private final File file;
    private final android.content.SharedPreferences deviceUnlock;
    private JSONObject payload;
    private String password;
    private long activeAt;
    private int failures;

    VaultStore(Context context) {
        file = new File(context.getFilesDir(), "vault.enc");
        deviceUnlock = context.getSharedPreferences("device_unlock", Context.MODE_PRIVATE);
    }
    boolean exists() { return file.isFile() && file.length() > 0; }
    boolean unlocked() { return payload != null && password != null; }
    void lock() { payload = null; password = null; }
    void touch() { activeAt = System.currentTimeMillis(); }

    void checkLock() {
        if (!unlocked()) throw new IllegalStateException("保险库已锁定");
        checkTimeout();
        touch();
    }

    void checkTimeout() {
        if (!unlocked()) throw new IllegalStateException("保险库已锁定");
        long seconds = settings().optLong("autolock_seconds", 180);
        if (!deviceUnlock.contains("direct") && seconds > 0 && System.currentTimeMillis() - activeAt > seconds * 1000) {
            lock(); throw new IllegalStateException("保险库已自动锁定");
        }
    }

    void setup(String newPassword) throws Exception {
        if (exists()) throw new IllegalStateException("保险库已存在");
        if (newPassword.codePointCount(0, newPassword.length()) < 8) throw new IllegalArgumentException("主密码至少 8 位");
        JSONObject initial = VaultCodec.empty();
        save(initial, newPassword);
        payload = initial; password = newPassword; touch();
    }

    void unlock(String candidate) throws Exception {
        if (!exists()) throw new IllegalStateException("还没有保险库");
        if (candidate == null || candidate.isEmpty()) throw new IllegalArgumentException("请输入主密码");
        if (file.length() > VaultCodec.LIMIT) throw new IllegalArgumentException("保险库文件过大");
        if (failures > 0) Thread.sleep(Math.min(4000, 350L << Math.min(failures, 4)));
        try {
            JSONObject decoded = VaultCodec.decrypt(Files.readAllBytes(file.toPath()), candidate);
            payload = decoded; password = candidate; failures = 0; touch();
        } catch (Exception error) { failures++; throw error; }
    }

    void verifyPassword(String candidate) throws Exception {
        if (!exists()) throw new IllegalStateException("还没有保险库");
        if (candidate == null || candidate.isEmpty()) throw new IllegalArgumentException("请输入主密码");
        if (failures > 0) Thread.sleep(Math.min(4000, 350L << Math.min(failures, 4)));
        try {
            VaultCodec.decrypt(Files.readAllBytes(file.toPath()), candidate);
            failures = 0;
        } catch (Exception error) {
            failures++;
            throw new IllegalArgumentException("当前主密码错误");
        }
    }

    JSONObject data() { checkLock(); return payload; }
    JSONObject settings() { return payload.optJSONObject("settings") == null ? new JSONObject() : payload.optJSONObject("settings"); }
    JSONArray accounts() { return data().optJSONArray("accounts"); }
    byte[] encryptedBytes() throws Exception { checkLock(); if (file.length() > VaultCodec.LIMIT) throw new IllegalArgumentException("保险库文件过大"); return Files.readAllBytes(file.toPath()); }

    void updateSettings(JSONObject settings) throws Exception {
        checkLock();
        JSONObject next = new JSONObject(payload.toString());
        next.put("settings", settings);
        commit(next);
    }

    void upsert(JSONObject account) throws Exception {
        checkLock();
        JSONObject next = new JSONObject(payload.toString());
        JSONArray accounts = next.getJSONArray("accounts");
        normalizeAccount(account);
        String id = account.optString("id");
        int index = -1; for (int i = 0; i < accounts.length(); i++) if (accounts.getJSONObject(i).getString("id").equals(id)) index = i;
        if (index >= 0) accounts.put(index, account); else accounts.put(account);
        commit(next);
    }

    private void normalizeAccount(JSONObject account) throws Exception {
        String id = account.optString("id");
        if (id.isEmpty()) {
            byte[] random = new byte[16]; new SecureRandom().nextBytes(random);
            StringBuilder hex = new StringBuilder(); for (byte b : random) hex.append(String.format("%02x", b & 255));
            id = hex.toString(); account.put("id", id);
        }
        String secret = Totp.normalize(account.getString("secret"));
        String algorithm = account.getString("algorithm").toUpperCase(java.util.Locale.ROOT).replace("-", "");
        int digits = account.getInt("digits"); long period = account.getLong("period");
        Totp.validate(secret, algorithm, digits, period);
        account.put("secret", secret).put("algorithm", algorithm);
        for (String field : new String[]{"issuer", "name", "email", "notes"}) account.put(field, account.optString(field).trim());
        if (account.optString("issuer").isEmpty() && account.optString("name").isEmpty()) throw new IllegalArgumentException("请填写名称或发行方");
        long now = System.currentTimeMillis() / 1000;
        account.put("created", account.optLong("created") == 0 ? now : account.optLong("created")).put("updated", now);
    }

    int importAccounts(java.util.List<JSONObject> imported) throws Exception {
        checkLock();
        JSONObject next = new JSONObject(payload.toString());
        JSONArray current = next.getJSONArray("accounts");
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < current.length(); i++) seen.add(duplicateKey(current.getJSONObject(i)));
        int added = 0;
        for (JSONObject item : imported) {
            normalizeAccount(item);
            if (seen.add(duplicateKey(item))) { current.put(item); added++; }
        }
        if (added > 0) commit(next);
        return added;
    }

    private static String duplicateKey(JSONObject a) {
        return a.optString("issuer").toLowerCase(java.util.Locale.ROOT) + "\u0000" + a.optString("secret") + "\u0000"
                + a.optString("algorithm") + "\u0000" + a.optInt("digits") + "\u0000" + a.optLong("period");
    }

    private static long earliestNonZero(long a, long b) {
        if (a <= 0) return b;
        if (b <= 0) return a;
        return Math.min(a, b);
    }

    static MergeResult mergeAccountArrays(JSONArray local, JSONArray remote) throws Exception {
        int added = 0;
        int updated = 0;
        for (int i = 0; i < remote.length(); i++) {
            JSONObject r = remote.getJSONObject(i);
            String remoteId = r.optString("id");
            String remoteKey = duplicateKey(r);
            int matched = -1;
            for (int j = 0; j < local.length(); j++) {
                if (local.getJSONObject(j).optString("id").equals(remoteId)) {
                    matched = j;
                    break;
                }
            }
            if (matched < 0) {
                for (int j = 0; j < local.length(); j++) {
                    if (duplicateKey(local.getJSONObject(j)).equals(remoteKey)) {
                        matched = j;
                        break;
                    }
                }
            }
            if (matched >= 0) {
                JSONObject existing = local.getJSONObject(matched);
                if (r.optLong("updated") > existing.optLong("updated")) {
                    JSONObject next = new JSONObject(r.toString());
                    next.put("id", existing.optString("id"));
                    next.put("created", earliestNonZero(existing.optLong("created"), r.optLong("created")));
                    local.put(matched, next);
                    updated++;
                }
            } else {
                local.put(new JSONObject(r.toString()));
                added++;
            }
        }
        if (local.length() > MAX_ACCOUNTS) throw new IllegalArgumentException("账号数量已达到上限");
        return new MergeResult(added, updated, local.length());
    }

    void delete(String id) throws Exception {
        checkLock(); JSONObject next = new JSONObject(payload.toString()); JSONArray old = next.getJSONArray("accounts"), fresh = new JSONArray();
        for (int i = 0; i < old.length(); i++) if (!old.getJSONObject(i).getString("id").equals(id)) fresh.put(old.getJSONObject(i));
        if (fresh.length() == old.length()) throw new IllegalArgumentException("账号不存在");
        next.put("accounts", fresh); commit(next);
    }

    void changePassword(String oldPassword, String newPassword) throws Exception {
        checkLock();
        if (!password.equals(oldPassword)) throw new IllegalArgumentException("当前密码错误");
        if (newPassword.codePointCount(0, newPassword.length()) < 8) throw new IllegalArgumentException("新密码至少 8 位");
        save(payload, newPassword); password = newPassword; touch();
    }

    private static JSONObject decryptRemote(byte[] blob, String remotePassword, String authErrorMessage) throws Exception {
        try {
            return VaultCodec.decrypt(blob, remotePassword);
        } catch (IllegalArgumentException error) {
            if ("主密码错误".equals(error.getMessage()))
                throw new IllegalArgumentException(authErrorMessage);
            throw error;
        }
    }

    boolean replaceRemote(byte[] blob, String etag) throws Exception {
        return replaceRemote(blob, null, etag);
    }

    boolean replaceRemote(byte[] blob, String remotePassword, String etag) throws Exception {
        checkLock();
        String effectivePassword = (remotePassword == null || remotePassword.isEmpty()) ? password : remotePassword;
        boolean passwordChanged = !effectivePassword.equals(password);
        JSONObject remote = decryptRemote(
                blob,
                effectivePassword,
                passwordChanged ? "远程文件无法用提供的主密码解密" : "远程文件无法用当前密码解密");
        JSONObject current = settings(), received = remote.optJSONObject("settings");
        if (received == null) received = new JSONObject();
        for (String field : new String[]{"webdav_url", "webdav_user", "webdav_password", "webdav_path"}) received.put(field, current.optString(field));
        received.put("webdav_etag", etag);
        remote.put("settings", received);
        backup(); save(remote, effectivePassword); payload = remote; password = effectivePassword; touch();
        return passwordChanged;
    }

    MergeResult mergeRemote(byte[] blob, String etag) throws Exception {
        return mergeRemote(blob, null, etag);
    }

    MergeResult mergeRemote(byte[] blob, String remotePassword, String etag) throws Exception {
        checkLock();
        String effectivePassword = (remotePassword == null || remotePassword.isEmpty()) ? password : remotePassword;
        boolean customPassword = !effectivePassword.equals(password);
        JSONObject remote = decryptRemote(
                blob,
                effectivePassword,
                customPassword ? "远程文件无法用提供的主密码解密" : "远程文件无法用当前密码解密");
        JSONObject next = new JSONObject(payload.toString());
        MergeResult result = mergeAccountArrays(next.getJSONArray("accounts"), remote.getJSONArray("accounts"));
        JSONObject nextSettings = next.optJSONObject("settings");
        if (nextSettings == null) {
            nextSettings = new JSONObject();
            next.put("settings", nextSettings);
        }
        nextSettings.put("webdav_etag", etag);
        VaultCodec.validate(next);
        backup();
        save(next, password);
        payload = next;
        touch();
        return result;
    }

    void restoreFirst(byte[] blob, String masterPassword, String url, String user, String pass, String path, String etag) throws Exception {
        if (exists()) throw new IllegalStateException("本地保险库已存在");
        if (masterPassword == null || masterPassword.isEmpty()) throw new IllegalArgumentException("请输入保险库主密码");
        JSONObject remote = VaultCodec.decrypt(blob, masterPassword);
        JSONObject settings = remote.optJSONObject("settings"); if (settings == null) settings = new JSONObject();
        settings.put("webdav_url", url).put("webdav_user", user).put("webdav_password", pass)
                .put("webdav_path", path).put("webdav_etag", etag);
        remote.put("settings", settings);
        save(remote, masterPassword); payload = remote; password = masterPassword; touch();
    }

    void setEtag(String etag) throws Exception {
        checkLock(); JSONObject next = new JSONObject(payload.toString()); next.getJSONObject("settings").put("webdav_etag", etag); commit(next);
    }

    private void commit(JSONObject next) throws Exception { VaultCodec.validate(next); save(next, password); payload = next; touch(); }
    private void save(JSONObject next, String pass) throws Exception {
        byte[] blob = VaultCodec.encrypt(next, pass);
        AtomicFile atomic = new AtomicFile(file); FileOutputStream stream = atomic.startWrite();
        try { stream.write(blob); atomic.finishWrite(stream); } catch (Exception error) { atomic.failWrite(stream); throw error; }
        Arrays.fill(blob, (byte) 0);
    }
    private void backup() throws Exception {
        if (!exists()) return;
        File dir = new File(file.getParentFile(), "backups"); if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("无法建立备份目录");
        byte[] random = new byte[4];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) hex.append(String.format("%02x", b & 255));
        Files.copy(file.toPath(), new File(dir, "vault-" + System.currentTimeMillis() + "-" + hex + ".enc").toPath());
        pruneBackups(dir, MAX_BACKUPS);
    }

    static void pruneBackups(File dir, int keep) {
        File[] list = dir.listFiles(f -> f.isFile() && f.getName().startsWith("vault-") && f.getName().endsWith(".enc"));
        if (list == null || list.length <= keep) return;
        Arrays.sort(list, (a, b) -> {
            int cmp = Long.compare(parseBackupTimestamp(b), parseBackupTimestamp(a));
            if (cmp != 0) return cmp;
            cmp = Long.compare(b.lastModified(), a.lastModified());
            return cmp != 0 ? cmp : b.getName().compareTo(a.getName());
        });
        for (int i = keep; i < list.length; i++) {
            //noinspection ResultOfMethodCallIgnored
            list[i].delete();
        }
    }

    private static long parseBackupTimestamp(File file) {
        String name = file.getName();
        if (!name.startsWith("vault-")) return file.lastModified();
        String rest = name.substring("vault-".length());
        int dash = rest.indexOf('-');
        int dot = rest.indexOf('.');
        int end = dash >= 0 ? dash : (dot >= 0 ? dot : rest.length());
        try {
            return Long.parseLong(rest.substring(0, end));
        } catch (NumberFormatException ignored) {
            return file.lastModified();
        }
    }
}
