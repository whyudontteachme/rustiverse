package app.rustiverse;

import android.content.Context;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/**
 * Envelope ekspor terenkripsi (.rvsx), format bersama desktop+Android:
 * <pre>
 * {"app":"rustiverse","format":"rustiverse-encrypted-export","version":1,
 *  "kdf":{"name":"PBKDF2-HMAC-SHA256","iterations":600000,"salt":"&lt;b64 16B&gt;"},
 *  "cipher":{"name":"AES-256-GCM","nonce":"&lt;b64 12B&gt;"},
 *  "ciphertext":"&lt;b64 ciphertext||tag16B&gt;"}
 * AAD = "rustiverse-encrypted-export:v1:PBKDF2-HMAC-SHA256:"
 *       + iterations + ":" + saltB64 + ":AES-256-GCM:" + nonceB64
 * </pre>
 * Plaintext = dokumen ekspor schema 1 (Backup.buildExportDocument),
 * dengan session_cookies per profil hanya bila pengguna memilih
 * menyertakan sesi. Inti kripto byte[] ada di
 * EncryptedExportCrypto; kelas ini lapisan JSON/base64 Android
 * (Base64.NO_WRAP) + API untuk UI.
 *
 * Semua metode yang menyentuh passphrase/PBKDF2 (600k iterasi) atau
 * cookie wajib dipanggil di luar UI thread. Passphrase tidak pernah
 * dilog/disimpan. Error = EncryptedBackupException berkode stabil
 * sama seperti desktop (lihat kelas itu).
 */
final class EncryptedBackup {

    /** Batas ukuran teks envelope yang diterima (anti-DoS file jahat). */
    static final int MAX_ENVELOPE_CHARS = 16 * 1024 * 1024;

    private EncryptedBackup() {}

    /**
     * True bila teks adalah envelope ekspor terenkripsi Rustiverse
     * (versi berapa pun; versi asing ditolak decryptToPlaintext
     * dengan kode encrypted_export_unsupported). Dokumen ekspor
     * polos schema 1 dan teks lain = false, jadi UI bisa memilih
     * jalur impor lama vs minta passphrase.
     */
    static boolean isEncryptedExport(String json) {
        if (json == null || json.length() > MAX_ENVELOPE_CHARS) return false;
        try {
            JSONObject root = new JSONObject(json);
            return "rustiverse".equals(root.optString("app", ""))
                    && EncryptedExportCrypto.FORMAT.equals(
                            root.optString("format", ""));
        } catch (JSONException e) {
            return false;
        }
    }

    /**
     * Ekspor terenkripsi siap tulis ke file .rvsx pilihan pengguna
     * (SAF). includeSessions=false tetap terenkripsi, tanpa cookie.
     * Hasil .json = teks envelope; hitungan sesi/proxy jujur dari
     * Backup.buildExportDocument. Passphrase &lt; 12 karakter ditolak
     * sebelum cookie apa pun dibaca.
     */
    static Backup.ExportResult buildEncryptedExport(Context context,
            boolean includeSessions, String passphrase)
            throws EncryptedBackupException {
        EncryptedExportCrypto.validatePassphrase(passphrase);
        Backup.ExportResult plain =
                Backup.buildExportDocument(context, includeSessions);
        String envelope = encryptPlaintext(plain.json, passphrase);
        return new Backup.ExportResult(envelope, plain.profileCount,
                plain.proxyRedacted, plain.proxyDropped,
                plain.sessionsIncluded, plain.profilesWithSessions,
                plain.profilesWithoutSessions);
    }

    /** Enkripsi dokumen plaintext menjadi teks envelope .rvsx. */
    static String encryptPlaintext(String plaintextJson, String passphrase)
            throws EncryptedBackupException {
        EncryptedExportCrypto.validatePassphrase(passphrase);
        byte[] salt = EncryptedExportCrypto.randomBytes(
                EncryptedExportCrypto.SALT_BYTES);
        byte[] nonce = EncryptedExportCrypto.randomBytes(
                EncryptedExportCrypto.NONCE_BYTES);
        String saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP);
        String nonceB64 = Base64.encodeToString(nonce, Base64.NO_WRAP);
        String aad = EncryptedExportCrypto.aad(
                EncryptedExportCrypto.ITERATIONS, saltB64, nonceB64);
        byte[] ciphertext = EncryptedExportCrypto.encrypt(
                plaintextJson.getBytes(StandardCharsets.UTF_8), passphrase,
                salt, nonce, EncryptedExportCrypto.ITERATIONS,
                aad.getBytes(StandardCharsets.UTF_8));
        try {
            JSONObject kdf = new JSONObject();
            kdf.put("name", EncryptedExportCrypto.KDF_NAME);
            kdf.put("iterations", EncryptedExportCrypto.ITERATIONS);
            kdf.put("salt", saltB64);
            JSONObject cipher = new JSONObject();
            cipher.put("name", EncryptedExportCrypto.CIPHER_NAME);
            cipher.put("nonce", nonceB64);
            JSONObject root = new JSONObject();
            root.put("app", "rustiverse");
            root.put("format", EncryptedExportCrypto.FORMAT);
            root.put("version", EncryptedExportCrypto.VERSION);
            root.put("kdf", kdf);
            root.put("cipher", cipher);
            root.put("ciphertext",
                    Base64.encodeToString(ciphertext, Base64.NO_WRAP));
            return root.toString(2);
        } catch (JSONException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        }
    }

    /**
     * Dekripsi envelope menjadi plaintext dokumen ekspor, siap
     * Backup.parseImport untuk pratinjau (ParsedImport.entries +
     * sessionsIncluded + Entry.sessionCookies) lalu
     * Backup.applyImport. Header divalidasi ketat termasuk rentang
     * iterasi 100k..2jt sebelum PBKDF2 jalan. Passphrase salah /
     * tamper = kode encrypted_export_auth_failed tanpa isi bocor.
     * Plaintext hasil dekripsi memuat cookie sesi bila disertakan:
     * jangan dilog/ditulis ke disk, pegang seperlunya saja.
     */
    static String decryptToPlaintext(String json, String passphrase)
            throws EncryptedBackupException {
        EncryptedExportCrypto.validatePassphrase(passphrase);
        if (json == null) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        if (json.length() > MAX_ENVELOPE_CHARS) {
            throw new EncryptedBackupException("encrypted_export_too_large");
        }
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (JSONException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        }
        if (!"rustiverse".equals(root.optString("app", ""))
                || !EncryptedExportCrypto.FORMAT.equals(
                        root.optString("format", ""))) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        Object version = root.opt("version");
        if (!(version instanceof Number)
                || ((Number) version).doubleValue()
                        != Math.floor(((Number) version).doubleValue())) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        if (((Number) version).longValue()
                != EncryptedExportCrypto.VERSION) {
            throw new EncryptedBackupException(
                    "encrypted_export_unsupported");
        }
        JSONObject kdf = root.optJSONObject("kdf");
        JSONObject cipher = root.optJSONObject("cipher");
        if (kdf == null || cipher == null
                || !EncryptedExportCrypto.KDF_NAME.equals(
                        kdf.optString("name", ""))
                || !EncryptedExportCrypto.CIPHER_NAME.equals(
                        cipher.optString("name", ""))) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        Object rawIterations = kdf.opt("iterations");
        if (!(rawIterations instanceof Number)
                || ((Number) rawIterations).doubleValue()
                        != Math.floor(((Number) rawIterations).doubleValue())) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        long iterations = ((Number) rawIterations).longValue();
        if (iterations < EncryptedExportCrypto.MIN_ITERATIONS
                || iterations > EncryptedExportCrypto.MAX_ITERATIONS) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        String saltB64 = optString(kdf, "salt");
        String nonceB64 = optString(cipher, "nonce");
        String ciphertextB64 = optString(root, "ciphertext");
        if (saltB64 == null || nonceB64 == null || ciphertextB64 == null) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        byte[] salt = decodeCanonical(saltB64);
        byte[] nonce = decodeCanonical(nonceB64);
        byte[] ciphertext = decodeCanonical(ciphertextB64);
        if (salt.length != EncryptedExportCrypto.SALT_BYTES
                || nonce.length != EncryptedExportCrypto.NONCE_BYTES) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        String aad = EncryptedExportCrypto.aad(
                (int) iterations, saltB64, nonceB64);
        byte[] plaintext = EncryptedExportCrypto.decrypt(ciphertext,
                passphrase, salt, nonce, (int) iterations,
                aad.getBytes(StandardCharsets.UTF_8));
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(plaintext)).toString();
        } catch (CharacterCodingException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        }
    }

    private static String optString(JSONObject object, String key) {
        Object value = object.opt(key);
        return value instanceof String ? (String) value : null;
    }

    /**
     * Decode base64 kanonis: encode ulang harus persis string asal,
     * jadi whitespace/padding aneh ditolak dan string di AAD tidak
     * bisa punya dua ejaan untuk byte yang sama (sama seperti Rust).
     */
    private static byte[] decodeCanonical(String text)
            throws EncryptedBackupException {
        byte[] decoded;
        try {
            decoded = Base64.decode(text, Base64.NO_WRAP);
        } catch (IllegalArgumentException e) {
            throw new EncryptedBackupException(
                    "encrypted_export_invalid", e);
        }
        if (!Base64.encodeToString(decoded, Base64.NO_WRAP).equals(text)) {
            throw new EncryptedBackupException("encrypted_export_invalid");
        }
        return decoded;
    }
}
