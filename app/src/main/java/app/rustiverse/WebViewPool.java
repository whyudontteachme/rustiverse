package app.rustiverse;

import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.MutableContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.os.Message;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pool keep-alive WebView per profil.
 *
 * Di v1.0 WebView dibuat baru dan muse.ai dimuat ulang dari awal setiap kali
 * profil dibuka, lalu WebView dihancurkan saat keluar — pindah akun terasa
 * lag karena reload penuh. Sekarang WebView profil dipertahankan hidup di
 * pool ini: kembali ke profil yang sama tidak memuat ulang halaman, state dan
 * posisi scroll tetap.
 *
 * Batas memori adaptif (pool adaptif): jumlah WebView hidup mengikuti
 * jumlah profil (sampai 8, tier supporter) DAN kelas RAM perangkat —
 * lihat {@link #adaptiveLimit}. Batas tetap 3 yang lama membuat akun
 * ke-4 selalu menghancurkan profil LRU, jadi switch balik selalu reload
 * penuh. Bila penuh, profil LRU yang sedang tidak tampil dilepas dengan
 * destroy yang benar; sesi login tetap tersimpan di profil WebView dan
 * URL muse.ai terakhir yang aman dipulihkan saat dibuka lagi (tidak
 * pernah URL callback OAuth/connector). Tekanan memori sistem tetap
 * jadi katup lewat {@link #releaseIdle}. Preload dibatasi
 * {@link #MAX_PRELOAD} profil terakhir dipakai dan tidak pernah
 * membangunkan profil yang sedang tidur hemat RAM
 * ({@link MemorySaver}: profil lama tidak aktif ditidurkan, ditandai
 * {@link #isSleeping}, bangun memuat ulang tab aktifnya saja).
 * Evict batas pool / tekanan memori tidak pernah mengambil profil
 * yang tabnya sedang otorisasi belum selesai atau unduhannya
 * berjalan; pool boleh melampaui batas sementara daripada memutus
 * callback MCP/OAuth.
 *
 * Context: WebView dibuat dengan MutableContextWrapper berbasis application
 * context. Saat tampil, base context diganti activity yang menampilkannya
 * (tema/dialog benar); saat dilepas, base context dikembalikan ke application
 * context supaya activity tidak bocor selama WebView hidup di pool.
 */
public final class WebViewPool {

    /** Plafon absolut WebView hidup (tier supporter = 8 akun). */
    static final int MAX_ALIVE_CAP = 8;
    static final int MAX_PRELOAD = 2;
    private static final String HOME_URL = "https://muse.ai";

    /** Callback ke activity yang sedang menampilkan WebView ini. */
    public interface Host {
        void onProgress(Entry entry, int progress);
        void onMainFrameError(Entry entry);
        boolean onShowFileChooser(ValueCallback<Uri[]> callback,
                                  WebChromeClient.FileChooserParams params);
        void openExternal(Intent intent, String failMessage);
        void showToast(String message);
        /** window.open/target=_blank: tampilkan tab baru di profil ini. */
        boolean onCreateTab(Entry entry, Message resultMsg);
        /** Navigasi main-frame ke host non-muse.ai (link eksternal dari
         *  chat / redirect login): buka di tab baru profil ini,
         *  halaman Muse di belakang tidak ditimpa. */
        void onOpenExternalLink(Entry entry, String url);
        /** true hanya untuk profil yang sedang tampil:
         *  callback profil tersembunyi tidak boleh membuka file
         *  chooser/unduhan/aplikasi eksternal/popup. */
        boolean isEntryActive(Entry entry);
    }

    public static final class Entry {
        public final String profileId;
        public final String webViewProfileName;
        public final WebView webView;
        final MutableContextWrapper contextWrapper;
        WeakReference<Host> hostRef;
        /** true setelah halaman pertama selesai dimuat (progress 100). */
        public boolean loaded;
        public int progress;
        /** Profil yang sedang tampil di WebActivity. */
        boolean active;
        /** URL muse.ai terakhir yang aman dipulihkan setelah evict. */
        String lastSafeUrl;
        /** Terakhir profil ini aktif/dilihat (epoch ms). */
        long lastActiveMs;
        /**
         * Tab utama belum dimuat: profil bangun dari tidur dengan
         * tab ekstra sebagai tab aktif, jadi hanya tab aktif itu
         * yang dimuat ulang; muse.ai tab utama baru dimuat saat
         * tab utama dipilih / callback diteruskan ke sana.
         */
        boolean mainLoadDeferred;

        Entry(String profileId, String webViewProfileName, WebView webView,
              MutableContextWrapper contextWrapper) {
            this.profileId = profileId;
            this.webViewProfileName = webViewProfileName;
            this.webView = webView;
            this.contextWrapper = contextWrapper;
        }

        Host host() {
            return hostRef == null ? null : hostRef.get();
        }
    }

    // accessOrder=true: urutan iterasi = dari paling lama tidak dipakai (LRU).
    private static final LinkedHashMap<String, Entry> POOL =
            new LinkedHashMap<>(MAX_ALIVE_CAP + 1, 0.75f, true);

    /** URL aman terakhir per profil yang WebView-nya sudah dievict. */
    private static final java.util.HashMap<String, String> LAST_SAFE_URL =
            new java.util.HashMap<>();

    /**
     * Profil yang ditidurkan hemat RAM / tekanan memori: WebView
     * utamanya sudah dilepas, sesi login tetap, indikator tidur
     * tampil di daftar profil + switcher, preload tidak
     * membangunkannya. Dibersihkan saat pengguna membuka profil itu
     * ({@link #obtain}) atau profilnya dihapus.
     */
    private static final java.util.HashSet<String> SLEEPING_PROFILES =
            new java.util.HashSet<>();

    /**
     * Rumus pool adaptif (logika murni, bisa diuji tanpa perangkat):
     * plafon dari RAM — perangkat low-RAM / total RAM < 4 GB /
     * memory class < 256 MB: 3; >= 4 GB dan >= 256 MB: 5;
     * >= 6 GB dan >= 384 MB: 6; >= 8 GB dan >= 512 MB: 8.
     * Hasil akhir tidak pernah melebihi jumlah profil yang ada
     * (profileCount <= 0 = tidak diketahui, pakai plafon RAM) dan
     * tidak pernah di bawah 1. HP kentang tetap konservatif di 3.
     */
    static int adaptiveLimit(long totalRamBytes, int memoryClassMb,
                             boolean lowRamDevice, int profileCount) {
        int cap = ramCap(totalRamBytes, memoryClassMb, lowRamDevice);
        if (profileCount > 0) cap = Math.min(cap, profileCount);
        return Math.max(1, Math.min(MAX_ALIVE_CAP, cap));
    }

    /** Plafon kelas RAM saja, tanpa jumlah profil. */
    private static int ramCap(long totalRamBytes, int memoryClassMb,
                              boolean lowRamDevice) {
        final long gb = 1024L * 1024L * 1024L;
        if (lowRamDevice || totalRamBytes < 4 * gb || memoryClassMb < 256) {
            return 3;
        } else if (totalRamBytes >= 8 * gb && memoryClassMb >= 512) {
            return 8;
        } else if (totalRamBytes >= 6 * gb && memoryClassMb >= 384) {
            return 6;
        }
        return 5;
    }

    /**
     * Batas global WebView tab ekstra yang hidup (di atas pool utama):
     * HP kentang 2, kelas menengah 3, RAM besar 4-5. Tab di atas batas
     * ditidurkan LRU oleh {@link ProfileTabs} (URL disimpan, dimuat
     * lagi saat tab diaktifkan), jadi set tab per profil tetap utuh
     * tanpa menahan semua WebView-nya di RAM.
     */
    static int extraTabLiveLimit(Context context) {
        ActivityManager am = (ActivityManager)
                context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 2;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        int cap = ramCap(info.totalMem, am.getMemoryClass(),
                am.isLowRamDevice());
        if (cap <= 3) return 2;
        if (cap == 5) return 3;
        if (cap == 6) return 4;
        return 5;
    }

    /** Batas hidup untuk perangkat + jumlah profil saat ini. */
    static int currentLimit(Context context) {
        int profileCount = Profiles.load(context).size();
        ActivityManager am = (ActivityManager)
                context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return adaptiveLimit(0, 0, true, profileCount);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        return adaptiveLimit(info.totalMem, am.getMemoryClass(),
                am.isLowRamDevice(), profileCount);
    }

    /**
     * URL yang boleh disimpan/dipulihkan setelah evict: hanya https di
     * host muse.ai, tanpa penanda callback OAuth/connector/login di
     * path maupun query (code/state/token). Ragu = tidak aman, kembali
     * ke HOME_URL. Callback tidak pernah disimpan atau diputar ulang.
     */
    static boolean isSafeRestoreUrl(String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || !isMuseHost(uri.getHost())) {
            return false;
        }
        String path = uri.getPath() == null ? ""
                : uri.getPath().toLowerCase(java.util.Locale.ROOT);
        for (String marker : new String[]{"callback", "oauth", "connector",
                "/auth", "/login", "/connect"}) {
            if (path.contains(marker)) return false;
        }
        for (String param : new String[]{"code", "state", "token",
                "access_token", "id_token"}) {
            if (uri.getQueryParameter(param) != null) return false;
        }
        return true;
    }

    private WebViewPool() {}

    /**
     * User-agent Chrome Android bersih: UA
     * bawaan WebView membawa dua penanda yang tidak dimiliki Chrome
     * Android asli, "; wv" dan "Version/4.0", dan banyak situs
     * menolak/menurunkan fitur untuk WebView — dugaan penyebab
     * Ruang/Space Muse gagal dimuat ("Tidak bisa memuat ruang ini")
     * di dalam profil. Keduanya dibuang; versi Chrome asli dari UA
     * bawaan dipertahankan persis, jadi situs melihat Chrome Android
     * biasa. Contoh: "...(KHTML, like Gecko) Version/4.0 Chrome/131.0
     * Mobile Safari/537.36" menjadi "...(KHTML, like Gecko)
     * Chrome/131.0 Mobile Safari/537.36".
     */
    static String cleanUserAgent(String userAgent) {
        if (userAgent == null) return null;
        return userAgent.replace("; wv", "").replace("Version/4.0 ", "");
    }

    static void applyCleanUserAgent(WebSettings settings) {
        String cleaned = cleanUserAgent(settings.getUserAgentString());
        if (cleaned != null && !cleaned.isEmpty()) {
            settings.setUserAgentString(cleaned);
        }
    }

    /**
     * Ambil WebView profil ini dari pool, atau buat + muat muse.ai bila belum
     * ada. WebView yang sudah hidup TIDAK dimuat ulang.
     */
    public static Entry obtain(Context activity, String profileId,
                               String webViewProfileName, Host host) {
        // Dibuka pengguna: bangun dari tidur hemat RAM (tab aktifnya
        // dimuat ulang pemanggil; tab ekstra lain tetap tidur).
        SLEEPING_PROFILES.remove(profileId);
        Entry entry = POOL.get(profileId);
        if (entry == null) {
            // Tab aktif profil ini tab ekstra: tunda muat tab utama
            // supaya bangun dari tidur hanya memuat ulang tab aktif.
            boolean deferMain = ProfileTabs.activeTab(profileId) != null;
            entry = create(activity.getApplicationContext(), profileId,
                    webViewProfileName, deferMain);
            POOL.put(profileId, entry);
            trimToLimit(profileId, currentLimit(activity));
        }
        entry.lastActiveMs = System.currentTimeMillis();
        entry.contextWrapper.setBaseContext(activity);
        entry.hostRef = new WeakReference<>(host);
        setActive(entry);
        entry.webView.onResume();
        return entry;
    }

    /**
     * Preload profil di latar (tanpa activity penampil): WebView dibuat dan
     * muse.ai dimuat, jadi klik pertama terasa instan. Tidak melakukan apa-apa
     * bila profil sudah hidup di pool.
     */
    public static void preload(Context context, String profileId, String webViewProfileName) {
        // Profil tidur hemat RAM tidak dibangunkan diam-diam oleh
        // preload; hanya ketukan pengguna yang membangunkannya.
        if (SLEEPING_PROFILES.contains(profileId)) return;
        if (POOL.containsKey(profileId)) {
            POOL.get(profileId); // sentuh urutan LRU
            return;
        }
        Entry entry = create(context.getApplicationContext(), profileId,
                webViewProfileName, false);
        entry.lastActiveMs = System.currentTimeMillis();
        POOL.put(profileId, entry);
        trimToLimit(profileId, currentLimit(context));
    }

    public static boolean isAlive(String profileId) {
        return POOL.containsKey(profileId);
    }

    /** Profil ini sedang tidur hemat RAM (indikator UI). */
    static boolean isSleeping(String profileId) {
        return SLEEPING_PROFILES.contains(profileId)
                && !POOL.containsKey(profileId);
    }

    /** Id profil yang WebView utamanya hidup (sapuan hemat RAM). */
    static java.util.List<String> aliveProfileIds() {
        return new java.util.ArrayList<>(POOL.keySet());
    }

    /** Profil yang sedang tampil, atau null bila tidak ada. */
    static String activeProfileId() {
        for (Entry e : POOL.values()) {
            if (e.active) return e.profileId;
        }
        return null;
    }

    static long lastActiveMs(String profileId) {
        Entry entry = POOL.get(profileId);
        return entry == null ? 0L : entry.lastActiveMs;
    }

    /** Segarkan cap waktu aktif profil ini (sedang dilihat/baru ditinggal). */
    static void touchProfile(String profileId, long nowMs) {
        Entry entry = POOL.get(profileId);
        if (entry != null) entry.lastActiveMs = nowMs;
    }

    /** Tandai satu entry sebagai profil yang tampil; yang lain tersembunyi
     *  tapi tetap hidup bertumpuk di container WebActivity. */
    static void setActive(Entry activeEntry) {
        for (Entry e : POOL.values()) {
            e.active = (e == activeEntry);
            if (e.active) e.lastActiveMs = System.currentTimeMillis();
        }
    }

    /** Snapshot entry yang hidup, untuk jeda/lanjut semua saat activity
     *  ke latar/kembali dan pelepasan saat activity dihancurkan. */
    static java.util.List<Entry> aliveEntries() {
        return new java.util.ArrayList<>(POOL.values());
    }

    /**
     * Lepas WebView dari activity penampilnya tanpa menghancurkannya:
     * cabut dari parent, kembalikan context ke application, host
     * dikosongkan. Halaman muse.ai TIDAK di-onPause: pause
     * membekukan JS/websocket, jadi event yang datang selagi di
     * daftar profil (mis. kartu persetujuan Muse) baru ter-render
     * setelah pengguna pindah chat/profil. Yang membatasi umur
     * latarnya adalah tidur hemat RAM berbasis waktu
     * ({@link MemorySaver}), bukan pause. Ini HANYA dipakai saat
     * WebActivity dihancurkan (keluar ke daftar profil); switch
     * akun tidak detach/pause, WebView tetap bertumpuk di
     * container supaya tidak refresh.
     */
    public static void detach(Entry entry, Context appContext) {
        if (entry == null) return;
        ViewGroup parent = (ViewGroup) entry.webView.getParent();
        if (parent != null) parent.removeView(entry.webView);
        entry.hostRef = null;
        entry.active = false;
        // Keluar ke daftar profil: profil mulai menua dari sekarang
        // untuk tidur hemat RAM.
        entry.lastActiveMs = System.currentTimeMillis();
        entry.contextWrapper.setBaseContext(appContext);
        CookieManager.getInstance().flush();
    }

    /**
     * Hancurkan WebView profil ini karena profilnya DIHAPUS: URL
     * tersimpan ikut dibuang, tidak ada yang dipulihkan.
     */
    public static void destroy(String profileId) {
        // Tab ekstra profil ini ikut dibersihkan, dari mana pun
        // penghapusan profil dipicu.
        ProfileTabs.destroyProfile(profileId);
        LAST_SAFE_URL.remove(profileId);
        SLEEPING_PROFILES.remove(profileId);
        Entry entry = POOL.remove(profileId);
        if (entry != null) destroyEntry(entry, false);
    }

    /** Evict karena batas pool: simpan URL aman terakhir. */
    private static void evict(String profileId) {
        Entry entry = POOL.remove(profileId);
        if (entry != null) destroyEntry(entry, true);
    }

    /**
     * Tidurkan profil (hemat RAM): WebView utama dilepas dari pool
     * (URL aman terakhir disimpan, sesi login tetap di profil
     * WebView-nya) dan profil ditandai tidur untuk indikator UI.
     * Tab ekstranya ditidurkan pemanggil ({@link MemorySaver})
     * setelah memastikan tidak ada otorisasi/unduhan berjalan.
     * Profil tanpa WebView utama (sudah dievict batas pool) tetap
     * ditandai tidur bila tab ekstranya yang ditidurkan.
     */
    static void sleepProfile(String profileId) {
        evict(profileId);
        SLEEPING_PROFILES.add(profileId);
    }

    /** Profil tidak boleh dievict: otorisasi belum selesai / unduhan. */
    private static boolean evictProtected(Entry entry) {
        return ProfileTabs.hasAuthProtected(entry.profileId)
                || Downloads.hasActiveForProfile(entry.webViewProfileName)
                || Downloads.hasActiveFor(entry.webView);
    }

    /**
     * Lepas semua WebView yang sedang tidak tampil (tekanan memori),
     * kecuali profil yang otorisasinya belum selesai / unduhannya
     * berjalan. Yang dilepas ditandai tidur (indikator + preload
     * tidak membangunkannya diam-diam).
     */
    public static void releaseIdle() {
        String activeProfileId = null;
        Iterator<Map.Entry<String, Entry>> it = POOL.entrySet().iterator();
        while (it.hasNext()) {
            Entry entry = it.next().getValue();
            if (entry.active) {
                activeProfileId = entry.profileId;
            } else if (!evictProtected(entry)) {
                it.remove();
                destroyEntry(entry, true);
                SLEEPING_PROFILES.add(entry.profileId);
            }
        }
        // Tab ekstra ikut ditidurkan kecuali tab aktif profil tampil;
        // set tabnya dipertahankan, URL-nya dimuat lagi saat dibuka.
        ProfileTabs.sleepIdle(activeProfileId,
                activeProfileId == null ? ProfileTabs.MAIN_TAB_ID
                        : ProfileTabs.activeTabId(activeProfileId));
        MemorySaver.notifyUi();
    }

    private static void trimToLimit(String keepProfileId, int limit) {
        while (POOL.size() > limit) {
            String victimId = null;
            for (Map.Entry<String, Entry> e : POOL.entrySet()) {
                if (!e.getKey().equals(keepProfileId) && !e.getValue().active
                        && !evictProtected(e.getValue())) {
                    victimId = e.getKey(); // yang pertama = paling lama tidak dipakai
                    break;
                }
            }
            if (victimId == null) return; // semua sedang tampil; jangan paksa
            evict(victimId);
        }
    }

    private static void destroyEntry(Entry entry, boolean keepRestoreUrl) {
        if (keepRestoreUrl) {
            String url = entry.lastSafeUrl;
            String current = entry.webView.getUrl();
            if (isSafeRestoreUrl(current)) url = current;
            if (url != null) LAST_SAFE_URL.put(entry.profileId, url);
        }
        ViewGroup parent = (ViewGroup) entry.webView.getParent();
        if (parent != null) parent.removeView(entry.webView);
        entry.hostRef = null;
        entry.webView.stopLoading();
        entry.webView.setWebChromeClient(null);
        entry.webView.setWebViewClient(null);
        entry.webView.destroy();
        CookieManager.getInstance().flush();
    }

    @SuppressLint("SetJavaScriptEnabled")
    /**
     * Muat tab utama yang ditunda (tab utama dipilih / callback
     * masuk): URL aman terakhir, atau beranda muse.ai.
     */
    static void ensureMainLoaded(Entry entry) {
        if (entry == null || !entry.mainLoadDeferred) return;
        entry.mainLoadDeferred = false;
        entry.webView.loadUrl(entry.lastSafeUrl != null
                ? entry.lastSafeUrl : HOME_URL);
    }

    /** Muat URL tertentu di tab utama, membatalkan penundaan muat. */
    static void loadMainUrl(Entry entry, String url) {
        if (entry == null) return;
        entry.mainLoadDeferred = false;
        entry.webView.loadUrl(url);
    }

    private static Entry create(Context appContext, String profileId,
                                String webViewProfileName,
                                boolean deferMainLoad) {
        Strings.init(appContext);
        MutableContextWrapper wrapper = new MutableContextWrapper(appContext);
        WebView webView = new WebView(wrapper);
        // PENTING: setProfile sebelum WebView dipakai/loadUrl, supaya cookies
        // & storage akun ini terisolasi dari profil lain.
        if (MainActivity.multiProfileSupported()) {
            WebViewCompat.setProfile(webView, webViewProfileName);
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        // Cache HTTP standar: aset muse.ai yang sama tidak diunduh ulang.
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        // Tab di dalam profil untuk connect connector/MCP:
        // window.open ditangani host sebagai tab baru, bukan dibuang.
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSafeBrowsingEnabled(true);
        // UA Chrome bersih tanpa penanda "; wv" (lihat cleanUserAgent).
        applyCleanUserAgent(settings);
        // Pre-raster di luar layar: scroll/animasi lebih mulus.
        settings.setOffscreenPreRaster(true);
        // Keamanan: halaman web tidak boleh membaca file lokal.
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        // Mixed content mode kompatibilitas:
        // sama seperti Chrome Android, subresource http yang tidak aman
        // tetap diblokir, tapi yang pasif/kompatibel tidak mematahkan
        // halaman seperti Ruang Muse. File access tetap tertutup.
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        Entry entry = new Entry(profileId, webViewProfileName, webView, wrapper);
        // Penangkap file lampiran sejak document-start (origin
        // muse.ai saja): blob pratinjau tidak bisa di-fetch
        // setelah klik, jadi file dititipkan sebelum klik.
        Downloads.installCapture(webView);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!request.isForMainFrame()) {
                    // Subframe/iframe (mis. Ruang Muse) tidak diganggu;
                    // skema aplikasi dari iframe ditelan, tidak membuka
                    // aplikasi eksternal.
                    return !(url.startsWith("http://") || url.startsWith("https://"));
                }
                if ((url.startsWith("http://") || url.startsWith("https://"))
                        && !isMuseHost(Uri.parse(url).getHost())) {
                    // Link eksternal main-frame tidak menimpa halaman
                    // Muse: dialihkan ke tab profil yang sama.
                    // Dari profil tersembunyi/latar ditelan.
                    Host host = entry.host();
                    if (host != null && host.isEntryActive(entry)) {
                        host.onOpenExternalLink(entry, url);
                    }
                    return true;
                }
                return handleUrl(view, url, entry);
            }

            @Deprecated
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(view, url, entry);
            }

            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                // Cache respons file lampiran (pratinjau iframe
                // sandbox mengambil file lewat https): lapis kedua
                // unduhan blob. Kandidat lain tidak disentuh.
                return Downloads.interceptFile(view,
                        entry.webViewProfileName, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isSafeRestoreUrl(url)) entry.lastSafeUrl = url;
                if (isMuseHost(Uri.parse(url).getHost())) {
                    ActivityTracker.mark(entry.profileId);
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url,
                                               boolean isReload) {
                if (isSafeRestoreUrl(url)) entry.lastSafeUrl = url;
                if (isMuseHost(Uri.parse(url).getHost())) {
                    ActivityTracker.mark(entry.profileId);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame()) {
                    Host host = entry.host();
                    if (host != null) host.onMainFrameError(entry);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                // Sinyal generik saja: isi judul dibuang.
                ActivityTracker.mark(entry.profileId);
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                entry.progress = newProgress;
                if (newProgress >= 100) {
                    entry.loaded = true;
                    // Preload yang selesai di latar TIDAK di-pause:
                    // halaman Muse yang beku tidak me-render event
                    // yang datang (kartu persetujuan) sampai pengguna
                    // pindah chat. Umur latarnya dibatasi tidur
                    // hemat RAM berbasis waktu.
                }
                Host host = entry.host();
                if (host != null) host.onProgress(entry, newProgress);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                Host host = entry.host();
                return host != null && host.onCreateTab(entry, resultMsg);
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                Host host = entry.host();
                if (host == null || !host.isEntryActive(entry)) return false;
                return host.onShowFileChooser(callback, params);
            }
        });

        // Unduhan di dalam profil: DownloadManager dengan
        // cookie profil ini / blob-data dari konteks halaman ini,
        // bukan lagi dilempar ke browser sistem tanpa sesi. Profil
        // tersembunyi ditolak, seperti callback lain.
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            Host host = entry.host();
            if (host != null && host.isEntryActive(entry)) {
                Downloads.start(webView.getContext(), webView,
                        entry.webViewProfileName, url, userAgent,
                        contentDisposition, mimeType, contentLength, null);
            }
        });

        webView.setVisibility(View.VISIBLE);
        String restore = LAST_SAFE_URL.get(profileId);
        entry.lastSafeUrl = isSafeRestoreUrl(restore) ? restore : null;
        entry.mainLoadDeferred = deferMainLoad;
        if (!deferMainLoad) {
            webView.loadUrl(entry.lastSafeUrl != null
                    ? entry.lastSafeUrl : HOME_URL);
        }
        return entry;
    }

    /**
     * Tangani URL non-http(s) dari halaman utama profil.
     * @return true kalau URL ditangani (tidak dimuat apa adanya).
     */
    private static boolean handleUrl(WebView view, String url, Entry entry) {
        Host host = entry.host();
        boolean foreground = host != null && host.isEntryActive(entry);
        return handleUrl(view, url, host, foreground, entry);
    }

    /** Host muse.ai atau subdomainnya. */
    static boolean isMuseHost(String host) {
        return host != null && (host.equals("muse.ai") || host.endsWith(".muse.ai"));
    }

    /**
     * Handler link bersama halaman utama + tab.
     *
     * Bukti tes membuka Ruang Muse memicu toast "Tidak ada
     * aplikasi untuk membuka link ini" — muse.ai mencoba membuka
     * skema aplikasi native (intent:// / muse://) dan link itu diblokir
     * mentah-mentah, ruang webnya tidak pernah jalan. Sekarang:
     * - intent:// dengan S.browser_fallback_url http(s): fallback web
     *   dimuat di WebView yang sama (profil/tab pemilik link).
     * - skema/paket aplikasi Muse native: ditelan diam-diam, tidak
     *   membuka aplikasi eksternal (sesinya beda) dan tanpa toast.
     * - skema eksternal sah lain (tel:, mailto:, sms:, whatsapp:, dll)
     *   tetap dibuka aplikasi eksternal, hanya dari profil yang tampil;
     *   dari profil tersembunyi/latar semua ditelan.
     * Callback OAuth http(s) tidak pernah sampai sini dan tidak pernah
     * diteruskan ke luar.
     *
     * @return true kalau URL ditangani (tidak dimuat apa adanya).
     */
    static boolean handleUrl(WebView view, String url, Host host, boolean foreground) {
        return handleUrl(view, url, host, foreground, null);
    }

    /**
     * @param entry entry halaman utama pemilik link, atau null bila
     *              link berasal dari tab. Fallback web intent://
     *              ke host non-muse.ai dari halaman utama dialihkan ke
     *              tab, bukan dimuat menimpa chat.
     */
    static boolean handleUrl(WebView view, String url, Host host, boolean foreground,
                             Entry entry) {
        if (url == null) return false;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            return false; // muat di dalam WebView ini
        }
        String scheme = Uri.parse(url).getScheme();
        if ("muse".equals(scheme)) return true; // aplikasi native: telan
        if ("intent".equals(scheme)) {
            try {
                Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                String fallback = intent.getStringExtra("browser_fallback_url");
                if (fallback != null && (fallback.startsWith("http://")
                        || fallback.startsWith("https://"))) {
                    if (foreground) {
                        if (entry != null && host != null
                                && !isMuseHost(Uri.parse(fallback).getHost())) {
                            host.onOpenExternalLink(entry, fallback);
                        } else {
                            view.loadUrl(fallback);
                        }
                    }
                    return true;
                }
                if (isNativeClaudeIntent(intent)) return true; // telan diam-diam
                if (foreground && host != null) {
                    host.openExternal(intent, Strings.t("no_app_for_link"));
                }
            } catch (Exception e) {
                if (foreground && host != null) host.showToast(Strings.t("invalid_link"));
            }
            return true;
        }
        if (foreground && host != null) {
            host.openExternal(new Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                    Strings.t("no_app_for_link"));
        }
        return true;
    }

    /** Intent yang menunjuk aplikasi Muse native (paket atau skema data). */
    private static boolean isNativeClaudeIntent(Intent intent) {
        String pkg = intent.getPackage();
        if (pkg != null && pkg.toLowerCase(java.util.Locale.ROOT).contains("muse")) {
            return true;
        }
        Uri data = intent.getData();
        return data != null && "muse".equals(data.getScheme());
    }
}
