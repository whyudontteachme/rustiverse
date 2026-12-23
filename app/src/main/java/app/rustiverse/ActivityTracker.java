package app.rustiverse;

import java.util.HashMap;
import java.util.Map;

/**
 * Heuristik aktivitas halaman muse.ai per profil: hanya cap waktu
 * sinyal generik (judul berubah, navigasi, progres/selesai muat).
 * Isi halaman dan judul tidak pernah disimpan/dibaca. Status jujur:
 * "active" berarti baru ada aktivitas halaman, BUKAN klaim Muse
 * sedang bekerja; "idle" hidup tapi sepi; "sleeping" webview tidur.
 */
final class ActivityTracker {

    static final long WINDOW_MS = 90_000L;
    private static final Map<String, Long> LAST = new HashMap<>();

    private ActivityTracker() {}

    static synchronized void mark(String profileId) {
        if (profileId == null) return;
        LAST.put(profileId, System.currentTimeMillis());
    }

    static synchronized long last(String profileId) {
        Long at = LAST.get(profileId);
        return at == null ? 0L : at;
    }

    /** Logika murni status (disimulasikan di JVM). */
    static String status(boolean sleeping, boolean alive,
                         boolean isCurrentProfile,
                         long lastActivityMs, long nowMs) {
        if (sleeping) return "sleeping";
        if (alive && (isCurrentProfile
                || (lastActivityMs > 0
                    && nowMs - lastActivityMs <= WINDOW_MS))) {
            return "active";
        }
        return "idle";
    }

    static String statusFor(String profileId, boolean isCurrentProfile) {
        boolean sleeping = WebViewPool.isSleeping(profileId);
        boolean alive = WebViewPool.isAlive(profileId);
        return status(sleeping, alive, isCurrentProfile,
                last(profileId), System.currentTimeMillis());
    }
}
