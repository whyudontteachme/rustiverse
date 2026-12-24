package app.rustiverse;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/**
 * Proxy per profil lewat androidx.webkit ProxyController.
 *
 * Batasan Android yang ditulis jujur di UI: override proxy WebView itu
 * process-wide (satu rute untuk seluruh aplikasi), jadi rute mengikuti
 * profil yang sedang aktif; profil lain yang masih hidup di latar ikut
 * rute aktif sampai pengguna pindah profil. API publik ProxyController
 * juga tidak mendukung autentikasi proxy (user:password) — URL proxy
 * ber-kredensial DITOLAK saat disimpan, password tidak pernah disimpan,
 * ditampilkan ulang, atau di-log.
 *
 * Fail-closed: rute profil tujuan diterapkan (dan callback-nya ditunggu)
 * SEBELUM WebView profil itu dibuat/dimuat/ditampilkan. Bila proxy tidak
 * bisa diterapkan (fitur tidak didukung perangkat, URL tersimpan tidak
 * valid, atau API melempar error), pemanggil diberi tahu dan TIDAK ada
 * fallback diam-diam ke koneksi langsung; override sebelumnya juga tidak
 * dibersihkan diam-diam saat error.
 */
final class Proxy {

    /** Hasil penerapan rute untuk satu profil. */
    enum Result {
        /** Rute sesuai profil (proxy terpasang / override dibersihkan). */
        APPLIED,
        /** Profil punya proxy tapi WebView perangkat tidak mendukung override. */
        UNSUPPORTED,
        /** URL proxy tersimpan tidak valid (seharusnya tidak terjadi). */
        INVALID,
        /** API proxy melempar error; rute sebelumnya dipertahankan. */
        FAILED
    }

    interface Callback {
        void onResult(Result result);
    }

    /** Proxy hasil parse yang valid (tanpa kredensial). */
    static final class Parsed {
        final String scheme; // "http" / "socks5"
        final String host;   // hostname / IPv4 / [IPv6]
        final int port;

        Parsed(String scheme, String host, int port) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
        }

        /** Bentuk kanonis yang disimpan: scheme://host:port. */
        String url() {
            return scheme + "://" + host + ":" + port;
        }
    }

    /** Hasil parse: tepat satu dari parsed/errorKey yang terisi. */
    static final class ParseResult {
        final Parsed parsed;     // null bila kosong/error
        final String errorKey;   // kunci Strings, null bila ok/kosong
        final boolean empty;     // input kosong = tanpa proxy

        private ParseResult(Parsed parsed, String errorKey, boolean empty) {
            this.parsed = parsed;
            this.errorKey = errorKey;
            this.empty = empty;
        }
    }

    private static final Pattern HOSTNAME = Pattern.compile(
            "[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?"
                    + "(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)*");
    private static final Pattern IPV4 = Pattern.compile(
            "(\\d{1,3}\\.){3}\\d{1,3}");
    private static final Pattern IPV6 = Pattern.compile(
            "\\[[0-9A-Fa-f:]+\\]");

    // Rute yang sedang terpasang di proses ini. null = tanpa override
    // (keadaan awal proses; override memang tidak persisten antar proses).
    private static String appliedRule;
    private static String appliedProfileId;

    private Proxy() {}

    static boolean supported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);
    }

    /** Rule yang sedang terpasang, null bila koneksi langsung. */
    static String appliedRule() {
        return appliedRule;
    }

    /** Profil pemilik rute yang sedang terpasang (bisa null). */
    static String appliedProfileId() {
        return appliedProfileId;
    }

    /**
     * Parse + validasi ketat URL proxy dari input pengguna.
     * Hanya http://host:port dan socks5://host:port; host dan port wajib;
     * kredensial (user[:password]@) ditolak karena Android tidak bisa
     * autentikasi proxy; path/query/fragment ditolak.
     */
    static ParseResult parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new ParseResult(null, null, true);
        }
        String value = raw.trim();
        int schemeEnd = value.indexOf("://");
        if (schemeEnd <= 0) {
            return new ParseResult(null, "proxy_error_scheme", false);
        }
        String scheme = value.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("socks5")) {
            return new ParseResult(null, "proxy_error_scheme", false);
        }
        String authority = value.substring(schemeEnd + 3);
        if (authority.endsWith("/")) {
            authority = authority.substring(0, authority.length() - 1);
        }
        if (authority.isEmpty() || authority.contains("/")
                || authority.contains("?") || authority.contains("#")
                || authority.contains(" ") || authority.contains("\t")) {
            return new ParseResult(null, "proxy_error_path", false);
        }
        if (authority.contains("@")) {
            // Ada userinfo: Android ProxyController tidak mendukung
            // autentikasi proxy. Tolak jujur; jangan simpan password.
            return new ParseResult(null, "proxy_error_auth", false);
        }
        String host;
        String portText;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0 || close + 1 >= authority.length()
                    || authority.charAt(close + 1) != ':') {
                return new ParseResult(null, "proxy_error_host_port", false);
            }
            host = authority.substring(0, close + 1);
            portText = authority.substring(close + 2);
            if (!IPV6.matcher(host).matches()) {
                return new ParseResult(null, "proxy_error_host_port", false);
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon <= 0 || colon == authority.length() - 1) {
                return new ParseResult(null, "proxy_error_host_port", false);
            }
            host = authority.substring(0, colon);
            portText = authority.substring(colon + 1);
            if (!HOSTNAME.matcher(host).matches()
                    && !IPV4.matcher(host).matches()) {
                return new ParseResult(null, "proxy_error_host_port", false);
            }
            if (IPV4.matcher(host).matches()) {
                for (String octet : host.split("\\.")) {
                    if (Integer.parseInt(octet) > 255) {
                        return new ParseResult(null,
                                "proxy_error_host_port", false);
                    }
                }
            }
            host = host.toLowerCase(Locale.ROOT);
        }
        int port;
        try {
            if (!portText.matches("\\d{1,5}")) throw new NumberFormatException();
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            return new ParseResult(null, "proxy_error_host_port", false);
        }
        if (port < 1 || port > 65535) {
            return new ParseResult(null, "proxy_error_host_port", false);
        }
        return new ParseResult(new Parsed(scheme, host, port), null, false);
    }

    /**
     * Samarkan kredensial untuk ditampilkan ulang di dialog. URL yang
     * tersimpan normalnya tidak pernah ber-kredensial (ditolak saat
     * simpan); ini jaga-jaga bila data lama/asing mengandung password —
     * password tidak pernah ditampilkan apa adanya.
     */
    static String maskForDisplay(String url) {
        if (url == null) return "";
        int schemeEnd = url.indexOf("://");
        int at = url.lastIndexOf('@');
        if (schemeEnd < 0 || at <= schemeEnd + 3) return url;
        String userinfo = url.substring(schemeEnd + 3, at);
        int colon = userinfo.indexOf(':');
        String masked = colon >= 0
                ? userinfo.substring(0, colon) + ":••••••"
                : userinfo;
        return url.substring(0, schemeEnd + 3) + masked + url.substring(at);
    }

    /**
     * Terapkan rute profil ini: pasang proxy-nya, atau bersihkan override
     * bila profil tanpa proxy. Callback dipanggil di main thread setelah
     * override benar-benar berlaku (atau segera bila rute yang diminta
     * sudah terpasang). Pemanggil tidak boleh memuat/menampilkan halaman
     * profil sebelum callback APPLIED — itu inti fail-closed-nya.
     */
    static void applyForProfile(Context context, String profileId,
                                Callback callback) {
        Profiles.Meta meta = Profiles.meta(context, profileId);
        if (!meta.hasProxy()) {
            clear(profileId, callback);
            return;
        }
        ParseResult result = parse(meta.proxyUrl);
        if (result.parsed == null) {
            // URL tersimpan tidak valid: jangan diam-diam langsung.
            callback.onResult(Result.INVALID);
            return;
        }
        if (!supported()) {
            callback.onResult(Result.UNSUPPORTED);
            return;
        }
        String rule = result.parsed.url();
        if (rule.equals(appliedRule)) {
            appliedProfileId = profileId;
            callback.onResult(Result.APPLIED);
            return;
        }
        try {
            ProxyConfig config = new ProxyConfig.Builder()
                    .addProxyRule(rule, ProxyConfig.MATCH_ALL_SCHEMES)
                    .build();
            ProxyController.getInstance().setProxyOverride(
                    config, mainExecutor(), () -> {
                        appliedRule = rule;
                        appliedProfileId = profileId;
                        callback.onResult(Result.APPLIED);
                    });
        } catch (Throwable e) {
            // Fail-closed: override sebelumnya dipertahankan apa adanya.
            callback.onResult(Result.FAILED);
        }
    }

    /**
     * Rute langsung untuk Rustiverse Mail: bersihkan override proxy
     * process-wide sebelum webmail dimuat, supaya Mail tidak pernah
     * ikut proxy profil Muse yang terakhir aktif. Profil yang dibuka
     * lagi sesudahnya menerapkan rutenya sendiri lewat
     * {@link #applyForProfile}. Callback FAILED berarti override
     * lama masih terpasang — pemanggil tidak boleh memuat Mail
     * (fail-closed, sama seperti profil ber-proxy).
     */
    static void applyDirect(Callback callback) {
        clear(null, callback);
    }

    /** Bersihkan override (profil tujuan tanpa proxy). */
    private static void clear(String profileId, Callback callback) {
        if (appliedRule == null || !supported()) {
            // Tidak ada override terpasang di proses ini (atau fitur
            // tidak didukung sehingga tidak pernah ada yang terpasang).
            appliedRule = null;
            appliedProfileId = profileId;
            callback.onResult(Result.APPLIED);
            return;
        }
        try {
            ProxyController.getInstance().clearProxyOverride(
                    mainExecutor(), () -> {
                        appliedRule = null;
                        appliedProfileId = profileId;
                        callback.onResult(Result.APPLIED);
                    });
        } catch (Throwable e) {
            callback.onResult(Result.FAILED);
        }
    }

    private static Executor mainExecutor() {
        Handler handler = new Handler(Looper.getMainLooper());
        return handler::post;
    }
}
