package app.rustiverse;

/**
 * Kegagalan ekspor/impor terenkripsi (.rvsx) dengan kode stabil yang
 * sama persis dengan kode error desktop (`err:<code>` di Rust):
 * <ul>
 *   <li>{@code passphrase_too_short} — passphrase &lt; 12 karakter.</li>
 *   <li>{@code encrypted_export_invalid} — envelope rusak/bukan format
 *       ekspor terenkripsi Rustiverse (header, base64, iterasi di luar
 *       rentang aman, ukuran berlebih).</li>
 *   <li>{@code encrypted_export_unsupported} — versi envelope bukan 1.</li>
 *   <li>{@code encrypted_export_auth_failed} — passphrase salah ATAU
 *       isi/header diubah; keduanya sengaja tidak dibedakan dan pesan
 *       tidak pernah memuat isi file.</li>
 * </ul>
 * UI menerjemahkan {@link #code}; {@link #getMessage()} hanya untuk log
 * pengembang dan tidak memuat passphrase/isi dokumen.
 */
final class EncryptedBackupException extends Exception {

    final String code;

    EncryptedBackupException(String code) {
        super(code);
        this.code = code;
    }

    EncryptedBackupException(String code, Throwable cause) {
        super(code, cause);
        this.code = code;
    }
}
