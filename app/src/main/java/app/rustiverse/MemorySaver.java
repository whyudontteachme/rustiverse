package app.rustiverse;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Hemat RAM Android: tab ekstra lama tidak dibuka dan profil lama
 * tidak aktif ditidurkan (WebView dihancurkan, URL + sesi login
 * tetap, bangun memuat ulang). Cermin perilaku desktop:
 * mode Hemat (tab 2 / profil 5 menit), Seimbang (30 / 60, default),
 * Tanpa tidur; menit bisa dipilih dari preset yang sama.
 *
 * Yang tidak pernah ditidurkan pemeriksa berkala ini:
 * - tab utama muse.ai profil aktif (dan tab ekstra aktifnya);
 * - tab otorisasi belum selesai (lihat
 *   {@link ProfileTabs#authProtected}: window.open/opener dan rantai
 *   login armed yang callback-nya harus balik), termasuk profil
 *   pemiliknya walau pengguna pindah profil di tengah OAuth;
 * - tab/profil dengan unduhan berjalan yang terlacak
 *   ({@link Downloads#hasActiveFor}).
 * Profil tidur tidak punya WebView hidup, jadi tidak ada lalu lintas
 * latar yang bisa jalan lewat rute proxy profil aktif (proxy Android
 * process-wide, fail-closed tetap di {@link Proxy}).
 *
 * Batas RAM lama tetap berlaku dan diselaraskan, bukan dobel:
 * cap 5 tab per profil, tidur LRU tab ekstra di atas batas kelas RAM
 * ({@link ProfileTabs#enforceLiveCap}), dan pelepasan tekanan memori
 * ({@link WebViewPool#releaseIdle}) memakai perlindungan otorisasi /
 * unduhan yang sama. Mode Tanpa tidur mematikan tidur berbasis
 * waktu; batas RAM/tekanan memori sistem tetap bisa menidurkan tab
 * ekstra supaya aplikasi tidak dibunuh sistem.
 *
 * Keputusan murni (mode/preset/ambang/perlindungan) dipisah sebagai
 * fungsi statis tanpa panggilan Android supaya bisa disimulasikan
 * di JVM biasa.
 */
final class MemorySaver {

    enum Mode {
        SAVING("saving"), BALANCED("balanced"), OFF("off");

        final String id;

        Mode(String id) {
            this.id = id;
        }

        static Mode fromId(String id) {
            for (Mode mode : values()) {
                if (mode.id.equals(id)) return mode;
            }
            return BALANCED;
        }
    }

    /** Preset menit yang boleh dipilih UI (sama dengan desktop). */
    static final int[] TAB_PRESETS = {2, 5, 10, 15, 30, 60};
    static final int[] PROFILE_PRESETS = {5, 15, 30, 60, 120, 240};

    private static final String PREFS = "rustiverse_settings";
    private static final String KEY_MODE = "memory_mode";
    private static final String KEY_TAB_MINUTES = "memory_tab_minutes";
    private static final String KEY_PROFILE_MINUTES =
            "memory_profile_minutes";
    /** Pemeriksa berkala; ambang terkecil 2 menit, semenit cukup. */
    private static final long SWEEP_INTERVAL_MS = 60_000L;

    /** Pengaturan hemat RAM yang sudah disanitasi. */
    static final class Settings {
        final Mode mode;
        final int tabMinutes;
        final int profileMinutes;

        Settings(Mode mode, int tabMinutes, int profileMinutes) {
            this.mode = mode;
            this.tabMinutes = tabMinutes;
            this.profileMinutes = profileMinutes;
        }

        boolean enabled() {
            return mode != Mode.OFF;
        }
    }

    private MemorySaver() {}

    // --- Keputusan murni (bisa disimulasikan tanpa perangkat) ---

    /**
     * Sanitasi nilai tersimpan: mode tidak dikenal = Seimbang,
     * menit di luar preset = preset mode itu (Tanpa tidur memakai
     * preset Seimbang sebagai menit terakhir yang dipertahankan).
     */
    static Settings sanitize(String modeId, int tabMinutes,
                             int profileMinutes) {
        Mode mode = Mode.fromId(modeId);
        Settings preset = preset(mode, null);
        return new Settings(mode,
                contains(TAB_PRESETS, tabMinutes)
                        ? tabMinutes : preset.tabMinutes,
                contains(PROFILE_PRESETS, profileMinutes)
                        ? profileMinutes : preset.profileMinutes);
    }

    /**
     * Preset menit tiap mode: Hemat 2/5, Seimbang 30/60. Tanpa
     * tidur mempertahankan menit terakhir (current boleh null =
     * preset Seimbang).
     */
    static Settings preset(Mode mode, Settings current) {
        switch (mode) {
            case SAVING:
                return new Settings(mode, 2, 5);
            case OFF:
                return new Settings(mode,
                        current != null ? current.tabMinutes : 30,
                        current != null ? current.profileMinutes : 60);
            case BALANCED:
            default:
                return new Settings(Mode.BALANCED, 30, 60);
        }
    }

    private static boolean contains(int[] values, int wanted) {
        for (int value : values) {
            if (value == wanted) return true;
        }
        return false;
    }

    /**
     * Tidurkan satu tab ekstra? Tidak pernah: mode Tanpa tidur, tab
     * sudah tidur, tab aktif profil aktif (sedang dilihat), tab
     * otorisasi belum selesai, tab dengan unduhan berjalan, cap
     * waktu belum diketahui (0). Selain itu tidur bila terakhir
     * dilihat sudah melewati ambang menit tab. Tab aktif profil
     * TIDAK aktif boleh tidur (profilnya menyusul di ambang profil).
     */
    static boolean tabShouldSleep(Settings settings, long nowMs,
                                  long lastSeenMs, boolean live,
                                  boolean isActiveTab,
                                  boolean profileIsActive,
                                  boolean authProtected,
                                  boolean hasDownload) {
        if (!settings.enabled() || !live || authProtected || hasDownload
                || lastSeenMs <= 0
                || (profileIsActive && isActiveTab)) {
            return false;
        }
        return nowMs - lastSeenMs >= settings.tabMinutes * 60_000L;
    }

    /**
     * Tidurkan satu profil utuh (tab utama + tab ekstranya)? Tidak
     * pernah: mode Tanpa tidur, profil aktif, profil sudah tidur /
     * tidak punya WebView hidup, salah satu tabnya otorisasi belum
     * selesai, unduhan berjalan, cap waktu belum diketahui (0).
     * Selain itu tidur bila terakhir aktif melewati ambang profil.
     */
    static boolean profileShouldSleep(Settings settings, long nowMs,
                                      long lastActiveMs,
                                      boolean profileIsActive,
                                      boolean alreadySleeping,
                                      boolean hasLiveWebView,
                                      boolean hasAuthProtectedTab,
                                      boolean hasDownload) {
        if (!settings.enabled() || profileIsActive || alreadySleeping
                || !hasLiveWebView || hasAuthProtectedTab || hasDownload
                || lastActiveMs <= 0) {
            return false;
        }
        return nowMs - lastActiveMs
                >= settings.profileMinutes * 60_000L;
    }

    // --- Persisten (SharedPreferences yang sama dengan tema/bahasa) ---

    static Settings load(Context context) {
        android.content.SharedPreferences prefs = context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return sanitize(prefs.getString(KEY_MODE, Mode.BALANCED.id),
                prefs.getInt(KEY_TAB_MINUTES, 30),
                prefs.getInt(KEY_PROFILE_MINUTES, 60));
    }

    static void save(Context context, Settings settings) {
        Settings clean = sanitize(settings.mode.id, settings.tabMinutes,
                settings.profileMinutes);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODE, clean.mode.id)
                .putInt(KEY_TAB_MINUTES, clean.tabMinutes)
                .putInt(KEY_PROFILE_MINUTES, clean.profileMinutes)
                .apply();
    }

    // --- Pemeriksa berkala + sapuan tidur ---

    private static Context appContext;
    private static Handler handler;
    private static Runnable listener;
    private static final Runnable SWEEP_LOOP = new Runnable() {
        @Override
        public void run() {
            sweep();
            if (handler != null) {
                handler.postDelayed(this, SWEEP_INTERVAL_MS);
            }
        }
    };

    /** Mulai pemeriksa berkala (sekali; aman dipanggil berulang). */
    static synchronized void start(Context context) {
        appContext = context.getApplicationContext();
        if (handler != null) return;
        handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(SWEEP_LOOP, SWEEP_INTERVAL_MS);
    }

    /**
     * Listener UI yang sedang tampil (daftar profil / layar profil)
     * untuk menggambar ulang indikator tidur setelah sapuan.
     * Satu listener saja; activity memasang saat resume dan
     * melepasnya saat pause.
     */
    static void setListener(Runnable newListener) {
        listener = newListener;
    }

    static void clearListener(Runnable oldListener) {
        if (listener == oldListener) listener = null;
    }

    /** Indikator tidur berubah di luar sapuan (tekanan memori). */
    static void notifyUi() {
        if (listener != null) listener.run();
    }

    /** Sapu sekarang juga (pengaturan diganti, profil/tab berganti). */
    static void sweepNow(Context context) {
        start(context);
        sweep();
    }

    /**
     * Profil yang kebal tidur karena sedang dilihat: hanya bila
     * layar profil benar-benar di depan. Aplikasi di latar, profil
     * "aktif" di pool menua dari cap waktu pause-nya dan bisa
     * ditidurkan sesuai ambang — halaman Muse tidak di-onPause
     * lagi (kartu persetujuan harus tetap ter-render), jadi tidur
     * berbasis waktu inilah pembatas umur latarnya. Keputusan
     * murni.
     */
    static String effectiveActiveProfileId(String poolActiveProfileId,
                                           boolean foreground) {
        return foreground ? poolActiveProfileId : null;
    }

    /**
     * Satu putaran: segarkan cap waktu profil + tab aktif (yang
     * sedang dilihat tidak pernah menua), lalu tidurkan profil /
     * tab ekstra tidak aktif yang melewati ambang mode terpilih.
     * Menidurkan tab = URL aman disimpan lalu WebView dihancurkan
     * ({@link ProfileTabs#sleepTab}); menidurkan profil = semua tab
     * ekstranya tidur + WebView utama dilepas dari pool
     * ({@link WebViewPool#sleepProfile}), sesi login tetap di profil
     * WebView-nya dan bangun hanya memuat ulang tab aktifnya.
     */
    private static void sweep() {
        if (appContext == null) return;
        Settings settings = load(appContext);
        long now = System.currentTimeMillis();
        String activeProfileId = effectiveActiveProfileId(
                WebViewPool.activeProfileId(), WebActivity.isForeground());
        if (activeProfileId != null) {
            WebViewPool.touchProfile(activeProfileId, now);
            ProfileTabs.touchActiveTab(activeProfileId, now);
        }
        if (!settings.enabled()) return;

        Set<String> profileIds = new LinkedHashSet<>();
        profileIds.addAll(WebViewPool.aliveProfileIds());
        profileIds.addAll(ProfileTabs.profileIds());

        boolean changed = false;
        for (String profileId : profileIds) {
            boolean profileActive = profileId.equals(activeProfileId);
            List<ProfileTabs.Tab> tabs = ProfileTabs.extraTabs(profileId);
            boolean hasLive = WebViewPool.isAlive(profileId);
            boolean hasAuth = false;
            for (ProfileTabs.Tab tab : tabs) {
                if (tab.live) hasLive = true;
                if (tab.live && ProfileTabs.authProtected(tab)) {
                    hasAuth = true;
                }
            }
            boolean hasDownload = Downloads.hasActiveForProfile(
                    Profiles.webViewProfileName(profileId));
            long lastActive = Math.max(
                    WebViewPool.lastActiveMs(profileId),
                    ProfileTabs.lastActiveMs(profileId));
            if (profileShouldSleep(settings, now, lastActive,
                    profileActive, WebViewPool.isSleeping(profileId),
                    hasLive, hasAuth, hasDownload)) {
                // Cek ulang perlindungan tepat sebelum menghancurkan:
                // unduhan/otorisasi yang baru mulai tidak ikut tidur.
                boolean stillSafe = !Downloads.hasActiveForProfile(
                        Profiles.webViewProfileName(profileId));
                for (ProfileTabs.Tab tab : tabs) {
                    if (tab.live && ProfileTabs.authProtected(tab)) {
                        stillSafe = false;
                    }
                }
                if (stillSafe) {
                    for (ProfileTabs.Tab tab : tabs) {
                        if (tab.live) ProfileTabs.sleepTab(tab);
                    }
                    WebViewPool.sleepProfile(profileId);
                    changed = true;
                    continue;
                }
            }
            long activeTabId = ProfileTabs.activeTabId(profileId);
            for (ProfileTabs.Tab tab : new ArrayList<>(tabs)) {
                boolean download = tab.webView != null
                        && Downloads.hasActiveFor(tab.webView);
                if (tabShouldSleep(settings, now, tab.lastSeenMs,
                        tab.live, tab.id == activeTabId, profileActive,
                        ProfileTabs.authProtected(tab), download)) {
                    ProfileTabs.sleepTab(tab);
                    changed = true;
                }
            }
        }
        if (changed && listener != null) listener.run();
    }
}
