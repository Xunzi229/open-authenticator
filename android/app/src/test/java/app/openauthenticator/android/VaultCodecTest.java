package app.openauthenticator.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

public final class VaultCodecTest {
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
}
