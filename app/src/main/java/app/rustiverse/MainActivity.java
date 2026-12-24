package app.rustiverse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Layar daftar profil akun Muse. Tiap profil membuka muse.ai resmi di
 * WebView dengan profil WebView terpisah. Aplikasi TIDAK punya form
 * password dan TIDAK menyimpan password; logika profil ditangani core
 * Rust (RustCore).
 *
 * empat tema (pine default + warm-paper/midnight-violet/mono-ink),
 * pencarian profil, rute proxy per
 * profil (lihat Proxy; fail-closed, process-wide di Android), dan model
 * supporter (lihat Supporter): tier hanya membatasi jumlah profil
 * (Free 3 / Supporter 8 / Unlimited), profil lama di atas batas tetap
 * bisa dibuka, batas hanya untuk menambah profil baru.
 */
public class MainActivity extends Activity {

    private Theme theme;
    private String lang;
    private String themeId;
    private LinearLayout listContainer;
    private TextView countLabel;
    private EditText searchInput;
    private Button sortButton;
    private TextView supporterBadge;
    private Button supporterLink;
    private LinearLayout updateBannerContainer;
    // Pengaturan hemat RAM: tombol mode + chip menit, digambar ulang
    // gayanya tiap pilihan berubah (tanpa recreate).
    private final List<Button> memoryModeButtons = new ArrayList<>();
    private final List<Button> memoryTabMinuteButtons = new ArrayList<>();
    private final List<Button> memoryProfileMinuteButtons =
            new ArrayList<>();
    private final Runnable memoryListener = () -> refreshList();
    // JSON/envelope ekspor yang menunggu tujuan file dari SAF
    // (CreateDocument). Envelope terenkripsi aman disimpan sementara;
    // passphrase tidak pernah disimpan di field/state.
    private String pendingExportJson;
    private String pendingExportFileName = "rustiverse-backup.json";
    private String pendingExportMime = "application/json";
    private String pendingExportDoneMessage;

    private static final int REQUEST_EXPORT = 4101;
    private static final int REQUEST_IMPORT = 4102;
    private final android.os.Handler preloadHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());

    static boolean multiProfileSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lang = Strings.lang(this);
        theme = Theme.of(this);
        themeId = theme.id;
        theme.applyWindow(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(theme.bg);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(header());

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        body.setPadding(pad, Theme.dp(this, 20), pad, Theme.dp(this, 28));
        root.addView(body);

        TextView intro = text(Strings.t(this, "intro_main"), 16, theme.text, false);
        intro.setLineSpacing(0, 1.25f);
        body.addView(intro);

        // Wadah pemberitahuan update (kosong sampai cek update menemukan
        // versi lebih baru; lihat UpdateCheck — cache 24 jam, gagal diam,
        // tanpa auto-install).
        updateBannerContainer = new LinearLayout(this);
        updateBannerContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(updateBannerContainer);

        if (savedInstanceState != null) {
            pendingExportJson =
                    savedInstanceState.getString("pending_export_json");
        }

        body.addView(noteBox(
                Strings.t(this, "login_security_label"),
                Strings.t(this, "login_security_body")));

        if (!multiProfileSupported()) {
            body.addView(warningBox(Strings.t(this, "multiprofile_warning_main")));
        }

        LinearLayout sectionRow = new LinearLayout(this);
        sectionRow.setOrientation(LinearLayout.HORIZONTAL);
        sectionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srp = matchWrap();
        srp.topMargin = Theme.dp(this, 26);
        srp.bottomMargin = Theme.dp(this, 4);
        body.addView(sectionRow, srp);

        TextView section = monoLabel(Strings.t(this, "account_profiles"));
        sectionRow.addView(section, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        countLabel = monoLabel("");
        countLabel.setTextColor(theme.muted);
        sectionRow.addView(countLabel);

        // Pencarian profil/label (berguna saat akun banyak).
        searchInput = new EditText(this);
        searchInput.setHint(Strings.t(this, "search_profile_hint"));
        searchInput.setSingleLine(true);
        searchInput.setTextSize(15);
        searchInput.setTextColor(theme.text);
        searchInput.setHintTextColor(theme.muted);
        searchInput.setBackground(theme.surface(12, this));
        searchInput.setPadding(Theme.dp(this, 14), Theme.dp(this, 10),
                Theme.dp(this, 14), Theme.dp(this, 10));
        searchInput.setMinimumHeight(Theme.dp(this, 48));
        LinearLayout.LayoutParams searchParams = matchWrap();
        searchParams.topMargin = Theme.dp(this, 8);
        body.addView(searchInput, searchParams);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                refreshList();
            }
        });

        sortButton = new Button(this);
        sortButton.setTextSize(14);
        sortButton.setTextColor(theme.accentSoft);
        sortButton.setTypeface(Typeface.DEFAULT_BOLD);
        sortButton.setAllCaps(false);
        sortButton.setBackground(theme.surface(12, this));
        sortButton.setMinimumHeight(Theme.dp(this, 48));
        LinearLayout.LayoutParams sortParams = matchWrap();
        sortParams.topMargin = Theme.dp(this, 8);
        body.addView(sortButton, sortParams);
        sortButton.setOnClickListener(v -> showSortDialog());

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        Button add = primaryButton(Strings.t(this, "add_profile_button"));
        LinearLayout.LayoutParams ap = matchWrap();
        ap.height = Theme.dp(this, 56);
        ap.topMargin = Theme.dp(this, 12);
        body.addView(add, ap);
        add.setOnClickListener(v -> showAddDialog());

        // Skill + Komunitas sejajar (tab utama): katalog skill dan
        // GitHub Discussions read-only, keduanya di luar profil Muse.
        LinearLayout menuRow = new LinearLayout(this);
        menuRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams menuRowParams = matchWrap();
        menuRowParams.topMargin = Theme.dp(this, 12);
        body.addView(menuRow, menuRowParams);

        Button skills = new Button(this);
        skills.setText(Strings.t(this, "skill_catalog_button"));
        skills.setTextSize(16);
        skills.setTextColor(theme.accentSoft);
        skills.setTypeface(Typeface.DEFAULT_BOLD);
        skills.setAllCaps(false);
        skills.setBackground(theme.surface(16, this));
        menuRow.addView(skills, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 56), 1f));
        skills.setOnClickListener(v ->
                startActivity(new Intent(this, SkillsActivity.class)));

        Button community = new Button(this);
        community.setText(Strings.t(this, "community_button"));
        community.setTextSize(16);
        community.setTextColor(theme.accentSoft);
        community.setTypeface(Typeface.DEFAULT_BOLD);
        community.setAllCaps(false);
        community.setBackground(theme.surface(16, this));
        LinearLayout.LayoutParams communityParams = new LinearLayout.LayoutParams(
                0, Theme.dp(this, 56), 1f);
        communityParams.leftMargin = Theme.dp(this, 10);
        menuRow.addView(community, communityParams);
        community.setOnClickListener(v ->
                startActivity(new Intent(this, CommunityActivity.class)));

        // Baris menu kedua: Tim Profil + Mail, supaya empat menu
        // tidak berdesakan dalam satu baris di layar sempit.
        LinearLayout menuRow2 = new LinearLayout(this);
        menuRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams menuRow2Params = matchWrap();
        menuRow2Params.topMargin = Theme.dp(this, 10);
        body.addView(menuRow2, menuRow2Params);

        // Tim Profil: kartu semua profil, untuk semua pengguna
        // (tanpa gating supporter).
        Button team = new Button(this);
        team.setText(Strings.t(this, "team_button"));
        team.setTextSize(16);
        team.setTextColor(theme.accentSoft);
        team.setTypeface(Typeface.DEFAULT_BOLD);
        team.setAllCaps(false);
        team.setBackground(theme.surface(16, this));
        menuRow2.addView(team, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 56), 1f));
        team.setOnClickListener(v ->
                startActivity(new Intent(this, TeamActivity.class)));

        // Mail: webmail Rustiverse Mail di MailActivity dengan sesi
        // WebView sendiri, badge NEW melayang di pojok tombol.
        FrameLayout mailWrap = new FrameLayout(this);
        LinearLayout.LayoutParams mailParams = new LinearLayout.LayoutParams(
                0, Theme.dp(this, 56), 1f);
        mailParams.leftMargin = Theme.dp(this, 10);
        menuRow2.addView(mailWrap, mailParams);
        Button mail = new Button(this);
        mail.setText(Strings.t(this, "mail_button"));
        mail.setTextSize(16);
        mail.setTextColor(theme.accentSoft);
        mail.setTypeface(Typeface.DEFAULT_BOLD);
        mail.setAllCaps(false);
        mail.setBackground(theme.surface(16, this));
        mail.setContentDescription(Strings.t(this, "mail_button")
                + " (" + Strings.t(this, "mail_new_badge") + ")");
        mailWrap.addView(mail, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        mail.setOnClickListener(v ->
                startActivity(new Intent(this, MailActivity.class)));
        TextView mailBadge = text(Strings.t(this, "mail_new_badge"),
                10, theme.accentInk, true);
        mailBadge.setTypeface(theme.labelTypeface());
        mailBadge.setLetterSpacing(0.08f);
        mailBadge.setPadding(Theme.dp(this, 7), Theme.dp(this, 2),
                Theme.dp(this, 7), Theme.dp(this, 2));
        mailBadge.setBackground(theme.filled(theme.accent, 999, this));
        mailBadge.setClickable(false);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        badgeParams.topMargin = Theme.dp(this, 6);
        badgeParams.rightMargin = Theme.dp(this, 8);
        mailWrap.addView(mailBadge, badgeParams);

        TextView skillsCaption = text(
                Strings.t(this, "skills_caption") + "\n"
                        + Strings.t(this, "community_caption") + "\n"
                        + Strings.t(this, "team_caption") + "\n"
                        + Strings.t(this, "mail_caption"),
                13, theme.muted, false);
        skillsCaption.setGravity(Gravity.CENTER);
        skillsCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        body.addView(skillsCaption);

        // Kartu promo Rustiverse Mail (sama seperti desktop):
        // tombolnya membuka MailActivity, sesi terpisah dari profil.
        body.addView(mailPromoCard());

        // Baris supporter: badge tier bila sudah supporter/
        // unlimited + link kecil untuk membuka dialog supporter kapan
        // pun (donasi / tukar kode), bukan hanya saat mentok batas.
        LinearLayout supporterRow = new LinearLayout(this);
        supporterRow.setOrientation(LinearLayout.HORIZONTAL);
        supporterRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams supporterRowParams = matchWrap();
        supporterRowParams.topMargin = Theme.dp(this, 10);
        body.addView(supporterRow, supporterRowParams);

        supporterBadge = text("", 11, theme.badgeInk, true);
        supporterBadge.setTypeface(theme.labelTypeface());
        supporterBadge.setLetterSpacing(0.12f);
        supporterBadge.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        supporterBadge.setBackground(theme.filled(theme.badgeBg, 999, this));
        supporterRow.addView(supporterBadge);

        supporterLink = new Button(this);
        supporterLink.setTextSize(14);
        supporterLink.setTextColor(theme.accentSoft);
        supporterLink.setTypeface(Typeface.DEFAULT_BOLD);
        supporterLink.setAllCaps(false);
        supporterLink.setBackgroundColor(Color.TRANSPARENT);
        supporterLink.setMinimumHeight(Theme.dp(this, 48));
        supporterLink.setMinWidth(0);
        supporterLink.setMinimumWidth(0);
        supporterLink.setPadding(Theme.dp(this, 10), 0, Theme.dp(this, 10), 0);
        supporterLink.setOnClickListener(v -> showSupporterDialog(false));
        supporterRow.addView(supporterLink);
        updateSupporterRow();

        // Hemat RAM: mode Hemat/Seimbang/Tanpa tidur + ambang menit
        // tidur tab/profil (persisten, default Seimbang 30/60).
        body.addView(memorySettingsCard());

        // Ekspor/impor profil+pengaturan (JSON via SAF; tanpa sesi,
        // password, atau kode supporter — lihat Backup).
        LinearLayout backupRow = new LinearLayout(this);
        backupRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams backupRowParams = matchWrap();
        backupRowParams.topMargin = Theme.dp(this, 12);
        body.addView(backupRow, backupRowParams);

        Button exportButton = new Button(this);
        exportButton.setText(Strings.t(this, "backup_export_button"));
        exportButton.setTextSize(15);
        exportButton.setTextColor(theme.accentSoft);
        exportButton.setTypeface(Typeface.DEFAULT_BOLD);
        exportButton.setAllCaps(false);
        exportButton.setBackground(theme.surface(16, this));
        backupRow.addView(exportButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f));
        exportButton.setOnClickListener(v -> startExport());

        Button importButton = new Button(this);
        importButton.setText(Strings.t(this, "backup_import_button"));
        importButton.setTextSize(15);
        importButton.setTextColor(theme.accentSoft);
        importButton.setTypeface(Typeface.DEFAULT_BOLD);
        importButton.setAllCaps(false);
        importButton.setBackground(theme.surface(16, this));
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f);
        importParams.leftMargin = Theme.dp(this, 10);
        backupRow.addView(importButton, importParams);
        importButton.setOnClickListener(v -> startImport());

        TextView backupCaption = text(
                Strings.t(this, "backup_caption"), 13, theme.muted, false);
        backupCaption.setGravity(Gravity.CENTER);
        backupCaption.setLineSpacing(0, 1.25f);
        backupCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        body.addView(backupCaption);

        TextView footer = text(
                Strings.t(this, RustCore.isNativeLoaded()
                        ? "footer_rust_active" : "footer_rust_fallback"),
                12, theme.muted, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, Theme.dp(this, 18), 0, 0);
        body.addView(footer);

        setContentView(scroll);
        refreshList();
        UpdateCheck.check(this, this::showUpdateBanner);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // Tujuan file SAF bisa membuka di atas activity yang lalu
        // dibuat ulang (rotasi/proses); JSON ekspornya jangan hilang.
        if (pendingExportJson != null) {
            outState.putString("pending_export_json", pendingExportJson);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Bahasa/tema diganti saat activity ini di latar: gambar ulang.
        // Profil/sesi tidak disentuh recreate (pool WebView terpisah).
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
            return;
        }
        // Sapu tidur hemat RAM dulu (profil yang kelamaan tidak
        // aktif tidur + indikatornya tampil), baru preload yang
        // tidak membangunkan profil tidur.
        MemorySaver.setListener(memoryListener);
        MemorySaver.sweepNow(this);
        refreshList();
        schedulePreload();
    }

    @Override
    protected void onPause() {
        MemorySaver.clearListener(memoryListener);
        preloadHandler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    /**
     * Preload terbatas: setelah daftar profil tampil, muat
     * muse.ai di latar untuk maks 2 profil yang paling baru dipakai, dengan
     * jeda antar profil supaya tidak membebani HP low-end. Profil yang belum
     * pernah dibuka tidak di-preload. Tanpa multi-profile, preload dibatasi
     * 1 profil karena sesinya memang tidak terpisah.
     *
     * preload DILEWATI bila ada profil ber-proxy atau override proxy
     * sedang terpasang — proxy WebView process-wide, jadi memuat profil lain
     * di latar bisa merutekannya lewat proxy profil aktif (atau sebaliknya
     * langsung padahal seharusnya lewat proxy). Fail-closed lebih penting
     * daripada preload.
     */
    private void schedulePreload() {
        preloadHandler.removeCallbacksAndMessages(null);
        if (Profiles.anyProxy(this) || Proxy.appliedRule() != null) return;
        List<Profiles.Profile> used = new ArrayList<>();
        for (Profiles.Profile p : Profiles.load(this)) {
            if (Profiles.lastUsed(this, p.id) > 0) used.add(p);
        }
        used.sort((a, b) -> Long.compare(
                Profiles.lastUsed(this, b.id), Profiles.lastUsed(this, a.id)));
        int limit = multiProfileSupported() ? WebViewPool.MAX_PRELOAD : 1;
        int delayMs = 900;
        for (int i = 0; i < Math.min(limit, used.size()); i++) {
            Profiles.Profile p = used.get(i);
            if (WebViewPool.isAlive(p.id)) continue;
            // Profil tidur hemat RAM hanya bangun oleh ketukan
            // pengguna, bukan preload diam-diam.
            if (WebViewPool.isSleeping(p.id)) continue;
            preloadHandler.postDelayed(
                    () -> WebViewPool.preload(this, p.id, p.webViewProfileName()), delayMs);
            delayMs += 1500;
        }
    }

    private View header() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(theme.bgDeep);
        header.setPadding(Theme.dp(this, 20), Theme.dp(this, 18),
                Theme.dp(this, 20), Theme.dp(this, 14));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(topRow);

        OrbitView orbit = new OrbitView(this, theme);
        topRow.addView(orbit, new LinearLayout.LayoutParams(
                Theme.dp(this, 56), Theme.dp(this, 56)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Theme.dp(this, 14), 0, 0, 0);
        topRow.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = text("Rustiverse", 28, theme.headerText, true);
        title.setSingleLine(true);
        titles.addView(title);
        TextView tagline = text("RUST MUSE MULTIVERSE", 11,
                theme.headerAccent, true);
        tagline.setSingleLine(true);
        tagline.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tagline.setTypeface(theme.labelTypeface());
        tagline.setLetterSpacing(0.12f);
        titles.addView(tagline);

        // Kolom kanan header: badge versi + toggle bahasa EN|ID.
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        TextView version = text("v1.2.1", 12, theme.badgeInk, true);
        version.setTypeface(theme.labelTypeface());
        version.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        version.setBackground(theme.filled(theme.badgeBg, 999, this));
        right.addView(version);
        View toggle = languageToggle();
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Theme.dp(this, 6);
        right.addView(toggle, tp);
        topRow.addView(right);

        header.addView(themePicker());
        return header;
    }

    /**
     * Pemilih tema di header, dekat toggle bahasa: 4 swatch
     * berlabel dwibahasa (pine/warm-paper/midnight-violet/mono-ink).
     * Pilihan persisten dan langsung diterapkan dengan recreate aman
     * yang sama seperti toggle bahasa — pool WebView tidak dibunuh,
     * sesi login tiap profil tidak hilang.
     */
    private View themePicker() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = matchWrap();
        rp.topMargin = Theme.dp(this, 12);
        row.setLayoutParams(rp);

        TextView label = text(Strings.t(this, "theme_label"), 11,
                theme.headerAccent, true);
        label.setTypeface(theme.labelTypeface());
        label.setLetterSpacing(0.12f);
        row.addView(label);

        for (String id : Theme.IDS) {
            row.addView(themeSwatch(id), new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    private View themeSwatch(String id) {
        Theme preview = Theme.preview(id);
        boolean selected = id.equals(themeId);
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setMinimumHeight(Theme.dp(this, 48));
        item.setPadding(Theme.dp(this, 2), Theme.dp(this, 2),
                Theme.dp(this, 2), Theme.dp(this, 2));
        item.setContentDescription(Strings.f(this, "theme_cd",
                Strings.t(this, "theme_" + id.replace('-', '_'))));
        item.setOnClickListener(v -> {
            if (!id.equals(themeId)) {
                Theme.setId(this, id);
                recreate();
            }
        });

        // Swatch: lingkaran bg tema dengan titik aksen; yang terpilih
        // diberi cincin aksen header.
        FrameLayout swatch = new FrameLayout(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(preview.bg);
        circle.setStroke(Math.max(1, Theme.dp(this, selected ? 3 : 1)),
                selected ? theme.headerAccent : theme.border);
        swatch.setBackground(circle);
        View dot = new View(this);
        dot.setBackground(theme.circle(preview.accent));
        FrameLayout.LayoutParams dotParams = new FrameLayout.LayoutParams(
                Theme.dp(this, 12), Theme.dp(this, 12), Gravity.CENTER);
        swatch.addView(dot, dotParams);
        item.addView(swatch, new LinearLayout.LayoutParams(
                Theme.dp(this, 30), Theme.dp(this, 30)));

        TextView name = text(
                Strings.t(this, "theme_" + id.replace('-', '_') + "_short"),
                10, selected ? theme.headerText : theme.toggleOff, selected);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, Theme.dp(this, 2), 0, 0);
        item.addView(name);
        return item;
    }

    /**
     * Toggle bahasa EN|ID di header: pilihan persisten di
     * SharedPreferences lewat Strings, langsung diterapkan dengan
     * recreate. Recreate aman: daftar profil di SharedPreferences lain
     * dan WebView keep-alive di WebViewPool tidak disentuh, jadi sesi
     * login tiap profil tidak hilang. Default English bila belum ada
     * preferensi (instalasi baru maupun update).
     */
    private View languageToggle() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Theme.dp(this, 2);
        row.setPadding(pad, pad, pad, pad);
        row.setBackground(theme.filled(theme.toggleTrack, 999, this));

        Button en = langButton("EN", !Strings.isId());
        en.setContentDescription(Strings.t(this, "lang_en_cd"));
        en.setOnClickListener(v -> {
            if (Strings.isId()) {
                Strings.setLang(this, false);
                recreate();
            }
        });
        row.addView(en, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 40)));

        Button id = langButton("ID", Strings.isId());
        id.setContentDescription(Strings.t(this, "lang_id_cd"));
        id.setOnClickListener(v -> {
            if (!Strings.isId()) {
                Strings.setLang(this, true);
                recreate();
            }
        });
        row.addView(id, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 40)));
        return row;
    }

    private Button langButton(String label, boolean active) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(12);
        button.setTypeface(theme.labelTypeface());
        button.setAllCaps(false);
        button.setTextColor(active ? theme.accentInk : theme.toggleOff);
        button.setBackground(active ? theme.filled(theme.accent, 999, this) : null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(Theme.dp(this, 12), 0, Theme.dp(this, 12), 0);
        return button;
    }

    private int statusRank(Profiles.Profile p) {
        if (WebViewPool.isSleeping(p.id)) return 2;
        return "active".equals(ActivityTracker.statusFor(p.id, false)) ? 0 : 1;
    }

    private String sortModeLabel(String mode) {
        return Strings.t(this, "sort_" + mode);
    }

    private void showSortDialog() {
        String[] modes = Profiles.SORT_MODES;
        String[] labels = new String[modes.length];
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            labels[i] = sortModeLabel(modes[i]);
            if (modes[i].equals(Profiles.sortMode(this))) checked = i;
        }
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "sort_title"))
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    Profiles.setSortMode(this, modes[which]);
                    d.dismiss();
                    refreshList();
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void refreshList() {
        if (listContainer == null) return;
        listContainer.removeAllViews();
        List<Profiles.Profile> profiles = Profiles.load(this);
        if (sortButton != null) {
            sortButton.setText(Strings.f(this, "sort_label",
                    sortModeLabel(Profiles.sortMode(this))));
        }
        countLabel.setText(Strings.f(this, "profile_count", profiles.size()));
        updateSupporterRow();

        if (profiles.isEmpty()) {
            listContainer.addView(emptyState());
            return;
        }

        String query = searchInput == null ? ""
                : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Profiles.Profile> visible = new ArrayList<>();
        for (Profiles.Profile p : Profiles.sortedForDisplay(
                this, profiles, this::statusRank)) {
            if (query.isEmpty() || matchesQuery(p, query)) visible.add(p);
        }
        if (visible.isEmpty()) {
            TextView none = text(
                    Strings.f(this, "no_search_results",
                            searchInput.getText().toString().trim()),
                    14, theme.muted, false);
            none.setPadding(Theme.dp(this, 4), Theme.dp(this, 16),
                    Theme.dp(this, 4), Theme.dp(this, 8));
            listContainer.addView(none);
            return;
        }

        String lastUsedId = Profiles.lastUsedProfileId(this);
        for (Profiles.Profile p : visible) {
            listContainer.addView(profileCard(p, p.id.equals(lastUsedId)));
        }
    }

    private boolean matchesQuery(Profiles.Profile p, String query) {
        if (p.name.toLowerCase(Locale.ROOT).contains(query)) return true;
        Profiles.Meta meta = Profiles.meta(this, p.id);
        return meta.role.toLowerCase(Locale.ROOT).contains(query)
                || meta.taskNote.toLowerCase(Locale.ROOT).contains(query)
                || meta.routeLabel(this).toLowerCase(Locale.ROOT).contains(query)
                || meta.proxyLabel.toLowerCase(Locale.ROOT).contains(query)
                || meta.proxyCountry.toLowerCase(Locale.ROOT).contains(query);
    }

    private View emptyState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Theme.dp(this, 20), Theme.dp(this, 24),
                Theme.dp(this, 20), Theme.dp(this, 24));
        box.setBackground(theme.surface(18, this));
        LinearLayout.LayoutParams bp = matchWrap();
        bp.topMargin = Theme.dp(this, 12);
        box.setLayoutParams(bp);

        OrbitView orbit = new OrbitView(this, theme);
        box.addView(orbit, new LinearLayout.LayoutParams(
                Theme.dp(this, 72), Theme.dp(this, 72)));

        TextView title = text(Strings.t(this, "no_profiles_yet"), 19, theme.text, true);
        title.setPadding(0, Theme.dp(this, 12), 0, Theme.dp(this, 6));
        box.addView(title);

        TextView steps = text(Strings.t(this, "empty_steps"), 15, theme.muted, false);
        steps.setLineSpacing(0, 1.3f);
        box.addView(steps);
        return box;
    }

    /**
     * Kartu profil: avatar + nama (ellipsis untuk nama panjang) +
     * label jalur (No VPN / label proxy) + aksi rute/ganti nama/hapus.
     */
    private View profileCard(Profiles.Profile p, boolean lastUsed) {
        Profiles.Meta meta = Profiles.meta(this, p.id);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 6));
        card.setBackground(theme.card(lastUsed, 18, this));
        LinearLayout.LayoutParams cp = matchWrap();
        cp.topMargin = Theme.dp(this, 8);
        card.setLayoutParams(cp);
        boolean sleeping = WebViewPool.isSleeping(p.id);
        card.setContentDescription(Strings.f(this, sleeping
                ? "profile_sleeping_cd" : "profile_cd", p.name));
        card.setOnClickListener(v -> openProfile(p, null));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(topRow);

        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackground(theme.circle(theme.avatarColor(p.id)));
        TextView initials = text(RustCore.initials(p.name), 15, theme.avatarInk, true);
        initials.setGravity(Gravity.CENTER);
        avatar.addView(initials, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        topRow.addView(avatar, new LinearLayout.LayoutParams(
                Theme.dp(this, 40), Theme.dp(this, 40)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(Theme.dp(this, 10), 0, Theme.dp(this, 4), 0);
        topRow.addView(labels, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = text(p.name, 16, theme.text, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(name);
        String activity = ActivityTracker.statusFor(p.id, false);
        String activityLabel = Strings.t(this,
                "active".equals(activity) ? "activity_active"
                        : "sleeping".equals(activity)
                            ? "activity_sleeping" : "activity_idle");
        String subText = sleeping
                ? Strings.t(this, "profile_sleeping_sub")
                : (meta.role.isEmpty() ? activityLabel
                        : meta.role + " · " + activityLabel);
        TextView sub = text(subText, 12, theme.muted, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(sub);
        if (!meta.taskNote.isEmpty()) {
            TextView task = text(meta.taskNote, 12, theme.muted, false);
            task.setSingleLine(true);
            task.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(task);
        }

        // Tombol Buka ramping: padding bawaan Button membuat
        // tombol ini sangat lebar dan nama profil terpotong jadi 1-2
        // huruf. Padding horizontal dipangkas dan lebar minimum
        // bawaan dimatikan; seluruh kartu juga bisa diketuk.
        Button open = new Button(this);
        open.setText(Strings.t(this, "open"));
        open.setTextSize(15);
        open.setTextColor(theme.accentInk);
        open.setTypeface(Typeface.DEFAULT_BOLD);
        open.setAllCaps(false);
        open.setBackground(theme.filled(theme.accent, 12, this));
        open.setMinimumHeight(Theme.dp(this, 48));
        open.setMinWidth(0);
        open.setMinimumWidth(0);
        open.setPadding(Theme.dp(this, 14), 0, Theme.dp(this, 14), 0);
        open.setOnClickListener(v -> openProfile(p, null));
        topRow.addView(open, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 48)));

        // Meta: label jalur saja, tanpa ruang kosong bekas bar.
        LinearLayout metaBox = new LinearLayout(this);
        metaBox.setOrientation(LinearLayout.VERTICAL);
        metaBox.setPadding(Theme.dp(this, 50), Theme.dp(this, 6), 0, 0);
        card.addView(metaBox);

        LinearLayout routeRow = new LinearLayout(this);
        routeRow.setOrientation(LinearLayout.HORIZONTAL);
        routeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView route = text(meta.routeLabel(this), 12,
                meta.hasProxy() ? theme.accentSoft : theme.muted, true);
        route.setSingleLine(true);
        route.setEllipsize(android.text.TextUtils.TruncateAt.END);
        routeRow.addView(route, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (sleeping) {
            // Pill teks+bentuk (bukan warna saja), ikut tema.
            TextView pill = text(Strings.t(this, "pill_sleeping"), 10,
                    theme.accentSoft, true);
            pill.setTypeface(theme.labelTypeface());
            pill.setPadding(Theme.dp(this, 7), Theme.dp(this, 2),
                    Theme.dp(this, 7), Theme.dp(this, 2));
            pill.setBackground(theme.filled(theme.activeBg, 999, this));
            LinearLayout.LayoutParams pillParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            pillParams.leftMargin = Theme.dp(this, 6);
            routeRow.addView(pill, pillParams);
            topRow.setAlpha(0.65f);
        }
        metaBox.addView(routeRow);

        // Aksi kartu: edit jalur, ganti nama, hapus.
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = Theme.dp(this, 4);
        card.addView(actions, actionsParams);

        Button routeButton = new Button(this);
        routeButton.setText(Strings.t(this, "route_button"));
        routeButton.setTextSize(14);
        routeButton.setTextColor(theme.accentSoft);
        routeButton.setTypeface(Typeface.DEFAULT_BOLD);
        routeButton.setAllCaps(false);
        routeButton.setBackgroundColor(Color.TRANSPARENT);
        routeButton.setMinimumHeight(Theme.dp(this, 48));
        routeButton.setMinWidth(0);
        routeButton.setMinimumWidth(0);
        routeButton.setPadding(Theme.dp(this, 8), 0, Theme.dp(this, 8), 0);
        routeButton.setContentDescription(Strings.f(this, "route_cd", p.name));
        routeButton.setOnClickListener(v -> showRouteDialog(p));
        actions.addView(routeButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 48), 1f));

        Button pin = new Button(this);
        pin.setText("📌");
        pin.setAlpha(meta.pinned ? 1f : 0.38f);
        pin.setContentDescription(Strings.f(this, meta.pinned
                ? "unpin_profile_cd" : "pin_profile_cd", p.name));
        pin.setTextColor(theme.accentSoft);
        pin.setAllCaps(false);
        pin.setBackgroundColor(Color.TRANSPARENT);
        pin.setPadding(0, 0, 0, 0);
        pin.setMinWidth(0);
        pin.setMinimumWidth(0);
        pin.setOnClickListener(v -> {
            Profiles.setPinned(this, p.id, !meta.pinned);
            refreshList();
        });
        actions.addView(pin, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        boolean canMove = "manual".equals(Profiles.sortMode(this))
                && (searchInput == null
                    || searchInput.getText().toString().trim().isEmpty());
        if (canMove) {
            for (int delta : new int[]{-1, 1}) {
                Button move = new Button(this);
                move.setText(delta < 0 ? "↑" : "↓");
                move.setContentDescription(Strings.f(this, delta < 0
                        ? "move_up_cd" : "move_down_cd", p.name));
                move.setTextColor(theme.accentSoft);
                move.setAllCaps(false);
                move.setBackgroundColor(Color.TRANSPARENT);
                move.setPadding(0, 0, 0, 0);
                move.setMinWidth(0);
                move.setMinimumWidth(0);
                move.setOnClickListener(v -> {
                    if (Profiles.move(this, p.id, delta)) refreshList();
                });
                actions.addView(move, new LinearLayout.LayoutParams(
                        Theme.dp(this, 48), Theme.dp(this, 48)));
            }
        }

        Button rename = new Button(this);
        rename.setText("✎");
        rename.setContentDescription(Strings.f(this, "rename_profile_cd", p.name));
        rename.setTextColor(theme.accentSoft);
        rename.setAllCaps(false);
        rename.setBackgroundColor(Color.TRANSPARENT);
        rename.setPadding(0, 0, 0, 0);
        rename.setMinWidth(0);
        rename.setMinimumWidth(0);
        rename.setOnClickListener(v -> showRenameDialog(p));
        // Target sentuh tetap 48x48dp persis, tidak lebih lebar.
        actions.addView(rename, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        Button delete = new Button(this);
        delete.setText("✕");
        delete.setContentDescription(Strings.f(this, "delete_profile_cd", p.name));
        delete.setTextColor(theme.low);
        delete.setAllCaps(false);
        delete.setBackgroundColor(Color.TRANSPARENT);
        delete.setPadding(0, 0, 0, 0);
        delete.setMinWidth(0);
        delete.setMinimumWidth(0);
        delete.setOnClickListener(v -> confirmDelete(p));
        actions.addView(delete, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        return card;
    }

    /**
     * Kartu pengaturan hemat RAM ringkas: tiga mode sejajar
     * (Hemat/Seimbang/Tanpa tidur), chip preset menit tab dan
     * profil, catatan jujur soal draft/scroll + perlindungan tab
     * utama/login/unduhan. Pilihan persisten lewat
     * {@link MemorySaver} dan langsung disapu; memilih mode
     * menerapkan preset menitnya, memilih menit mengubah ambang
     * mode yang sedang aktif. Mode Tanpa tidur menonaktifkan chip
     * menit (menit terakhir dipertahankan).
     */
    private View memorySettingsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dp(this, 16), Theme.dp(this, 14),
                Theme.dp(this, 16), Theme.dp(this, 14));
        card.setBackground(theme.surface(16, this));
        LinearLayout.LayoutParams cp = matchWrap();
        cp.topMargin = Theme.dp(this, 18);
        card.setLayoutParams(cp);
        card.addView(monoLabel(Strings.t(this, "memory_label")));

        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams modesParams = matchWrap();
        modesParams.topMargin = Theme.dp(this, 10);
        card.addView(modes, modesParams);
        MemorySaver.Mode[] modeValues = {
                MemorySaver.Mode.SAVING, MemorySaver.Mode.BALANCED,
                MemorySaver.Mode.OFF};
        String[] modeKeys = {"memory_saving", "memory_balanced",
                "memory_off"};
        for (int i = 0; i < modeValues.length; i++) {
            MemorySaver.Mode mode = modeValues[i];
            Button button = memoryChip(Strings.t(this, modeKeys[i]));
            button.setContentDescription(Strings.f(this, "memory_mode_cd",
                    Strings.t(this, modeKeys[i])));
            button.setTag(mode);
            button.setOnClickListener(v -> {
                MemorySaver.Settings current = MemorySaver.load(this);
                MemorySaver.save(this,
                        MemorySaver.preset(mode, current));
                refreshMemorySettings();
                MemorySaver.sweepNow(this);
                refreshList();
            });
            memoryModeButtons.add(button);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    0, Theme.dp(this, 48), 1f);
            if (i > 0) bp.leftMargin = Theme.dp(this, 6);
            modes.addView(button, bp);
        }

        card.addView(memoryMinutesRow("memory_tab_after",
                MemorySaver.TAB_PRESETS, true));
        card.addView(memoryMinutesRow("memory_profile_after",
                MemorySaver.PROFILE_PRESETS, false));

        TextView note = text(Strings.t(this, "memory_note"), 13,
                theme.muted, false);
        note.setLineSpacing(0, 1.25f);
        note.setPadding(0, Theme.dp(this, 10), 0, 0);
        card.addView(note);
        refreshMemorySettings();
        return card;
    }

    /** Baris label + chip preset menit (tab atau profil). */
    private View memoryMinutesRow(String labelKey, int[] presets,
                                  boolean tabRow) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = matchWrap();
        rp.topMargin = Theme.dp(this, 8);
        row.setLayoutParams(rp);
        TextView label = text(Strings.t(this, labelKey), 13,
                theme.muted, false);
        row.addView(label, new LinearLayout.LayoutParams(
                Theme.dp(this, 92), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int minutes : presets) {
            Button chip = memoryChip(
                    Strings.f(this, "memory_minutes", minutes));
            chip.setContentDescription(Strings.f(this, tabRow
                    ? "memory_tab_minutes_cd"
                    : "memory_profile_minutes_cd", minutes));
            chip.setTag(minutes);
            chip.setOnClickListener(v -> {
                MemorySaver.Settings current = MemorySaver.load(this);
                if (!current.enabled()) return;
                MemorySaver.save(this, new MemorySaver.Settings(
                        current.mode,
                        tabRow ? minutes : current.tabMinutes,
                        tabRow ? current.profileMinutes : minutes));
                refreshMemorySettings();
                MemorySaver.sweepNow(this);
                refreshList();
            });
            (tabRow ? memoryTabMinuteButtons
                    : memoryProfileMinuteButtons).add(chip);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    0, Theme.dp(this, 44), 1f);
            bp.leftMargin = Theme.dp(this, 4);
            row.addView(chip, bp);
        }
        return row;
    }

    private Button memoryChip(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(Theme.dp(this, 4), 0, Theme.dp(this, 4), 0);
        return button;
    }

    /** Gaya terpilih/tidak untuk mode + chip menit, ikut tema. */
    private void refreshMemorySettings() {
        MemorySaver.Settings settings = MemorySaver.load(this);
        for (Button button : memoryModeButtons) {
            styleMemoryChip(button,
                    button.getTag() == settings.mode, true);
        }
        for (Button button : memoryTabMinuteButtons) {
            styleMemoryChip(button,
                    Integer.valueOf(settings.tabMinutes)
                            .equals(button.getTag()),
                    settings.enabled());
        }
        for (Button button : memoryProfileMinuteButtons) {
            styleMemoryChip(button,
                    Integer.valueOf(settings.profileMinutes)
                            .equals(button.getTag()),
                    settings.enabled());
        }
    }

    private void styleMemoryChip(Button button, boolean selected,
                                 boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.45f);
        button.setTypeface(selected ? Typeface.DEFAULT_BOLD
                : Typeface.DEFAULT);
        button.setTextColor(selected ? theme.accentInk : theme.text);
        button.setBackground(selected
                ? theme.filled(theme.accent, 10, this)
                : theme.surface(10, this));
    }

    private void openProfile(Profiles.Profile p, String popupUrl) {
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_PROFILE_ID, p.id);
        i.putExtra(WebActivity.EXTRA_PROFILE_NAME, p.name);
        i.putExtra(WebActivity.EXTRA_WEBVIEW_PROFILE, p.webViewProfileName());
        if (popupUrl != null) {
            i.putExtra(WebActivity.EXTRA_OPEN_POPUP_URL, popupUrl);
        }
        startActivity(i);
    }

    /**
     * Dialog edit rute proxy profil: kolom proxy+label+negara,
     * peringatan fail-closed + batasan process-wide Android, tombol
     * Test IP (popup ipapi.co). Test IP menyimpan dulu (tervalidasi)
     * supaya rute proxy terbaru yang benar-benar dites, lalu membuka
     * profilnya dengan popup tujuan.
     */
    private void showRouteDialog(Profiles.Profile p) {
        Profiles.Meta meta = Profiles.meta(this, p.id);

        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        form.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        scroll.addView(form);

        // --- Rute proxy ---
        form.addView(fieldLabel(Strings.t(this, "route_label")));
        EditText proxyInput = dialogInput(Proxy.maskForDisplay(meta.proxyUrl),
                Strings.t(this, "proxy_hint"));
        proxyInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        proxyInput.setTypeface(Typeface.MONOSPACE);
        form.addView(proxyInput);

        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout labelBox = new LinearLayout(this);
        labelBox.setOrientation(LinearLayout.VERTICAL);
        labelBox.addView(fieldLabel(Strings.t(this, "proxy_label_label")));
        EditText proxyLabelInput = dialogInput(meta.proxyLabel,
                Strings.t(this, "proxy_label_hint"));
        labelBox.addView(proxyLabelInput);
        labelRow.addView(labelBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout countryBox = new LinearLayout(this);
        countryBox.setOrientation(LinearLayout.VERTICAL);
        countryBox.setPadding(Theme.dp(this, 12), 0, 0, 0);
        countryBox.addView(fieldLabel(Strings.t(this, "proxy_country_label")));
        EditText proxyCountryInput = dialogInput(meta.proxyCountry,
                Strings.t(this, "proxy_country_hint"));
        countryBox.addView(proxyCountryInput);
        labelRow.addView(countryBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        form.addView(labelRow);

        TextView warning = text(Strings.t(this, "proxy_warning")
                        + (Proxy.supported() ? ""
                                : "\n\n" + Strings.t(this, "proxy_unsupported_note")),
                13, theme.warnText, false);
        warning.setLineSpacing(0, 1.3f);
        warning.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                Theme.dp(this, 14), Theme.dp(this, 12));
        GradientDrawable warnBg = theme.filled(theme.warnBg, 12, this);
        warnBg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.warnBorder);
        warning.setBackground(warnBg);
        LinearLayout.LayoutParams warnParams = matchWrap();
        warnParams.topMargin = Theme.dp(this, 14);
        form.addView(warning, warnParams);

        Button testIp = dialogButton(Strings.t(this, "test_ip_button"));
        LinearLayout.LayoutParams testParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        testParams.topMargin = Theme.dp(this, 10);
        form.addView(testIp, testParams);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.f(this, "route_dialog_title", p.name))
                .setView(scroll)
                .setPositiveButton(Strings.t(this, "save_button"), null)
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);

        // Validasi tidak menutup dialog: pengguna bisa langsung
        // memperbaiki input (pola dialog ganti nama v1.0).
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (saveRouteForm(p, proxyInput, proxyLabelInput, proxyCountryInput)) {
                dialog.dismiss();
                refreshList();
                Toast.makeText(this,
                        Strings.f(this, "route_saved_toast", p.name),
                        Toast.LENGTH_SHORT).show();
            }
        });
        testIp.setOnClickListener(v -> {
            if (saveRouteForm(p, proxyInput, proxyLabelInput, proxyCountryInput)) {
                dialog.dismiss();
                refreshList();
                openProfile(p, "https://ipapi.co/json/");
            }
        });
    }

    /**
     * Validasi + simpan form rute proxy. Mengembalikan false (dialog
     * tetap terbuka, toast alasan) bila proxy tidak valid. Bila rute
     * profil yang sedang terpasang berubah, rute baru langsung diterapkan
     * supaya WebView yang masih hidup tidak diam-diam memakai rute lama.
     */
    private boolean saveRouteForm(Profiles.Profile p, EditText proxyInput,
                                  EditText proxyLabelInput,
                                  EditText proxyCountryInput) {
        Profiles.Meta old = Profiles.meta(this, p.id);
        Profiles.Meta meta = new Profiles.Meta();

        Proxy.ParseResult parsed = Proxy.parse(proxyInput.getText().toString());
        if (parsed.errorKey != null) {
            Toast.makeText(this, Strings.t(this, parsed.errorKey),
                    Toast.LENGTH_LONG).show();
            return false;
        }
        meta.proxyUrl = parsed.empty ? "" : parsed.parsed.url();
        meta.proxyLabel = proxyLabelInput.getText().toString().trim();
        meta.proxyCountry = proxyCountryInput.getText().toString().trim();

        Profiles.saveMeta(this, p.id, meta);

        if (p.id.equals(Proxy.appliedProfileId())
                && !old.proxyUrl.equals(meta.proxyUrl)) {
            Proxy.applyForProfile(this, p.id, result -> {
                if (result != Proxy.Result.APPLIED) {
                    Toast.makeText(this,
                            Strings.f(this, "proxy_failed_message", p.name),
                            Toast.LENGTH_LONG).show();
                }
            });
        }
        return true;
    }

    private TextView fieldLabel(String label) {
        TextView view = text(label, 12, theme.fieldLabel, true);
        view.setTypeface(theme.labelTypeface());
        view.setLetterSpacing(0.12f);
        view.setPadding(0, Theme.dp(this, 14), 0, Theme.dp(this, 6));
        return view;
    }

    private EditText dialogInput(String value, String hint) {
        EditText input = new EditText(this);
        input.setText(value == null ? "" : value);
        if (hint != null) input.setHint(hint);
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(theme.text);
        input.setHintTextColor(theme.muted);
        GradientDrawable bg = theme.filled(theme.inputBg, 12, this);
        bg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.border);
        input.setBackground(bg);
        input.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        input.setMinimumHeight(Theme.dp(this, 48));
        return input;
    }

    private Button dialogButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(theme.accentSoft);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setBackground(theme.surface(12, this));
        button.setMinimumHeight(Theme.dp(this, 48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(Theme.dp(this, 14), 0, Theme.dp(this, 14), 0);
        return button;
    }

    private View noteBox(String label, String message) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Theme.dp(this, 16), Theme.dp(this, 14),
                Theme.dp(this, 16), Theme.dp(this, 14));
        box.setBackground(theme.surface(16, this));
        LinearLayout.LayoutParams bp = matchWrap();
        bp.topMargin = Theme.dp(this, 18);
        box.setLayoutParams(bp);
        box.addView(monoLabel(label));
        TextView body = text(message, 14, theme.muted, false);
        body.setPadding(0, Theme.dp(this, 6), 0, 0);
        body.setLineSpacing(0, 1.25f);
        box.addView(body);
        return box;
    }

    /**
     * Kartu promo Rustiverse Mail di layar utama: judul + badge NEW,
     * penjelasan mailbox persisten, chip Free/undangan/Plus, tombol
     * Open Mail ke MailActivity (sesi WebView khusus, bukan profil
     * Muse mana pun), dan catatan sesi terisolasi + undangan.
     */
    private View mailPromoCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dp(this, 16), Theme.dp(this, 16),
                Theme.dp(this, 16), Theme.dp(this, 16));
        card.setBackground(theme.card(true, 16, this));
        LinearLayout.LayoutParams cp = matchWrap();
        cp.topMargin = Theme.dp(this, 14);
        card.setLayoutParams(cp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(Strings.t(this, "mail_promo_title"),
                20, theme.text, true);
        titleRow.addView(title);
        TextView badge = text(Strings.t(this, "mail_new_badge"),
                10, theme.accentInk, true);
        badge.setTypeface(theme.labelTypeface());
        badge.setLetterSpacing(0.08f);
        badge.setPadding(Theme.dp(this, 8), Theme.dp(this, 3),
                Theme.dp(this, 8), Theme.dp(this, 3));
        badge.setBackground(theme.filled(theme.accent, 999, this));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.leftMargin = Theme.dp(this, 10);
        titleRow.addView(badge, badgeParams);
        card.addView(titleRow);

        TextView promoText = text(Strings.t(this, "mail_promo_text"),
                14, theme.muted, false);
        promoText.setLineSpacing(0, 1.3f);
        promoText.setPadding(0, Theme.dp(this, 8), 0, 0);
        card.addView(promoText);

        android.widget.HorizontalScrollView chipsScroll =
                new android.widget.HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, Theme.dp(this, 12), 0, Theme.dp(this, 2));
        chips.addView(mailChip(Strings.t(this, "mail_chip_free")));
        chips.addView(mailChip(Strings.t(this, "mail_chip_invite")));
        chips.addView(mailChip(Strings.t(this, "mail_chip_plus")));
        chipsScroll.addView(chips);
        card.addView(chipsScroll);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = Theme.dp(this, 12);
        card.addView(actions, actionsParams);
        Button open = primaryButton(Strings.t(this, "mail_open"));
        actions.addView(open, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f));
        open.setOnClickListener(v ->
                startActivity(new Intent(this, MailActivity.class)));
        TextView domain = text("mail.rustiverse.my.id", 13, theme.muted, false);
        domain.setPadding(Theme.dp(this, 12), 0, 0, 0);
        actions.addView(domain);

        TextView note = text(Strings.t(this, "mail_session_note"),
                12, theme.muted, false);
        note.setLineSpacing(0, 1.3f);
        note.setPadding(0, Theme.dp(this, 12), 0, 0);
        card.addView(note);
        return card;
    }

    private TextView mailChip(String label) {
        TextView chip = text(label, 13, theme.text, false);
        chip.setPadding(Theme.dp(this, 12), Theme.dp(this, 6),
                Theme.dp(this, 12), Theme.dp(this, 6));
        GradientDrawable bg = theme.surface(999, this);
        chip.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Theme.dp(this, 8);
        chip.setLayoutParams(params);
        return chip;
    }

    private View warningBox(String message) {
        TextView warn = text(Strings.t(this, "warning_prefix") + message,
                14, theme.warnText, false);
        warn.setLineSpacing(0, 1.25f);
        warn.setPadding(Theme.dp(this, 16), Theme.dp(this, 14),
                Theme.dp(this, 16), Theme.dp(this, 14));
        GradientDrawable bg = theme.filled(theme.warnBg, 16, this);
        bg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.warnBorder);
        warn.setBackground(bg);
        LinearLayout.LayoutParams wp = matchWrap();
        wp.topMargin = Theme.dp(this, 12);
        warn.setLayoutParams(wp);
        return warn;
    }

    /** Nama tier untuk ditampilkan (dwibahasa). */
    private String supporterTierName(int tier) {
        switch (tier) {
            case Supporter.TIER_SUPPORTER:
                return Strings.t(this, "supporter_tier_supporter");
            case Supporter.TIER_UNLIMITED:
                return Strings.t(this, "supporter_tier_unlimited");
            default:
                return Strings.t(this, "supporter_tier_free");
        }
    }

    /** Badge + link supporter di layar utama mengikuti tier tersimpan. */
    private void updateSupporterRow() {
        if (supporterBadge == null || supporterLink == null) return;
        int tier = Supporter.tier(this);
        if (tier > Supporter.TIER_FREE) {
            supporterBadge.setText(
                    supporterTierName(tier).toUpperCase(Locale.ROOT));
            supporterBadge.setContentDescription(Strings.f(this,
                    "supporter_badge_cd", supporterTierName(tier)));
            supporterBadge.setVisibility(View.VISIBLE);
            supporterLink.setText(Strings.t(this, "supporter_open_button_active"));
        } else {
            supporterBadge.setVisibility(View.GONE);
            supporterLink.setText(Strings.t(this, "supporter_open_button"));
        }
    }

    private void openExternalUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, Strings.t(this, "no_app_for_link"),
                    Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Pemberitahuan update kecil mengikuti tema: judul + penjelasan
     * versi terpasang, tombol unduh (membuka asset APK/halaman rilis
     * di browser sistem — tidak ada auto-install), dan tombol tutup
     * yang mengingat tag ini supaya tidak ditawarkan lagi.
     */
    private void showUpdateBanner(String tag, String downloadUrl,
                                  String installedVersion) {
        if (updateBannerContainer == null
                || updateBannerContainer.getChildCount() > 0) {
            return;
        }
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(Theme.dp(this, 16), Theme.dp(this, 14),
                Theme.dp(this, 16), Theme.dp(this, 14));
        GradientDrawable bg = theme.filled(theme.warnBg, 16, this);
        bg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.warnBorder);
        banner.setBackground(bg);
        LinearLayout.LayoutParams bannerParams = matchWrap();
        bannerParams.topMargin = Theme.dp(this, 16);
        updateBannerContainer.addView(banner, bannerParams);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(
                Strings.f(this, "update_available_title", tag),
                15, theme.warnText, true);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button dismiss = new Button(this);
        dismiss.setText("\u2715");
        dismiss.setTextSize(15);
        dismiss.setTextColor(theme.warnText);
        dismiss.setAllCaps(false);
        dismiss.setBackgroundColor(Color.TRANSPARENT);
        dismiss.setMinimumHeight(Theme.dp(this, 48));
        dismiss.setMinWidth(Theme.dp(this, 48));
        dismiss.setMinimumWidth(Theme.dp(this, 48));
        dismiss.setPadding(0, 0, 0, 0);
        dismiss.setContentDescription(
                Strings.t(this, "update_dismiss_cd"));
        dismiss.setOnClickListener(v -> {
            UpdateCheck.dismiss(this, tag);
            updateBannerContainer.removeAllViews();
        });
        titleRow.addView(dismiss);
        banner.addView(titleRow);

        TextView body = text(
                Strings.f(this, "update_available_body", installedVersion),
                14, theme.warnText, false);
        body.setLineSpacing(0, 1.25f);
        banner.addView(body);

        Button download = primaryButton(
                Strings.t(this, "update_download_button"));
        LinearLayout.LayoutParams downloadParams = matchWrap();
        downloadParams.height = Theme.dp(this, 52);
        downloadParams.topMargin = Theme.dp(this, 12);
        banner.addView(download, downloadParams);
        download.setOnClickListener(v -> openExternalUrl(downloadUrl));
    }

    // ------------------------------------------------------------------
    // Ekspor/impor profil + pengaturan (SAF, tanpa izin storage)
    // ------------------------------------------------------------------

    /**
     * Bangun JSON ekspor dulu; bila ada kredensial proxy yang dibuang,
     * beri tahu dan minta konfirmasi sebelum pemilih file dibuka.
     */
    /**
     * Dialog pilihan ekspor: default "Profil saja" (JSON polos tanpa
     * sesi, perilaku lama). Mode pindah terenkripsi meminta passphrase
     * + konfirmasi; checkbox sesi default mati. Passphrase hanya hidup
     * di EditText dialog dan dibersihkan saat dialog tutup.
     */
    private void startExport() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        form.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        scroll.addView(form);
        form.addView(text(Strings.t(this, "backup_export_dialog_sub"),
                14, theme.muted, false));

        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.VERTICAL);
        RadioButton plain = new RadioButton(this);
        plain.setText(Strings.t(this, "backup_export_plain"));
        plain.setTextColor(theme.text);
        plain.setChecked(true);
        RadioButton move = new RadioButton(this);
        move.setText(Strings.t(this, "backup_export_move"));
        move.setTextColor(theme.text);
        modes.addView(plain);
        modes.addView(move);
        form.addView(modes);

        LinearLayout moveFields = new LinearLayout(this);
        moveFields.setOrientation(LinearLayout.VERTICAL);
        moveFields.setVisibility(View.GONE);
        CheckBox includeSessions = new CheckBox(this);
        includeSessions.setText(Strings.t(this, "backup_include_sessions"));
        includeSessions.setTextColor(theme.text);
        includeSessions.setChecked(false);
        moveFields.addView(includeSessions);
        moveFields.addView(text(
                Strings.t(this, "backup_include_sessions_hint"),
                13, theme.muted, false));
        moveFields.addView(text(
                Strings.t(this, "backup_passphrase_label"),
                13, theme.muted, true));
        EditText passphrase = new EditText(this);
        passphrase.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passphrase.setTextColor(theme.text);
        moveFields.addView(passphrase, matchWrap());
        moveFields.addView(text(
                Strings.t(this, "backup_passphrase_confirm_label"),
                13, theme.muted, true));
        EditText confirm = new EditText(this);
        confirm.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        confirm.setTextColor(theme.text);
        moveFields.addView(confirm, matchWrap());
        TextView danger = text(
                Strings.t(this, "backup_export_danger"),
                13, theme.warnText, true);
        danger.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 10));
        GradientDrawable dangerBg = theme.filled(theme.warnBg, 12, this);
        dangerBg.setStroke(Math.max(1, Theme.dp(this, 1)),
                theme.warnBorder);
        danger.setBackground(dangerBg);
        LinearLayout.LayoutParams dangerParams = matchWrap();
        dangerParams.topMargin = Theme.dp(this, 10);
        moveFields.addView(danger, dangerParams);
        form.addView(moveFields);
        modes.setOnCheckedChangeListener((group, checkedId) ->
                moveFields.setVisibility(checkedId == move.getId()
                        ? View.VISIBLE : View.GONE));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "backup_export_dialog_title"))
                .setView(scroll)
                .setPositiveButton(Strings.t(this, "backup_export_button"),
                        null)
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.setOnDismissListener(d -> {
            passphrase.setText("");
            confirm.setText("");
        });
        dialog.show();
        theme.styleDialog(dialog, this);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (!move.isChecked()) {
                        dialog.dismiss();
                        startPlainExport();
                        return;
                    }
                    String pass = passphrase.getText().toString();
                    if (pass.codePointCount(0, pass.length()) < 12) {
                        Toast.makeText(this, Strings.t(this,
                                "backup_passphrase_too_short"),
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (!pass.equals(confirm.getText().toString())) {
                        Toast.makeText(this, Strings.t(this,
                                "backup_passphrase_mismatch"),
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    boolean sessions = includeSessions.isChecked();
                    dialog.dismiss();
                    startEncryptedExport(sessions, pass);
                });
    }

    private void startEncryptedExport(boolean includeSessions,
                                      String passphrase) {
        // PBKDF2 600k + baca cookie: thread latar, passphrase tidak
        // disimpan ke field/log.
        new Thread(() -> {
            Backup.ExportResult result = null;
            try {
                result = EncryptedBackup.buildEncryptedExport(
                        this, includeSessions, passphrase);
            } catch (Exception ignored) {
                result = null;
            }
            Backup.ExportResult done = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done == null) {
                    Toast.makeText(this, Strings.t(this,
                            "backup_export_failed"),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                pendingExportJson = done.json;
                pendingExportFileName = "rustiverse-move.rvsx";
                pendingExportMime = "application/octet-stream";
                pendingExportDoneMessage = Strings.f(this,
                        "backup_export_encrypted_done",
                        done.profileCount, done.profilesWithSessions,
                        done.profilesWithoutSessions);
                confirmRedactedThenPick(done.proxyRedacted);
            });
        }, "rustiverse-encrypted-export").start();
    }

    private void confirmRedactedThenPick(int proxyRedacted) {
        if (proxyRedacted > 0) {
            theme.styleDialog(new AlertDialog.Builder(this)
                    .setTitle(Strings.t(this,
                            "backup_export_redacted_title"))
                    .setMessage(Strings.f(this,
                            "backup_export_redacted_message",
                            proxyRedacted))
                    .setPositiveButton(Strings.t(this,
                            "backup_export_continue"),
                            (d, w) -> launchExportPicker())
                    .setNegativeButton(Strings.t(this, "cancel"),
                            (d, w) -> {
                                pendingExportJson = null;
                                pendingExportDoneMessage = null;
                            })
                    .show(), this);
            return;
        }
        launchExportPicker();
    }

    private void startPlainExport() {
        Backup.ExportResult result = Backup.buildExport(this);
        pendingExportJson = result.json;
        pendingExportFileName = "rustiverse-backup.json";
        pendingExportMime = "application/json";
        pendingExportDoneMessage = null;
        if (result.proxyRedacted > 0) {
            theme.styleDialog(new AlertDialog.Builder(this)
                    .setTitle(Strings.t(this,
                            "backup_export_redacted_title"))
                    .setMessage(Strings.f(this,
                            "backup_export_redacted_message",
                            result.proxyRedacted))
                    .setPositiveButton(Strings.t(this,
                            "backup_export_continue"),
                            (d, w) -> launchExportPicker())
                    .setNegativeButton(Strings.t(this, "cancel"),
                            (d, w) -> pendingExportJson = null)
                    .show(), this);
            return;
        }
        launchExportPicker();
    }

    private void launchExportPicker() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(pendingExportMime);
        intent.putExtra(Intent.EXTRA_TITLE, pendingExportFileName);
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        } catch (Exception e) {
            pendingExportJson = null;
            Toast.makeText(this, Strings.t(this, "backup_export_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startImport() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // Sebagian pengelola file memberi label octet-stream ke .json;
        // validasi ketat Backup.parseImport yang jadi penjaga isinya.
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json", "text/plain",
                "application/octet-stream"});
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, Strings.t(this, "backup_import_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Uri uri = data == null ? null : data.getData();
        if (requestCode == REQUEST_EXPORT) {
            String json = pendingExportJson;
            pendingExportJson = null;
            String doneMessage = pendingExportDoneMessage;
            pendingExportDoneMessage = null;
            if (resultCode != RESULT_OK || uri == null) return;
            if (json == null) {
                Toast.makeText(this,
                        Strings.t(this, "backup_export_failed"),
                        Toast.LENGTH_LONG).show();
                return;
            }
            writeExport(uri, json, doneMessage);
        } else if (requestCode == REQUEST_IMPORT) {
            if (resultCode != RESULT_OK || uri == null) return;
            readImport(uri);
        }
    }

    private void writeExport(Uri uri, String json,
                             String doneMessage) {
        new Thread(() -> {
            boolean ok = false;
            try (OutputStream out =
                         getContentResolver().openOutputStream(uri, "wt")) {
                if (out != null) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                    ok = true;
                }
            } catch (Exception ignored) {
            }
            boolean success = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, success && doneMessage != null
                                ? doneMessage
                                : Strings.t(this, success
                                        ? "backup_export_done"
                                        : "backup_export_failed"),
                        Toast.LENGTH_LONG).show();
            });
        }, "rustiverse-export").start();
    }

    /**
     * Baca (dibatasi ukuran) + parse + terapkan di thread latar;
     * ringkasan hasil ditampilkan di UI thread. Tema/bahasa dari file
     * yang valid diterapkan Backup.applyImport; activity dibuat ulang
     * setelah dialog ringkasan ditutup supaya keduanya langsung
     * kelihatan.
     */
    private void readImport(Uri uri) {
        new Thread(() -> {
            Backup.Summary summary = null;
            try {
                String json;
                try (InputStream in =
                             getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IllegalStateException("no stream");
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    byte[] chunk = new byte[8192];
                    int read;
                    while ((read = in.read(chunk)) != -1) {
                        buffer.write(chunk, 0, read);
                        if (buffer.size() > 16 * 1024 * 1024) {
                            throw new IllegalArgumentException("too large");
                        }
                    }
                    json = buffer.toString(StandardCharsets.UTF_8.name());
                }
                if (EncryptedBackup.isEncryptedExport(json)) {
                    String envelope = json;
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            showEncryptedImportDialog(envelope);
                        }
                    });
                    return;
                }
                if (json.getBytes(StandardCharsets.UTF_8).length
                        > Backup.MAX_FILE_BYTES) {
                    throw new IllegalArgumentException("too large");
                }
                summary = Backup.applyImport(this, Backup.parseImport(json));
            } catch (Exception ignored) {
                summary = null; // file tidak valid/gagal dibaca
            }
            Backup.Summary result = summary;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result == null) {
                    Toast.makeText(this,
                            Strings.t(this, "backup_import_failed"),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                refreshList();
                showImportSummary(result);
            });
        }, "rustiverse-import").start();
    }

    /**
     * Impor .rvsx: passphrase -> dekripsi di thread latar -> preview
     * nama/peran/pin/sesi -> konfirmasi -> applyImport (profil tetap
     * masuk walau sesi gagal dipasang). Passphrase salah menampilkan
     * pesan generik; plaintext hanya hidup selama dialog ini.
     */
    private void showEncryptedImportDialog(String envelope) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        form.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        form.addView(text(Strings.t(this, "backup_passphrase_label"),
                13, theme.muted, true));
        EditText passphrase = new EditText(this);
        passphrase.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passphrase.setTextColor(theme.text);
        form.addView(passphrase, matchWrap());
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this,
                        "backup_import_encrypted_title"))
                .setView(form)
                .setPositiveButton(Strings.t(this,
                        "backup_import_decrypt_button"), null)
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.setOnDismissListener(d -> passphrase.setText(""));
        dialog.show();
        theme.styleDialog(dialog, this);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String pass = passphrase.getText().toString();
                    dialog.dismiss();
                    decryptEncryptedImport(envelope, pass);
                });
    }

    private void decryptEncryptedImport(String envelope, String pass) {
        new Thread(() -> {
            Backup.ParsedImport parsed = null;
            String errorKey = "backup_encrypted_invalid";
            try {
                String plaintext = EncryptedBackup.decryptToPlaintext(
                        envelope, pass);
                parsed = Backup.parseImport(plaintext);
            } catch (EncryptedBackupException e) {
                if ("encrypted_export_auth_failed".equals(e.code)) {
                    errorKey = "backup_encrypted_auth_failed";
                } else if ("encrypted_export_unsupported".equals(e.code)) {
                    errorKey = "backup_encrypted_unsupported";
                } else if ("passphrase_too_short".equals(e.code)) {
                    errorKey = "backup_passphrase_too_short";
                }
            } catch (Exception ignored) {
                parsed = null;
            }
            Backup.ParsedImport done = parsed;
            String key = errorKey;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done == null) {
                    Toast.makeText(this, Strings.t(this, key),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                showEncryptedImportPreview(done);
            });
        }, "rustiverse-encrypted-import").start();
    }

    private void showEncryptedImportPreview(Backup.ParsedImport parsed) {
        StringBuilder body = new StringBuilder(Strings.f(this,
                "backup_import_preview_title", parsed.entries.size()));
        for (Backup.Entry entry : parsed.entries) {
            body.append("\n\n\u2022 ").append(entry.name);
            if (entry.pinned) body.append(" \uD83D\uDCCC");
            if (entry.role != null && !entry.role.isEmpty()) {
                body.append(" \u00B7 ").append(entry.role);
            }
            body.append(" \u00B7 ").append(Strings.t(this,
                    entry.sessionCookies.isEmpty()
                            ? "backup_import_preview_no_session"
                            : "backup_import_preview_session"));
        }
        ScrollView scroll = new ScrollView(this);
        TextView message = text(body.toString(), 14, theme.text, false);
        int pad = Theme.dp(this, 20);
        message.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        scroll.addView(message);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this,
                        "backup_import_encrypted_title"))
                .setView(scroll)
                .setPositiveButton(Strings.t(this,
                        "backup_import_button"), (d, w) -> {
                    new Thread(() -> {
                        Backup.Summary summary = null;
                        try {
                            summary = Backup.applyImport(this, parsed);
                        } catch (Exception ignored) {
                            summary = null;
                        }
                        Backup.Summary result = summary;
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (result == null) {
                                Toast.makeText(this, Strings.t(this,
                                        "backup_import_failed"),
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            refreshList();
                            showImportSummary(result);
                        });
                    }, "rustiverse-encrypted-apply").start();
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);
    }

    private void showImportSummary(Backup.Summary summary) {
        List<String> lines = new ArrayList<>();
        if (summary.added > 0) {
            lines.add(Strings.f(this, "backup_import_added", summary.added));
        } else {
            lines.add(Strings.t(this, "backup_import_nothing"));
        }
        if (summary.renamed > 0) {
            lines.add(Strings.f(this, "backup_import_renamed",
                    summary.renamed,
                    String.join(", ", summary.renamedNames)));
        }
        if (summary.skippedLimit > 0) {
            lines.add(Strings.f(this, "backup_import_skipped_limit",
                    summary.skippedLimit));
        }
        if (summary.skippedInvalid > 0) {
            lines.add(Strings.f(this, "backup_import_skipped_invalid",
                    summary.skippedInvalid));
        }
        if (summary.proxyRedacted > 0) {
            lines.add(Strings.f(this, "backup_import_proxy_redacted",
                    summary.proxyRedacted));
        }
        if (summary.proxyDropped > 0) {
            lines.add(Strings.f(this, "backup_import_proxy_dropped",
                    summary.proxyDropped));
        }
        if (summary.sessionsRestored > 0 || summary.sessionsFailed > 0) {
            lines.add(Strings.f(this,
                    "backup_import_sessions_restored",
                    summary.sessionsRestored, summary.sessionsFailed));
        }
        if (summary.settingsApplied) {
            lines.add(Strings.t(this, "backup_import_settings_applied"));
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "backup_import_summary_title"))
                .setMessage(String.join("\n\n", lines))
                .setPositiveButton(Strings.t(this, "close"), null)
                .create();
        // Tema/bahasa mungkin berubah dari file impor; terapkan
        // tampilan barunya begitu ringkasan ditutup (tombol/Back).
        dialog.setOnDismissListener(d -> {
            if (!isFinishing() && !isDestroyed()
                    && (!Strings.lang(this).equals(lang)
                            || !Theme.savedId(this).equals(themeId))) {
                recreate();
            }
        });
        dialog.show();
        theme.styleDialog(dialog, this);
    }


    /**
     * Dialog supporter: penjelasan tier (Free 3 / Supporter 8 /
     * Unlimited, fitur lain terbuka semua), tombol donasi Saweria,
     * langkah klaim lewat Telegram @btwpay_id, dan kolom tukar kode
     * yang diverifikasi offline. Link donasi/Telegram dibuka di
     * browser sistem di luar profil Muse.
     * Wording jujur: tanpa akun/server, tidak ada jaminan update
     * selamanya, versi yang dimiliki tidak dimatikan dari jauh.
     *
     * {@code fromLimit} true bila dibuka karena mentok batas saat
     * menambah profil; setelah redeem sukses dialog tutup dan dialog
     * tambah profil langsung dibuka supaya pengguna bisa lanjut.
     */
    private void showSupporterDialog(boolean fromLimit) {
        int currentTier = Supporter.tier(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        form.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        scroll.addView(form);

        TextView intro = text(fromLimit
                        ? Strings.f(this, "supporter_limit_intro",
                                Supporter.limit(this))
                        : Strings.t(this, "supporter_intro"),
                14, theme.muted, false);
        intro.setLineSpacing(0, 1.3f);
        form.addView(intro);

        TextView current = text(Strings.f(this, "supporter_current_tier",
                supporterTierName(currentTier)), 14, theme.text, true);
        current.setPadding(0, Theme.dp(this, 10), 0, Theme.dp(this, 2));
        form.addView(current);

        // Status ter-redeem untuk tier berbayar: tier + serial kode
        // (bukan kode penuh — kode memang tidak pernah disimpan).
        if (currentTier > Supporter.TIER_FREE) {
            LinearLayout status = new LinearLayout(this);
            status.setOrientation(LinearLayout.VERTICAL);
            status.setPadding(Theme.dp(this, 14), Theme.dp(this, 10),
                    Theme.dp(this, 14), Theme.dp(this, 10));
            status.setBackground(theme.card(true, 12, this));
            LinearLayout.LayoutParams statusParams = matchWrap();
            statusParams.topMargin = Theme.dp(this, 8);
            form.addView(status, statusParams);
            status.addView(text(Strings.f(this,
                            "supporter_status_redeemed",
                            supporterTierName(currentTier)),
                    14, theme.text, true));
            String serial = Supporter.serial(this);
            if (!serial.isEmpty()) {
                status.addView(text(Strings.f(this,
                                "supporter_status_serial", serial),
                        13, theme.muted, false));
            }
            if (currentTier == Supporter.TIER_UNLIMITED) {
                TextView thanks = text(Strings.t(this,
                                "supporter_unlimited_thanks"),
                        13, theme.muted, false);
                thanks.setLineSpacing(0, 1.3f);
                thanks.setPadding(0, Theme.dp(this, 6), 0, 0);
                status.addView(thanks);
            }
        }

        int[] tiers = {Supporter.TIER_FREE, Supporter.TIER_SUPPORTER,
                Supporter.TIER_UNLIMITED};
        String[] descKeys = {"supporter_tier_free_desc",
                "supporter_tier_supporter_desc",
                "supporter_tier_unlimited_desc"};
        for (int i = 0; i < tiers.length; i++) {
            boolean isCurrent = tiers[i] == currentTier;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Theme.dp(this, 14), Theme.dp(this, 10),
                    Theme.dp(this, 14), Theme.dp(this, 10));
            row.setBackground(isCurrent
                    ? theme.card(true, 12, this) : theme.surface(12, this));
            LinearLayout.LayoutParams rowParams = matchWrap();
            rowParams.topMargin = Theme.dp(this, 8);
            form.addView(row, rowParams);

            LinearLayout labels = new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(supporterTierName(tiers[i]),
                    15, theme.text, true));
            labels.addView(text(Strings.t(this, descKeys[i]),
                    13, theme.muted, false));
            row.addView(labels, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (isCurrent) {
                TextView marker = text(
                        Strings.t(this, "supporter_current_marker"),
                        12, theme.accentSoft, true);
                row.addView(marker);
            }
        }

        TextView allFeatures = text(Strings.t(this, "supporter_all_features"),
                13, theme.muted, false);
        allFeatures.setLineSpacing(0, 1.3f);
        allFeatures.setPadding(0, Theme.dp(this, 14), 0, 0);
        form.addView(allFeatures);

        TextView honest = text(Strings.t(this, "supporter_honest"),
                13, theme.muted, false);
        honest.setLineSpacing(0, 1.3f);
        honest.setPadding(0, Theme.dp(this, 8), 0, 0);
        form.addView(honest);

        form.addView(fieldLabel(Strings.t(this, "supporter_donate_label")));
        LinearLayout donateRow = new LinearLayout(this);
        donateRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saweria = dialogButton(Strings.t(this, "supporter_donate_saweria"));
        saweria.setOnClickListener(
                v -> openExternalUrl(Supporter.DONATE_SAWERIA_URL));
        donateRow.addView(saweria, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        form.addView(donateRow);

        boolean unlimited = currentTier == Supporter.TIER_UNLIMITED;
        TextView donateCaption = text(
                Strings.t(this, unlimited
                        ? "supporter_unlimited_donate_caption"
                        : "supporter_donate_caption"),
                13, theme.muted, false);
        donateCaption.setLineSpacing(0, 1.3f);
        donateCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        form.addView(donateCaption);

        // Klaim kode lewat Telegram + form kode hanya untuk yang masih
        // bisa naik tier. Unlimited = tier tertinggi: keduanya
        // disembunyikan, status ter-redeem di atas yang ditampilkan.
        EditText codeInput = null;
        TextView error = null;
        Button redeem = null;
        if (!unlimited) {
            Button telegram = dialogButton(
                    Strings.t(this, "supporter_telegram_button"));
            telegram.setOnClickListener(
                    v -> openExternalUrl(Supporter.TELEGRAM_URL));
            LinearLayout.LayoutParams telegramParams = matchWrap();
            telegramParams.topMargin = Theme.dp(this, 8);
            form.addView(telegram, telegramParams);

            TextView telegramCaption = text(
                    Strings.t(this, "supporter_telegram_caption"),
                    13, theme.muted, false);
            telegramCaption.setLineSpacing(0, 1.3f);
            telegramCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
            form.addView(telegramCaption);

            if (currentTier == Supporter.TIER_SUPPORTER) {
                TextView upgrade = text(Strings.t(this,
                                "supporter_upgrade_unlimited"),
                        13, theme.muted, false);
                upgrade.setLineSpacing(0, 1.3f);
                upgrade.setPadding(0, Theme.dp(this, 12), 0, 0);
                form.addView(upgrade);
            }

            form.addView(fieldLabel(Strings.t(this, "supporter_code_label")));
            codeInput = dialogInput("",
                    Strings.t(this, "supporter_code_hint"));
            codeInput.setSingleLine(false);
            codeInput.setMinLines(2);
            codeInput.setGravity(Gravity.TOP | Gravity.START);
            codeInput.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            codeInput.setTypeface(Typeface.MONOSPACE);
            form.addView(codeInput);

            error = text("", 13, theme.low, false);
            error.setLineSpacing(0, 1.3f);
            error.setPadding(0, Theme.dp(this, 8), 0, 0);
            error.setVisibility(View.GONE);
            form.addView(error);

            redeem = primaryButton(
                    Strings.t(this, "supporter_redeem_button"));
            LinearLayout.LayoutParams redeemParams = matchWrap();
            redeemParams.height = Theme.dp(this, 52);
            redeemParams.topMargin = Theme.dp(this, 12);
            form.addView(redeem, redeemParams);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "supporter_title"))
                .setView(scroll)
                .setNegativeButton(Strings.t(this, "close"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);

        if (redeem != null) {
            EditText codeField = codeInput;
            TextView errorView = error;
            redeem.setOnClickListener(v -> {
                String code = codeField.getText().toString().trim();
                if (code.isEmpty()) {
                    errorView.setText(
                            Strings.t(this, "supporter_code_empty"));
                    errorView.setVisibility(View.VISIBLE);
                    return;
                }
                int tier = Supporter.redeem(this, code);
                if (tier == 0) {
                    errorView.setText(
                            Strings.t(this, "supporter_code_invalid"));
                    errorView.setVisibility(View.VISIBLE);
                    return;
                }
                if (tier == currentTier) {
                    // Kode valid tapi tier-nya tidak lebih tinggi
                    // (mis. kode Supporter saat sudah Supporter).
                    errorView.setText(
                            Strings.t(this, "supporter_code_same_tier"));
                    errorView.setVisibility(View.VISIBLE);
                    return;
                }
                dialog.dismiss();
                refreshList();
                Toast.makeText(this, Strings.t(this,
                                tier == Supporter.TIER_UNLIMITED
                                        ? "supporter_redeemed_unlimited"
                                        : "supporter_redeemed_supporter"),
                        Toast.LENGTH_LONG).show();
                // Lanjut tambah profil bila memang datang dari mentok
                // batas dan sekarang sudah ada ruang (grandfather di
                // atas batas baru tetap tidak bisa menambah sampai di
                // bawah batas).
                if (fromLimit && Supporter.canAddProfile(
                        this, Profiles.load(this).size())) {
                    showAddDialog();
                }
            });
        }
    }

    private void showAddDialog() {
        // Batas tier hanya untuk menambah profil baru; profil lama di
        // atas batas tetap bisa dibuka/dipakai (grandfather).
        if (!Supporter.canAddProfile(this, Profiles.load(this).size())) {
            showSupporterDialog(true);
            return;
        }
        EditText input = dialogInput("", Strings.t(this, "profile_name_hint"));

        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "add_profile_title"))
                .setMessage(Strings.t(this, "add_profile_message"))
                .setView(input)
                .setPositiveButton(Strings.t(this, "create_profile"), (d, w) -> {
                    String name = RustCore.normalizeName(input.getText().toString());
                    if (name == null) {
                        Toast.makeText(this,
                                Strings.t(this, "name_invalid"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String key = RustCore.duplicateKey(name);
                    for (Profiles.Profile existing : Profiles.load(this)) {
                        if (key != null && key.equals(RustCore.duplicateKey(existing.name))) {
                            Toast.makeText(this,
                                    Strings.f(this, "name_exists", existing.name),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    // Cek ulang batas tepat sebelum membuat (jumlah bisa
                    // saja berubah selagi dialog terbuka).
                    if (!Supporter.canAddProfile(
                            this, Profiles.load(this).size())) {
                        showSupporterDialog(true);
                        return;
                    }
                    Profiles.add(this, name);
                    refreshList();
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void showRenameDialog(Profiles.Profile p) {
        Profiles.Meta meta = Profiles.meta(this, p.id);
        EditText input = dialogInput(p.name, null);
        input.setSelection(input.getText().length());
        EditText roleInput = dialogInput(meta.role,
                Strings.t(this, "profile_role_hint"));
        EditText taskInput = dialogInput(meta.taskNote,
                Strings.t(this, "profile_task_hint"));
        CheckBox pinnedInput = new CheckBox(this);
        pinnedInput.setText(Strings.t(this, "unpin_profile"));
        pinnedInput.setChecked(meta.pinned);
        pinnedInput.setTextColor(theme.text);
        pinnedInput.setMinimumHeight(Theme.dp(this, 48));
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.addView(input);
        form.addView(roleInput);
        form.addView(taskInput);
        form.addView(pinnedInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "rename_profile_title"))
                .setMessage(Strings.t(this, "rename_profile_message"))
                .setView(form)
                .setPositiveButton(Strings.t(this, "save_name"), null)
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);
        // Validasi tidak menutup dialog: pengguna bisa langsung memperbaiki
        // nama yang kosong/duplikat tanpa membuka ulang.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = RustCore.normalizeName(input.getText().toString());
            if (name == null) {
                Toast.makeText(this,
                        Strings.t(this, "name_invalid"),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            String key = RustCore.duplicateKey(name);
            for (Profiles.Profile existing : Profiles.load(this)) {
                if (!existing.id.equals(p.id) && key != null
                        && key.equals(RustCore.duplicateKey(existing.name))) {
                    Toast.makeText(this,
                            Strings.f(this, "name_exists", existing.name),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Profiles.Meta updated = Profiles.meta(this, p.id);
            updated.role = Profiles.sanitizeText(
                    roleInput.getText().toString(), 40);
            updated.taskNote = Profiles.sanitizeText(
                    taskInput.getText().toString(), 120);
            updated.pinned = pinnedInput.isChecked();
            Profiles.saveMeta(this, p.id, updated);
            if (Profiles.rename(this, p.id, name)) {
                dialog.dismiss();
                refreshList();
                Toast.makeText(this,
                        Strings.f(this, "renamed_toast", name),
                        Toast.LENGTH_SHORT).show();
            }
        });
        input.requestFocus();
    }

    private void confirmDelete(Profiles.Profile p) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.f(this, "delete_profile_title", p.name))
                .setMessage(Strings.t(this, "delete_profile_message"))
                .setPositiveButton(Strings.t(this, "delete_profile_button"),
                        (d, w) -> deleteProfile(p))
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);
        // Tombol destruktif berwarna peringatan tema; fokus awal tetap
        // Batal supaya ketukan tidak sengaja tidak menghapus profil.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(theme.low);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private void deleteProfile(Profiles.Profile p) {
        // Hancurkan WebView keep-alive profil ini dulu supaya data profilnya
        // benar-benar bisa dihapus (tidak sedang dipakai).
        WebViewPool.destroy(p.id);
        String resultMessage;
        if (multiProfileSupported()) {
            boolean deleted;
            try {
                deleted = ProfileStore.getInstance().deleteProfile(p.webViewProfileName());
            } catch (Exception e) {
                deleted = false;
            }
            resultMessage = Strings.f(this, deleted
                    ? "deleted_toast" : "deleted_session_failed", p.name);
        } else {
            resultMessage = Strings.f(this, "deleted_no_multiprofile", p.name);
        }
        Profiles.remove(this, p.id);
        // Bila rute proxy profil yang dihapus sedang terpasang, bersihkan
        // supaya profil lain tidak diam-diam ikut rute yatim itu.
        if (p.id.equals(Proxy.appliedProfileId())
                && Proxy.appliedRule() != null) {
            Proxy.applyForProfile(this, p.id, result -> { });
        }
        refreshList();
        Toast.makeText(this, resultMessage, Toast.LENGTH_LONG).show();
    }

    private Button primaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(17);
        button.setTextColor(theme.accentInk);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setBackground(theme.filled(theme.accent, 16, this));
        return button;
    }

    private TextView monoLabel(String label) {
        TextView view = text(label, 12, theme.accentSoft, true);
        view.setTypeface(theme.labelTypeface());
        view.setLetterSpacing(0.12f);
        return view;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
