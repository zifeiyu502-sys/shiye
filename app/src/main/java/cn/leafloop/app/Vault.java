package cn.leafloop.app;

import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypts the API key in Android Keystore and binds it to the chosen endpoint. */
final class Vault {
    private static final String ALIAS = "leafloop.endpoint.key";

    private static SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return generator.generateKey();
    }

    static String seal(String endpoint, String secret) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(endpoint.trim().getBytes(StandardCharsets.UTF_8));
        byte[] out = cipher.doFinal(secret.trim().getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV(), combined = new byte[iv.length + out.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(out, 0, combined, iv.length, out.length);
        return Base64.encodeToString(combined, Base64.NO_WRAP);
    }

    static String read(String endpoint, String sealed) throws Exception {
        if (sealed == null || sealed.isEmpty()) return "";
        byte[] combined = Base64.decode(sealed, Base64.DEFAULT);
        if (combined.length < 28) return "";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, combined, 0, 12));
        cipher.updateAAD(endpoint.trim().getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(combined, 12, combined.length - 12), StandardCharsets.UTF_8);
    }
}
