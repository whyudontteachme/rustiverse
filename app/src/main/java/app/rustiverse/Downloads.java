package app.rustiverse;

import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Unduhan di dalam profil.
 *
 * Sebelumnya DownloadListener meneruskan URL ke browser sistem lewat
 * ACTION_VIEW: sesi login profil tidak ikut, jadi file dari muse.ai
 * yang butuh cookie gagal/403 di luar. Sekarang:
 * - http/https: DownloadManager sistem dengan header Cookie dari
 *   CookieManager profil pemilik + User-Agent WebView, tujuan folder
 *   Downloads publik. DownloadManager tidak butuh izin storage untuk
 *   itu di targetSdk 34, jadi tidak ada izin baru.
 * - blob: URL hanya hidup di konteks halaman pemiliknya, jadi isinya
 *   diambil dengan evaluateJavascript fetch(blob) di WebView itu
 *   (TANPA addJavascriptInterface permanen yang bisa dipanggil halaman
 *   mana pun). Hasil base64 dititipkan di variabel window berkunci acak
 *   lalu diambil Java ber-chunk lewat polling evaluateJavascript,
 *   karena evaluateJavascript tidak menunggu Promise dan string hasil
 *   raksasa sekali jalan rawan gagal IPC. Batas 32 MB: di atas itu
 *   ditolak jujur lewat toast, bukan dipotong diam-diam.
 * - data: URL di-decode langsung di Java (batas ukuran sama).
 * Bytes blob/data disimpan ke Downloads publik lewat MediaStore
 * (API 29+, IS_PENDING selama menulis); API 26-28 jatuh ke folder
 * Downloads khusus aplikasi (getExternalFilesDir) tanpa izin baru,
 * dan toast-nya menyebut folder aplikasi apa adanya.
 * Skema lain ditolak dengan toast gagal.
 */
final class Downloads {

    /** Batas blob/data: base64 + bytes hidup di memori sekaligus. */
    private static final long MAX_IN_MEMORY_BYTES = 32L * 1024 * 1024;
    /** Chunk base64 per evaluateJavascript (kelipatan 4, aman di-decode
     *  per chunk tanpa menunggu string utuh). */
    private static final int BASE64_CHUNK = 128 * 1024;
    /** Chunk terkecil saat retry adaptif (IPC hasil JS terbatas). */
    private static final int BASE64_CHUNK_MIN = 32 * 1024;
    private static final long BLOB_TIMEOUT_MS = 180_000;
    private static final long BLOB_POLL_MS = 250;

    private Downloads() {}

    /**
     * Mulai unduhan untuk profil pemilik WebView ini.
     *
     * @param context   context activity penampil (dipakai application
     *                  context-nya, supaya toast/simpan tetap jalan
     *                  walau activity berganti di tengah unduhan blob)
     * @param owner     WebView pemilik unduhan (konteks blob: + profil)
     * @param webViewProfileName nama profil AndroidX pemilik, untuk
     *                  mengambil CookieManager profil itu
     * @param onSuccess dipanggil di main thread setelah unduhan
     *                  ter-enqueue (http) / tersimpan (blob/data);
     *                  boleh null. Pemanggil popup memakainya untuk
     *                  menutup popup kosong bekas link unduhan.
     */
    static void start(Context context, WebView owner, String webViewProfileName,
                      String url, String userAgent, String contentDisposition,
                      String mimeType, long contentLength, Runnable onSuccess) {
        Context app = context.getApplicationContext();
        if (url == null) {
            toast(app, Strings.t("download_failed"));
            return;
        }
        String scheme = Uri.parse(url).getScheme();
        if ("http".equals(scheme) || "https".equals(scheme)) {
            startHttp(app, webViewProfileName, url, userAgent,
                    contentDisposition, mimeType, onSuccess);
        } else if ("blob".equals(scheme)) {
            startBlob(app, owner, url, contentDisposition, mimeType,
                    contentLength, onSuccess);
        } else if ("data".equals(scheme)) {
            startData(app, url, contentDisposition, mimeType,
                    contentLength, onSuccess);
        } else {
            toast(app, Strings.t("download_failed"));
        }
    }

    // --- http/https: DownloadManager sistem + cookie profil ---

    private static void startHttp(Context app, String webViewProfileName,
                                  String url, String userAgent,
                                  String contentDisposition, String mimeType,
                                  Runnable onSuccess) {
        String fileName = fileNameFor(url, contentDisposition, mimeType);
        try {
            DownloadManager manager =
                    (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager == null) throw new IllegalStateException("no DownloadManager");
            DownloadManager.Request request =
                    new DownloadManager.Request(Uri.parse(url));
            // Cookie sesi profil pemilik: inilah yang membuat unduhan
            // dari muse.ai berhasil tanpa keluar aplikasi. Hanya
            // cookie profil itu; profil lain tidak ikut.
            String cookie = cookieFor(webViewProfileName, url);
            if (cookie != null && !cookie.isEmpty()) {
                request.addRequestHeader("Cookie", cookie);
            }
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            request.setTitle(fileName);
            String mime = validMime(mimeType);
            if (mime != null) request.setMimeType(mime);
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            manager.enqueue(request);
        } catch (Exception e) {
            toast(app, Strings.t("download_failed"));
            return;
        }
        toast(app, Strings.f("download_downloading", fileName));
        if (onSuccess != null) onSuccess.run();
    }

    /**
     * Cookie untuk URL ini dari CookieManager profil pemilik.
     * Multi-profile tidak didukung -> CookieManager global (sesi memang
     * tercampur di perangkat itu, sudah diperingatkan di UI). Profil
     * tidak ditemukan -> tanpa cookie, JANGAN jatuh ke cookie global
     * yang bisa milik profil lain.
     */
    private static String cookieFor(String webViewProfileName, String url) {
        try {
            if (MainActivity.multiProfileSupported()) {
                Profile profile = ProfileStore.getInstance()
                        .getProfile(webViewProfileName);
                if (profile == null) return null;
                return profile.getCookieManager().getCookie(url);
            }
            return CookieManager.getInstance().getCookie(url);
        } catch (Exception e) {
            return null;
        }
    }

    // --- blob: ambil isi dari konteks halaman pemilik ---

    private static void startBlob(Context app, WebView owner, String url,
                                  String contentDisposition, String mimeType,
                                  long contentLength, Runnable onSuccess) {
        if (owner == null) {
            toast(app, Strings.t("download_failed"));
            return;
        }
        if (contentLength > MAX_IN_MEMORY_BYTES) {
            toast(app, Strings.t("download_too_large"));
            return;
        }
        String fileName = fileNameFor(url, contentDisposition, mimeType);
        toast(app, Strings.f("download_downloading", fileName));
        // Kunci acak: halaman tidak bisa menebak/menimpa titipan hasil,
        // dan unduhan blob bersamaan tidak saling tabrak.
        String key = "dl_" + UUID.randomUUID().toString().replace("-", "");
        // Blob pratinjau file sering dibuat di dalam iframe: fetch dari
        // frame atas saja gagal (blob hanya dikenal origin pembuatnya).
        // Coba frame atas lalu iframe same-origin satu per satu; iframe
        // cross-origin/sandbox dilewati diam-diam (aksesnya melempar).
        // Nama asli dicari dari atribut download anchor yang href-nya
        // persis blob ini, tipe dari blob-nya sendiri — keduanya untuk
        // nama file yang benar (bukan download.bin).
        String script = "(function(){var k=" + JSONObject.quote(key) + ";"
                + "var u=" + JSONObject.quote(url) + ";"
                + "window.__rdl_state=window.__rdl_state||{};"
                + "window.__rdl_data=window.__rdl_data||{};"
                + "window.__rdl_meta=window.__rdl_meta||{};"
                + "window.__rdl_state[k]='PENDING';"
                + "var wins=[window];"
                + "try{var fr=document.querySelectorAll('iframe');"
                + "for(var i=0;i<fr.length;i++){try{if(fr[i].contentWindow)"
                + "wins.push(fr[i].contentWindow);}catch(e){}}}catch(e){}"
                + "var dlName='';"
                + "for(var w=0;w<wins.length&&!dlName;w++){try{"
                + "var as=wins[w].document.querySelectorAll('a[download]');"
                + "for(var a=0;a<as.length;a++){if(as[a].href===u&&as[a].download)"
                + "{dlName=as[a].download;break;}}}catch(e){}}"
                + "function attempt(idx){"
                + "if(idx>=wins.length){window.__rdl_state[k]='ERR';return;}"
                + "var f;try{f=wins[idx].fetch;}catch(e){attempt(idx+1);return;}"
                + "if(!f){attempt(idx+1);return;}"
                + "f.call(wins[idx],u)"
                + ".then(function(r){if(!r.ok)throw new Error('http');"
                + "return r.blob();})"
                + ".then(function(b){"
                + "if(b.size>" + MAX_IN_MEMORY_BYTES + "){"
                + "window.__rdl_state[k]='TOO_LARGE';return null;}"
                + "window.__rdl_meta[k]=JSON.stringify("
                + "{type:b.type||'',name:dlName});"
                + "return b.arrayBuffer();})"
                + ".then(function(buf){if(!buf)return;"
                + "var bytes=new Uint8Array(buf);var out='';"
                // 32766 kelipatan 3: padding base64 hanya di chunk
                // terakhir, jadi gabungan chunk tetap valid.
                + "for(var i=0;i<bytes.length;i+=32766){"
                + "out+=btoa(String.fromCharCode.apply(null,"
                + "bytes.subarray(i,Math.min(i+32766,bytes.length))));}"
                + "window.__rdl_data[k]=out;"
                + "window.__rdl_state[k]='READY:'+out.length;})"
                + ".catch(function(e){"
                + "if(window.__rdl_state[k]==='PENDING')attempt(idx+1);});}"
                + "attempt(0);"
                + "return 'STARTED';})()";
        BlobFetch fetch = new BlobFetch(app, owner, key, fileName, mimeType,
                onSuccess);
        try {
            owner.evaluateJavascript(script, result -> {
                if (!"STARTED".equals(jsString(result))) {
                    fetch.fail(Strings.t("download_failed_blob"));
                } else {
                    fetch.poll();
                }
            });
        } catch (Exception e) {
            toast(app, Strings.t("download_failed"));
        }
    }

    /** Polling state titipan blob lalu ambil base64-nya ber-chunk. */
    private static final class BlobFetch {
        private final Context app;
        private final WebView owner;
        private final String key;
        private String fileName;
        private String mimeType;
        private final Runnable onSuccess;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final long deadline = SystemClock.uptimeMillis() + BLOB_TIMEOUT_MS;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private boolean done;

        BlobFetch(Context app, WebView owner, String key, String fileName,
                  String mimeType, Runnable onSuccess) {
            this.app = app;
            this.owner = owner;
            this.key = key;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.onSuccess = onSuccess;
        }

        void poll() {
            if (done) return;
            if (SystemClock.uptimeMillis() > deadline) {
                fail(Strings.t("download_failed"));
                return;
            }
            String script = "(window.__rdl_state&&window.__rdl_state["
                    + JSONObject.quote(key) + "])||'MISSING'";
            try {
                owner.evaluateJavascript(script, result -> {
                    if (done) return;
                    String state = jsString(result);
                    if (state == null || "MISSING".equals(state)
                            || "ERR".equals(state)) {
                        // Halaman pindah/dihancurkan atau blob tidak
                        // bisa diakses dari frame mana pun yang
                        // same-origin: beri tahu cara pulihnya.
                        fail(Strings.t("download_failed_blob"));
                    } else if ("TOO_LARGE".equals(state)) {
                        fail(Strings.t("download_too_large"));
                    } else if (state.startsWith("READY:")) {
                        long total;
                        try {
                            total = Long.parseLong(state.substring(6));
                        } catch (NumberFormatException e) {
                            fail(Strings.t("download_failed"));
                            return;
                        }
                        fetchMeta(total);
                    } else { // PENDING
                        main.postDelayed(this::poll, BLOB_POLL_MS);
                    }
                });
            } catch (Exception e) {
                fail(Strings.t("download_failed"));
            }
        }

        /** Ambil nama asli + tipe blob sebelum menarik datanya. */
        private void fetchMeta(long total) {
            String script = "(window.__rdl_meta&&window.__rdl_meta["
                    + JSONObject.quote(key) + "])||''";
            try {
                owner.evaluateJavascript(script, result -> {
                    if (done) return;
                    String meta = jsString(result);
                    if (meta != null && !meta.isEmpty()) {
                        try {
                            JSONObject json = new JSONObject(meta);
                            String name = sanitize(json.optString("name"));
                            if (!name.isEmpty()) {
                                fileName = capLength(name);
                            }
                            String type = validMime(json.optString("type"));
                            if (type != null
                                    && !"application/octet-stream".equals(type)) {
                                mimeType = type;
                                fileName = withMimeExtension(fileName, type);
                            }
                        } catch (Exception ignored) {
                            // Meta rusak: lanjut dengan nama tebakan.
                        }
                    }
                    fetchChunk(0, total, BASE64_CHUNK);
                });
            } catch (Exception e) {
                fetchChunk(0, total, BASE64_CHUNK);
            }
        }

        private void fetchChunk(long offset, long total, int chunkSize) {
            if (done) return;
            if (offset >= total) {
                cleanup();
                done = true;
                saveBytes(app, bytes.toByteArray(), fileName, mimeType,
                        onSuccess);
                return;
            }
            if (SystemClock.uptimeMillis() > deadline) {
                fail(Strings.t("download_failed"));
                return;
            }
            long end = Math.min(offset + chunkSize, total);
            String script = "(window.__rdl_data&&window.__rdl_data["
                    + JSONObject.quote(key) + "]||'')"
                    + ".substring(" + offset + "," + end + ")";
            try {
                owner.evaluateJavascript(script, result -> {
                    if (done) return;
                    String chunk = jsString(result);
                    if (chunk == null || chunk.length() != end - offset) {
                        // Hasil evaluateJavascript besar bisa gagal di
                        // IPC: coba lagi potongan yang sama lebih kecil
                        // sebelum menyerah.
                        if (chunkSize > BASE64_CHUNK_MIN) {
                            fetchChunk(offset, total,
                                    Math.max(BASE64_CHUNK_MIN, chunkSize / 2));
                        } else {
                            fail(Strings.t("download_failed_blob"));
                        }
                        return;
                    }
                    try {
                        byte[] decoded = Base64.decode(chunk, Base64.DEFAULT);
                        bytes.write(decoded, 0, decoded.length);
                    } catch (Exception e) {
                        fail(Strings.t("download_failed"));
                        return;
                    }
                    if (bytes.size() > MAX_IN_MEMORY_BYTES) {
                        fail(Strings.t("download_too_large"));
                        return;
                    }
                    fetchChunk(end, total, chunkSize);
                });
            } catch (Exception e) {
                fail(Strings.t("download_failed"));
            }
        }

        void fail(String message) {
            if (done) return;
            done = true;
            cleanup();
            toast(app, message);
        }

        /** Buang titipan di halaman; best-effort (halaman bisa sudah pergi). */
        private void cleanup() {
            try {
                owner.evaluateJavascript(
                        "if(window.__rdl_state)delete window.__rdl_state["
                                + JSONObject.quote(key) + "];"
                                + "if(window.__rdl_data)delete window.__rdl_data["
                                + JSONObject.quote(key) + "];"
                                + "if(window.__rdl_meta)delete window.__rdl_meta["
                                + JSONObject.quote(key) + "];",
                        null);
            } catch (Exception ignored) {
                // WebView sudah dihancurkan; titipannya ikut hilang.
            }
        }
    }

    // --- data: decode di Java ---

    private static void startData(Context app, String url,
                                  String contentDisposition, String mimeType,
                                  long contentLength, Runnable onSuccess) {
        if (contentLength > MAX_IN_MEMORY_BYTES) {
            toast(app, Strings.t("download_too_large"));
            return;
        }
        int comma = url.indexOf(',');
        if (comma < 0) {
            toast(app, Strings.t("download_failed"));
            return;
        }
        String header = url.substring(5, comma); // setelah "data:"
        String payload = url.substring(comma + 1);
        boolean base64 = header.toLowerCase(java.util.Locale.ROOT)
                .endsWith(";base64");
        String headerMime = header.split(";")[0].trim();
        String mime = validMime(mimeType) != null ? mimeType
                : (headerMime.isEmpty() ? mimeType : headerMime);
        String fileName = fileNameFor(null, contentDisposition, mime);
        toast(app, Strings.f("download_downloading", fileName));
        new Thread(() -> {
            byte[] data;
            try {
                data = base64
                        ? Base64.decode(payload, Base64.DEFAULT)
                        : percentDecode(payload);
            } catch (Exception e) {
                postToast(app, Strings.t("download_failed"));
                return;
            }
            if (data.length > MAX_IN_MEMORY_BYTES) {
                postToast(app, Strings.t("download_too_large"));
                return;
            }
            saveBytes(app, data, fileName, mime, onSuccess);
        }, "rustiverse-download-data").start();
    }

    /** Decode persen data: URL non-base64 jadi bytes UTF-8. */
    private static byte[] percentDecode(String payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(payload.length());
        for (int i = 0; i < payload.length(); i++) {
            char c = payload.charAt(i);
            if (c == '%' && i + 2 < payload.length()) {
                int hi = Character.digit(payload.charAt(i + 1), 16);
                int lo = Character.digit(payload.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) + lo);
                    i += 2;
                    continue;
                }
            }
            byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(utf8, 0, utf8.length);
        }
        return out.toByteArray();
    }

    // --- Simpan bytes (blob/data) ke Downloads ---

    /** Simpan di thread latar; toast + onSuccess di main thread. */
    private static void saveBytes(Context app, byte[] data, String rawName,
                                  String mimeType, Runnable onSuccess) {
        String fileName = sniffedName(data, rawName);
        new Thread(() -> {
            boolean publicDownloads = Build.VERSION.SDK_INT >= 29;
            boolean saved = publicDownloads
                    ? saveToMediaStore(app, data, fileName, mimeType)
                    : saveToAppDownloads(app, data, fileName);
            Handler main = new Handler(Looper.getMainLooper());
            if (saved) {
                main.post(() -> {
                    toast(app, Strings.f(publicDownloads
                            ? "download_saved" : "download_saved_app", fileName));
                    if (onSuccess != null) onSuccess.run();
                });
            } else {
                main.post(() -> toast(app,
                        Strings.t("download_failed_save")));
            }
        }, "rustiverse-download-save").start();
    }

    /** API 29+: Downloads publik lewat MediaStore, tanpa izin storage. */
    private static boolean saveToMediaStore(Context app, byte[] data,
                                            String fileName, String mimeType) {
        ContentResolver resolver = app.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        String mime = validMime(mimeType);
        values.put(MediaStore.MediaColumns.MIME_TYPE,
                mime != null ? mime : "application/octet-stream");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values);
            if (uri == null) return false;
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("no stream");
                out.write(data);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return true;
        } catch (Exception e) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Exception ignored) {
                    // Baris pending yatim dibersihkan sistem nanti.
                }
            }
            return false;
        }
    }

    /** API 26-28: folder Downloads khusus aplikasi, tanpa izin baru. */
    private static boolean saveToAppDownloads(Context app, byte[] data,
                                              String fileName) {
        try {
            File dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = new File(app.getFilesDir(), "Downloads");
            if (!dir.exists() && !dir.mkdirs()) return false;
            File file = uniqueFile(dir, fileName);
            try (OutputStream out = new FileOutputStream(file)) {
                out.write(data);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Nama bebas tabrakan di folder tujuan: "file (1).pdf", dst. */
    private static File uniqueFile(File dir, String fileName) {
        File file = new File(dir, fileName);
        if (!file.exists()) return file;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; ; i++) {
            file = new File(dir, base + " (" + i + ")" + ext);
            if (!file.exists()) return file;
        }
    }

    // --- Nama file + mime ---

    /**
     * Nama file dari guessFileName (content-disposition/URL/mime),
     * disanitasi. Nama blob mentah berupa UUID diganti "download"
     * supaya hasil unduhan tidak bernama acak.
     */
    private static String fileNameFor(String url, String contentDisposition,
                                      String mimeType) {
        String guessed = dispositionFileName(contentDisposition);
        try {
            if (guessed == null) {
                guessed = URLUtil.guessFileName(url, contentDisposition,
                        mimeType);
            }
        } catch (Exception ignored) {
            // guessFileName bisa melempar untuk URL aneh; fallback di bawah.
        }
        String name = sanitize(guessed);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        if (base.matches("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}")) {
            name = "download" + (dot > 0 ? name.substring(dot) : "");
            dot = name.lastIndexOf('.');
        }
        if (name.isEmpty()) name = "download";
        // Tanpa ekstensi / .bin generik tapi mime dikenal: pakai
        // ekstensi mime-nya (APK tidak jadi download.bin).
        name = withMimeExtension(name, validMime(mimeType));
        return capLength(name);
    }

    /**
     * Ekstensi dari mime yang dikenal pasti; MimeTypeMap Android tidak
     * selalu memetakan mime paket Android, jadi APK disebut eksplisit.
     */
    private static String extensionForMime(String mime) {
        if (mime == null) return null;
        switch (mime) {
            case "application/vnd.android.package-archive": return "apk";
            case "application/pdf": return "pdf";
            case "application/zip": return "zip";
            case "application/json": return "json";
            case "text/plain": return "txt";
            case "text/html": return "html";
            case "image/png": return "png";
            case "image/jpeg": return "jpg";
            case "image/gif": return "gif";
            case "image/webp": return "webp";
            case "audio/mpeg": return "mp3";
            case "video/mp4": return "mp4";
            default:
                String ext = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(mime);
                return ext == null || ext.isEmpty()
                        || "bin".equals(ext) ? null : ext;
        }
    }

    /** Nama generik (download.bin/tanpa ekstensi) + mime jelas. */
    private static String withMimeExtension(String name, String mime) {
        String ext = extensionForMime(mime);
        if (ext == null) return name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String current = dot > 0 ? name.substring(dot + 1) : "";
        if (current.isEmpty() || "bin".equalsIgnoreCase(current)) {
            return capLength(base + "." + ext);
        }
        return name;
    }

    /**
     * Nama generik diperbaiki dari isi file sebenarnya (magic bytes):
     * lampiran APK dari pratinjau sering bermime octet-stream, jadi
     * tanpa ini hasilnya download.bin yang tidak bisa dibuka. ZIP yang
     * memuat AndroidManifest.xml adalah APK. Hanya nama generik yang
     * disentuh; nama asli dari server/anchor tidak diubah.
     */
    private static String sniffedName(byte[] data, String fileName) {
        int dot = fileName.lastIndexOf('.');
        String current = dot > 0 ? fileName.substring(dot + 1) : "";
        if (!current.isEmpty() && !"bin".equalsIgnoreCase(current)) {
            return fileName;
        }
        String ext = null;
        if (startsWith(data, "%PDF")) ext = "pdf";
        else if (startsWith(data, "\u0089PNG")) ext = "png";
        else if (data.length > 2
                && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8) {
            ext = "jpg";
        } else if (startsWith(data, "GIF8")) ext = "gif";
        else if (startsWith(data, "PK\u0003\u0004")) {
            ext = containsAscii(data, "AndroidManifest.xml") ? "apk" : "zip";
        }
        if (ext == null) return fileName;
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        return capLength(base + "." + ext);
    }

    private static boolean startsWith(byte[] data, String magic) {
        if (data.length < magic.length()) return false;
        for (int i = 0; i < magic.length(); i++) {
            if ((data[i] & 0xff) != magic.charAt(i)) return false;
        }
        return true;
    }

    private static boolean containsAscii(byte[] data, String needle) {
        int n = needle.length();
        outer:
        for (int i = 0; i + n <= data.length; i++) {
            for (int j = 0; j < n; j++) {
                if (data[i + j] != (byte) needle.charAt(j)) continue outer;
            }
            return true;
        }
        return false;
    }

    /** filename*=UTF-8''... / filename="..." dari content-disposition. */
    private static String dispositionFileName(String disposition) {
        if (disposition == null) return null;
        java.util.regex.Matcher star = java.util.regex.Pattern.compile(
                "filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)",
                java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(disposition);
        if (star.find()) {
            try {
                return java.net.URLDecoder.decode(
                        star.group(1).trim().replace("+", "%2B"),
                        StandardCharsets.UTF_8.name());
            } catch (Exception ignored) {
                // Jatuh ke filename biasa di bawah.
            }
        }
        java.util.regex.Matcher plain = java.util.regex.Pattern.compile(
                "filename\\s*=\\s*\"?([^\";]+)\"?",
                java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(disposition);
        return plain.find() ? plain.group(1).trim() : null;
    }

    /** Buang path traversal, karakter ilegal, titik/spasi di ujung. */
    private static String sanitize(String name) {
        if (name == null) return "";
        String cleaned = name.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        if (slash >= 0) cleaned = cleaned.substring(slash + 1);
        StringBuilder out = new StringBuilder(cleaned.length());
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c < 0x20 || c == 0x7f || "<>:\"/|?*".indexOf(c) >= 0) continue;
            out.append(c);
        }
        cleaned = out.toString().trim();
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1).trim();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned;
    }

    /** Batasi panjang nama (ekstensi dipertahankan). */
    private static String capLength(String name) {
        if (name.length() <= 180) return name;
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && name.length() - dot <= 16
                ? name.substring(dot) : "";
        return name.substring(0, 180 - ext.length()).trim() + ext;
    }

    /** Mime bersih "type/subtype" atau null bila tidak valid. */
    private static String validMime(String mimeType) {
        if (mimeType == null) return null;
        String mime = mimeType.split(";")[0].trim()
                .toLowerCase(java.util.Locale.ROOT);
        return mime.matches("[a-z0-9!#$&^_.+\\-]+/[a-z0-9!#$&^_.+\\-]+")
                ? mime : null;
    }

    /** Hasil evaluateJavascript berupa JSON; ambil string-nya. */
    private static String jsString(String result) {
        if (result == null || "null".equals(result)) return null;
        try {
            Object value = new JSONTokener(result).nextValue();
            return value instanceof String ? (String) value : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static void toast(Context app, String message) {
        Toast.makeText(app, message, Toast.LENGTH_LONG).show();
    }

    private static void postToast(Context app, String message) {
        new Handler(Looper.getMainLooper()).post(() -> toast(app, message));
    }
}
