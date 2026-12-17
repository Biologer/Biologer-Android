package org.biologer.biologer.helpers;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts and decrypts sensitive tokens stored in SharedPreferences using an
 * AES-256-GCM key managed by AndroidKeyStore.
 */
public final class SecureTokenStorage {

    private static final String TAG = "Biologer.SecureStorage";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "org.biologer.biologer.token_aes_key";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_SIZE_BITS = 256;
    private static final int GCM_IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final String ENCRYPTED_PREFIX = "enc:v1:";
    private static final Object KEY_LOCK = new Object();

    private SecureTokenStorage() {
    }

    public static void putEncrypted(SharedPreferences prefs, String keyName, String plaintext) {
        if (plaintext == null) {
            prefs.edit().remove(keyName).apply();
            return;
        }
        try {
            String encrypted = encrypt(keyName, plaintext);
            prefs.edit().putString(keyName, encrypted).apply();
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Log.e(TAG, "Failed to encrypt value for key " + keyName, e);
            prefs.edit().remove(keyName).apply();
        }
    }

    public static String getDecrypted(SharedPreferences prefs, String keyName) {
        String stored = prefs.getString(keyName, null);
        if (stored == null) {
            return null;
        }

        // Transparently migrate legacy plaintext values written before encryption was added.
        if (!stored.startsWith(ENCRYPTED_PREFIX)) {
            try {
                String encrypted = encrypt(keyName, stored);
                prefs.edit().putString(keyName, encrypted).apply();
            } catch (GeneralSecurityException | IOException | RuntimeException e) {
                Log.w(TAG, "Failed to migrate legacy plaintext value for key " + keyName, e);
            }
            return stored;
        }

        try {
            byte[] payload = Base64.decode(
                    stored.substring(ENCRYPTED_PREFIX.length()), Base64.NO_WRAP);
            if (payload.length <= GCM_IV_LENGTH_BYTES) {
                throw new GeneralSecurityException("Encrypted payload too short.");
            }

            byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
            byte[] ciphertext = new byte[payload.length - GCM_IV_LENGTH_BYTES];
            System.arraycopy(payload, 0, iv, 0, GCM_IV_LENGTH_BYTES);
            System.arraycopy(payload, GCM_IV_LENGTH_BYTES, ciphertext, 0, ciphertext.length);

            SecretKey key = getExistingSecretKey();
            if (key == null) {
                throw new GeneralSecurityException("Keystore key missing.");
            }

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            cipher.updateAAD(keyName.getBytes(StandardCharsets.UTF_8));
            byte[] plainBytes = cipher.doFinal(ciphertext);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            Log.e(TAG, "Failed to decrypt value for key " + keyName + "; clearing entry.", e);
            prefs.edit().remove(keyName).apply();
            return null;
        }
    }

    private static String encrypt(String keyName, String plaintext)
            throws GeneralSecurityException, IOException {
        SecretKey key = getOrCreateSecretKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(keyName.getBytes(StandardCharsets.UTF_8));

        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != GCM_IV_LENGTH_BYTES) {
            throw new GeneralSecurityException("Unexpected GCM IV length.");
        }
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        byte[] payload = new byte[iv.length + ciphertext.length];
        System.arraycopy(iv, 0, payload, 0, iv.length);
        System.arraycopy(ciphertext, 0, payload, iv.length, ciphertext.length);

        return ENCRYPTED_PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP);
    }

    private static SecretKey getExistingSecretKey() throws GeneralSecurityException, IOException {
        synchronized (KEY_LOCK) {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);
            if (!keyStore.containsAlias(KEY_ALIAS)) {
                return null;
            }
            Key key = keyStore.getKey(KEY_ALIAS, null);
            return (key instanceof SecretKey) ? (SecretKey) key : null;
        }
    }

    private static SecretKey getOrCreateSecretKey() throws GeneralSecurityException, IOException {
        synchronized (KEY_LOCK) {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);
            if (keyStore.containsAlias(KEY_ALIAS)) {
                Key existing = keyStore.getKey(KEY_ALIAS, null);
                if (existing instanceof SecretKey) {
                    return (SecretKey) existing;
                }
            }

            KeyGenerator keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_SIZE_BITS)
                    .build();
            keyGenerator.init(spec);
            return keyGenerator.generateKey();
        }
    }
}
