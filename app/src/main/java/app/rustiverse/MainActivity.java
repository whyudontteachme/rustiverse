package app.rustiverse;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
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
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Layar daftar profil akun Muse. Tiap profil membuka muse.ai resmi di
 * WebView dengan profil WebView terpisah. Aplikasi TIDAK punya form
 * password dan TIDAK menyimpan password; logika profil ditangani core
 * Rust (RustCore).
 *
 * empat tema (pine default + warm-paper/midnight-violet/mono-ink),
 * kuota manual per profil (persen sisa, reset mingguan, kuota ekstra),
 * pencarian + urut sisa kuota + "Use best account", rute proxy per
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
    private Button bestButton;
    private TextView supporterBadge;
    private Button supporterLink;
    private boolean sortByQuota = true;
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
        sortByQuota = getSharedPreferences("rustiverse_settings", MODE_PRIVATE)
                .getBoolean("sort_by_quota", true);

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

        // Pencarian profil/label + urutan.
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

        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        LinearLayout.LayoutParams sortRowParams = matchWrap();
        sortRowParams.topMargin = Theme.dp(this, 8);
        body.addView(sortRow, sortRowParams);
        sortButton = new Button(this);
        sortButton.setTextSize(13);
        sortButton.setTypeface(Typeface.DEFAULT_BOLD);
        sortButton.setAllCaps(false);
        sortButton.setTextColor(theme.accentSoft);
        sortButton.setBackground(theme.surface(999, this));
        sortButton.setMinimumHeight(Theme.dp(this, 48));
        sortButton.setMinWidth(0);
        sortButton.setMinimumWidth(0);
        sortButton.setPadding(Theme.dp(this, 14), 0, Theme.dp(this, 14), 0);
        sortButton.setContentDescription(Strings.t(this, "sort_cd"));
        sortButton.setOnClickListener(v -> {
            sortByQuota = !sortByQuota;
            getSharedPreferences("rustiverse_settings", MODE_PRIVATE)
                    .edit().putBoolean("sort_by_quota", sortByQuota).apply();
            refreshList();
        });
        sortRow.addView(sortButton);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        // "Use best account": profil sisa kuota terbanyak.
        bestButton = primaryButton("");
        LinearLayout.LayoutParams bestParams = matchWrap();
        bestParams.height = Theme.dp(this, 56);
        bestParams.topMargin = Theme.dp(this, 14);
        body.addView(bestButton, bestParams);
        bestButton.setOnClickListener(v -> {
            Profiles.Profile best = Profiles.bestByQuota(this);
            if (best != null) openProfile(best, null);
        });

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

        TextView skillsCaption = text(
                Strings.t(this, "skills_caption") + "\n"
                        + Strings.t(this, "community_caption"),
                13, theme.muted, false);
        skillsCaption.setGravity(Gravity.CENTER);
        skillsCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        body.addView(skillsCaption);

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

        TextView footer = text(
                Strings.t(this, RustCore.isNativeLoaded()
                        ? "footer_rust_active" : "footer_rust_fallback"),
                12, theme.muted, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, Theme.dp(this, 18), 0, 0);
        body.addView(footer);

        setContentView(scroll);
        refreshList();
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
        refreshList();
        schedulePreload();
    }

    @Override
    protected void onPause() {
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
        TextView version = text("v1.0", 12, theme.badgeInk, true);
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

    private void refreshList() {
        if (listContainer == null) return;
        listContainer.removeAllViews();
        List<Profiles.Profile> profiles = Profiles.load(this);
        countLabel.setText(Strings.f(this, "profile_count", profiles.size()));
        if (sortButton != null) {
            sortButton.setText(Strings.t(this, sortByQuota ? "sort_quota" : "sort_name"));
        }
        updateBestButton();
        updateSupporterRow();

        if (profiles.isEmpty()) {
            listContainer.addView(emptyState());
            return;
        }

        String query = searchInput == null ? ""
                : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Profiles.Profile> visible = new ArrayList<>();
        for (Profiles.Profile p : profiles) {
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

        // Urut sisa kuota terbanyak dulu; yang belum diisi di bawah,
        // lalu nama. Mode nama: alfabetis saja.
        visible.sort((a, b) -> {
            if (sortByQuota) {
                Integer qa = Profiles.meta(this, a.id).quotaPercent;
                Integer qb = Profiles.meta(this, b.id).quotaPercent;
                if (qa == null && qb != null) return 1;
                if (qa != null && qb == null) return -1;
                if (qa != null && !qa.equals(qb)) return Integer.compare(qb, qa);
            }
            return a.name.compareToIgnoreCase(b.name);
        });

        String lastUsedId = Profiles.lastUsedProfileId(this);
        for (Profiles.Profile p : visible) {
            listContainer.addView(profileCard(p, p.id.equals(lastUsedId)));
        }
    }

    private boolean matchesQuery(Profiles.Profile p, String query) {
        if (p.name.toLowerCase(Locale.ROOT).contains(query)) return true;
        Profiles.Meta meta = Profiles.meta(this, p.id);
        return meta.routeLabel(this).toLowerCase(Locale.ROOT).contains(query)
                || meta.proxyLabel.toLowerCase(Locale.ROOT).contains(query)
                || meta.proxyCountry.toLowerCase(Locale.ROOT).contains(query);
    }

    private void updateBestButton() {
        if (bestButton == null) return;
        Profiles.Profile best = Profiles.bestByQuota(this);
        if (best == null) {
            bestButton.setVisibility(View.GONE);
            return;
        }
        bestButton.setVisibility(View.VISIBLE);
        bestButton.setText(Strings.f(this, "use_best", best.name,
                Profiles.meta(this, best.id).quotaPercent));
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
     * Kartu profil: avatar + nama + persen sisa,
     * label jalur (No VPN / label proxy), bar kuota aksen tema (rendah
     * &lt;20% warna peringatan tema + tag LOW). Detail reset/ekstra/
     * diperbarui hanya untuk profil terakhir dipakai; tanpa kuota tampil
     * rapi dengan label jalur + "Quota not set".
     */
    private View profileCard(Profiles.Profile p, boolean lastUsed) {
        Profiles.Meta meta = Profiles.meta(this, p.id);
        boolean low = meta.quotaPercent != null && meta.quotaPercent < 20;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dp(this, 12), Theme.dp(this, 10),
                Theme.dp(this, 12), Theme.dp(this, 6));
        card.setBackground(theme.card(lastUsed, 18, this));
        LinearLayout.LayoutParams cp = matchWrap();
        cp.topMargin = Theme.dp(this, 8);
        card.setLayoutParams(cp);
        card.setContentDescription(Strings.f(this, "profile_cd", p.name));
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
        TextView sub = text(Strings.t(this, multiProfileSupported()
                        ? "session_separate" : "session_mixed"),
                12, theme.muted, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(sub);

        if (meta.quotaPercent != null) {
            TextView pct = text(meta.quotaPercent + "%", 16,
                    low ? theme.low : theme.text, true);
            pct.setPadding(0, 0, Theme.dp(this, 8), 0);
            topRow.addView(pct);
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

        // Meta: label jalur + tag LOW / kuota belum diisi.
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
        if (low) {
            TextView lowTag = text(Strings.t(this, "low_tag"), 11, theme.low, true);
            routeRow.addView(lowTag);
        } else if (meta.quotaPercent == null) {
            TextView notSet = text(Strings.t(this, "quota_not_set"),
                    12, theme.muted, false);
            routeRow.addView(notSet);
        }
        metaBox.addView(routeRow);

        if (meta.quotaPercent != null) {
            metaBox.addView(quotaBar(meta.quotaPercent, low));
            if (lastUsed) {
                String detail = quotaDetail(meta);
                if (!detail.isEmpty()) {
                    TextView detailView = text(detail, 12, theme.muted, false);
                    detailView.setLineSpacing(0, 1.3f);
                    detailView.setPadding(0, Theme.dp(this, 6), 0, 0);
                    metaBox.addView(detailView);
                }
            }
        }

        // Aksi kartu: edit kuota & jalur, ganti nama, hapus.
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = matchWrap();
        actionsParams.topMargin = Theme.dp(this, 4);
        card.addView(actions, actionsParams);

        Button quota = new Button(this);
        quota.setText(Strings.t(this, "quota_route_button"));
        quota.setTextSize(14);
        quota.setTextColor(theme.accentSoft);
        quota.setTypeface(Typeface.DEFAULT_BOLD);
        quota.setAllCaps(false);
        quota.setBackgroundColor(Color.TRANSPARENT);
        quota.setMinimumHeight(Theme.dp(this, 48));
        quota.setMinWidth(0);
        quota.setMinimumWidth(0);
        quota.setPadding(Theme.dp(this, 8), 0, Theme.dp(this, 8), 0);
        quota.setContentDescription(Strings.f(this, "quota_route_cd", p.name));
        quota.setOnClickListener(v -> showQuotaDialog(p));
        actions.addView(quota, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 48), 1f));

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

    /** Bar sisa kuota: trek + isian aksen tema (rendah = warna low). */
    private View quotaBar(int percent, boolean low) {
        FrameLayout track = new FrameLayout(this);
        track.setBackground(theme.filled(theme.barTrack, 999, this));
        LinearLayout.LayoutParams tp = matchWrap();
        tp.height = Theme.dp(this, 6);
        tp.topMargin = Theme.dp(this, 6);
        track.setLayoutParams(tp);
        View fill = new View(this);
        fill.setBackground(theme.filled(low ? theme.low : theme.bar, 999, this));
        track.addView(fill, new FrameLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT));
        // Lebar isian proporsional setelah trek terukur.
        track.post(() -> {
            int width = track.getWidth();
            if (width <= 0) return;
            int fillWidth = Math.max(percent > 0 ? Theme.dp(this, 6) : 0,
                    Math.round(width * percent / 100f));
            fill.setLayoutParams(new FrameLayout.LayoutParams(
                    fillWidth, ViewGroup.LayoutParams.MATCH_PARENT));
        });
        return track;
    }

    /** Baris detail reset/ekstra/diperbarui (profil terakhir dipakai). */
    private String quotaDetail(Profiles.Meta meta) {
        StringBuilder out = new StringBuilder();
        if (meta.resetDate != null && !meta.resetDate.isEmpty()) {
            out.append(Strings.f(this, "detail_reset",
                    formatResetDate(meta.resetDate)));
        }
        StringBuilder second = new StringBuilder();
        if (meta.extraPercent != null) {
            second.append(Strings.f(this, "detail_extra", meta.extraPercent));
        }
        if (meta.updatedAt > 0) {
            if (second.length() > 0) second.append(" · ");
            second.append(Strings.f(this, "detail_updated",
                    relativeUpdated(meta.updatedAt)));
        }
        if (second.length() > 0) {
            if (out.length() > 0) out.append("\n");
            out.append(second);
        }
        return out.toString();
    }

    private String relativeUpdated(long updatedAt) {
        long diffMs = Math.max(0, System.currentTimeMillis() - updatedAt);
        long minutes = diffMs / 60000L;
        if (minutes < 1) return Strings.t(this, "updated_just_now");
        if (minutes < 60) return Strings.f(this, "updated_minutes", (int) minutes);
        long hours = minutes / 60;
        if (hours < 24) return Strings.f(this, "updated_hours", (int) hours);
        return Strings.f(this, "updated_days", (int) (hours / 24));
    }

    /** "2026-12-26" -> "26 Dec 2026" / "26 Des 2026" sesuai bahasa UI. */
    private String formatResetDate(String isoDate) {
        try {
            java.util.Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                    .parse(isoDate);
            Locale locale = Strings.isId()
                    ? new Locale("id", "ID") : Locale.US;
            return new SimpleDateFormat("d MMM yyyy", locale).format(date);
        } catch (Exception e) {
            return isoDate;
        }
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
     * Dialog edit kuota & rute: slider +
     * input persen, tanggal reset, kuota ekstra, tombol Check quota
     * (popup muse.ai/subscriptions profil itu), kolom proxy+label+negara,
     * peringatan fail-closed + batasan process-wide Android, tombol
     * Test IP (popup ipapi.co). Check quota/Test IP menyimpan dulu
     * (tervalidasi) supaya rute proxy terbaru yang benar-benar dites,
     * lalu membuka profilnya dengan popup tujuan.
     */
    private void showQuotaDialog(Profiles.Profile p) {
        Profiles.Meta meta = Profiles.meta(this, p.id);

        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        form.setPadding(pad, Theme.dp(this, 8), pad, Theme.dp(this, 8));
        scroll.addView(form);

        TextView sub = text(Strings.t(this, "quota_dialog_sub"),
                13, theme.muted, false);
        sub.setLineSpacing(0, 1.25f);
        form.addView(sub);

        // --- Sisa kuota: checkbox diisi + slider + input persen ---
        form.addView(fieldLabel(Strings.t(this, "remaining_quota_label")));
        CheckBox quotaSet = new CheckBox(this);
        quotaSet.setText(Strings.t(this, "quota_set_checkbox"));
        quotaSet.setTextColor(theme.text);
        quotaSet.setChecked(meta.quotaPercent != null);
        quotaSet.setButtonTintList(
                android.content.res.ColorStateList.valueOf(theme.accent));
        quotaSet.setMinimumHeight(Theme.dp(this, 48));
        form.addView(quotaSet);

        LinearLayout sliderRow = new LinearLayout(this);
        sliderRow.setOrientation(LinearLayout.HORIZONTAL);
        sliderRow.setGravity(Gravity.CENTER_VERTICAL);
        SeekBar seek = new SeekBar(this);
        seek.setMax(100);
        seek.setProgressTintList(
                android.content.res.ColorStateList.valueOf(theme.bar));
        seek.setThumbTintList(
                android.content.res.ColorStateList.valueOf(theme.accent));
        seek.setProgress(meta.quotaPercent != null ? meta.quotaPercent : 100);
        sliderRow.addView(seek, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText percentInput = dialogInput(
                meta.quotaPercent != null ? String.valueOf(meta.quotaPercent) : "100",
                null);
        percentInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        percentInput.setGravity(Gravity.CENTER);
        sliderRow.addView(percentInput, new LinearLayout.LayoutParams(
                Theme.dp(this, 72), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView percentSign = text("%", 16, theme.text, true);
        percentSign.setPadding(Theme.dp(this, 4), 0, 0, 0);
        sliderRow.addView(percentSign);
        form.addView(sliderRow);

        // Slider <-> input persen saling menyinkronkan.
        boolean[] syncing = {false};
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (syncing[0]) return;
                syncing[0] = true;
                percentInput.setText(String.valueOf(progress));
                syncing[0] = false;
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        percentInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (syncing[0]) return;
                try {
                    int value = Integer.parseInt(s.toString().trim());
                    syncing[0] = true;
                    seek.setProgress(Math.max(0, Math.min(100, value)));
                    syncing[0] = false;
                } catch (NumberFormatException ignored) {
                }
            }
        });
        Runnable syncQuotaEnabled = () -> {
            boolean enabled = quotaSet.isChecked();
            seek.setEnabled(enabled);
            percentInput.setEnabled(enabled);
        };
        quotaSet.setOnCheckedChangeListener((v, checked) -> syncQuotaEnabled.run());
        syncQuotaEnabled.run();

        // --- Reset mingguan + kuota ekstra ---
        form.addView(fieldLabel(Strings.t(this, "weekly_reset_label")));
        LinearLayout resetRow = new LinearLayout(this);
        resetRow.setOrientation(LinearLayout.HORIZONTAL);
        resetRow.setGravity(Gravity.CENTER_VERTICAL);
        String[] resetDate = {meta.resetDate == null ? "" : meta.resetDate};
        Button resetButton = dialogButton(resetDate[0].isEmpty()
                ? Strings.t(this, "reset_not_set") : formatResetDate(resetDate[0]));
        resetButton.setOnClickListener(v -> {
            Calendar cal = Calendar.getInstance();
            if (!resetDate[0].isEmpty()) {
                try {
                    java.util.Date parsed = new SimpleDateFormat(
                            "yyyy-MM-dd", Locale.ROOT).parse(resetDate[0]);
                    cal.setTime(parsed);
                } catch (Exception ignored) {
                }
            }
            new DatePickerDialog(this, (view, year, month, day) -> {
                resetDate[0] = String.format(Locale.ROOT,
                        "%04d-%02d-%02d", year, month + 1, day);
                resetButton.setText(formatResetDate(resetDate[0]));
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)).show();
        });
        resetRow.addView(resetButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button resetClear = dialogButton(Strings.t(this, "clear_button"));
        resetClear.setOnClickListener(v -> {
            resetDate[0] = "";
            resetButton.setText(Strings.t(this, "reset_not_set"));
        });
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearParams.leftMargin = Theme.dp(this, 8);
        resetRow.addView(resetClear, clearParams);
        form.addView(resetRow);

        form.addView(fieldLabel(Strings.t(this, "extra_label")));
        EditText extraInput = dialogInput(
                meta.extraPercent != null ? String.valueOf(meta.extraPercent) : "",
                Strings.t(this, "extra_hint"));
        extraInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        form.addView(extraInput);

        LinearLayout checkRow = new LinearLayout(this);
        checkRow.setOrientation(LinearLayout.HORIZONTAL);
        checkRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams checkParams = matchWrap();
        checkParams.topMargin = Theme.dp(this, 10);
        form.addView(checkRow, checkParams);
        Button checkQuota = dialogButton(Strings.t(this, "check_quota_button"));
        checkRow.addView(checkQuota);
        if (meta.updatedAt > 0) {
            TextView updated = text(Strings.f(this, "detail_updated",
                    relativeUpdated(meta.updatedAt)), 12, theme.muted, false);
            updated.setPadding(Theme.dp(this, 10), 0, 0, 0);
            checkRow.addView(updated);
        }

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
                .setTitle(Strings.f(this, "quota_dialog_title", p.name))
                .setView(scroll)
                .setPositiveButton(Strings.t(this, "save_button"), null)
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);

        // Validasi tidak menutup dialog: pengguna bisa langsung
        // memperbaiki input (pola dialog ganti nama v1.0).
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (saveQuotaForm(p, quotaSet, percentInput, resetDate[0],
                    extraInput, proxyInput, proxyLabelInput, proxyCountryInput)) {
                dialog.dismiss();
                refreshList();
                Toast.makeText(this,
                        Strings.f(this, "quota_saved_toast", p.name),
                        Toast.LENGTH_SHORT).show();
            }
        });
        checkQuota.setOnClickListener(v -> {
            if (saveQuotaForm(p, quotaSet, percentInput, resetDate[0],
                    extraInput, proxyInput, proxyLabelInput, proxyCountryInput)) {
                dialog.dismiss();
                refreshList();
                openProfile(p, "https://muse.ai/subscriptions");
            }
        });
        testIp.setOnClickListener(v -> {
            if (saveQuotaForm(p, quotaSet, percentInput, resetDate[0],
                    extraInput, proxyInput, proxyLabelInput, proxyCountryInput)) {
                dialog.dismiss();
                refreshList();
                openProfile(p, "https://ipapi.co/json/");
            }
        });
    }

    /**
     * Validasi + simpan form kuota/rute. Mengembalikan false (dialog
     * tetap terbuka, toast alasan) bila ada input tidak valid. Bila rute
     * profil yang sedang terpasang berubah, rute baru langsung diterapkan
     * supaya WebView yang masih hidup tidak diam-diam memakai rute lama.
     */
    private boolean saveQuotaForm(Profiles.Profile p, CheckBox quotaSet,
                                  EditText percentInput, String resetDate,
                                  EditText extraInput, EditText proxyInput,
                                  EditText proxyLabelInput,
                                  EditText proxyCountryInput) {
        Profiles.Meta old = Profiles.meta(this, p.id);
        Profiles.Meta meta = new Profiles.Meta();

        if (quotaSet.isChecked()) {
            Integer percent = parsePercent(percentInput.getText().toString());
            if (percent == null) {
                Toast.makeText(this, Strings.t(this, "quota_invalid"),
                        Toast.LENGTH_LONG).show();
                return false;
            }
            meta.quotaPercent = percent;
        }
        meta.resetDate = resetDate == null ? "" : resetDate;
        String extraText = extraInput.getText().toString().trim();
        if (!extraText.isEmpty()) {
            Integer extra = parsePercent(extraText);
            if (extra == null) {
                Toast.makeText(this, Strings.t(this, "extra_invalid"),
                        Toast.LENGTH_LONG).show();
                return false;
            }
            meta.extraPercent = extra;
        }

        Proxy.ParseResult parsed = Proxy.parse(proxyInput.getText().toString());
        if (parsed.errorKey != null) {
            Toast.makeText(this, Strings.t(this, parsed.errorKey),
                    Toast.LENGTH_LONG).show();
            return false;
        }
        meta.proxyUrl = parsed.empty ? "" : parsed.parsed.url();
        meta.proxyLabel = proxyLabelInput.getText().toString().trim();
        meta.proxyCountry = proxyCountryInput.getText().toString().trim();

        // updatedAt hanya bergerak bila kuotanya yang diubah pengguna.
        boolean quotaChanged = !java.util.Objects.equals(
                        old.quotaPercent, meta.quotaPercent)
                || !java.util.Objects.equals(old.extraPercent, meta.extraPercent)
                || !old.resetDate.equals(meta.resetDate);
        meta.updatedAt = quotaChanged
                ? System.currentTimeMillis() : old.updatedAt;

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

    private Integer parsePercent(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            return value >= 0 && value <= 100 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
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

        TextView donateCaption = text(
                Strings.t(this, "supporter_donate_caption"),
                13, theme.muted, false);
        donateCaption.setLineSpacing(0, 1.3f);
        donateCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        form.addView(donateCaption);

        Button telegram = dialogButton(
                Strings.t(this, "supporter_telegram_button"));
        telegram.setOnClickListener(v -> openExternalUrl(Supporter.TELEGRAM_URL));
        LinearLayout.LayoutParams telegramParams = matchWrap();
        telegramParams.topMargin = Theme.dp(this, 8);
        form.addView(telegram, telegramParams);

        TextView telegramCaption = text(
                Strings.t(this, "supporter_telegram_caption"),
                13, theme.muted, false);
        telegramCaption.setLineSpacing(0, 1.3f);
        telegramCaption.setPadding(0, Theme.dp(this, 8), 0, 0);
        form.addView(telegramCaption);

        form.addView(fieldLabel(Strings.t(this, "supporter_code_label")));
        EditText codeInput = dialogInput("",
                Strings.t(this, "supporter_code_hint"));
        codeInput.setSingleLine(false);
        codeInput.setMinLines(2);
        codeInput.setGravity(Gravity.TOP | Gravity.START);
        codeInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        codeInput.setTypeface(Typeface.MONOSPACE);
        form.addView(codeInput);

        TextView error = text("", 13, theme.low, false);
        error.setLineSpacing(0, 1.3f);
        error.setPadding(0, Theme.dp(this, 8), 0, 0);
        error.setVisibility(View.GONE);
        form.addView(error);

        Button redeem = primaryButton(Strings.t(this, "supporter_redeem_button"));
        LinearLayout.LayoutParams redeemParams = matchWrap();
        redeemParams.height = Theme.dp(this, 52);
        redeemParams.topMargin = Theme.dp(this, 12);
        form.addView(redeem, redeemParams);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "supporter_title"))
                .setView(scroll)
                .setNegativeButton(Strings.t(this, "close"), null)
                .create();
        dialog.show();
        theme.styleDialog(dialog, this);

        redeem.setOnClickListener(v -> {
            String code = codeInput.getText().toString().trim();
            if (code.isEmpty()) {
                error.setText(Strings.t(this, "supporter_code_empty"));
                error.setVisibility(View.VISIBLE);
                return;
            }
            int tier = Supporter.redeem(this, code);
            if (tier == 0) {
                error.setText(Strings.t(this, "supporter_code_invalid"));
                error.setVisibility(View.VISIBLE);
                return;
            }
            dialog.dismiss();
            refreshList();
            Toast.makeText(this, Strings.t(this,
                            tier == Supporter.TIER_UNLIMITED
                                    ? "supporter_redeemed_unlimited"
                                    : "supporter_redeemed_supporter"),
                    Toast.LENGTH_LONG).show();
            // Lanjut tambah profil bila memang datang dari mentok batas
            // dan sekarang sudah ada ruang (grandfather di atas batas
            // baru tetap tidak bisa menambah sampai di bawah batas).
            if (fromLimit && Supporter.canAddProfile(
                    this, Profiles.load(this).size())) {
                showAddDialog();
            }
        });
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
        EditText input = dialogInput(p.name, null);
        input.setSelection(input.getText().length());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "rename_profile_title"))
                .setMessage(Strings.t(this, "rename_profile_message"))
                .setView(input)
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
