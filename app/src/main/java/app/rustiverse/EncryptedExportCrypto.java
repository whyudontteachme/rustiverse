package app.rustiverse;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Inti kripto envelope ekspor terenkripsi (.rvsx), murni byte[] tanpa
 * Android/org.json supaya bisa dites di JVM polos. Format yang sama
 * persis dipakai desktop Rust (encrypted_export.rs):
 *
 * <pre>
 * {"app":"rustiverse","format":"rustiverse-encrypted-export","version":1,
 *  "kdf":{"name":"PBKDF2-HMAC-SHA256","iterations":600000,"salt":"&lt;b64 16B&gt;"},
 *  "cipher":{"name":"AES-256-GCM","nonce":"&lt;b64 12B&gt;"},
 *  "ciphertext":"&lt;b64 ciphertext||tag16B&gt;"}
 * AAD = "rustiverse-encrypted-export:v1:PBKDF2-HMAC-SHA256:"
 *       + iterations + ":" + saltB64 + ":AES-256-GCM:" + nonceB64
 * </pre>
 *
 * Kunci = PBKDF2-HMAC-SHA256(passphrase UTF-8, salt, iterations, 32B).
 * PBKDF2 dihitung manual lewat Mac HmacSHA256, BUKAN
 * SecretKeyFactory "PBKDF2WithHmacSHA256": provider Android/JVM tidak
 * menjamin encoding char[] passphrase yang sama (PKCS#5 lama memakai
 * byte rendah tiap char, provider lain UTF-8), sedangkan desktop
 * memakai byte UTF-8. Hasilnya identik dengan PBKDF2WithHmacSHA256
 * untuk passphrase ASCII dan deterministik UTF-8 untuk non-ASCII.
 *
 * Passphrase tidak pernah dilog/disimpan; salinan byte kunci ditimpa
 * nol setelah dipakai sebisa mungkin (SecretKeySpec menyalin sendiri).
 */
final class EncryptedExportCrypto {

    static final String FORMAT = "rustiverse-encrypted-export";
    static final int VERSION = 1;
    static final String KDF_NAME = "PBKDF2-HMAC-SHA256";
    static final String CIPHER_NAME = "AES-256-GCM";
    static final int ITERATIONS = 600_000;
    /** Rentang iterasi yang diterima saat dekripsi (anti-DoS file jahat). */
    static final int MIN_ITERATIONS = 100_000;
    static final int MAX_ITERATIONS = 2_000_000;
    static final int SALT_BYTES = 16;
    static final int NONCE_BYTES = 12;
    static final int KEY_BYTES = 32;
    static final int GCM_TAG_BITS = 128;
    static final int MIN_PASSPHRASE_CHARS = 12;
    /** Batas plaintext dokumen ekspor (JSON + cookie sesi). */
    static final int MAX_PLAINTEXT_BYTES = 12 * 1024 * 1024;

    private EncryptedExportCrypto() {}

    /** String AAD kanonis header; salt/nonce dalam base64 persis file. */
    static String aad(int iterations, String saltB64, String nonceB64) {
        return FORMAT + ":v" + VERSION + ":" + KDF_NAME + ":" + iterations
                + ":" + saltB64 + ":" + CIPHER_NAME + ":" + nonceB64;
    }

    static void validatePassphrase(String passphrase)
            throws EncryptedBackupException {
        // codePointCount supaya hitungan sama dengan chars().count()
        // di Rust (emoji = 1 karakter, bukan 2 unit UTF-16).
        if (passphrase == null
                || passphrase.codePointCount(0, passphrase.length())
                        < MIN_PASSPHRASE_CHARS) {
            throw new EncryptedBackupException("passphrase_too_short");
        }
    }

    static byte[] randomBytes(int length) {
        byte[] out = new byte[length];
        new SecureRandom().nextBytes(out);
        return out;
    }

    /**
     * Enkripsi plaintext; mengembalikan ciphertext||tag.
     * salt/nonce/iterations dari pemanggil (acak OS untuk file asli,
     * tetap untuk fixture tes). AAD dibangun pemanggil dari base64
     * salt/nonce supaya stringnya persis yang tertulis di envelope.
     */
    static byte[] encrypt(byte[] plaintext, String passphrase, byte[] salt,
                          byte[] nonce, int iterations, byte[] aad)
            throws EncryptedBackupException {
        validatePassphrase(passphrase);
        if (plaintext == null || plaintext.length > MAX_PLAINTEXT_BYTES
                || salt == null || salt.length != SALT_BYTES
                || nonce == null || nonce.length != NONCE_BYTES
                || iterations < MIN_ITERATIONS
                || iterations > MAX_ITERATIONS) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        byte[] key = deriveKey(passphrase, salt, iterations);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(plaintext);
        } catch (GeneralSecurityException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    /**
     * Dekripsi ciphertext||tag. Passphrase salah dan tamper
     * (ciphertext maupun header/AAD) sama-sama
     * {@code encrypted_export_auth_failed} tanpa isi bocor.
     */
    static byte[] decrypt(byte[] ciphertext, String passphrase, byte[] salt,
                          byte[] nonce, int iterations, byte[] aad)
            throws EncryptedBackupException {
        validatePassphrase(passphrase);
        if (ciphertext == null
                || ciphertext.length <= GCM_TAG_BITS / 8
                || ciphertext.length > MAX_PLAINTEXT_BYTES + GCM_TAG_BITS / 8
                || salt == null || salt.length != SALT_BYTES
                || nonce == null || nonce.length != NONCE_BYTES
                || iterations < MIN_ITERATIONS
                || iterations > MAX_ITERATIONS) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        byte[] key = deriveKey(passphrase, salt, iterations);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException e) {
            // AEADBadTagException (passphrase salah/tamper) dan error
            // provider lain tidak dibedakan ke pemanggil.
            throw new EncryptedBackupException(
                    "encrypted_export_auth_failed", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    /** PBKDF2-HMAC-SHA256, dkLen 32 (satu blok), password byte UTF-8. */
    static byte[] deriveKey(String passphrase, byte[] salt, int iterations)
            throws EncryptedBackupException {
        byte[] password = passphrase.getBytes(StandardCharsets.UTF_8);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(password, "HmacSHA256"));
            // U1 = PRF(password, salt || INT32_BE(1))
            mac.update(salt);
            byte[] u = mac.doFinal(new byte[]{0, 0, 0, 1});
            byte[] key = u.clone();
            for (int i = 1; i < iterations; i++) {
                // doFinal me-reset Mac ke keadaan awal (kunci sama).
                u = mac.doFinal(u);
                for (int j = 0; j < key.length; j++) {
                    key[j] ^= u[j];
                }
            }
            Arrays.fill(u, (byte) 0);
            return key;
        } catch (GeneralSecurityException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        } finally {
            Arrays.fill(password, (byte) 0);
        }
    }
}
