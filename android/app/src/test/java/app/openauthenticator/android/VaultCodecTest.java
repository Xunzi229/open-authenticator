package app.openauthenticator.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;

public final class VaultCodecTest {
    @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();
    @Test public void rejectsEmptyPasswordWithFriendlyMessage() throws Exception {
        byte[] blob = VaultCodec.encrypt(VaultCodec.empty(), "correct-pass");
        try {
            VaultCodec.decrypt(blob, "");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException error) {
            assertEquals("请输入主密码", error.getMessage());
        }
    }

    @Test public void rejectsWrongPasswordWithFriendlyMessage() throws Exception {
        byte[] blob = VaultCodec.encrypt(VaultCodec.empty(), "correct-pass");
        try {
            VaultCodec.decrypt(blob, "wrong-pass");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException error) {
            assertEquals("主密码错误", error.getMessage());
        }
    }

    @Test public void roundTripsWithCorrectPassword() throws Exception {
        byte[] blob = VaultCodec.encrypt(VaultCodec.empty(), "correct-pass");
        JSONObject decoded = VaultCodec.decrypt(blob, "correct-pass");
        assertEquals(1, decoded.getInt("version"));
    }

    private static JSONObject account(String id, String issuer, String name, String secret, long created, long updated) throws Exception {
        return new JSONObject()
                .put("id", id)
                .put("issuer", issuer)
                .put("name", name)
                .put("email", "")
                .put("notes", "")
                .put("secret", secret)
                .put("algorithm", "SHA1")
                .put("digits", 6)
                .put("period", 30)
                .put("created", created)
                .put("updated", updated);
    }

    @Test public void mergeAccountArraysCombinesAndPrefersNewerEdits() throws Exception {
        JSONArray local = new JSONArray()
                .put(account("shared-1", "GitHub", "local-old", "JBSWY3DPEHPK3PXP", 80, 150))
                .put(account("shared-2", "Google", "local-new", "KRSXG5CTMVRXEZLU", 100, 300))
                .put(account("local-only", "Local", "user1", "ONSWG4TFOQ======", 110, 110));

        JSONArray remote = new JSONArray()
                .put(account("shared-1", "GitHub", "remote-new", "JBSWY3DPEHPK3PXP", 100, 200))
                .put(account("shared-2", "Google", "remote-old", "KRSXG5CTMVRXEZLU", 100, 120))
                .put(account("remote-only", "Cloudflare", "user2", "MFRGGZDFMZTWQ2LK", 150, 150))
                .put(account("dup-id", "Local", "dup", "ONSWG4TFOQ======", 110, 110));

        VaultStore.MergeResult res = VaultStore.mergeAccountArrays(local, remote);
        assertEquals(1, res.added);
        assertEquals(1, res.updated);
        assertEquals(4, res.total);
        assertEquals("remote-new", local.getJSONObject(0).getString("name"));
        assertEquals(80L, local.getJSONObject(0).getLong("created"));
        assertEquals("local-new", local.getJSONObject(1).getString("name"));
        assertEquals("remote-only", local.getJSONObject(3).getString("id"));
    }

    @Test public void pruneBackupsKeepsNewestLimitAndIgnoresOtherFiles() throws Exception {
        File dir = tempFolder.newFolder("backups");
        for (int i = 1; i <= 25; i++) {
            assertTrue(new File(dir, String.format("vault-%04d-abcd.enc", i)).createNewFile());
        }
        assertTrue(new File(dir, "keep.txt").createNewFile());

        VaultStore.pruneBackups(dir, 20);

        String[] remaining = dir.list();
        Arrays.sort(remaining);
        long encCount = Arrays.stream(remaining).filter(n -> n.endsWith(".enc")).count();
        assertEquals(20L, encCount);
        assertTrue(Arrays.asList(remaining).contains("keep.txt"));
        assertEquals("keep.txt", remaining[0]);
        assertEquals("vault-0006-abcd.enc", remaining[1]);
        assertEquals("vault-0025-abcd.enc", remaining[20]);
    }
}
