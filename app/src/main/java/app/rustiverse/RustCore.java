package app.rustiverse;

import java.util.Locale;
import java.util.UUID;

/**
 * Jembatan ke core Rust (crates/rustiverse-core) lewat JNI.
 *
 * Core Rust menangani logika profil: normalisasi nama, inisial avatar,
 * warna deterministik, dan pembuatan id profil. Bila library native
 * gagal dimuat (arsitektur tidak didukung, file rusak), semua fungsi
 * jatuh ke implementasi Java yang setara supaya aplikasi tetap jalan.
 * Login akun Muse tidak pernah melewati core ini.
 */
final class RustCore {

    private static final boolean NATIVE_LOADED = loadNative();

    private RustCore() {}

    private static boolean loadNative() {
        try {
            System.loadLibrary("rustiverse_core");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isNativeLoaded() {
        return NATIVE_LOADED;
    }

    private static native String nativeNormalizeName(String input);
    private static native String nativeInitials(String input);
    private static native int nativeColorIndex(String input);
    private static native String nativeMakeProfileId(long timestampMs, long random);

    /** Nama bersih, atau null bila tidak valid (kosong/terlalu panjang). */
    static String normalizeName(String input) {
        if (input == null) return null;
        if (NATIVE_LOADED) {
            try {
                return nativeNormalizeName(input);
            } catch (Throwable ignored) {
                // Jatuh ke fallback Java di bawah.
            }
        }
        String normalized = input.trim().replaceAll("\\s+", " ");
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > 40) {
            return null;
        }
        return normalized;
    }

    static String initials(String name) {
        if (name == null) return "?";
        if (NATIVE_LOADED) {
            try {
                String result = nativeInitials(name);
                if (result != null && !result.isEmpty()) return result;
            } catch (Throwable ignored) {
            }
        }
        StringBuilder out = new StringBuilder();
        for (String word : name.trim().split("\\s+")) {
            if (out.length() >= 2) break;
            for (int i = 0; i < word.length(); i++) {
                if (Character.isLetterOrDigit(word.charAt(i))) {
                    out.append(Character.toUpperCase(word.charAt(i)));
                    break;
                }
            }
        }
        return out.length() == 0 ? "?" : out.toString();
    }

    /** Indeks warna avatar 0..7, deterministik dari id profil. */
    static int colorIndex(String profileId) {
        if (profileId == null) return 0;
        if (NATIVE_LOADED) {
            try {
                int index = nativeColorIndex(profileId);
                if (index >= 0 && index < Theme.AVATAR_COLORS.length) return index;
            } catch (Throwable ignored) {
            }
        }
        // FNV-1a 64-bit, sama dengan implementasi Rust.
        long hash = 0xcbf29ce484222325L;
        for (byte b : profileId.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            hash ^= (b & 0xffL);
            hash *= 0x100000001b3L;
        }
        return (int) Math.floorMod(hash, Theme.AVATAR_COLORS.length);
    }

    static int avatarColor(String profileId) {
        return Theme.AVATAR_COLORS[colorIndex(profileId)];
    }

    /** Id profil baru yang aman jadi nama profil WebView. */
    static String makeProfileId() {
        if (NATIVE_LOADED) {
            try {
                long random = new java.security.SecureRandom().nextLong();
                String id = nativeMakeProfileId(System.currentTimeMillis(), random);
                if (id != null && id.matches("[a-z0-9]+")) return id;
            } catch (Throwable ignored) {
            }
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    static String duplicateKey(String name) {
        String normalized = normalizeName(name);
        return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
    }
}
