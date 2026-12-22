package app.rustiverse;

import java.util.Locale;

/**
 * Perbandingan versi semver murni (tanpa Android, tanpa I/O) supaya
 * bisa disimulasikan di JVM biasa. Dipakai cek update: tag rilis
 * GitHub (mis. "v1.0.3") dibandingkan dengan versionName terpasang
 * (mis. "1.0.2").
 *
 * Aturan:
 * - Awalan "v"/"V" opsional dibuang; metadata build "+..." diabaikan.
 * - Inti versi: segmen angka dipisah titik; segmen yang hilang = 0
 *   ("1.0" == "1.0.0"). Segmen bukan angka membuat versi tidak valid.
 * - Prerelease "-alpha.1" lebih tua dari rilis yang sama tanpa
 *   prerelease; antar-prerelease dibandingkan per identifier
 *   (angka < teks, angka dibandingkan numerik, daftar lebih pendek
 *   lebih tua bila awalan sama) — mengikuti semver.
 * - Versi tidak valid tidak pernah dianggap lebih baru: cek update
 *   gagal diam daripada menawarkan unduhan yang salah.
 */
final class VersionCompare {

    private VersionCompare() {}

    /** true bila {@code candidate} valid dan lebih baru dari {@code current}. */
    static boolean isNewer(String candidate, String current) {
        return compare(candidate, current) > 0;
    }

    /**
     * Bandingkan dua versi: negatif bila a < b, 0 bila sama, positif
     * bila a > b. Bila salah satu tidak valid, hasilnya 0 (dianggap
     * sama) supaya pemanggil tidak bertindak atas data rusak.
     */
    static int compare(String a, String b) {
        Parsed pa = parse(a);
        Parsed pb = parse(b);
        if (pa == null || pb == null) return 0;
        int len = Math.max(pa.core.length, pb.core.length);
        for (int i = 0; i < len; i++) {
            long va = i < pa.core.length ? pa.core[i] : 0L;
            long vb = i < pb.core.length ? pb.core[i] : 0L;
            if (va != vb) return va < vb ? -1 : 1;
        }
        // Inti sama: rilis penuh lebih baru dari prerelease-nya.
        if (pa.prerelease == null && pb.prerelease == null) return 0;
        if (pa.prerelease == null) return 1;
        if (pb.prerelease == null) return -1;
        int shared = Math.min(pa.prerelease.length, pb.prerelease.length);
        for (int i = 0; i < shared; i++) {
            int c = compareIdentifier(pa.prerelease[i], pb.prerelease[i]);
            if (c != 0) return c;
        }
        if (pa.prerelease.length == pb.prerelease.length) return 0;
        return pa.prerelease.length < pb.prerelease.length ? -1 : 1;
    }

    /** true bila string ini versi yang bisa diparse (mis. tag rilis). */
    static boolean isValid(String version) {
        return parse(version) != null;
    }

    private static int compareIdentifier(String a, String b) {
        Long na = numericOrNull(a);
        Long nb = numericOrNull(b);
        if (na != null && nb != null) {
            return na < nb ? -1 : (na.equals(nb) ? 0 : 1);
        }
        // Semver: identifier numerik selalu lebih kecil dari non-numerik.
        if (na != null) return -1;
        if (nb != null) return 1;
        return a.compareTo(b) < 0 ? -1 : (a.equals(b) ? 0 : 1);
    }

    private static Long numericOrNull(String s) {
        if (s.isEmpty()) return null;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final class Parsed {
        final long[] core;
        final String[] prerelease; // null = rilis penuh

        Parsed(long[] core, String[] prerelease) {
            this.core = core;
            this.prerelease = prerelease;
        }
    }

    private static Parsed parse(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("v")) value = value.substring(1);
        if (value.isEmpty()) return null;
        int plus = value.indexOf('+');
        if (plus >= 0) value = value.substring(0, plus);
        String[] prerelease = null;
        int dash = value.indexOf('-');
        if (dash >= 0) {
            String pre = value.substring(dash + 1);
            value = value.substring(0, dash);
            if (pre.isEmpty()) return null;
            prerelease = pre.split("\\.", -1);
            for (String id : prerelease) {
                if (id.isEmpty() || !id.matches("[0-9a-z-]+")) return null;
            }
        }
        if (value.isEmpty()) return null;
        String[] parts = value.split("\\.", -1);
        if (parts.length > 4) return null;
        long[] core = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            Long n = numericOrNull(parts[i]);
            if (n == null) return null;
            core[i] = n;
        }
        return new Parsed(core, prerelease);
    }
}
