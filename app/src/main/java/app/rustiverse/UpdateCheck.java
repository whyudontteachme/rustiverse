package app.rustiverse;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Cek update sopan ke rilis GitHub terbaru.
 *
 * - Paling sering sekali per 24 jam: hasil terakhir (tag + URL unduh +
 *   waktu cek) di-cache di SharedPreferences "rustiverse_settings".
 *   Di dalam jendela cache tidak ada request jaringan sama sekali;
 *   banner tetap dievaluasi dari cache (mis. setelah pengguna update
 *   manual, tag cache tidak lagi lebih baru dan banner hilang).
 * - Gagal jaringan/parse = diam: tidak ada toast/error, banner lama
 *   dari cache tetap dipakai, dan percobaan berikutnya dijadwalkan
 *   ~1 jam lagi (bukan tiap membuka aplikasi, bukan menunggu 24 jam).
 * - Thread latar, timeout pendek, respons dibatasi ukurannya.
 * - TIDAK ada auto-install/auto-download: pemanggil hanya menampilkan
 *   pemberitahuan kecil; tombolnya membuka URL rilis/APK di browser
 *   sistem. URL hanya diterima bila https di repo resmi ini.
 * - Banner yang ditutup pengguna tidak muncul lagi untuk tag yang
 *   sama; tag yang lebih baru berikutnya tetap ditawarkan.
 */
final class UpdateCheck {

    interface Callback {
        /** Dipanggil di main thread hanya bila ada versi lebih baru. */
        void onUpdateAvailable(String tag, String downloadUrl,
                               String installedVersion);
    }

    private static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/whyudontteachme/rustiverse"
                    + "/releases/latest";
    private static final String REPO_PREFIX =
            "https://github.com/whyudontteachme/rustiverse/";

    private static final String PREFS = "rustiverse_settings";
    private static final String KEY_CHECKED_AT = "update_checked_at";
    private static final String KEY_TAG = "update_latest_tag";
    private static final String KEY_URL = "update_download_url";
    private static final String KEY_DISMISSED_TAG = "update_dismissed_tag";

    private static final long CACHE_MS = 24L * 60 * 60 * 1000;
    private static final long RETRY_AFTER_FAILURE_MS = 60L * 60 * 1000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private UpdateCheck() {}

    /** versionName terpasang, atau null bila tidak bisa dibaca. */
    static String installedVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return null;
        }
    }

    /** Ingat tag ini sudah ditutup pengguna; jangan tawarkan lagi. */
    static void dismiss(Context context, String tag) {
        prefs(context).edit().putString(KEY_DISMISSED_TAG, tag).apply();
    }

    /**
     * Cek (dari cache bila masih segar, kalau tidak di thread latar).
     * Callback hanya dipanggil bila tag terbaru valid, lebih baru dari
     * versi terpasang, dan belum pernah ditutup pengguna.
     */
    static void check(Activity activity, Callback callback) {
        String installed = installedVersion(activity);
        if (!VersionCompare.isValid(installed)) return;
        SharedPreferences prefs = prefs(activity);
        long checkedAt = prefs.getLong(KEY_CHECKED_AT, 0L);
        long now = System.currentTimeMillis();
        if (now - checkedAt < CACHE_MS && checkedAt <= now) {
            notifyIfNewer(activity, callback, installed,
                    prefs.getString(KEY_TAG, null),
                    prefs.getString(KEY_URL, null));
            return;
        }
        Context appContext = activity.getApplicationContext();
        new Thread(() -> {
            String[] result = fetchLatest(installed);
            SharedPreferences store = prefs(appContext);
            if (result == null) {
                // Gagal diam: pertahankan cache lama, coba lagi ~1 jam.
                store.edit().putLong(KEY_CHECKED_AT,
                        System.currentTimeMillis() - CACHE_MS
                                + RETRY_AFTER_FAILURE_MS).apply();
                new Handler(Looper.getMainLooper()).post(() ->
                        notifyIfNewer(activity, callback, installed,
                                store.getString(KEY_TAG, null),
                                store.getString(KEY_URL, null)));
                return;
            }
            store.edit()
                    .putLong(KEY_CHECKED_AT, System.currentTimeMillis())
                    .putString(KEY_TAG, result[0])
                    .putString(KEY_URL, result[1])
                    .apply();
            new Handler(Looper.getMainLooper()).post(() ->
                    notifyIfNewer(activity, callback, installed,
                            result[0], result[1]));
        }, "rustiverse-update-check").start();
    }

    private static void notifyIfNewer(Activity activity, Callback callback,
                                      String installed, String tag,
                                      String url) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (tag == null || url == null || !isRepoUrl(url)) return;
        if (!VersionCompare.isNewer(tag, installed)) return;
        if (tag.equals(prefs(activity).getString(KEY_DISMISSED_TAG, null))) {
            return;
        }
        callback.onUpdateAvailable(tag, url, installed);
    }

    /**
     * Ambil rilis terbaru: {tag, urlUnduh} atau null bila gagal.
     * URL unduh = asset .apk pertama bila ada, kalau tidak html_url
     * halaman rilisnya. Keduanya harus di repo resmi ini.
     */
    private static String[] fetchLatest(String installed) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_RELEASE_URL)
                    .openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent",
                    "Rustiverse/" + installed + " (Android; update-check)");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            String body;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_RESPONSE_BYTES) return null;
                }
                body = out.toString(StandardCharsets.UTF_8.name());
            }
            JSONObject release = new JSONObject(body);
            String tag = release.optString("tag_name", "");
            if (!VersionCompare.isValid(tag)) return null;
            String url = null;
            JSONArray assets = release.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    String download = asset.optString(
                            "browser_download_url", "");
                    if (name.toLowerCase(java.util.Locale.ROOT)
                            .endsWith(".apk") && isRepoUrl(download)) {
                        url = download;
                        break;
                    }
                }
            }
            if (url == null) {
                String html = release.optString("html_url", "");
                if (isRepoUrl(html)) url = html;
            }
            if (url == null) return null;
            return new String[]{tag, url};
        } catch (Exception e) {
            return null; // gagal diam, lihat komentar kelas
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isRepoUrl(String url) {
        return url != null && url.startsWith(REPO_PREFIX);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
