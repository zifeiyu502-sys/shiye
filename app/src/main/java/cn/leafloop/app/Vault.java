package cn.leafloop.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Only a ciphertext and IV are stored in the settings. Bind each key to its service URL. */
final class Vault {
    private static final String KS = "AndroidKeyStore", NAME = "leafloop_v1";
    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(KS);
        store.load(null);
        if (store.containsAlias(NAME)) return (SecretKey) store.getKey(NAME, null);
        if (!create) throw new IllegalStateException();
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS);
        gen.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return gen.generateKey();
    }
    static String seal(String url, String token) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(true));
        c.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        byte[] cipher = c.doFinal(token.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + "." + Base64.encodeToString(cipher, Base64.NO_WRAP);
    }
    static String read(String url, String box) throws Exception {
        if (box == null || box.isEmpty()) return "";
        String[] parts = box.split("\\.");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        c.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
}
