package com.local.aivoice;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-GCM encryption for API keys and cloud TTS keys.
 *
 * The key material never leaves Android Keystore; only a base64 IV+ciphertext
 * blob is written to SharedPreferences. Values saved by older versions under
 * the plain key name are migrated lazily on first read.
 */
public final class SecretStore {
    private static final String ALIAS = "nexus-settings-secrets";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    public static synchronized String get(Context c, String name) {
        SharedPreferences sp = SettingsStore.p(c);
        String enc = sp.getString(name + "Enc", "");
        if (enc != null && !enc.isEmpty()) {
            try {
                return decrypt(enc);
            } catch (Throwable t) {
                android.util.Log.w("NexusSecret", "cannot decrypt " + name + ": " + t);
                return "";
            }
        }
        // one-time migration of the old plaintext value
        String legacy = sp.getString(name, "");
        if (legacy != null && !legacy.isEmpty()) {
            put(c, name, legacy);
        }
        return legacy == null ? "" : legacy;
    }

    public static synchronized void put(Context c, String name, String value) {
        String plain = value == null ? "" : value.trim();
        SharedPreferences.Editor edit = SettingsStore.p(c).edit().remove(name);
        if (plain.isEmpty()) {
            edit.remove(name + "Enc").apply();
            return;
        }
        try {
            edit.putString(name + "Enc", encrypt(plain)).apply();
        } catch (Throwable t) {
            // Keystore is unavailable on a broken device: keep the app usable,
            // but never silently lose the key. This path is still private prefs.
            android.util.Log.e("NexusSecret", "keystore unavailable, storing private pref: " + t);
            edit.putString(name, plain).apply();
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,
                    "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            gen.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    private static String encrypt(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + body.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(body, 0, out, iv.length, body.length);
        return Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String decrypt(String encoded) throws Exception {
        byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
        if (all.length <= IV_BYTES) throw new IllegalArgumentException("short blob");
        byte[] iv = new byte[IV_BYTES];
        System.arraycopy(all, 0, iv, 0, IV_BYTES);
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
        byte[] body = cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES);
        return new String(body, StandardCharsets.UTF_8);
    }

    private SecretStore() {}
}