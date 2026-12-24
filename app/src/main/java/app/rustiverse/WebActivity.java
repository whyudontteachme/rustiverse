package app.rustiverse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Layar profil: menampilkan WebView keep-alive dari {@link WebViewPool} yang
 * membuka muse.ai resmi dengan profil WebView terpisah. Keluar dari layar ini
 * TIDAK menghancurkan WebView — kembali ke profil yang sama
 * langsung tampil tanpa memuat ulang halaman. Login terjadi di halaman resmi
 * itu; aplikasi tidak melihat/menyimpan password.
 */
public class WebActivity extends Activity implements WebViewPool.Host {

    public static final String EXTRA_PROFILE_ID = "profile_id";
    public static final String EXTRA_PROFILE_NAME = "profile_name";
    public static final String EXTRA_WEBVIEW_PROFILE = "webview_profile";
    /** URL yang dibuka sebagai tab ekstra profil ini setelah rute proxy
     *  diterapkan (mis. Test IP dari dialog rute). */
    public static final String EXTRA_OPEN_POPUP_URL = "open_popup_url";

    private static final int FILE_CHOOSER_REQUEST = 1001;

    /**
     * Layar profil sedang di depan (resume, belum pause).
     * {@link MemorySaver} memakainya: profil aktif hanya kebal
     * tidur selagi benar-benar dilihat; di latar ia menua dari
     * cap waktu pause dan bisa ditidurkan sesuai ambang, lalu
     * dibangunkan lagi saat resume.
     */
    private static volatile boolean foreground;

    static boolean isForeground() {
        return foreground;
    }

    private Theme theme;
    private String lang;
    private String themeId;
    private TextView headerSub;
    // Token pergantian profil: hanya hasil penerapan proxy terakhir
    // yang boleh menampilkan profil tujuannya (ketukan switcher cepat).
    private int routeToken;
    private WebViewPool.Entry entry;
    private String currentProfileId;
    private String currentProfileName;
    private FrameLayout contentFrame;
    private FrameLayout headerAvatar;
    private TextView headerAvatarText;
    private TextView headerTitle;
    private View switcherGroup;
    private ProgressBar progressBar;
    // Switcher akun di dalam profil: bottom sheet berisi semua
    // profil; ketuk profil lain pindah di tempat memakai pool keep-alive
    // yang sama, tanpa balik ke daftar profil.
    private FrameLayout switcherOverlay;
    private LinearLayout switcherList;
    private ScrollView switcherScroll;
    private int switcherMaxListHeight;
    private EditText switcherSearch;
    private String switcherQuery = "";
    // Bar tab per profil di bawah header: chip tab utama muse.ai
    // (tidak bisa ditutup) + chip tab ekstra (label domain + ✕) +
    // tombol +. Set tab tiap profil hidup di ProfileTabs; header dan
    // switcher tetap bisa dipakai saat tab ekstra aktif.
    private HorizontalScrollView tabScroll;
    private LinearLayout tabRow;
    private ValueCallback<Uri[]> filePathCallback;
    // Sapuan hemat RAM mengubah tab/profil tidur: gambar ulang bar
    // tab + switcher (bila terbuka) supaya indikatornya jujur.
    private final Runnable memoryListener = () -> {
        renderTabBar();
        if (switcherVisible()) renderSwitcherList();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lang = Strings.lang(this);
        theme = Theme.of(this);
        themeId = theme.id;
        theme.applyWindow(this);

        String profileId = getIntent().getStringExtra(EXTRA_PROFILE_ID);
        String profileName = getIntent().getStringExtra(EXTRA_PROFILE_NAME);
        String webViewProfile = getIntent().getStringExtra(EXTRA_WEBVIEW_PROFILE);
        if (profileId == null) profileId = "default";
        if (profileName == null) profileName = Strings.t(this, "default_profile_name");
        if (webViewProfile == null) webViewProfile = "rustiverse_default";
        currentProfileId = profileId;
        currentProfileName = profileName;
        Profiles.markUsed(this, profileId);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Bilah atas: nama profil + tombol kembali ke daftar + muat ulang.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setBackgroundColor(theme.bgDeep);

        Button backToList = new Button(this);
        backToList.setText(Strings.t(this, "back_profiles"));
        styleBarButton(backToList);
        backToList.setOnClickListener(v -> finish());
        bar.addView(backToList);

        // Kelompok tengah header = tombol switcher akun: ketuk
        // avatar/nama membuka bottom sheet ganti akun di tempat.
        LinearLayout switcher = new LinearLayout(this);
        switcher.setOrientation(LinearLayout.HORIZONTAL);
        switcher.setGravity(Gravity.CENTER_VERTICAL);
        switcher.setMinimumHeight(dp(48));
        switcher.setPadding(dp(6), 0, dp(6), 0);
        switcher.setOnClickListener(v -> showSwitcher());
        switcherGroup = switcher;

        headerAvatar = new FrameLayout(this);
        headerAvatar.setBackground(theme.circle(theme.avatarColor(profileId)));
        headerAvatarText = new TextView(this);
        headerAvatarText.setText(RustCore.initials(profileName));
        headerAvatarText.setTextColor(theme.avatarInk);
        headerAvatarText.setTypeface(Typeface.DEFAULT_BOLD);
        headerAvatarText.setGravity(Gravity.CENTER);
        headerAvatar.addView(headerAvatarText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        switcher.addView(headerAvatar, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout headerLabels = new LinearLayout(this);
        headerLabels.setOrientation(LinearLayout.VERTICAL);
        headerLabels.setGravity(Gravity.CENTER_VERTICAL);
        headerLabels.setPadding(dp(8), 0, dp(2), 0);
        headerTitle = new TextView(this);
        headerTitle.setText(profileName);
        headerTitle.setTextColor(theme.headerText);
        headerTitle.setTextSize(17);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerLabels.addView(headerTitle);
        // Sub-header: label jalur profil aktif.
        headerSub = new TextView(this);
        headerSub.setTextColor(theme.headerAccent);
        headerSub.setTextSize(11);
        headerSub.setTypeface(theme.labelTypeface());
        headerSub.setSingleLine(true);
        headerSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerLabels.addView(headerSub);
        // Nama dapat ruang prioritas (weight) di antara avatar dan
        // chevron; ellipsis hanya untuk nama yang sangat panjang.
        switcher.addView(headerLabels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chevron = new TextView(this);
        chevron.setText("▾");
        chevron.setTextColor(theme.headerAccent);
        chevron.setTextSize(15);
        chevron.setTypeface(Typeface.DEFAULT_BOLD);
        switcher.addView(chevron);
        bar.addView(switcher, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        updateHeader();

        Button reload = new Button(this);
        reload.setText(Strings.t(this, "reload"));
        styleBarButton(reload);
        reload.setOnClickListener(v -> reloadActiveTab());
        bar.addView(reload);
        root.addView(bar);

        // Bar tab ringkas geser menyamping, tepat di bawah header.
        buildTabBar(root);

        if (!MainActivity.multiProfileSupported()) {
            TextView warn = new TextView(this);
            warn.setText(Strings.t(this, "warning_prefix")
                    + Strings.t(this, "multiprofile_warning_web"));
            warn.setTextSize(13);
            warn.setTextColor(theme.warnText);
            warn.setBackgroundColor(theme.warnBg);
            warn.setPadding(dp(12), dp(8), dp(12), dp(8));
            root.addView(warn);
        }

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(theme.bar));
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        // Area konten: WebView profil-profil yang hidup bertumpuk di
        // sini; switch akun hanya menukar mana yang tampil,
        // tanpa detach/pause, supaya halaman tidak refresh.
        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // WebView profil diambil setelah rute proxy diterapkan; lihat
        // akhir onCreate (setelah setContentView, karena callback
        // penerapan bisa sinkron dan bar tab harus sudah ada).

        buildSwitcherOverlay();

        FrameLayout frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Switcher paling atas: bisa dibuka di atas halaman profil
        // maupun tab ekstra aktif; header tidak pernah terkunci tab.
        frame.addView(switcherOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);

        // Ambil WebView keep-alive profil ini SETELAH rute proxy-nya
        // diterapkan: halaman tidak boleh mulai
        // memuat langsung sebelum proxy profil ini terpasang. Bila
        // sudah hidup dan halamannya sudah termuat, tidak ada reload.
        progressBar.setVisibility(View.VISIBLE);
        final String openProfileId = profileId;
        final String openWebViewProfile = webViewProfile;
        final int token = ++routeToken;
        Proxy.applyForProfile(this, profileId, result -> {
            if (token != routeToken || isFinishing() || isDestroyed()) return;
            if (result == Proxy.Result.APPLIED) {
                showProfile(openProfileId, openWebViewProfile);
            } else {
                confirmOpenWithoutProxy(result, () ->
                        showProfile(openProfileId, openWebViewProfile));
            }
        });
    }

    /**
     * Tampilkan profil yang rutenya sudah diterapkan: ambil WebView
     * keep-alive-nya dari pool, pasang bertumpuk beserta set tabnya,
     * segarkan header/bar tab, terapkan callback yang tertunda selama
     * profil ini tidak tampil, dan buka tab tujuan bila diminta
     * (Test IP).
     */
    private void showProfile(String profileId, String webViewProfile) {
        entry = WebViewPool.obtain(this, profileId, webViewProfile, this);
        attachEntry(entry);
        attachProfileTabs(profileId);
        updateHeader();
        // Tab aktif profil ini yang sempat ditidurkan (batas RAM /
        // tekanan memori) dibangunkan: URL simpannya dimuat lagi.
        ProfileTabs.Tab active = ProfileTabs.activeTab(profileId);
        if (active != null && active.sleeping()) wakeTab(active);
        applyTabVisibility();
        ProfileTabs.enforceLiveCap(WebViewPool.extraTabLiveLimit(this),
                profileId, ProfileTabs.activeTabId(profileId),
                ProfileTabs.MAIN_TAB_ID);
        // Profil ini baru bangun/aktif; profil/tab lain yang sudah
        // melewati ambang hemat RAM ditidurkan sekarang juga.
        MemorySaver.sweepNow(this);
        renderTabBar();
        updateProgressForActiveTab();
        ProfileTabs.TabSet set = ProfileTabs.peekSet(profileId);
        if (set != null && set.pendingMainUrl != null) {
            String pending = set.pendingMainUrl;
            set.pendingMainUrl = null;
            WebViewPool.loadMainUrl(entry, pending);
        }
        String tabUrl = getIntent().getStringExtra(EXTRA_OPEN_POPUP_URL);
        if (tabUrl != null) {
            // Sekali saja: recreate (tema/bahasa) tidak membuka ulang.
            getIntent().removeExtra(EXTRA_OPEN_POPUP_URL);
            openUrlTab(entry, tabUrl, true, ProfileTabs.MAIN_TAB_ID);
        }
    }

    /**
     * Rute proxy profil ini tidak bisa diterapkan (fitur tidak didukung
     * perangkat / URL tersimpan tidak valid / API gagal). Fail-closed:
     * halaman TIDAK dimuat diam-diam secara langsung; pengguna memilih
     * tetap membuka (sadar tanpa proxy/rute lama) atau kembali.
     */
    private void confirmOpenWithoutProxy(Proxy.Result result, Runnable open) {
        progressBar.setVisibility(View.GONE);
        String titleKey;
        String messageKey;
        if (result == Proxy.Result.UNSUPPORTED) {
            titleKey = "proxy_unsupported_title";
            messageKey = "proxy_unsupported_message";
        } else if (result == Proxy.Result.INVALID) {
            titleKey = "proxy_invalid_title";
            messageKey = "proxy_invalid_message";
        } else {
            titleKey = "proxy_failed_title";
            messageKey = "proxy_failed_message";
        }
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, titleKey))
                .setMessage(Strings.f(this, messageKey, currentProfileName))
                .setPositiveButton(Strings.t(this, "open_direct_anyway"),
                        (d, w) -> open.run())
                .setNegativeButton(Strings.t(this, "go_back"),
                        (d, w) -> {
                            if (entry == null) finish();
                        })
                .setCancelable(false)
                .show(), this);
    }

    // --- Switcher akun di dalam profil ---

    private void updateHeader() {
        headerAvatar.setBackground(theme.circle(theme.avatarColor(currentProfileId)));
        headerAvatarText.setText(RustCore.initials(currentProfileName));
        headerTitle.setText(currentProfileName);
        Profiles.Meta meta = Profiles.meta(this, currentProfileId);
        headerSub.setText(meta.routeLabel(this));
        headerSub.setTextColor(theme.headerAccent);
        switcherGroup.setContentDescription(
                Strings.f(this, "switcher_cd", currentProfileName));
    }

    /**
     * Tampilkan entry ini di container bertumpuk: WebView yang
     * sudah terpasang TIDAK dicabut dan TIDAK di-pause saat switch —
     * detach + onPause lama membuat muse.ai merasa tab disembunyikan
     * lalu ditampilkan lagi, tampilannya memuat ulang (refresh).
     * Profil yang tidak tampil diparkir alpha 0 tapi tetap VISIBLE
     * (lihat applyTabVisibility): ukuran layout persis, jadi kembali
     * ke profil itu tidak ada resize/relayout, dan halaman tetap
     * merasa visible sehingga event latar ter-render; JS/timer/
     * websocket tetap jalan karena tidak ada onPause. Entry baru (pertama dibuka/preload) ditempel
     * sekali di sini.
     */
    private void attachEntry(WebViewPool.Entry e) {
        if (e.webView.getParent() != contentFrame) {
            ViewGroup parent = (ViewGroup) e.webView.getParent();
            if (parent != null) parent.removeView(e.webView);
            contentFrame.addView(e.webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        // Visibilitas semua anak container (tab utama profil-profil +
        // tab ekstra) diatur applyTabVisibility mengikuti tab aktif
        // profil yang tampil.
        applyTabVisibility();
    }

    /**
     * Hanya WebView tab aktif profil yang tampil yang terlihat
     * normal. Halaman Muse lain (tab utama profil lain + tab muse
     * tambahan) tetap VISIBLE dengan alpha 0 dan tidak bisa
     * disentuh/fokus: INVISIBLE membuat document.visibilityState
     * halaman jadi "hidden", dan UI muse.ai menunda render event
     * latar (kartu persetujuan) sampai profil/chat dibuka lagi —
     * mode Never sleep tidak menolong karena WebView-nya hidup
     * tapi tetap hidden. Ukuran layout utuh, tidak detach, tidak
     * pause di sini (jeda tab eksternal profil lain diatur saat
     * pindah profil). Tab eksternal/otorisasi tetap INVISIBLE.
     * Batas platform: keluar dari layar ini (detach) atau aplikasi
     * ke latar tetap membuat jendela hidden; yang diperbaiki di
     * sini adalah pindah profil/tab selagi layar ini tampil.
     */
    private void applyTabVisibility() {
        if (contentFrame == null) return;
        View activeView = null;
        if (entry != null && entry.profileId.equals(currentProfileId)) {
            ProfileTabs.Tab active = ProfileTabs.activeTab(currentProfileId);
            activeView = active == null ? entry.webView : active.webView;
            if (activeView == null) activeView = entry.webView;
        }
        java.util.Set<View> museViews =
                java.util.Collections.newSetFromMap(
                        new java.util.IdentityHashMap<>());
        for (WebViewPool.Entry e : WebViewPool.aliveEntries()) {
            museViews.add(e.webView);
        }
        for (ProfileTabs.Tab tab : ProfileTabs.allTabs()) {
            // Tab muse tambahan yang sudah navigasi ke host
            // eksternal diperlakukan tab eksternal biasa.
            if (tab.museTab && tab.webView != null
                    && ProfileTabs.isMuseHost(
                            ProfileTabs.hostOf(tab.webView.getUrl()))) {
                museViews.add(tab.webView);
            }
        }
        for (int i = 0; i < contentFrame.getChildCount(); i++) {
            View child = contentFrame.getChildAt(i);
            switch (ProfileTabs.visibilityMode(child == activeView,
                    museViews.contains(child))) {
                case SHOWN:
                    child.setVisibility(View.VISIBLE);
                    child.setAlpha(1f);
                    child.setClickable(true);
                    child.setFocusable(true);
                    child.setImportantForAccessibility(
                            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                    break;
                case OFFSCREEN_VISIBLE:
                    child.setVisibility(View.VISIBLE);
                    child.setAlpha(0f);
                    child.setClickable(false);
                    child.setFocusable(false);
                    child.setImportantForAccessibility(
                            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                    break;
                default:
                    child.setVisibility(View.INVISIBLE);
                    child.setAlpha(1f);
                    child.setClickable(false);
                    child.setFocusable(false);
                    break;
            }
        }
        if (activeView != null) activeView.bringToFront();
    }

    private void updateProgressForActiveTab() {
        if (progressBar == null || entry == null) return;
        ProfileTabs.Tab active = ProfileTabs.activeTab(currentProfileId);
        if (active != null) {
            progressBar.setProgress(active.progress);
            progressBar.setVisibility(active.progress >= 100
                    || active.pageFinished ? View.GONE : View.VISIBLE);
        } else if (entry.loaded) {
            progressBar.setVisibility(View.GONE);
        } else {
            progressBar.setProgress(entry.progress);
            progressBar.setVisibility(View.VISIBLE);
        }
    }

    private void reloadActiveTab() {
        if (entry == null || !entry.profileId.equals(currentProfileId)) return;
        ProfileTabs.Tab active = ProfileTabs.activeTab(currentProfileId);
        if (active == null) {
            if (entry.mainLoadDeferred) {
                WebViewPool.ensureMainLoaded(entry);
            } else {
                entry.webView.reload();
            }
        } else if (active.webView != null) {
            active.webView.reload();
        } else {
            wakeTab(active);
            applyTabVisibility();
            renderTabBar();
        }
    }

    private void buildSwitcherOverlay() {
        switcherOverlay = new FrameLayout(this);
        switcherOverlay.setBackgroundColor(Color.argb(0x99, 0x08, 0x12, 0x0F));
        switcherOverlay.setVisibility(View.GONE);
        // Ketuk area redup di luar sheet menutup switcher.
        switcherOverlay.setOnClickListener(v -> hideSwitcher());

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(16), dp(14), dp(16), dp(16));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(theme.surface);
        float r = dp(theme.sheetRadiusDp);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(Math.max(1, Math.round(dp(1) * theme.borderWidthDp)),
                theme.border);
        sheet.setBackground(bg);
        sheet.setOnClickListener(v -> { /* ketukan di sheet tidak menutup */ });

        TextView label = new TextView(this);
        label.setText(Strings.t(this, "switch_account_label"));
        label.setTextColor(theme.accentSoft);
        label.setTextSize(12);
        label.setTypeface(theme.labelTypeface());
        label.setLetterSpacing(0.12f);
        sheet.addView(label);

        TextView hint = new TextView(this);
        hint.setText(Strings.t(this, "switcher_hint"));
        hint.setTextColor(theme.muted);
        hint.setTextSize(13);
        hint.setPadding(0, dp(4), 0, dp(8));
        sheet.addView(hint);

        // Pencarian hanya bila akun > 4 (berguna saat akun banyak);
        // urutan daftar: aktif di atas, lalu terakhir dipakai.
        switcherSearch = new EditText(this);
        switcherSearch.setHint(Strings.t(this, "switcher_search_hint"));
        switcherSearch.setTextColor(theme.text);
        switcherSearch.setHintTextColor(theme.muted);
        switcherSearch.setTextSize(15);
        switcherSearch.setSingleLine(true);
        switcherSearch.setMinHeight(dp(48));
        switcherSearch.setPadding(dp(12), 0, dp(12), 0);
        switcherSearch.setBackground(theme.surface(12, this));
        switcherSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a,
                    int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a,
                    int b, int d) {
                switcherQuery = c.toString();
                renderSwitcherList();
            }
            @Override public void afterTextChanged(Editable e) {}
        });
        sheet.addView(switcherSearch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        switcherList = new LinearLayout(this);
        switcherList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(switcherList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int maxListHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);
        sheet.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        switcherScroll = scroll;
        switcherMaxListHeight = maxListHeight;

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(10), 0, 0);
        Button allProfiles = new Button(this);
        allProfiles.setText(Strings.t(this, "all_profiles"));
        allProfiles.setAllCaps(false);
        allProfiles.setTypeface(Typeface.DEFAULT_BOLD);
        allProfiles.setTextColor(theme.accentInk);
        allProfiles.setBackground(theme.filled(theme.accent, 12, this));
        allProfiles.setMinimumHeight(dp(48));
        allProfiles.setOnClickListener(v -> {
            hideSwitcher();
            finish();
        });
        actions.addView(allProfiles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = new Button(this);
        close.setText(Strings.t(this, "close"));
        close.setAllCaps(false);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(theme.text);
        close.setBackgroundColor(Color.TRANSPARENT);
        close.setMinimumHeight(dp(48));
        close.setMinWidth(dp(88));
        close.setOnClickListener(v -> hideSwitcher());
        actions.addView(close);
        sheet.addView(actions);

        FrameLayout.LayoutParams sheetParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        switcherOverlay.addView(sheet, sheetParams);
    }

    private void showSwitcher() {
        List<Profiles.Profile> profiles = Profiles.load(this);
        switcherSearch.setVisibility(profiles.size() > 4
                ? View.VISIBLE : View.GONE);
        renderSwitcherList();
        switcherOverlay.setVisibility(View.VISIBLE);
        switcherScroll.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        switcherScroll.post(() -> {
            if (switcherScroll.getHeight() > switcherMaxListHeight) {
                switcherScroll.getLayoutParams().height = switcherMaxListHeight;
                switcherScroll.requestLayout();
            }
        });
    }

    /**
     * Isi sheet mengikuti urutan tampil yang sama dengan daftar/Tim
     * (pin + mode sort persisten); pencarian menyaring nama/peran. Baris terakhir tambah akun /
     * supporter, tidak pernah jalan buntu. Status OPEN dibaca dari
     * pool yang sama.
     */
    private void renderSwitcherList() {
        if (switcherList == null) return;
        switcherList.removeAllViews();
        List<Profiles.Profile> profiles = Profiles.load(this);
        String query = switcherQuery.trim().toLowerCase(java.util.Locale.ROOT);
        java.util.List<Profiles.Profile> visible = new java.util.ArrayList<>();
        for (Profiles.Profile p : Profiles.sortedForDisplay(this, profiles,
                profile -> WebViewPool.isSleeping(profile.id) ? 2
                        : "active".equals(ActivityTracker.statusFor(
                                profile.id, profile.id.equals(currentProfileId)))
                            ? 0 : 1)) {
            Profiles.Meta searchMeta = Profiles.meta(this, p.id);
            if (query.isEmpty()
                    || p.name.toLowerCase(java.util.Locale.ROOT).contains(query)
                    || searchMeta.role.toLowerCase(java.util.Locale.ROOT)
                            .contains(query)
                    || searchMeta.taskNote.toLowerCase(java.util.Locale.ROOT)
                            .contains(query)) {
                visible.add(p);
            }
        }
        for (Profiles.Profile p : visible) {
            switcherList.addView(switcherRow(p));
        }
        if (visible.isEmpty()) {
            TextView none = new TextView(this);
            none.setText(Strings.f(this, "switcher_no_match", switcherQuery.trim()));
            none.setTextColor(theme.muted);
            none.setTextSize(14);
            none.setPadding(dp(4), dp(8), dp(4), dp(8));
            switcherList.addView(none);
        }
        if (profiles.size() <= 1) {
            TextView only = new TextView(this);
            only.setText(Strings.t(this, "only_one_profile"));
            only.setTextColor(theme.muted);
            only.setTextSize(14);
            only.setPadding(dp(4), dp(8), dp(4), dp(8));
            switcherList.addView(only);
        }
        switcherList.addView(switcherAddRow(profiles.size()));
    }

    /** Baris tambah akun; mentok batas gratis mengarah ke supporter. */
    private View switcherAddRow(int count) {
        boolean canAdd = Supporter.canAddProfile(this, count);
        TextView row = new TextView(this);
        row.setText(canAdd
                ? Strings.t(this, "switcher_add_account")
                : Strings.t(this, "switcher_add_account") + "\n"
                        + Strings.f(this, "switcher_supporter_row",
                                count, Supporter.limit(this)));
        row.setTextColor(theme.accentSoft);
        row.setTextSize(15);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(56));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.TRANSPARENT);
        bg.setCornerRadius(dp(theme.scaledRadius(14)));
        bg.setStroke(Math.max(1, dp(1)), theme.border, dp(6), dp(4));
        row.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        row.setLayoutParams(params);
        // Tambah akun + dialog supporter hidup di daftar profil;
        // kembali ke sana, sesi chat ini tetap hidup di pool.
        row.setOnClickListener(v -> {
            hideSwitcher();
            finish();
        });
        return row;
    }

    private TextView pill(String text, int bgColor, int inkColor) {
        TextView pill = new TextView(this);
        pill.setText(text);
        pill.setTextColor(inkColor);
        pill.setTextSize(10);
        pill.setTypeface(theme.labelTypeface());
        pill.setPadding(dp(7), dp(2), dp(7), dp(2));
        pill.setBackground(theme.filled(bgColor, 999, this));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = dp(6);
        pill.setLayoutParams(params);
        return pill;
    }

    private View switcherRow(Profiles.Profile p) {
        boolean active = p.id.equals(currentProfileId);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        if (active) {
            row.setBackground(theme.filled(theme.activeBg, 14, this));
        }
        boolean sleeping = !active && WebViewPool.isSleeping(p.id);
        row.setContentDescription(Strings.f(this, active
                ? "switcher_active_cd" : sleeping
                        ? "switcher_sleeping_cd" : "switcher_switch_cd",
                p.name));
        if (sleeping) row.setAlpha(0.65f);
        row.setOnClickListener(v -> switchToProfile(p));

        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackground(theme.circle(theme.avatarColor(p.id)));
        TextView initials = new TextView(this);
        initials.setText(RustCore.initials(p.name));
        initials.setTextColor(theme.avatarInk);
        initials.setTypeface(Typeface.DEFAULT_BOLD);
        initials.setGravity(Gravity.CENTER);
        avatar.addView(initials, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(avatar, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, dp(6), 0);
        TextView name = new TextView(this);
        name.setText(p.name);
        name.setTextColor(theme.text);
        name.setTextSize(16);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        // Nama panjang utuh sampai 2 baris, tidak dimakan pill.
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        // Sub-baris switcher: label jalur + status sesi.
        Profiles.Meta meta = Profiles.meta(this, p.id);
        TextView sub = new TextView(this);
        String activity = ActivityTracker.statusFor(p.id, active);
        String activityLabel = Strings.t(this,
                "active".equals(activity) ? "activity_active"
                        : "sleeping".equals(activity)
                            ? "activity_sleeping" : "activity_idle");
        StringBuilder subText = new StringBuilder();
        if (meta.pinned) subText.append("📌 ");
        if (!meta.role.isEmpty()) subText.append(meta.role).append(" · ");
        subText.append(activityLabel).append(" · ")
                .append(meta.routeLabel(this));
        if (!meta.taskNote.isEmpty()) {
            subText.append(" · ").append(meta.taskNote);
        }
        sub.setText(subText.toString());
        sub.setTextColor(theme.muted);
        sub.setTextSize(12);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(sub);
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Pill status teks+bentuk (bukan warna saja): ACTIVE / OPEN.
        // Tanpa klaim draft: deteksi draft tidak andal,
        // pill OPEN adalah janji yang bisa dibuktikan pool.
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.VERTICAL);
        pills.setGravity(Gravity.END);
        if (active) {
            pills.addView(pill(Strings.t(this, "pill_active"),
                    theme.accent, theme.accentInk));
        } else if (sleeping) {
            pills.addView(pill(Strings.t(this, "pill_sleeping"),
                    theme.activeBg, theme.accentSoft));
        } else if (WebViewPool.isAlive(p.id)) {
            boolean recent = "active".equals(
                    ActivityTracker.statusFor(p.id, false));
            pills.addView(pill(Strings.t(this, recent
                            ? "pill_activity_active" : "pill_activity_idle"),
                    theme.activeBg, theme.accentSoft));
        }
        row.addView(pills);
        return row;
    }

    private void hideSwitcher() {
        if (switcherOverlay != null) switcherOverlay.setVisibility(View.GONE);
    }

    private boolean switcherVisible() {
        return switcherOverlay != null
                && switcherOverlay.getVisibility() == View.VISIBLE;
    }

    /**
     * Pindah ke profil lain di tempat: WebView
     * profil lama tetap terpasang bertumpuk di container, tidak
     * di-detach dan tidak di-pause, hanya diparkir alpha 0 tetap VISIBLE.
     * Callback host profil tersembunyi ditolak lewat isEntryActive
     * (progress/file chooser/download/tab/link eksternal), jadi
     * tidak ada yang menunjuk profil yang salah. Set tab berganti ke
     * set profil tujuan; tab eksternal/otorisasi profil lama
     * di-pause (bukan dihancurkan, alur OAuth-nya tidak putus)
     * supaya tidak ada lalu lintas latar yang jalan lewat rute
     * proxy profil tujuan, dan dilanjutkan lagi saat kembali ke
     * profil itu. Tab muse.ai tambahan tidak di-pause (lihat
     * {@link ProfileTabs#pauseWhenHidden}): halaman Muse yang beku
     * tidak me-render kartu persetujuan yang datang selagi profil
     * lain tampil, cukup diparkir alpha 0 tetap VISIBLE.
     */
    private void switchToProfile(Profiles.Profile p) {
        hideSwitcher();
        if (p.id.equals(currentProfileId)) return;
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        for (ProfileTabs.Tab tab : ProfileTabs.extraTabs(currentProfileId)) {
            if (tab.webView != null && ProfileTabs.pauseWhenHidden(tab)) {
                tab.webView.onPause();
            }
        }
        // Profil lama mulai menua untuk tidur hemat RAM dari
        // sekarang; tab otorisasinya tetap terlindungi walau
        // pengguna pindah di tengah OAuth.
        long now = System.currentTimeMillis();
        WebViewPool.touchProfile(currentProfileId, now);
        ProfileTabs.touchProfile(currentProfileId, now);
        currentProfileId = p.id;
        currentProfileName = p.name;
        Profiles.markUsed(this, p.id);
        getIntent().putExtra(EXTRA_PROFILE_ID, p.id);
        getIntent().putExtra(EXTRA_PROFILE_NAME, p.name);
        getIntent().putExtra(EXTRA_WEBVIEW_PROFILE, p.webViewProfileName());
        updateHeader();
        renderTabBar();
        // Rute proxy profil tujuan diterapkan DULU;
        // profil lama tetap tampil sampai rute baru berlaku, jadi tidak
        // ada halaman yang memuat lewat rute yang salah. Set tab
        // profil tujuan dipasang + dilanjutkan di showProfile.
        final int token = ++routeToken;
        Proxy.applyForProfile(this, p.id, result -> {
            if (token != routeToken || isFinishing() || isDestroyed()) return;
            if (result == Proxy.Result.APPLIED) {
                showProfile(p.id, p.webViewProfileName());
            } else {
                confirmOpenWithoutProxy(result, () ->
                        showProfile(p.id, p.webViewProfileName()));
            }
        });
    }

    // --- Tab per profil ---

    /** Bar tab di bawah header: geser menyamping, chip ringkas. */
    private void buildTabBar(LinearLayout root) {
        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setBackgroundColor(theme.bgDeep);
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        tabRow.setPadding(dp(8), dp(4), dp(8), dp(6));
        tabScroll.addView(tabRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        renderTabBar();
    }

    /**
     * Gambar ulang chip tab profil yang tampil: tab utama muse.ai
     * tanpa ✕, tab ekstra label domain + ✕, tombol + di ujung.
     * Aktif = chip accent penuh + teks tebal; tidur = chip redup.
     */
    private void renderTabBar() {
        if (tabRow == null) return;
        tabRow.removeAllViews();
        long activeId = ProfileTabs.activeTabId(currentProfileId);
        View activeChip = tabChip("muse.ai", activeId == ProfileTabs.MAIN_TAB_ID,
                false, Strings.t(this, "tab_main_cd"),
                v -> activateTab(ProfileTabs.MAIN_TAB_ID), null, null);
        tabRow.addView(activeChip);
        for (ProfileTabs.Tab tab : ProfileTabs.extraTabs(currentProfileId)) {
            String label = tab.domain != null ? tab.domain
                    : Strings.t(this, "tab_blank");
            View chip = tabChip(label, tab.id == activeId, tab.sleeping(),
                    Strings.f(this, tab.sleeping()
                            ? "tab_sleeping_cd" : "tab_cd", label),
                    v -> activateTab(tab.id),
                    Strings.f(this, "tab_close_cd", label),
                    v -> closeTab(tab));
            if (tab.id == activeId) activeChip = chip;
            tabRow.addView(chip);
        }
        TextView plus = new TextView(this);
        plus.setText("+");
        plus.setTextColor(theme.headerAccent);
        plus.setTextSize(20);
        plus.setTypeface(Typeface.DEFAULT_BOLD);
        plus.setGravity(Gravity.CENTER);
        plus.setContentDescription(Strings.t(this, "tab_new_cd"));
        plus.setOnClickListener(v -> openPlusTab());
        LinearLayout.LayoutParams plusParams = new LinearLayout.LayoutParams(
                dp(44), dp(38));
        plusParams.leftMargin = dp(2);
        tabRow.addView(plus, plusParams);
        // Chip aktif digeser masuk layar (tab baru di ujung kanan).
        final View target = activeChip;
        tabScroll.post(() -> {
            int x = target.getLeft() - dp(8);
            if (x < tabScroll.getScrollX()
                    || target.getRight() > tabScroll.getScrollX()
                            + tabScroll.getWidth()) {
                tabScroll.smoothScrollTo(Math.max(0, x), 0);
            }
        });
    }

    private View tabChip(String label, boolean active, boolean sleeping,
                         String contentDescription,
                         View.OnClickListener onClick,
                         String closeDescription,
                         View.OnClickListener onClose) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(12), 0, onClose == null ? dp(12) : dp(2), 0);
        chip.setAlpha(sleeping && !active ? 0.55f : 1f);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(active ? theme.accent : theme.surface);
        bg.setCornerRadius(dp(theme.scaledRadius(10)));
        if (!active) {
            bg.setStroke(Math.max(1, dp(1)), theme.border);
        }
        chip.setBackground(bg);
        chip.setContentDescription(contentDescription);
        chip.setOnClickListener(onClick);

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(active ? theme.accentInk : theme.text);
        text.setTextSize(14);
        if (active) text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.setMaxWidth(dp(140));
        chip.addView(text);
        if (sleeping) {
            // Label tidur teks (bukan warna saja), ikut tema chip.
            TextView badge = new TextView(this);
            badge.setText(Strings.t(this, "tab_sleeping_badge"));
            badge.setTextColor(active ? theme.accentInk : theme.muted);
            badge.setTextSize(10);
            badge.setTypeface(theme.labelTypeface());
            badge.setPadding(dp(6), 0, 0, 0);
            chip.addView(badge);
        }

        if (onClose != null) {
            TextView close = new TextView(this);
            close.setText("✕");
            close.setTextColor(active ? theme.accentInk : theme.muted);
            close.setTextSize(14);
            close.setGravity(Gravity.CENTER);
            close.setContentDescription(closeDescription);
            close.setOnClickListener(onClose);
            chip.addView(close, new LinearLayout.LayoutParams(dp(36), dp(38)));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        params.rightMargin = dp(6);
        chip.setLayoutParams(params);
        return chip;
    }

    /** true bila rute profil tampil sudah diterapkan & entry-nya cocok. */
    private boolean profileReady() {
        return entry != null && entry.profileId.equals(currentProfileId);
    }

    /** Tab ini tab aktif profil yang sedang tampil. */
    private boolean isTabForeground(ProfileTabs.Tab tab) {
        return profileReady() && tab.profileId.equals(currentProfileId)
                && ProfileTabs.activeTabId(currentProfileId) == tab.id;
    }

    /**
     * Aktifkan tab profil tampil. Tab tidur dibangunkan (URL simpanan
     * dimuat lagi); kelebihan WebView hidup ditidurkan LRU.
     */
    private void activateTab(long tabId) {
        activateTab(tabId, ProfileTabs.MAIN_TAB_ID);
    }

    private void activateTab(long tabId, long protectedTabId) {
        if (!profileReady()) return; // rute proxy masih diterapkan
        ProfileTabs.setActive(currentProfileId, tabId);
        if (tabId == ProfileTabs.MAIN_TAB_ID) {
            // Tab utama yang muatnya ditunda saat profil bangun
            // dengan tab ekstra aktif: muat sekarang.
            WebViewPool.ensureMainLoaded(entry);
        }
        ProfileTabs.Tab tab = ProfileTabs.activeTab(currentProfileId);
        if (tab != null && tab.sleeping()) wakeTab(tab);
        applyTabVisibility();
        renderTabBar();
        updateProgressForActiveTab();
        // Tab pembuka dilindungi dari tidur LRU supaya opener-nya
        // tidak mati sesaat setelah membuka tab baru.
        ProfileTabs.enforceLiveCap(WebViewPool.extraTabLiveLimit(this),
                currentProfileId, tabId, protectedTabId);
        MemorySaver.sweepNow(this);
        renderTabBar(); // chip yang baru ditidurkan jadi redup + berlabel
    }

    /**
     * Tutup tab ekstra. Bila tab aktif yang ditutup, tetangganya
     * diaktifkan (dibangunkan bila tidur); menutup tab non-aktif
     * tidak mengubah tab aktif.
     */
    private void closeTab(ProfileTabs.Tab tab) {
        closeTab(tab, true);
    }

    /**
     * @param activateNeighbor false bila pemanggil langsung
     *        mengaktifkan tab lain (callback): tetangga tidur tidak
     *        dibangunkan sia-sia sesaat sebelum ditinggalkan lagi.
     */
    private void closeTab(ProfileTabs.Tab tab, boolean activateNeighbor) {
        boolean wasActive = ProfileTabs.activeTabId(tab.profileId) == tab.id;
        long neighbor = wasActive ? ProfileTabs.neighborAfterClose(
                ProfileTabs.extraTabs(tab.profileId), tab.id)
                : ProfileTabs.MAIN_TAB_ID;
        ProfileTabs.removeTab(tab);
        if (!tab.profileId.equals(currentProfileId)) {
            // Set profil lain: tetangga jadi aktif di set-nya, baru
            // dibangunkan saat profil itu tampil lagi.
            if (wasActive) ProfileTabs.setActive(tab.profileId, neighbor);
            return;
        }
        if (wasActive && profileReady() && activateNeighbor) {
            activateTab(neighbor);
        } else {
            if (wasActive) {
                ProfileTabs.setActive(currentProfileId, neighbor);
            }
            applyTabVisibility();
            renderTabBar();
            updateProgressForActiveTab();
        }
    }

    /**
     * Pastikan ada ruang tab baru di profil ini: di atas batas
     * {@link ProfileTabs#MAX_TABS_PER_PROFILE}, tab ekstra non-aktif
     * tertua ditutup (toast bawaan Android memberi tahu). Tab aktif,
     * tab pembuka, dan tab otorisasi belum selesai tidak pernah jadi
     * korban; bila semua terlindungi cap terlampaui sementara
     * daripada memutus OAuth.
     */
    private void ensureTabCapacity(String profileId, long protectedTabId) {
        ProfileTabs.TabSet set = ProfileTabs.setFor(profileId);
        while (set.totalTabs() >= ProfileTabs.MAX_TABS_PER_PROFILE) {
            ProfileTabs.Tab victim = ProfileTabs.chooseCapVictim(
                    set.extra, set.activeTabId, protectedTabId);
            if (victim == null) return;
            String label = victim.domain != null ? victim.domain
                    : Strings.t(this, "tab_blank");
            ProfileTabs.removeTab(victim);
            Toast.makeText(this,
                    Strings.f(this, "tab_closed_limit", label),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** Pasang WebView tab ekstra hidup profil ini ke container. */
    private void attachProfileTabs(String profileId) {
        for (ProfileTabs.Tab tab : ProfileTabs.extraTabs(profileId)) {
            if (tab.webView == null) continue;
            if (tab.contextWrapper != null) {
                tab.contextWrapper.setBaseContext(this);
            }
            if (tab.webView.getParent() != contentFrame) {
                ViewGroup parent = (ViewGroup) tab.webView.getParent();
                if (parent != null) parent.removeView(tab.webView);
                contentFrame.addView(tab.webView, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
            // Tab profil ini dilanjutkan lagi setelah sempat di-pause
            // saat profil lain tampil.
            tab.webView.onResume();
        }
    }

    /** Bangunkan tab tidur: WebView baru, URL simpanan dimuat lagi. */
    private void wakeTab(ProfileTabs.Tab tab) {
        createTabWebView(tab);
        tab.pageFinished = false;
        tab.progress = 0;
        String url = tab.savedUrl != null ? tab.savedUrl
                : tab.museTab ? ProfileTabs.HOME_URL : "about:blank";
        tab.webView.loadUrl(url);
    }

    /**
     * window.open/target=_blank dari halaman Muse (mis. connect
     * connector/MCP): tab ekstra baru berprofil sama, transport
     * asli diteruskan supaya opener tetap bekerja. Halaman Muse di
     * belakang tidak disentuh. URL callback diteruskan apa adanya;
     * tab otorisasi tertutup sendiri setelah navigasi balik ke
     * muse.ai selesai dimuat (dan tab sempat ke host lain), atau
     * lewat window.close/✕/Back.
     */
    @Override
    public boolean onCreateTab(WebViewPool.Entry e, Message resultMsg) {
        // Hanya profil yang sedang tampil yang boleh membuka tab;
        // callback dari entry lama (baru saja ditinggalkan switcher)
        // ditolak supaya tab tidak nyasar ke profil yang salah.
        if (e != entry || !profileReady()) return false;
        ProfileTabs.Tab tab = createExtraTab(e.profileId,
                e.webViewProfileName, false, ProfileTabs.MAIN_TAB_ID,
                false, ProfileTabs.MAIN_TAB_ID);
        WebView.WebViewTransport transport =
                (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(tab.webView);
        resultMsg.sendToTarget();
        activateTab(tab.id);
        return true;
    }

    /**
     * Navigasi main-frame ke host non-muse.ai (link demo dari chat,
     * redirect login): buka di tab ekstra profil yang sama, chat di
     * belakang utuh. Balik ke muse.ai diteruskan ke tab utama profil
     * pemilik apa adanya (callback login diterima di sana).
     */
    @Override
    public void onOpenExternalLink(WebViewPool.Entry e, String url) {
        if (e != entry || !profileReady()) return; // profil tersembunyi: telan
        openUrlTab(e, url, true, ProfileTabs.MAIN_TAB_ID);
    }

    /** Buka URL di tab ekstra baru lalu aktifkan tab itu. */
    private void openUrlTab(WebViewPool.Entry e, String url,
                            boolean forwardCallback, long callbackTabId) {
        ProfileTabs.Tab tab = createExtraTab(e.profileId,
                e.webViewProfileName, forwardCallback, callbackTabId,
                false, callbackTabId);
        String host = ProfileTabs.hostOf(url);
        tab.armed = !ProfileTabs.isMuseHost(host);
        tab.domain = host;
        tab.savedUrl = url;
        activateTab(tab.id, callbackTabId);
        tab.webView.loadUrl(url);
    }

    /** Tombol +: tab muse.ai tambahan sesi profil yang sama. */
    private void openPlusTab() {
        if (!profileReady()) return;
        if (ProfileTabs.setFor(currentProfileId).totalTabs()
                >= ProfileTabs.MAX_TABS_PER_PROFILE) {
            Toast.makeText(this, Strings.t(this, "tab_limit_full"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        ProfileTabs.Tab tab = createExtraTab(currentProfileId,
                entry.webViewProfileName, false, ProfileTabs.MAIN_TAB_ID,
                true, ProfileTabs.MAIN_TAB_ID);
        tab.domain = "muse.ai";
        tab.savedUrl = ProfileTabs.HOME_URL;
        activateTab(tab.id);
        tab.webView.loadUrl(ProfileTabs.HOME_URL);
    }

    /**
     * Buat tab ekstra + WebView-nya (belum diaktifkan/dimuat).
     * Kapasitas per profil ditegakkan dulu; protectedTabId adalah
     * tab pembuka yang tidak boleh jadi korban batas.
     */
    private ProfileTabs.Tab createExtraTab(String profileId,
                                           String webViewProfileName,
                                           boolean forwardCallback,
                                           long callbackTabId,
                                           boolean museTab,
                                           long protectedTabId) {
        ensureTabCapacity(profileId, protectedTabId);
        ProfileTabs.Tab tab = ProfileTabs.newTab(profileId,
                webViewProfileName, forwardCallback, callbackTabId, museTab);
        createTabWebView(tab);
        return tab;
    }

    /**
     * WebView tab ekstra: profil AndroidX sama dengan profil pemilik
     * (sesi/cookie sama), context wrapper seperti pool utama supaya
     * tab bisa dipertahankan melewati recreate/keluar-masuk layar
     * tanpa membocorkan activity. Rute proxy process-wide mengikuti
     * profil yang sedang aktif, seperti halaman utama.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private void createTabWebView(ProfileTabs.Tab tab) {
        android.content.MutableContextWrapper wrapper =
                new android.content.MutableContextWrapper(
                        getApplicationContext());
        wrapper.setBaseContext(this);
        WebView webView = new WebView(wrapper);
        if (MainActivity.multiProfileSupported()) {
            androidx.webkit.WebViewCompat.setProfile(webView,
                    tab.webViewProfileName);
        }
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSafeBrowsingEnabled(true);
        // UA + mixed content sama dengan WebView profil utama,
        // supaya halaman tab tidak diperlakukan beda oleh situs.
        WebViewPool.applyCleanUserAgent(settings);
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        Downloads.installCapture(webView);
        tab.webView = webView;
        tab.contextWrapper = wrapper;
        tab.live = true;

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                return Downloads.interceptFile(view, tab.webViewProfileName,
                        request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    android.webkit.WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!request.isForMainFrame()) {
                    return !(url.startsWith("http://")
                            || url.startsWith("https://"));
                }
                return handleTabNavigation(tab, view, url);
            }

            @Deprecated
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleTabNavigation(tab, view, url);
            }

            @Override
            public void onPageStarted(WebView view, String url,
                                      android.graphics.Bitmap favicon) {
                String host = ProfileTabs.hostOf(url);
                if (ProfileTabs.isMuseHost(host)) {
                    ActivityTracker.mark(tab.profileId);
                }
                if (host != null) {
                    tab.domain = host;
                    if (!ProfileTabs.isMuseHost(host)) tab.armed = true;
                    if (tab.profileId.equals(currentProfileId)) {
                        renderTabBar();
                    }
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                tab.pageFinished = true;
                String host = ProfileTabs.hostOf(url);
                if (host != null) tab.domain = host;
                if (ProfileTabs.isMuseHost(host)) {
                    if (tab.armed && tab.forwardCallback) {
                        // Callback terlanjur termuat di tab ini (redirect
                        // lolos shouldOverride): tutup tab, sesi hasil
                        // login dibaca tab tujuan lewat muat ulang.
                        deliverCallback(tab, null);
                        return;
                    }
                    if (ProfileTabs.shouldAutoCloseOnMuse(tab, host)) {
                        // Callback connect/OAuth selesai termuat di tab
                        // otorisasi: tab tertutup sendiri, tab pembuka
                        // di belakang utuh.
                        closeTab(tab);
                        return;
                    }
                } else if (host != null) {
                    tab.armed = true;
                }
                if (tab.profileId.equals(currentProfileId)) renderTabBar();
                // Host terbaru menentukan tab muse diparkir visible
                // atau tab eksternal disembunyikan.
                applyTabVisibility();
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (ProfileTabs.isMuseHost(tab.domain)) {
                    ActivityTracker.mark(tab.profileId);
                }
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                tab.progress = newProgress;
                if (isTabForeground(tab)) {
                    progressBar.setProgress(newProgress);
                    progressBar.setVisibility(newProgress >= 100
                            ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message msg) {
                // window.open/target=_blank bersarang dari tab ekstra:
                // tab baru lagi, transport asli supaya opener bekerja.
                if (!tab.profileId.equals(currentProfileId)
                        || !profileReady()) {
                    return false;
                }
                ProfileTabs.Tab child = createExtraTab(tab.profileId,
                        tab.webViewProfileName, false,
                        ProfileTabs.MAIN_TAB_ID, false, tab.id);
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) msg.obj;
                transport.setWebView(child.webView);
                msg.sendToTarget();
                // Tab pembuka yang sedang tampil: tab baru diaktifkan.
                // Pembuka di latar (tab otorisasi): tab baru dibuat
                // tanpa merebut fokus.
                if (isTabForeground(tab)) {
                    activateTab(child.id, tab.id);
                } else {
                    ProfileTabs.enforceLiveCap(
                            WebViewPool.extraTabLiveLimit(WebActivity.this),
                            currentProfileId,
                            ProfileTabs.activeTabId(currentProfileId), tab.id);
                    renderTabBar();
                }
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                closeTab(tab);
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             WebChromeClient.FileChooserParams params) {
                if (!isTabForeground(tab)) return false;
                return WebActivity.this.onShowFileChooser(callback, params);
            }
        });
        // Unduhan tab memakai sesi profil pemilik tab, sama seperti
        // unduhan halaman utama. Hanya tab aktif profil tampil yang
        // boleh mengunduh; tab latar/profil lain ditolak.
        webView.setDownloadListener((url, userAgent, contentDisposition,
                                     mimeType, contentLength) -> {
            if (!isTabForeground(tab)) return;
            // Tab perantara unduhan (link file dialihkan ke tab dulu):
            // halamannya belum pernah termuat, jadi tab kosongnya
            // ditutup setelah unduhan ter-enqueue/tersimpan. Berlaku
            // juga untuk window.open(url file). Tab yang halamannya
            // sudah termuat (demo/OAuth/chat) tidak ditutup.
            boolean closeAfter = !tab.pageFinished;
            Downloads.start(this, webView, tab.webViewProfileName, url,
                    userAgent, contentDisposition, mimeType, contentLength,
                    closeAfter ? () -> closeTab(tab) : null);
        });
        if (tab.webView.getParent() != contentFrame) {
            contentFrame.addView(webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        applyTabVisibility();
    }

    /**
     * Navigasi main-frame di tab ekstra.
     * @return true kalau URL ditangani (tidak dimuat apa adanya).
     */
    private boolean handleTabNavigation(ProfileTabs.Tab tab, WebView view,
                                        String url) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            String host = ProfileTabs.hostOf(url);
            // Tab link eksternal/redirect login: balik ke muse.ai
            // diteruskan ke tab pembuka profil pemilik apa adanya
            // (code/state utuh), tab ini ditutup.
            if (tab.forwardCallback && tab.armed
                    && ProfileTabs.isMuseHost(host)) {
                deliverCallback(tab, url);
                return true;
            }
            // Tab yang sedang di muse.ai (tab + / tab window.open yang
            // belum ke host lain) mengklik link eksternal: buka tab
            // baru, halaman muse di tab ini utuh, callback balik ke
            // tab ini. Hanya saat tab ini yang tampil; tab latar
            // dibiarkan navigasi di tempatnya.
            if (!tab.armed && isTabForeground(tab)
                    && ProfileTabs.isMuseHost(
                            ProfileTabs.hostOf(view.getUrl()))
                    && !ProfileTabs.isMuseHost(host)) {
                openUrlTab(entry, url, true, tab.id);
                return true;
            }
            if (!ProfileTabs.isMuseHost(host)) tab.armed = true;
            return false; // muat di tab ini (OAuth berantai bebas)
        }
        // Handler bersama halaman utama: intent:// fallback web
        // dimuat di tab ini, skema aplikasi Muse native ditelan,
        // callback OAuth http(s) tetap di dalam tab dan tidak pernah
        // ke aplikasi luar. Hanya tab tampil yang boleh membuka
        // aplikasi eksternal.
        return WebViewPool.handleUrl(view, url, this, isTabForeground(tab));
    }

    /**
     * Callback muse.ai dari tab otorisasi/link eksternal sampai:
     * tab ditutup, URL callback (atau muat ulang beranda bila
     * callback sudah termuat di tab itu, url == null) diteruskan ke
     * tab pembuka profil pemilik. Bila profil pemilik sedang tidak
     * tampil, penerusan ke tab utama ditunda sampai profil itu
     * tampil lagi — tidak dimuat lewat rute proxy profil lain.
     */
    private void deliverCallback(ProfileTabs.Tab tab, String url) {
        long callbackTabId = tab.callbackTabId;
        String profileId = tab.profileId;
        boolean profileCurrent = profileId.equals(currentProfileId)
                && profileReady();
        // Profil tampil: tab tujuan langsung diaktifkan di bawah,
        // tetangga tidak perlu dibangunkan dulu.
        closeTab(tab, !profileCurrent);
        if (callbackTabId != ProfileTabs.MAIN_TAB_ID) {
            ProfileTabs.TabSet set = ProfileTabs.peekSet(profileId);
            ProfileTabs.Tab target = set == null ? null
                    : set.find(callbackTabId);
            if (target != null) {
                if (profileCurrent) {
                    activateTab(target.id);
                    if (target.webView != null) {
                        target.webView.loadUrl(url != null ? url
                                : ProfileTabs.HOME_URL);
                    }
                } else {
                    // Tab tujuan profil lain: tidurkan (bila hidup) dan
                    // simpan URL tujuan untuk dimuat saat profilnya
                    // tampil lagi dan tab itu diaktifkan. URL callback
                    // tidak aman disimpan: beranda muse.ai saja,
                    // sesi hasil login terbaca dari cookie profil.
                    if (target.webView != null) ProfileTabs.sleepTab(target);
                    target.savedUrl = url != null
                            && ProfileTabs.isSafeSleepUrl(url)
                            ? url : ProfileTabs.HOME_URL;
                    target.domain = "muse.ai";
                }
                return;
            }
            // Tab pembuka sudah ditutup: jatuh ke tab utama.
        }
        if (profileCurrent) {
            WebViewPool.loadMainUrl(entry,
                    url != null ? url : ProfileTabs.HOME_URL);
            activateTab(ProfileTabs.MAIN_TAB_ID);
        } else {
            ProfileTabs.setFor(profileId).pendingMainUrl =
                    url != null ? url : ProfileTabs.HOME_URL;
        }
    }

    // --- WebViewPool.Host ---

    @Override
    public void onProgress(WebViewPool.Entry e, int progress) {
        // Progress tab utama hanya saat tab utama yang aktif; tab
        // ekstra aktif menggerakkan progress bar-nya sendiri.
        if (progressBar == null || e != entry || !profileReady()
                || ProfileTabs.activeTabId(currentProfileId)
                        != ProfileTabs.MAIN_TAB_ID) return;
        progressBar.setProgress(progress);
        progressBar.setVisibility(progress >= 100 ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onMainFrameError(WebViewPool.Entry e) {
        if (e != entry || !profileReady()
                || ProfileTabs.activeTabId(currentProfileId)
                        != ProfileTabs.MAIN_TAB_ID) return;
        Toast.makeText(this, Strings.t(this, "page_load_failed"),
                Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onShowFileChooser(ValueCallback<Uri[]> callback,
                                     WebChromeClient.FileChooserParams params) {
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
        }
        filePathCallback = callback;
        try {
            startActivityForResult(params.createIntent(), FILE_CHOOSER_REQUEST);
        } catch (ActivityNotFoundException e) {
            filePathCallback = null;
            Toast.makeText(this, Strings.t(this, "no_file_picker"),
                    Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    @Override
    public void openExternal(Intent intent, String failMessage) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, failMessage, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public boolean isEntryActive(WebViewPool.Entry e) {
        // Halaman utama hanya "aktif" untuk callback yang merebut
        // fokus (file chooser/unduhan/link eksternal/aplikasi luar)
        // saat profilnya tampil DAN tab utamanya yang aktif. Tab
        // ekstra aktif menangani callback-nya sendiri.
        return e != null && e == entry && profileReady()
                && ProfileTabs.activeTabId(currentProfileId)
                        == ProfileTabs.MAIN_TAB_ID;
    }

    @Override
    public void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST && filePathCallback != null) {
            Uri[] results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (switcherVisible()) {
            hideSwitcher();
            return;
        }
        if (!profileReady()) {
            // Rute proxy profil tujuan masih diterapkan: keluar
            // seperti sebelumnya, jangan menutup tab set tujuan.
            super.onBackPressed();
            return;
        }
        // Mundur riwayat tab aktif dulu (alur OAuth multi-langkah
        // tidak mulai dari nol); riwayat habis: tab ekstra aktif
        // ditutup, tab utama keluar profil seperti sebelumnya.
        long activeId = ProfileTabs.activeTabId(currentProfileId);
        ProfileTabs.Tab active = ProfileTabs.activeTab(currentProfileId);
        WebView webView = active != null ? active.webView
                : entry == null ? null : entry.webView;
        boolean canGoBack = webView != null && profileReady()
                && webView.canGoBack();
        switch (ProfileTabs.backAction(activeId, canGoBack)) {
            case HISTORY:
                webView.goBack();
                break;
            case CLOSE_TAB:
                if (active != null) closeTab(active);
                break;
            default:
                super.onBackPressed();
                break;
        }
    }

    @Override
    protected void onPause() {
        foreground = false;
        MemorySaver.clearListener(memoryListener);
        // Profil + tab aktif mulai menua dari sekarang: di latar ia
        // tidak lagi kebal tidur hemat RAM (sapuan hanya menyegarkan
        // cap waktu profil yang benar-benar di depan), jadi halaman
        // yang tidak di-pause ini tetap dibatasi ambang tidur.
        if (currentProfileId != null) {
            long now = System.currentTimeMillis();
            WebViewPool.touchProfile(currentProfileId, now);
            ProfileTabs.touchProfile(currentProfileId, now);
        }
        // Halaman muse.ai (tab utama + tab muse tambahan) TIDAK
        // di-onPause saat aplikasi ke latar / pemilih file terbuka:
        // pause membekukan JS/websocket, jadi kartu persetujuan yang
        // datang selagi latar baru ter-render setelah pengguna
        // pindah chat — bug yang dilaporkan. Cukup jendela yang
        // tersembunyi; event tetap diproses dan tampil apa adanya
        // saat kembali. Hanya tab eksternal/otorisasi yang di-pause
        // (rute proxy process-wide, lihat pauseWhenHidden).
        for (ProfileTabs.Tab tab : allLiveTabs()) {
            if (ProfileTabs.pauseWhenHidden(tab)) tab.webView.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        // Bahasa/tema diganti di layar utama saat activity ini di latar:
        // gambar ulang header/switcher/bar tab dengan tampilan baru.
        // Recreate aman untuk sesi dan tab: WebView utama hidup di
        // pool, tab ekstra hidup di ProfileTabs dengan context
        // wrapper yang sama, keduanya dipasang lagi tanpa reload.
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
            return;
        }
        resumeVisibleWebViews();
        // Profil/tab aktif yang ditidurkan hemat RAM selagi aplikasi
        // di latar dibangunkan sekarang (URL simpanan dimuat lagi,
        // kartu persetujuan yang menunggu tampil dari muatan segar),
        // bukan dibiarkan menunjuk WebView yang sudah dihancurkan.
        // entry == null / entry profil lama = rute proxy profil
        // tujuan masih diterapkan; showProfile dari callback-nya
        // yang menangani (fail-closed proxy tidak boleh dilewati).
        if (entry != null && entry.profileId.equals(currentProfileId)) {
            ProfileTabs.Tab active =
                    ProfileTabs.activeTab(currentProfileId);
            if (!WebViewPool.isAlive(currentProfileId)
                    || (active != null && active.sleeping())) {
                showProfile(currentProfileId,
                        Profiles.webViewProfileName(currentProfileId));
            } else {
                applyTabVisibility();
            }
        }
        MemorySaver.setListener(memoryListener);
        MemorySaver.sweepNow(this);
        renderTabBar();
    }

    /**
     * Lanjutkan semua WebView utama yang hidup (tidak pernah
     * di-pause lagi, ini pengaman murah) + tab ekstra profil
     * tampil. Tab eksternal profil lain tetap pause supaya tidak
     * jalan lewat rute proxy profil ini. Bila rute masih
     * diterapkan, showProfile yang melanjutkan tabnya.
     */
    private void resumeVisibleWebViews() {
        for (WebViewPool.Entry e : WebViewPool.aliveEntries()) {
            e.webView.onResume();
        }
        if (profileReady()) {
            for (ProfileTabs.Tab tab
                    : ProfileTabs.extraTabs(currentProfileId)) {
                if (tab.webView != null) tab.webView.onResume();
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Fokus kembali tanpa lifecycle resume (dialog sistem,
        // multi-window): pastikan halaman yang tampil hidup dan
        // visibilitas tab terpasang ulang, supaya event yang datang
        // selagi tidak fokus (kartu persetujuan) langsung tampil
        // tanpa pindah chat.
        if (hasFocus) {
            resumeVisibleWebViews();
            applyTabVisibility();
        }
    }

    @Override
    protected void onDestroy() {
        foreground = false;
        // Lepas tab ekstra dari layar ini saja; set tab tiap profil
        // tetap hidup di ProfileTabs, masuk lagi tidak reload.
        for (ProfileTabs.Tab tab : allLiveTabs()) {
            ProfileTabs.detach(tab, getApplicationContext());
        }
        // Lepas semua WebView bertumpuk dari layar ini saja; mereka
        // tetap hidup di pool (anti-lag), masuk lagi tidak reload.
        for (WebViewPool.Entry e : WebViewPool.aliveEntries()) {
            if (e.host() == this) {
                WebViewPool.detach(e, getApplicationContext());
            }
        }
        entry = null;
        super.onDestroy();
    }

    /** Semua tab ekstra hidup dari semua profil. */
    private java.util.List<ProfileTabs.Tab> allLiveTabs() {
        java.util.List<ProfileTabs.Tab> tabs = new java.util.ArrayList<>();
        for (ProfileTabs.Tab tab : ProfileTabs.allTabs()) {
            if (tab.webView != null) tabs.add(tab);
        }
        return tabs;
    }

    private void styleBarButton(Button button) {
        button.setTextColor(theme.headerText);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setMinimumHeight(dp(48));
        // Ramping: min-width + padding bawaan Button memakan
        // ruang nama profil panjang di header.
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(8), 0, dp(8), 0);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
