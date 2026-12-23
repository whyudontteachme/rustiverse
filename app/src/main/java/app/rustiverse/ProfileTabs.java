package app.rustiverse;

import android.content.Context;
import android.content.MutableContextWrapper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Tab per profil Android: tab pertama adalah halaman muse.ai profil
 * itu sendiri (WebView keep-alive di {@link WebViewPool}, tidak bisa
 * ditutup), tab ekstra adalah WebView anak berprofil AndroidX yang
 * sama (sesi/cookie sama dengan profil pemiliknya).
 *
 * Registry ini statis seperti pool: set tab tiap profil dipertahankan
 * saat pindah profil lewat switcher maupun keluar-masuk WebActivity,
 * sebisa RAM. Batasnya:
 * - Maks {@link #MAX_TABS_PER_PROFILE} tab per profil termasuk tab
 *   utama. Tab baru di atas batas menutup tab ekstra non-aktif
 *   tertua (yang tidak sedang alur otorisasi didahulukan untuk
 *   ditutup; tab aktif dan tab pembuka tidak pernah jadi korban).
 * - WebView tab ekstra yang HIDUP dibatasi global mengikuti kelas
 *   RAM perangkat (lihat WebViewPool.extraTabLiveLimit: 2 di HP
 *   kentang sampai 5 di RAM besar), di atas pool utama yang juga
 *   adaptif. Kelebihan ditidurkan LRU: WebView dihancurkan, URL
 *   terakhir disimpan di memori, tab dimuat lagi saat diaktifkan.
 *   Tab aktif profil yang tampil, tab otorisasi belum selesai
 *   ({@link #authProtected}), dan tab dengan unduhan berjalan tidak
 *   pernah ditidurkan LRU/tekanan memori — perlindungan yang sama
 *   dengan tidur berbasis waktu {@link MemorySaver}, jadi kedua
 *   jalur tidak dobel konflik.
 * - Tab eksternal/otorisasi profil lain di-pause saat profilnya
 *   tidak tampil, supaya tidak ada lalu lintas latar yang jalan
 *   lewat rute proxy profil yang sedang aktif (proxy Android
 *   process-wide). Tab muse.ai tambahan (+) TIDAK di-pause, sama
 *   seperti tab utama: onPause membekukan JS/websocket halaman,
 *   jadi event yang datang saat tersembunyi (mis. kartu
 *   persetujuan Muse) baru ter-render setelah pengguna pindah
 *   chat/profil. Tab muse diparkir alpha 0 tetap VISIBLE (lihat
 *   visibilityMode) supaya halaman tidak merasa hidden. Alur
 *   OAuth yang sedang jalan tidak dihancurkan hanya karena pindah
 *   profil.
 * - Tekanan memori sistem (releaseIdle pool) menidurkan semua tab
 *   ekstra kecuali tab aktif profil yang tampil dan tab terlindungi
 *   otorisasi/unduhan.
 * - Hemat RAM berbasis waktu ({@link MemorySaver}) menidurkan tab
 *   ekstra lama tidak dilihat dan profil lama tidak aktif; cap
 *   waktu terakhir dilihat/aktif dicatat di sini (lastSeenMs per
 *   tab, lastActiveMs per set profil).
 *
 * Menidurkan tab menghilangkan riwayat Back, posisi scroll, dan isi
 * form tab itu; yang dipertahankan hanya URL + status otorisasinya.
 * URL callback muse.ai tidak pernah disimpan untuk diputar ulang.
 *
 * Keputusan murni (batas tab, korban cap/tidur, urutan Back, label
 * domain, URL aman) dipisah sebagai fungsi statis tanpa panggilan
 * Android supaya bisa disimulasikan di JVM biasa.
 */
public final class ProfileTabs {

    /** Maks tab per profil termasuk tab utama muse.ai. */
    static final int MAX_TABS_PER_PROFILE = 5;
    /** Id tab utama muse.ai; tab ekstra id-nya > 0. */
    static final long MAIN_TAB_ID = 0L;
    static final String HOME_URL = "https://muse.ai";

    /** Keputusan tombol Back untuk tab yang sedang aktif. */
    enum BackAction { HISTORY, CLOSE_TAB, EXIT }

    /** Satu tab ekstra milik satu profil. */
    static final class Tab {
        final long id;
        final String profileId;
        final String webViewProfileName;
        WebView webView;
        MutableContextWrapper contextWrapper;
        /** true selama WebView-nya hidup; false = tidur. */
        boolean live;
        /** URL terakhir untuk dimuat lagi setelah tidur. */
        String savedUrl;
        /** Host terakhir untuk label chip tab. */
        String domain;
        /** Sudah mengunjungi host selain muse.ai (alur otorisasi/demo). */
        boolean armed;
        /**
         * true bila balik ke muse.ai harus diteruskan ke tab pembuka
         * (link eksternal dari tab utama/tab muse) lalu tab ini
         * ditutup; false untuk window.open (callback termuat di tab
         * ini, lalu tab tertutup sendiri) dan tab muse tambahan.
         */
        final boolean forwardCallback;
        /** Tab tujuan callback bila forwardCallback; MAIN_TAB_ID = utama. */
        final long callbackTabId;
        /** Tab muse.ai tambahan dari tombol + (tidak tertutup sendiri). */
        final boolean museTab;
        /** Halaman pernah selesai dimuat sejak tab dibuat/dibangunkan. */
        boolean pageFinished;
        int progress;
        long lastActiveSeq;
        /** Terakhir tab ini dilihat (epoch ms); 0 = belum diketahui. */
        long lastSeenMs;

        Tab(long id, String profileId, String webViewProfileName,
            boolean forwardCallback, long callbackTabId, boolean museTab) {
            this.id = id;
            this.profileId = profileId;
            this.webViewProfileName = webViewProfileName;
            this.forwardCallback = forwardCallback;
            this.callbackTabId = callbackTabId;
            this.museTab = museTab;
        }

        boolean sleeping() {
            return !live;
        }
    }

    /** Set tab satu profil: tab ekstra + tab mana yang aktif. */
    static final class TabSet {
        final String profileId;
        final List<Tab> extra = new ArrayList<>();
        long activeTabId = MAIN_TAB_ID;
        /**
         * URL muse.ai yang harus dimuat tab utama saat profil ini
         * tampil lagi (callback yang selesai saat profil lain aktif;
         * tidak dimuat diam-diam lewat rute proxy profil lain).
         */
        String pendingMainUrl;
        /** Terakhir profil ini aktif/dilihat (epoch ms). */
        long lastActiveMs;

        TabSet(String profileId) {
            this.profileId = profileId;
        }

        int totalTabs() {
            return 1 + extra.size();
        }

        Tab find(long tabId) {
            for (Tab tab : extra) {
                if (tab.id == tabId) return tab;
            }
            return null;
        }
    }

    private static final LinkedHashMap<String, TabSet> SETS =
            new LinkedHashMap<>();
    private static long nextTabId = 1L;
    private static long seq = 0L;

    private ProfileTabs() {}

    // --- Registry ---

    static TabSet setFor(String profileId) {
        TabSet set = SETS.get(profileId);
        if (set == null) {
            set = new TabSet(profileId);
            SETS.put(profileId, set);
        }
        return set;
    }

    static TabSet peekSet(String profileId) {
        return SETS.get(profileId);
    }

    static List<Tab> extraTabs(String profileId) {
        TabSet set = SETS.get(profileId);
        return set == null ? new ArrayList<>() : new ArrayList<>(set.extra);
    }

    static long activeTabId(String profileId) {
        TabSet set = SETS.get(profileId);
        return set == null ? MAIN_TAB_ID : set.activeTabId;
    }

    static Tab activeTab(String profileId) {
        TabSet set = SETS.get(profileId);
        return set == null ? null : set.find(set.activeTabId);
    }

    static void setActive(String profileId, long tabId) {
        TabSet set = setFor(profileId);
        long now = System.currentTimeMillis();
        Tab previous = set.find(set.activeTabId);
        if (previous != null && previous.id != tabId) {
            // Tab yang ditinggalkan mulai menua dari sekarang.
            previous.lastSeenMs = now;
        }
        set.activeTabId = tabId;
        set.lastActiveMs = now;
        Tab tab = set.find(tabId);
        if (tab != null) {
            tab.lastActiveSeq = ++seq;
            tab.lastSeenMs = now;
        }
    }

    /** Segarkan cap waktu tab aktif profil ini (sedang dilihat). */
    static void touchActiveTab(String profileId, long nowMs) {
        TabSet set = SETS.get(profileId);
        if (set == null) return;
        set.lastActiveMs = nowMs;
        Tab tab = set.find(set.activeTabId);
        if (tab != null) tab.lastSeenMs = nowMs;
    }

    /** Profil ini berhenti aktif sekarang (pindah profil/keluar). */
    static void touchProfile(String profileId, long nowMs) {
        touchActiveTab(profileId, nowMs);
    }

    static long lastActiveMs(String profileId) {
        TabSet set = SETS.get(profileId);
        return set == null ? 0L : set.lastActiveMs;
    }

    /** Id profil yang punya set tab (untuk sapuan hemat RAM). */
    static List<String> profileIds() {
        return new ArrayList<>(SETS.keySet());
    }

    /**
     * Tab otorisasi yang belum selesai tidak boleh ditidurkan /
     * ditutup korban batas: tab window.open (bukan forwardCallback,
     * bukan tab muse +; halaman pembuka mem-polling popup-nya) atau
     * rantai login/link eksternal yang sudah armed dan callback-nya
     * harus balik ke tab pembuka apa adanya. armed saja bukan
     * otorisasi — tab muse + yang navigasi ke host lain tetap bisa
     * tidur. Cermin tab_auth_protected desktop.
     */
    static boolean authProtected(Tab tab) {
        boolean windowOpen = !tab.forwardCallback && !tab.museTab;
        return windowOpen || (tab.armed && tab.forwardCallback);
    }

    /** Ada tab otorisasi belum selesai yang hidup di profil ini. */
    static boolean hasAuthProtected(String profileId) {
        TabSet set = SETS.get(profileId);
        if (set == null) return false;
        for (Tab tab : set.extra) {
            if (tab.live && authProtected(tab)) return true;
        }
        return false;
    }

    /** Buat tab ekstra baru (belum ada WebView; pemanggil yang membuat). */
    static Tab newTab(String profileId, String webViewProfileName,
                      boolean forwardCallback, long callbackTabId,
                      boolean museTab) {
        Tab tab = new Tab(nextTabId++, profileId, webViewProfileName,
                forwardCallback, callbackTabId, museTab);
        tab.lastActiveSeq = ++seq;
        tab.lastSeenMs = System.currentTimeMillis();
        TabSet set = setFor(profileId);
        set.lastActiveMs = tab.lastSeenMs;
        set.extra.add(tab);
        return tab;
    }

    /**
     * Tutup tab: WebView dihancurkan, tab dibuang dari set profilnya.
     * Bila tab aktif yang ditutup, pemanggil mengaktifkan tetangganya
     * (lihat {@link #neighborAfterClose}); di sini aktif direset ke
     * tab utama sebagai pengaman.
     */
    static void removeTab(Tab tab) {
        destroyWebView(tab);
        TabSet set = SETS.get(tab.profileId);
        if (set != null) {
            set.extra.remove(tab);
            if (set.activeTabId == tab.id) set.activeTabId = MAIN_TAB_ID;
        }
    }

    /** Profil dihapus: semua tabnya ikut dibersihkan. */
    static void destroyProfile(String profileId) {
        TabSet set = SETS.remove(profileId);
        if (set == null) return;
        for (Tab tab : set.extra) destroyWebView(tab);
        set.extra.clear();
    }

    /** Semua tab ekstra dari semua profil (untuk pause/detach). */
    static List<Tab> allTabs() {
        List<Tab> tabs = new ArrayList<>();
        for (TabSet set : SETS.values()) tabs.addAll(set.extra);
        return tabs;
    }

    static int liveExtraCount() {
        int count = 0;
        for (TabSet set : SETS.values()) {
            for (Tab tab : set.extra) {
                if (tab.live) count++;
            }
        }
        return count;
    }

    /** Tidurkan kelebihan tab hidup di atas batas RAM global. */
    static void enforceLiveCap(int liveCap, String currentProfileId,
                               long currentActiveTabId, long protectedTabId) {
        List<Tab> live = new ArrayList<>();
        for (TabSet set : SETS.values()) {
            for (Tab tab : set.extra) {
                if (tab.live) live.add(tab);
            }
        }
        for (Tab victim : chooseSleepVictims(live, liveCap,
                currentProfileId, currentActiveTabId, protectedTabId)) {
            sleepTab(victim);
        }
    }

    /**
     * Tekanan memori: tidurkan semua tab ekstra hidup kecuali tab
     * aktif profil yang sedang tampil (keepProfileId null = semua).
     */
    static void sleepIdle(String keepProfileId, long keepTabId) {
        for (TabSet set : SETS.values()) {
            for (Tab tab : set.extra) {
                if (!tab.live) continue;
                if (tab.profileId.equals(keepProfileId)
                        && tab.id == keepTabId) continue;
                // Otorisasi belum selesai / unduhan berjalan tidak
                // ditidurkan walau sistem menekan memori.
                if (authProtected(tab)) continue;
                if (tab.webView != null
                        && Downloads.hasActiveFor(tab.webView)) continue;
                sleepTab(tab);
            }
        }
    }

    /**
     * Tidurkan tab: simpan URL aman terakhir, hancurkan WebView.
     * Status armed/forwardCallback dipertahankan supaya tab
     * otorisasi yang dibangunkan tetap tertutup sendiri setelah
     * callback-nya termuat.
     */
    static void sleepTab(Tab tab) {
        if (tab.webView != null) {
            tab.savedUrl = safeSleepUrl(tab.webView.getUrl(), tab.savedUrl);
            String host = hostOf(tab.savedUrl);
            if (host != null) tab.domain = host;
        }
        destroyWebView(tab);
        tab.pageFinished = false;
        tab.progress = 0;
    }

    private static void destroyWebView(Tab tab) {
        if (tab.webView != null) {
            ViewGroup parent = (ViewGroup) tab.webView.getParent();
            if (parent != null) parent.removeView(tab.webView);
            tab.webView.stopLoading();
            tab.webView.setWebChromeClient(null);
            tab.webView.setWebViewClient(null);
            tab.webView.destroy();
            tab.webView = null;
            CookieManager.getInstance().flush();
        }
        tab.contextWrapper = null;
        tab.live = false;
    }

    /**
     * Tab ini boleh di-onPause saat tersembunyi/latar? Hanya tab
     * eksternal/otorisasi (perlindungan rute proxy process-wide).
     * Tab muse.ai tambahan tidak pernah: halaman Muse yang
     * di-pause membekukan JS/websocket-nya, event persetujuan yang
     * datang selagi tersembunyi tidak ter-render sampai pengguna
     * pindah chat — bug yang dilaporkan pengguna. Keputusan murni.
     */
    static boolean pauseWhenHidden(Tab tab) {
        return !tab.museTab;
    }

    /** Cara satu WebView ditampilkan di container bertumpuk. */
    enum VisibilityMode {
        /** Tab yang sedang dilihat: tampil normal. */
        SHOWN,
        /**
         * Halaman Muse yang tidak sedang dilihat: tetap VISIBLE
         * (alpha 0, tidak bisa disentuh/fokus) supaya
         * document.visibilityState halaman tetap "visible".
         * INVISIBLE membuat halaman merasa hidden dan UI muse.ai
         * menunda render event latar (kartu persetujuan) sampai
         * profil/chat dibuka lagi, walau mode Never sleep.
         */
        OFFSCREEN_VISIBLE,
        /** Tab eksternal/otorisasi: sembunyi seperti sebelumnya. */
        HIDDEN
    }

    /** Keputusan murni penempatan WebView di container. */
    static VisibilityMode visibilityMode(boolean isShown, boolean isMusePage) {
        if (isShown) return VisibilityMode.SHOWN;
        return isMusePage ? VisibilityMode.OFFSCREEN_VISIBLE
                : VisibilityMode.HIDDEN;
    }

    /** Lepas WebView tab dari activity penampil tanpa menghancurkannya. */
    static void detach(Tab tab, Context appContext) {
        if (tab.webView == null) return;
        ViewGroup parent = (ViewGroup) tab.webView.getParent();
        if (parent != null) parent.removeView(tab.webView);
        if (tab.contextWrapper != null) {
            tab.contextWrapper.setBaseContext(appContext);
        }
        if (pauseWhenHidden(tab)) tab.webView.onPause();
    }

    // --- Keputusan murni (bisa disimulasikan tanpa perangkat) ---

    /**
     * Korban batas tab per profil: tab ekstra non-aktif tertua.
     * Tab aktif, tab pembuka (protectedTabId), dan tab otorisasi
     * belum selesai tidak pernah jadi korban; bila semua ekstra
     * terlindungi, null dan pemanggil membiarkan cap terlampaui
     * sementara (tab otorisasi tertutup sendiri setelah callback)
     * daripada memutus OAuth. Tab muse + yang armed boleh jadi
     * korban: armed saja bukan otorisasi.
     */
    static Tab chooseCapVictim(List<Tab> extra, long activeTabId,
                               long protectedTabId) {
        Tab oldest = null;
        for (Tab tab : extra) {
            if (tab.id == activeTabId || tab.id == protectedTabId) continue;
            if (authProtected(tab)) continue;
            if (oldest == null
                    || tab.lastActiveSeq < oldest.lastActiveSeq) {
                oldest = tab;
            }
        }
        return oldest;
    }

    /**
     * Korban tidur LRU sampai jumlah hidup <= liveCap. Urutan
     * pengorbanan: tab profil lain dulu, lalu tab non-aktif profil
     * tampil; di dalam kelompok yang sama yang paling lama tidak
     * aktif duluan. Tab aktif profil tampil, tab pembuka, tab
     * otorisasi belum selesai, dan tab dengan unduhan berjalan
     * tidak pernah ditidurkan — bila semua kelebihan terlindungi,
     * batas hidup terlampaui sementara daripada memutus OAuth /
     * unduhan (perlindungan sama dengan {@link MemorySaver}).
     */
    static List<Tab> chooseSleepVictims(List<Tab> live, int liveCap,
                                        String currentProfileId,
                                        long currentActiveTabId,
                                        long protectedTabId) {
        List<Tab> candidates = new ArrayList<>();
        for (Tab tab : live) {
            if (!tab.live) continue;
            if (tab.id == protectedTabId) continue;
            if (authProtected(tab)) continue;
            if (tab.webView != null
                    && Downloads.hasActiveFor(tab.webView)) continue;
            if (tab.profileId.equals(currentProfileId)
                    && tab.id == currentActiveTabId) continue;
            candidates.add(tab);
        }
        candidates.sort((a, b) -> {
            int groupA = sleepGroup(a, currentProfileId);
            int groupB = sleepGroup(b, currentProfileId);
            if (groupA != groupB) return Integer.compare(groupA, groupB);
            return Long.compare(a.lastActiveSeq, b.lastActiveSeq);
        });
        int excess = 0;
        for (Tab tab : live) {
            if (tab.live) excess++;
        }
        excess -= Math.max(1, liveCap);
        List<Tab> victims = new ArrayList<>();
        for (Tab tab : candidates) {
            if (victims.size() >= excess) break;
            victims.add(tab);
        }
        return victims;
    }

    private static int sleepGroup(Tab tab, String currentProfileId) {
        return tab.profileId.equals(currentProfileId) ? 1 : 0;
    }

    /**
     * Tab yang diaktifkan setelah tab aktif ditutup: tetangga kanan,
     * bila tidak ada tetangga kiri, bila tidak ada tab utama.
     */
    static long neighborAfterClose(List<Tab> extra, long closingTabId) {
        for (int i = 0; i < extra.size(); i++) {
            if (extra.get(i).id == closingTabId) {
                if (i + 1 < extra.size()) return extra.get(i + 1).id;
                if (i > 0) return extra.get(i - 1).id;
                return MAIN_TAB_ID;
            }
        }
        return MAIN_TAB_ID;
    }

    /**
     * Urutan Back: mundur riwayat tab aktif dulu; riwayat habis dan
     * tab ekstra aktif = tutup tab itu; tab utama = keluar profil
     * seperti sebelumnya.
     */
    static BackAction backAction(long activeTabId, boolean canGoBack) {
        if (canGoBack) return BackAction.HISTORY;
        return activeTabId == MAIN_TAB_ID
                ? BackAction.EXIT : BackAction.CLOSE_TAB;
    }

    /** Host muse.ai atau subdomainnya. */
    static boolean isMuseHost(String host) {
        return host != null && (host.equals("muse.ai")
                || host.endsWith(".muse.ai"));
    }

    /**
     * Host dari URL untuk label chip tab, tanpa "www." supaya ringkas.
     * null bila URL tidak punya host (about:blank, data:, blob:).
     */
    static String hostOf(String url) {
        if (url == null) return null;
        try {
            String host = new java.net.URI(url).getHost();
            if (host == null) return null;
            host = host.toLowerCase(java.util.Locale.ROOT);
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * URL yang boleh disimpan saat tab ditidurkan: http(s) biasa
     * boleh (termasuk URL otorisasi eksternal, hanya di memori,
     * supaya alurnya bisa dilanjutkan), tapi URL muse.ai dengan
     * penanda callback/OAuth/login tidak pernah disimpan/diputar
     * ulang — sama seperti URL pulihan pool utama.
     */
    static boolean isSafeSleepUrl(String url) {
        if (url == null) return false;
        java.net.URI uri;
        try {
            uri = new java.net.URI(url);
        } catch (Exception e) {
            return false;
        }
        String scheme = uri.getScheme();
        if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
        if (!isMuseHost(hostOf(url))) return true;
        String path = uri.getPath() == null ? ""
                : uri.getPath().toLowerCase(java.util.Locale.ROOT);
        for (String marker : new String[]{"callback", "oauth", "connector",
                "/auth", "/login", "/connect"}) {
            if (path.contains(marker)) return false;
        }
        String query = uri.getQuery();
        if (query != null) {
            for (String pair : query.split("&")) {
                String key = pair.split("=", 2)[0]
                        .toLowerCase(java.util.Locale.ROOT);
                for (String param : new String[]{"code", "state", "token",
                        "access_token", "id_token"}) {
                    if (key.equals(param)) return false;
                }
            }
        }
        return true;
    }

    /**
     * URL simpan saat tidur: URL sekarang bila aman; URL muse.ai
     * tidak aman (callback) diganti beranda muse.ai; URL tanpa host
     * (about:blank/blob) memakai simpanan sebelumnya bila aman.
     */
    static String safeSleepUrl(String currentUrl, String fallbackUrl) {
        if (isSafeSleepUrl(currentUrl)) return currentUrl;
        if (isMuseHost(hostOf(currentUrl))) return HOME_URL;
        return isSafeSleepUrl(fallbackUrl) ? fallbackUrl : null;
    }

    /**
     * Tab otorisasi window.open tertutup sendiri setelah callback
     * muse.ai selesai termuat di tab itu. Tab muse tambahan (+)
     * tidak pernah tertutup sendiri; tab forwardCallback ditangani
     * jalur penerusan callback, bukan di sini.
     */
    static boolean shouldAutoCloseOnMuse(Tab tab, String host) {
        return tab.armed && !tab.forwardCallback && !tab.museTab
                && isMuseHost(host);
    }
}
