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
    /** URL yang dibuka sebagai tab popup profil ini setelah rute proxy
     *  diterapkan. */
    public static final String EXTRA_OPEN_POPUP_URL = "open_popup_url";

    private static final int FILE_CHOOSER_REQUEST = 1001;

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
    private Button switcherSortRecent;
    private Button switcherSortQuota;
    private boolean switcherSortByQuota;
    private String switcherQuery = "";
    // Tab popup di dalam profil: overlay di atas halaman Muse,
    // WebView anak dengan profil AndroidX yang sama (sesi/cookie sama),
    // tidak ikut pool keep-alive dan dihancurkan saat ditutup. Popup
    // terikat ke profil pemiliknya: pindah akun menyembunyikannya (bukan
    // menghancurkan, supaya alur OAuth tidak putus), dan ia tampil lagi
    // saat kembali ke profil itu. Hanya satu popup yang dipertahankan.
    private FrameLayout popupOverlay;
    private WebView popupWebView;
    private TextView popupDomain;
    private String popupProfileId;
    private boolean popupArmed; // sudah mengunjungi host selain muse.ai
    private boolean popupFromMain; // dibuka dari link eksternal main-frame
    private WebViewPool.Entry popupOwnerEntry; // profil pemilik popup
    // Pelacak unduhan popup: URL awal popup dari link
    // eksternal + apakah halamannya sudah selesai dimuat. Link unduhan
    // dari chat dialihkan ke popup dulu; bila popup itu langsung
    // mengunduh sebelum halamannya termuat, popup kosongnya ditutup
    // setelah unduhan ter-enqueue/tersimpan, chat tetap utuh.
    private String popupInitialUrl;
    private boolean popupPageFinished;
    private ValueCallback<Uri[]> filePathCallback;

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
        // Sub-header: persen kuota + label jalur profil aktif.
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
        reload.setOnClickListener(v -> {
            if (popupVisible()) popupWebView.reload();
            else if (entry != null) entry.webView.reload();
        });
        bar.addView(reload);
        root.addView(bar);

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
        // penerapan bisa sinkron dan popup overlay harus sudah ada).

        // Overlay tab popup: bar tutup + WebView anak, awalnya sembunyi.
        popupOverlay = new FrameLayout(this);
        LinearLayout popupRoot = new LinearLayout(this);
        popupRoot.setOrientation(LinearLayout.VERTICAL);
        popupRoot.setBackgroundColor(theme.bgDeep);
        LinearLayout popupBar = new LinearLayout(this);
        popupBar.setOrientation(LinearLayout.HORIZONTAL);
        popupBar.setGravity(Gravity.CENTER_VERTICAL);
        popupBar.setPadding(dp(12), dp(4), dp(8), dp(4));
        TextView popupLabel = new TextView(this);
        popupLabel.setText(Strings.t(this, "popup_tab"));
        popupLabel.setTextColor(theme.low);
        popupLabel.setTextSize(11);
        popupLabel.setTypeface(theme.labelTypeface());
        popupBar.addView(popupLabel);
        popupDomain = new TextView(this);
        popupDomain.setTextColor(theme.headerText);
        popupDomain.setTextSize(15);
        popupDomain.setTypeface(Typeface.DEFAULT_BOLD);
        popupDomain.setSingleLine(true);
        popupDomain.setEllipsize(android.text.TextUtils.TruncateAt.END);
        popupBar.addView(popupDomain, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button popupClose = new Button(this);
        popupClose.setText(Strings.t(this, "popup_close"));
        styleBarButton(popupClose);
        popupClose.setOnClickListener(v -> closePopup());
        popupBar.addView(popupClose);
        popupRoot.addView(popupBar);
        popupOverlay.addView(popupRoot, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        popupOverlay.setVisibility(View.GONE);

        buildSwitcherOverlay();

        FrameLayout frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(popupOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Switcher paling atas: bisa dibuka di atas halaman profil;
        // popup yang sedang tampil menutupi header, jadi switcher tidak
        // bisa dibuka di tengah alur OAuth popup.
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
     * keep-alive-nya dari pool, pasang bertumpuk, segarkan header, dan
     * buka popup tujuan bila diminta (Check quota / Test IP, v1.0).
     */
    private void showProfile(String profileId, String webViewProfile) {
        entry = WebViewPool.obtain(this, profileId, webViewProfile, this);
        attachEntry(entry);
        updateHeader();
        if (popupWebView != null && profileId.equals(popupProfileId)) {
            popupOverlay.setVisibility(View.VISIBLE);
        }
        String popupUrl = getIntent().getStringExtra(EXTRA_OPEN_POPUP_URL);
        if (popupUrl != null) {
            // Sekali saja: recreate (tema/bahasa) tidak membuka ulang.
            getIntent().removeExtra(EXTRA_OPEN_POPUP_URL);
            openPopupUrl(popupUrl);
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

    /**
     * Buka URL sebagai tab popup profil aktif: mekanisme popup
     * yang sama dengan link eksternal — profil WebView sama (sesi sama),
     * chat di belakang utuh, rute proxy profil ini sudah diterapkan
     * sebelum popup dimuat.
     */
    private void openPopupUrl(String url) {
        if (entry == null) return;
        WebView popup = createPopupWebView(entry, true);
        String host = Uri.parse(url).getHost();
        popupArmed = !WebViewPool.isMuseHost(host);
        popupInitialUrl = url;
        popupPageFinished = false;
        if (host != null) popupDomain.setText(host);
        popup.loadUrl(url);
    }

    // --- Switcher akun di dalam profil ---

    private void updateHeader() {
        headerAvatar.setBackground(theme.circle(theme.avatarColor(currentProfileId)));
        headerAvatarText.setText(RustCore.initials(currentProfileName));
        headerTitle.setText(currentProfileName);
        Profiles.Meta meta = Profiles.meta(this, currentProfileId);
        String route = meta.routeLabel(this);
        headerSub.setText(meta.quotaPercent != null
                ? meta.quotaPercent + "% · " + route : route);
        headerSub.setTextColor(meta.quotaPercent != null
                && meta.quotaPercent < 20 ? theme.low : theme.headerAccent);
        switcherGroup.setContentDescription(
                Strings.f(this, "switcher_cd", currentProfileName));
    }

    /**
     * Tampilkan entry ini di container bertumpuk: WebView yang
     * sudah terpasang TIDAK dicabut dan TIDAK di-pause saat switch —
     * detach + onPause lama membuat muse.ai merasa tab disembunyikan
     * lalu ditampilkan lagi, tampilannya memuat ulang (refresh).
     * Profil tersembunyi memakai INVISIBLE, bukan GONE: INVISIBLE
     * mempertahankan ukuran layout persis, jadi kembali ke profil itu
     * tidak ada resize/relayout; JS/timer/websocket tetap jalan karena
     * tidak ada onPause. Entry baru (pertama dibuka/preload) ditempel
     * sekali di sini.
     */
    private void attachEntry(WebViewPool.Entry e) {
        if (e.webView.getParent() != contentFrame) {
            ViewGroup parent = (ViewGroup) e.webView.getParent();
            if (parent != null) parent.removeView(e.webView);
            contentFrame.addView(e.webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        for (int i = 0; i < contentFrame.getChildCount(); i++) {
            View child = contentFrame.getChildAt(i);
            child.setVisibility(child == e.webView ? View.VISIBLE : View.INVISIBLE);
        }
        e.webView.bringToFront();
        if (e.loaded) {
            progressBar.setVisibility(View.GONE);
        } else {
            progressBar.setProgress(e.progress);
            progressBar.setVisibility(View.VISIBLE);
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

        // Pencarian hanya bila akun > 4; urutan Recent (bawaan) atau
        // kuota terbanyak. Keduanya menyaring daftar yang sama.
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

        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setPadding(0, dp(8), 0, dp(4));
        switcherSortRecent = sortChip(Strings.t(this, "switcher_sort_recent"),
                false);
        switcherSortQuota = sortChip(Strings.t(this, "switcher_sort_quota"),
                true);
        sortRow.addView(switcherSortRecent);
        LinearLayout.LayoutParams quotaParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        quotaParams.leftMargin = dp(8);
        sortRow.addView(switcherSortQuota, quotaParams);
        sheet.addView(sortRow);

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

    private Button sortChip(String text, boolean byQuota) {
        Button chip = new Button(this);
        chip.setText(text);
        chip.setAllCaps(false);
        chip.setTextSize(13);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setMinimumHeight(dp(48));
        chip.setOnClickListener(v -> {
            switcherSortByQuota = byQuota;
            renderSwitcherList();
        });
        return chip;
    }

    private void styleSortChips() {
        for (Button chip : new Button[]{switcherSortRecent, switcherSortQuota}) {
            boolean selected = (chip == switcherSortQuota) == switcherSortByQuota;
            chip.setTextColor(selected ? theme.accentInk : theme.text);
            chip.setBackground(selected
                    ? theme.filled(theme.accent, 999, this)
                    : theme.surface(999, this));
            chip.setContentDescription(chip.getText()
                    + (selected ? " ✓" : ""));
        }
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
     * Isi sheet: akun aktif selalu di atas, lalu urutan Recent
     * (terakhir dipakai) atau kuota terbanyak; pencarian menyaring
     * nama. Baris terakhir tambah akun / supporter, tidak pernah
     * jalan buntu. Status OPEN dibaca dari pool yang sama.
     */
    private void renderSwitcherList() {
        if (switcherList == null) return;
        styleSortChips();
        switcherList.removeAllViews();
        List<Profiles.Profile> profiles = Profiles.load(this);
        Profiles.Profile best = Profiles.bestByQuota(this);
        String query = switcherQuery.trim().toLowerCase(java.util.Locale.ROOT);
        java.util.List<Profiles.Profile> visible = new java.util.ArrayList<>();
        for (Profiles.Profile p : profiles) {
            if (query.isEmpty()
                    || p.name.toLowerCase(java.util.Locale.ROOT).contains(query)) {
                visible.add(p);
            }
        }
        visible.sort((a, b) -> {
            boolean aActive = a.id.equals(currentProfileId);
            boolean bActive = b.id.equals(currentProfileId);
            if (aActive != bActive) return aActive ? -1 : 1;
            if (switcherSortByQuota) {
                Integer qa = Profiles.meta(this, a.id).quotaPercent;
                Integer qb = Profiles.meta(this, b.id).quotaPercent;
                if (qa == null && qb == null) return 0;
                if (qa == null) return 1;
                if (qb == null) return -1;
                return Integer.compare(qb, qa);
            }
            return Long.compare(Profiles.lastUsed(this, b.id),
                    Profiles.lastUsed(this, a.id));
        });
        for (Profiles.Profile p : visible) {
            switcherList.addView(switcherRow(p,
                    best != null && best.id.equals(p.id)));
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

    private View switcherRow(Profiles.Profile p, boolean mostQuota) {
        boolean active = p.id.equals(currentProfileId);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        if (active) {
            row.setBackground(theme.filled(theme.activeBg, 14, this));
        }
        row.setContentDescription(Strings.f(this, active
                ? "switcher_active_cd" : "switcher_switch_cd", p.name));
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
        // Nama panjang utuh sampai 2 baris, tidak dimakan pill/persen.
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        // Sub-baris switcher: label jalur + status sesi.
        Profiles.Meta meta = Profiles.meta(this, p.id);
        TextView sub = new TextView(this);
        sub.setText(meta.routeLabel(this)
                + (meta.quotaPercent != null
                        ? " · " + meta.quotaPercent + "%" : ""));
        sub.setTextColor(theme.muted);
        sub.setTextSize(12);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(sub);
        if (meta.quotaPercent != null) {
            boolean lowBar = meta.quotaPercent < 20;
            FrameLayout track = new FrameLayout(this);
            track.setBackground(theme.filled(theme.barTrack, 999, this));
            View fill = new View(this);
            fill.setBackground(theme.filled(
                    lowBar ? theme.low : theme.bar, 999, this));
            track.addView(fill, new FrameLayout.LayoutParams(0, dp(5)));
            LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            trackParams.topMargin = dp(5);
            labels.addView(track, trackParams);
            int pct = meta.quotaPercent;
            track.post(() -> {
                FrameLayout.LayoutParams fp =
                        (FrameLayout.LayoutParams) fill.getLayoutParams();
                fp.width = Math.round(track.getWidth() * pct / 100f);
                fill.setLayoutParams(fp);
            });
        }
        row.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Pill status teks+bentuk (bukan warna saja): ACTIVE / OPEN /
        // MOST QUOTA. Tanpa klaim draft: deteksi draft tidak andal,
        // pill OPEN adalah janji yang bisa dibuktikan pool.
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.VERTICAL);
        pills.setGravity(Gravity.END);
        if (active) {
            pills.addView(pill(Strings.t(this, "pill_active"),
                    theme.accent, theme.accentInk));
        } else if (WebViewPool.isAlive(p.id)) {
            pills.addView(pill(Strings.t(this, "pill_open"),
                    theme.activeBg, theme.accentSoft));
        }
        if (mostQuota) {
            TextView most = pill(Strings.t(this, "pill_most_quota"),
                    theme.badgeBg, theme.badgeInk);
            LinearLayout.LayoutParams mp =
                    (LinearLayout.LayoutParams) most.getLayoutParams();
            mp.topMargin = dp(4);
            pills.addView(most);
        }
        if (meta.quotaPercent != null && meta.quotaPercent < 20) {
            TextView lowPill = pill(Strings.t(this, "low_tag"),
                    theme.low, theme.accentInk);
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) lowPill.getLayoutParams();
            lp.topMargin = dp(4);
            pills.addView(lowPill);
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
     * di-detach dan tidak di-pause, hanya disembunyikan (INVISIBLE).
     * Callback host profil tersembunyi ditolak lewat isEntryActive
     * (progress/file chooser/download/popup/link eksternal), jadi
     * tidak ada yang menunjuk profil yang salah. Popup milik profil
     * lama disembunyikan tanpa dijeda dan tanpa dihancurkan: alur
     * OAuth-nya lanjut saat kembali ke profil itu, dan callback tidak
     * bisa mendarat di profil yang salah.
     */
    private void switchToProfile(Profiles.Profile p) {
        hideSwitcher();
        if (p.id.equals(currentProfileId)) return;
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (popupWebView != null) {
            popupOverlay.setVisibility(View.GONE);
        }
        currentProfileId = p.id;
        currentProfileName = p.name;
        Profiles.markUsed(this, p.id);
        getIntent().putExtra(EXTRA_PROFILE_ID, p.id);
        getIntent().putExtra(EXTRA_PROFILE_NAME, p.name);
        getIntent().putExtra(EXTRA_WEBVIEW_PROFILE, p.webViewProfileName());
        updateHeader();
        // Rute proxy profil tujuan diterapkan DULU;
        // profil lama tetap tampil sampai rute baru berlaku, jadi tidak
        // ada halaman yang memuat lewat rute yang salah. Popup yang
        // tadi ditinggalkan di profil tujuan tampil lagi setelahnya
        // (tidak pernah dijeda, jadi tidak perlu onResume) — di
        // showProfile.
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

    private boolean popupVisible() {
        return popupWebView != null && popupOverlay != null
                && popupOverlay.getVisibility() == View.VISIBLE;
    }

    /**
     * window.open/target=_blank dari halaman Muse (mis. connect
     * connector/MCP): buat WebView anak berprofil sama sebagai tab popup
     * overlay. Halaman Muse di belakang tidak disentuh. URL callback
     * diteruskan apa adanya; popup tertutup otomatis hanya setelah
     * navigasi balik ke muse.ai selesai dimuat (dan popup sempat ke host
     * lain), atau lewat window.close/tombol tutup/Back.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @Override
    public boolean onCreatePopup(WebViewPool.Entry e, Message resultMsg) {
        // Hanya profil yang sedang tampil yang boleh membuka popup;
        // callback dari entry lama (baru saja ditinggalkan switcher)
        // ditolak supaya popup tidak nyasar ke profil yang salah.
        if (e != entry) return false;
        WebView popup = createPopupWebView(e, false);
        WebView.WebViewTransport transport =
                (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popup);
        resultMsg.sendToTarget();
        return true;
    }

    /**
     * Navigasi main-frame ke host non-muse.ai (link demo dari chat,
     * redirect login): buka di tab popup profil yang sama, chat di
     * belakang utuh. Balik ke muse.ai diteruskan ke WebView utama
     * profil pemilik apa adanya (callback login diterima di sana).
     */
    @Override
    public void onOpenExternalLink(WebViewPool.Entry e, String url) {
        if (e != entry) return; // profil tersembunyi: telan
        WebView popup = createPopupWebView(e, true);
        popupArmed = true; // host tujuan bukan muse.ai
        popupInitialUrl = url;
        popupPageFinished = false;
        String host = Uri.parse(url).getHost();
        if (host != null) popupDomain.setText(host);
        popup.loadUrl(url);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createPopupWebView(WebViewPool.Entry e, boolean fromMain) {
        closePopup();
        popupProfileId = e.profileId;
        popupOwnerEntry = e;
        popupFromMain = fromMain;
        popupInitialUrl = null;
        popupPageFinished = false;
        WebView popup = new WebView(this);
        if (MainActivity.multiProfileSupported()) {
            androidx.webkit.WebViewCompat.setProfile(popup, e.webViewProfileName);
        }
        WebSettings settings = popup.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSafeBrowsingEnabled(true);
        // UA + mixed content sama dengan WebView profil utama,
        // supaya halaman popup tidak diperlakukan beda oleh situs.
        WebViewPool.applyCleanUserAgent(settings);
        settings.setAllowFileAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptThirdPartyCookies(popup, true);
        popupArmed = false;
        popupDomain.setText("");
        Downloads.installCapture(popup);
        popup.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                return Downloads.interceptFile(view, e.webViewProfileName,
                        request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    android.webkit.WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!request.isForMainFrame()) {
                    return !(url.startsWith("http://") || url.startsWith("https://"));
                }
                // Popup dari link eksternal/redirect login: balik ke
                // muse.ai diteruskan ke WebView utama profil pemilik
                // apa adanya (code/state utuh), popup ditutup. Popup
                // window.open (connect) tetap memuat callback di sini.
                if (popupFromMain && popupArmed
                        && (url.startsWith("http://") || url.startsWith("https://"))
                        && WebViewPool.isMuseHost(Uri.parse(url).getHost())) {
                    WebViewPool.Entry owner = popupOwnerEntry;
                    closePopup();
                    if (owner != null) owner.webView.loadUrl(url);
                    return true;
                }
                // Handler bersama halaman utama: intent://
                // fallback web dimuat di popup ini, skema aplikasi
                // Muse native ditelan, callback OAuth http(s) tetap
                // di dalam popup dan tidak pernah ke aplikasi luar.
                // Popup bebas navigasi antar-host (OAuth berantai).
                return WebViewPool.handleUrl(view, url, WebActivity.this, true);
            }

            @Deprecated
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return WebViewPool.handleUrl(view, url, WebActivity.this, true);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                popupPageFinished = true;
                String host = Uri.parse(url).getHost();
                if (host != null) popupDomain.setText(host);
                if (WebViewPool.isMuseHost(host)) {
                    if (popupArmed) {
                        // Callback terlanjur termuat di popup (redirect
                        // lolos shouldOverride): tutup dan muat ulang
                        // halaman utama profil pemilik bila popup ini
                        // dari navigasi main-frame, supaya sesi hasil
                        // login terbaca. Popup connect: chat utuh.
                        WebViewPool.Entry owner = popupOwnerEntry;
                        boolean reloadMain = popupFromMain && owner != null;
                        closePopup();
                        if (reloadMain) owner.webView.loadUrl("https://muse.ai");
                    }
                } else if (host != null) {
                    popupArmed = true;
                }
            }
        });
        popup.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message msg) {
                // Popup bersarang: ganti isi tab yang sama.
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) msg.obj;
                transport.setWebView(popup);
                msg.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                closePopup();
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             WebChromeClient.FileChooserParams params) {
                return WebActivity.this.onShowFileChooser(callback, params);
            }
        });
        // Unduhan popup memakai sesi profil pemilik popup,
        // sama seperti unduhan halaman utama. Hanya popup profil yang
        // sedang tampil yang boleh mengunduh; popup profil yang
        // ditinggalkan switcher (tersembunyi) ditolak.
        popup.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (popup != popupWebView || e != entry || !popupVisible()) return;
            // Popup bekas pengalihan link unduhan: halamannya belum
            // termuat dan unduhan ini tujuan awalnya, jadi popup
            // kosong ditutup setelah unduhan ter-enqueue/tersimpan.
            // Popup yang halamannya sudah termuat tidak ditutup.
            boolean closeAfter = !popupPageFinished
                    && (popupFromMain
                            || (url != null && url.equals(popupInitialUrl)));
            Downloads.start(this, popup, e.webViewProfileName, url,
                    userAgent, contentDisposition, mimeType, contentLength,
                    closeAfter ? () -> {
                        if (popupWebView == popup) closePopup();
                    } : null);
        });
        popupWebView = popup;
        LinearLayout popupRoot = (LinearLayout) popupOverlay.getChildAt(0);
        popupRoot.addView(popup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        popupOverlay.setVisibility(View.VISIBLE);
        return popup;
    }

    private void closePopup() {
        if (popupWebView != null) {
            ViewGroup parent = (ViewGroup) popupWebView.getParent();
            if (parent != null) parent.removeView(popupWebView);
            popupWebView.stopLoading();
            popupWebView.setWebChromeClient(null);
            popupWebView.setWebViewClient(null);
            popupWebView.destroy();
            popupWebView = null;
            popupProfileId = null;
            popupOwnerEntry = null;
            popupFromMain = false;
            popupInitialUrl = null;
            popupPageFinished = false;
            CookieManager.getInstance().flush();
        }
        popupArmed = false;
        if (popupOverlay != null) popupOverlay.setVisibility(View.GONE);
    }

    // --- WebViewPool.Host ---

    @Override
    public void onProgress(WebViewPool.Entry e, int progress) {
        if (progressBar == null || e != entry) return;
        progressBar.setProgress(progress);
        progressBar.setVisibility(progress >= 100 ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onMainFrameError(WebViewPool.Entry e) {
        if (e != entry) return;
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
        return e != null && e == entry;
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
        if (popupVisible()) {
            // Mundur selangkah dalam riwayat popup dulu (flow OAuth
            // multi-langkah tidak mulai dari nol); riwayat habis baru
            // popup ditutup.
            if (popupWebView.canGoBack()) popupWebView.goBack();
            else closePopup();
            return;
        }
        WebView webView = entry == null ? null : entry.webView;
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        // Jeda semua halaman bertumpuk saat aplikasi ke latar / pemilih
        // file terbuka; WebView tetap hidup di pool. Ini bukan switch
        // akun, jadi pause di sini memang disengaja.
        for (WebViewPool.Entry e : WebViewPool.aliveEntries()) {
            if (e.host() == this && e.loaded) e.webView.onPause();
        }
        if (popupWebView != null) popupWebView.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Bahasa/tema diganti di layar utama saat activity ini di latar:
        // gambar ulang header/switcher dengan tampilan baru. Recreate
        // aman untuk sesi (WebView tetap hidup di pool), tapi jangan
        // memutus tab popup connect/OAuth yang sedang terbuka; bahasa
        // baru berlaku pada kunjungan berikutnya dalam kasus itu.
        if ((!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId))
                && popupWebView == null) {
            recreate();
            return;
        }
        for (WebViewPool.Entry e : WebViewPool.aliveEntries()) {
            if (e.host() == this) e.webView.onResume();
        }
        if (popupVisible()) popupWebView.onResume();
    }

    @Override
    protected void onDestroy() {
        closePopup();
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
