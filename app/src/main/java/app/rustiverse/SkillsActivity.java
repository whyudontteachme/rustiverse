package app.rustiverse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Layar Katalog Skill.
 *
 * Katalog diambil dari API statis di GitHub Pages
 * (https://whyudontteachme.github.io/rustiverse/api/skills.json) memakai
 * HttpURLConnection di background thread — tanpa dependency baru — lalu
 * disimpan sebagai cache file lokal supaya tetap bisa dibuka offline.
 * Memperbarui daftar skill cukup memperbarui JSON itu, bukan aplikasinya.
 *
 * "Install" TIDAK memasang apa pun secara diam-diam ke akun Muse (itu memang
 * tidak bisa dilakukan dari luar akun). Alurnya: pilih profil tujuan,
 * perintah install (EN/ID sesuai bahasa UI) disalin ke clipboard, profil tujuan
 * dibuka, dan pengguna menempel + mengirim perintah itu ke Muse di akun
 * tersebut. Muse akun itulah yang membaca SKILL.md, meninjau keamanannya,
 * dan memasangnya sebagai custom skill di akunnya sendiri. Catatan
 * "installed" lokal per profil hanya mencatat perintah pernah disalin untuk
 * profil itu, bukan bukti skill benar-benar terpasang.
 */
public class SkillsActivity extends Activity {

    static final String CATALOG_URL =
            "https://whyudontteachme.github.io/rustiverse/api/skills.json";

    private static final String CACHE_FILE = "skills_cache.json";
    private static final int PAGE_SIZE = 60;
    private static final int MAX_CATALOG_BYTES = 32 * 1024 * 1024;
    private static final String PREFS = "rustiverse_skills";
    private static final String KEY_INSTALLED = "installed_json";

    /** Satu skill dari katalog. */
    static final class Skill {
        final String id;
        final String name;
        final String description;
        final String category;
        final String license;
        final String sourceUrl;
        final String skillUrl;
        final boolean verified;
        final boolean curated;
        final String reviewedLevel;
        final List<String> riskLabels;
        final boolean licenseClear;
        final String sourceOwner;
        final boolean descriptionBroken;
        final int variantsCount;
        final boolean isVariant;

        Skill(String id, String name, String description, String category,
              String license, String sourceUrl, String skillUrl, boolean verified,
              boolean curated, String reviewedLevel, List<String> riskLabels,
              boolean licenseClear, String sourceOwner, boolean descriptionBroken,
              int variantsCount, boolean isVariant) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.category = category;
            this.license = license;
            this.sourceUrl = sourceUrl;
            this.skillUrl = skillUrl;
            this.verified = verified;
            this.curated = curated;
            this.reviewedLevel = reviewedLevel;
            this.riskLabels = riskLabels;
            this.licenseClear = licenseClear;
            this.sourceOwner = sourceOwner;
            this.descriptionBroken = descriptionBroken;
            this.variantsCount = variantsCount;
            this.isVariant = isVariant;
        }
    }

    /** Hasil parse katalog: daftar skill + kategori (nama -> jumlah). */
    private static final class Catalog {
        final List<Skill> skills = new ArrayList<>();
        final LinkedHashMap<String, Integer> categories = new LinkedHashMap<>();
        String generatedAt = "";
        int declaredCount = -1;
    }

    private Theme theme;
    private String lang;
    private String themeId;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private EditText searchInput;
    private EditText askTopicInput;
    private Button askProfileButton;
    private Button askButton;
    private String askProfileId = null;   // profil tujuan "Cari skill via Muse"
    private Button categoryButton;
    private Button tabPicksButton;
    private Button tabFullButton;
    private TextView fullWarning;
    private Button clearLicenseButton;
    private Button hideRiskButton;
    private boolean fullCatalogTab = false; // default Pilihan Rustiverse
    // Pencarian dari tab Pilihan ikut mencakup katalog penuh (Pilihan
    // duluan, kartu berlabel sumber) supaya skill Komunitas tidak
    // terlihat "tidak ada" hanya karena tab awal menyaringnya keluar.
    private boolean searchingFromPicks = false;
    private boolean clearLicenseOnly = false;
    private String hideRisk = null;
    private Button refreshButton;
    private TextView statusLabel;
    private ListView listView;
    private LinearLayout stateBox;      // loading / error / kosong
    private TextView stateText;
    private ProgressBar stateProgress;
    private Button stateRetry;
    private Button moreButton;
    private LinearLayout stateFooter;
    private LinearLayout moreFooter;
    private SkillAdapter adapter;

    private Catalog catalog;                       // null = belum ada data
    private final List<Skill> filtered = new ArrayList<>();
    private String selectedCategory = null;        // null = semua
    private int visibleCount = PAGE_SIZE;
    private boolean loading = false;
    private boolean showingCache = false;
    private String loadError = null;

    /** profileId -> set skillId yang perintah install-nya pernah disalin. */
    private Map<String, Set<String>> installedByProfile = new HashMap<>();
    /** profileId -> nama profil (cache supaya bind baris tidak parse prefs terus). */
    private Map<String, String> profileNames = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lang = Strings.lang(this);
        theme = Theme.of(this);
        themeId = theme.id;
        theme.applyWindow(this);
        refreshInstalledCache();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.addView(header());

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        // Kontrol jadi header ListView (di bawah) supaya seluruh halaman
        // scroll sebagai satu kesatuan. Dulu kontrol tetap di root dan
        // daftar skill cuma kebagian celah kecil di bawahnya, sehingga
        // terasa tidak bisa scroll dan kartu tertutup tombol Show More.
        controls.setPadding(0, Theme.dp(this, 16), 0, Theme.dp(this, 4));

        TextView intro = text(Strings.t(this, "skills_intro"), 14, theme.muted, false);
        intro.setLineSpacing(0, 1.25f);
        controls.addView(intro);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabsParams = matchWrap();
        tabsParams.topMargin = Theme.dp(this, 14);
        controls.addView(tabs, tabsParams);
        tabPicksButton = secondaryButton(Strings.t(this, "tab_picks"));
        tabPicksButton.setOnClickListener(v -> setTab(false));
        tabs.addView(tabPicksButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f));
        tabFullButton = secondaryButton(Strings.t(this, "tab_full"));
        tabFullButton.setOnClickListener(v -> setTab(true));
        LinearLayout.LayoutParams fullParams = new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f);
        fullParams.leftMargin = Theme.dp(this, 10);
        tabs.addView(tabFullButton, fullParams);

        fullWarning = text("", 13, theme.text, false);
        fullWarning.setLineSpacing(0, 1.3f);
        fullWarning.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                Theme.dp(this, 14), Theme.dp(this, 12));
        GradientDrawable warnBg = theme.surface(14, this);
        warnBg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.low);
        fullWarning.setBackground(warnBg);
        LinearLayout.LayoutParams warnParams = matchWrap();
        warnParams.topMargin = Theme.dp(this, 10);
        fullWarning.setLayoutParams(warnParams);
        fullWarning.setVisibility(View.GONE);
        controls.addView(fullWarning);

        controls.addView(askPanel());

        searchInput = new EditText(this);
        searchInput.setHint(Strings.t(this, "search_skills_hint"));
        searchInput.setSingleLine(true);
        searchInput.setTextSize(16);
        searchInput.setTextColor(theme.text);
        searchInput.setHintTextColor(theme.muted);
        searchInput.setBackground(theme.surface(14, this));
        searchInput.setPadding(Theme.dp(this, 16), Theme.dp(this, 12),
                Theme.dp(this, 16), Theme.dp(this, 12));
        searchInput.setMinimumHeight(Theme.dp(this, 52));
        LinearLayout.LayoutParams searchParams = matchWrap();
        searchParams.topMargin = Theme.dp(this, 14);
        controls.addView(searchInput, searchParams);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                visibleCount = PAGE_SIZE;
                applyFilter();
            }
        });

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.topMargin = Theme.dp(this, 10);
        controls.addView(row, rowParams);

        categoryButton = secondaryButton(Strings.f(this, "category_button",
                Strings.t(this, "category_all")));
        categoryButton.setOnClickListener(v -> showCategoryDialog());
        row.addView(categoryButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 48), 1f));

        refreshButton = secondaryButton(Strings.t(this, "reload"));
        refreshButton.setOnClickListener(v -> loadCatalog());
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 48));
        refreshParams.leftMargin = Theme.dp(this, 10);
        row.addView(refreshButton, refreshParams);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams filterParams = matchWrap();
        filterParams.topMargin = Theme.dp(this, 10);
        controls.addView(filterRow, filterParams);
        clearLicenseButton = secondaryButton("");
        clearLicenseButton.setOnClickListener(v -> {
            clearLicenseOnly = !clearLicenseOnly;
            visibleCount = PAGE_SIZE;
            refreshFilterButtons();
            applyFilter();
        });
        filterRow.addView(clearLicenseButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 48), 1f));
        hideRiskButton = secondaryButton("");
        hideRiskButton.setOnClickListener(v -> showHideRiskDialog());
        LinearLayout.LayoutParams hideParams = new LinearLayout.LayoutParams(
                0, Theme.dp(this, 48), 1f);
        hideParams.leftMargin = Theme.dp(this, 10);
        filterRow.addView(hideRiskButton, hideParams);
        refreshFilterButtons();
        refreshTabs();

        statusLabel = monoLabel(Strings.t(this, "loading_catalog"));
        statusLabel.setTextColor(theme.muted);
        statusLabel.setPadding(0, Theme.dp(this, 12), 0, Theme.dp(this, 2));
        controls.addView(statusLabel);

        // Satu ListView untuk seluruh halaman: kontrol = header,
        // keadaan kosong/loading dan Show More = footer. Semuanya
        // scroll bersama sampai kartu terakhir.
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(Theme.dp(this, 12));
        listView.setPadding(pad, Theme.dp(this, 10), pad, Theme.dp(this, 16));
        listView.setClipToPadding(false);
        listView.setBackgroundColor(theme.bg);
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        stateBox = new LinearLayout(this);
        stateBox.setOrientation(LinearLayout.VERTICAL);
        stateBox.setGravity(Gravity.CENTER_HORIZONTAL);
        stateBox.setPadding(0, Theme.dp(this, 32), 0, Theme.dp(this, 32));
        stateProgress = new ProgressBar(this);
        stateBox.addView(stateProgress);
        stateText = text("", 15, theme.muted, false);
        stateText.setGravity(Gravity.CENTER);
        stateText.setLineSpacing(0, 1.3f);
        stateText.setPadding(0, Theme.dp(this, 16), 0, 0);
        stateBox.addView(stateText);
        stateRetry = secondaryButton(Strings.t(this, "retry"));
        stateRetry.setOnClickListener(v -> loadCatalog());
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 48));
        retryParams.topMargin = Theme.dp(this, 16);
        stateBox.addView(stateRetry, retryParams);
        stateFooter = new LinearLayout(this);
        stateFooter.setOrientation(LinearLayout.VERTICAL);
        stateFooter.addView(stateBox, matchWrap());

        moreButton = secondaryButton(Strings.t(this, "show_more"));
        moreButton.setOnClickListener(v -> {
            visibleCount += PAGE_SIZE;
            refreshListUi();
        });
        moreFooter = new LinearLayout(this);
        moreFooter.setOrientation(LinearLayout.VERTICAL);
        moreFooter.setPadding(0, Theme.dp(this, 4), 0, Theme.dp(this, 16));
        moreFooter.addView(moreButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(this, 52)));

        listView.addHeaderView(controls, null, false);
        listView.addFooterView(stateFooter, null, false);
        listView.addFooterView(moreFooter, null, false);
        adapter = new SkillAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            int index = position - listView.getHeaderViewsCount();
            if (index >= 0 && index < filtered.size()) {
                showSkillDetail(filtered.get(index));
            }
        });

        setContentView(root);
        refreshListUi();
        loadCatalog();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Bahasa/tema diganti di layar utama saat activity ini di latar.
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
            return;
        }
        // Catatan installed bisa berubah setelah kembali dari profil tujuan.
        refreshInstalledCache();
        refreshAskProfile();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    /**
     * Panel "Cari skill via Muse": pengguna menyebut topik, prompt yang
     * disalin menyuruh Muse di profil tujuan menyaring katalog API dan
     * merekomendasikan 5 skill terbaik. Tidak ada yang dipasang sebelum
     * pengguna memilih sendiri dari rekomendasi itu.
     */

    private void setTab(boolean full) {
        fullCatalogTab = full;
        visibleCount = PAGE_SIZE;
        refreshTabs();
        applyFilter();
    }

    private void refreshTabs() {
        if (tabPicksButton == null) return;
        tabPicksButton.setBackground(fullCatalogTab
                ? theme.surface(14, this) : theme.filled(theme.accent, 14, this));
        tabPicksButton.setTextColor(fullCatalogTab ? theme.accentSoft : theme.accentInk);
        tabFullButton.setBackground(fullCatalogTab
                ? theme.filled(theme.accent, 14, this) : theme.surface(14, this));
        tabFullButton.setTextColor(fullCatalogTab ? theme.accentInk : theme.accentSoft);
        // Peringatan katalog penuh tetap tampil selama pencarian dari
        // Pilihan ikut menampilkan hasil katalog penuh.
        boolean showWarning = fullCatalogTab || searchingFromPicks;
        fullWarning.setVisibility(showWarning ? View.VISIBLE : View.GONE);
        if (showWarning) {
            int count = catalog == null ? 4333 : catalog.skills.size();
            String warning = Strings.f(this, "full_catalog_warning",
                    formatCount(count));
            fullWarning.setText(searchingFromPicks && !fullCatalogTab
                    ? Strings.t(this, "search_full_notice") + "\n\n" + warning
                    : warning);
        }
    }

    private void refreshFilterButtons() {
        if (clearLicenseButton == null) return;
        clearLicenseButton.setText(Strings.f(this, "clear_license_only",
                clearLicenseOnly ? "ON" : "OFF"));
        hideRiskButton.setText(Strings.f(this, "hide_risk_button",
                hideRisk == null ? Strings.t(this, "hide_risk_none")
                        : riskLabel(hideRisk)));
    }

    private String riskLabel(String label) {
        return Strings.t(this, "risk_" + label.replace('-', '_'));
    }

    private String riskSummary(Skill skill) {
        if (skill.riskLabels.isEmpty()) {
            return Strings.t(this, "risk_none");
        }
        List<String> labels = new ArrayList<>();
        for (String label : skill.riskLabels) labels.add(riskLabel(label));
        return TextUtils.join(", ", labels);
    }

    private void showHideRiskDialog() {
        String[] values = {null, "terminal", "browser", "filesystem",
                "credentials", "email-messages", "crypto-wallet",
                "download-script", "paid-api"};
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] == null
                    ? Strings.t(this, "hide_risk_none") : riskLabel(values[i]);
            if (values[i] == null ? hideRisk == null : values[i].equals(hideRisk)) {
                checked = i;
            }
        }
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "hide_risk_title"))
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    hideRisk = values[which];
                    visibleCount = PAGE_SIZE;
                    refreshFilterButtons();
                    applyFilter();
                    dialog.dismiss();
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private View askPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Theme.dp(this, 14), Theme.dp(this, 12),
                Theme.dp(this, 14), Theme.dp(this, 14));
        GradientDrawable bg = theme.surface(16, this);
        bg.setStroke(Math.max(1, Theme.dp(this, 1)), theme.low);
        panel.setBackground(bg);
        LinearLayout.LayoutParams pp = matchWrap();
        pp.topMargin = Theme.dp(this, 14);
        panel.setLayoutParams(pp);

        panel.addView(monoLabel(Strings.t(this, "ask_label")));
        TextView desc = text(Strings.t(this, "ask_desc"), 13, theme.muted, false);
        desc.setLineSpacing(0, 1.25f);
        desc.setPadding(0, Theme.dp(this, 6), 0, 0);
        panel.addView(desc);

        askTopicInput = new EditText(this);
        askTopicInput.setHint(Strings.t(this, "ask_topic_hint"));
        askTopicInput.setSingleLine(true);
        askTopicInput.setTextSize(16);
        askTopicInput.setTextColor(theme.text);
        askTopicInput.setHintTextColor(theme.muted);
        askTopicInput.setBackground(theme.surface(14, this));
        askTopicInput.setPadding(Theme.dp(this, 16), Theme.dp(this, 12),
                Theme.dp(this, 16), Theme.dp(this, 12));
        askTopicInput.setMinimumHeight(Theme.dp(this, 52));
        LinearLayout.LayoutParams topicParams = matchWrap();
        topicParams.topMargin = Theme.dp(this, 12);
        panel.addView(askTopicInput, topicParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = matchWrap();
        rowParams.topMargin = Theme.dp(this, 10);
        panel.addView(row, rowParams);

        askProfileButton = secondaryButton(Strings.t(this, "ask_profile_button"));
        askProfileButton.setOnClickListener(v -> showAskProfileDialog());
        row.addView(askProfileButton, new LinearLayout.LayoutParams(
                0, Theme.dp(this, 52), 1f));

        askButton = new Button(this);
        askButton.setText(Strings.t(this, "copy_open_profile"));
        askButton.setTextColor(theme.accentInk);
        askButton.setTypeface(Typeface.DEFAULT_BOLD);
        askButton.setAllCaps(false);
        askButton.setBackground(theme.filled(theme.accent, 14, this));
        askButton.setOnClickListener(v -> startAsk());
        LinearLayout.LayoutParams askParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 52));
        askParams.leftMargin = Theme.dp(this, 10);
        row.addView(askButton, askParams);

        refreshAskProfile();
        return panel;
    }

    /** Profil tujuan terpilih, atau null bila belum ada profil. */
    private Profiles.Profile askProfile() {
        List<Profiles.Profile> profiles = Profiles.load(this);
        for (Profiles.Profile p : profiles) {
            if (p.id.equals(askProfileId)) return p;
        }
        // Default: profil yang terakhir dipakai.
        Profiles.Profile best = null;
        long bestLastUsed = -1;
        for (Profiles.Profile p : profiles) {
            long lastUsed = Profiles.lastUsed(this, p.id);
            if (lastUsed > bestLastUsed) {
                bestLastUsed = lastUsed;
                best = p;
            }
        }
        askProfileId = best == null ? null : best.id;
        return best;
    }

    private void refreshAskProfile() {
        if (askProfileButton == null) return;
        Profiles.Profile target = askProfile();
        askProfileButton.setText(target == null
                ? Strings.t(this, "no_profiles_yet")
                : Strings.f(this, "ask_to_profile", target.name));
        askProfileButton.setEnabled(target != null);
        askButton.setEnabled(target != null);
    }

    private void showAskProfileDialog() {
        List<Profiles.Profile> profiles = Profiles.load(this);
        if (profiles.isEmpty()) return;
        String[] labels = new String[profiles.size()];
        int checked = 0;
        for (int i = 0; i < profiles.size(); i++) {
            labels[i] = profiles.get(i).name;
            if (profiles.get(i).id.equals(askProfileId)) checked = i;
        }
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "ask_which_profile"))
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    askProfileId = profiles.get(which).id;
                    refreshAskProfile();
                    dialog.dismiss();
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void startAsk() {
        String topic = askTopicInput.getText().toString()
                .replaceAll("\\s+", " ").trim();
        if (topic.isEmpty()) {
            Toast.makeText(this, Strings.t(this, "ask_topic_empty"),
                    Toast.LENGTH_SHORT).show();
            askTopicInput.requestFocus();
            return;
        }
        Profiles.Profile target = askProfile();
        if (target == null) {
            Toast.makeText(this, Strings.t(this, "create_profile_first"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String prompt = buildAskPrompt(topic);
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                            Strings.f(this, "ask_clip_label", topic), prompt));
        }
        Toast.makeText(this,
                Strings.f(this, "ask_copied_toast", topic, target.name),
                Toast.LENGTH_LONG).show();
        Intent intent = new Intent(this, WebActivity.class);
        intent.putExtra(WebActivity.EXTRA_PROFILE_ID, target.id);
        intent.putExtra(WebActivity.EXTRA_PROFILE_NAME, target.name);
        intent.putExtra(WebActivity.EXTRA_WEBVIEW_PROFILE, target.webViewProfileName());
        startActivity(intent);
    }

    /**
     * Prompt untuk Muse profil tujuan mencari skill, dalam bahasa UI
     * terpilih (EN/ID dari tabel Strings, instruksi keamanan setara:
     * jangan install sebelum pengguna memilih, tinjau keamanan, buang
     * instruksi unduh-jalankan binary/minta kredensial, atribusi).
     */
    static String buildAskPrompt(String topic) {
        return Strings.f("ask_prompt", oneLine(topic), CATALOG_URL);
    }

    private View header() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(theme.bgDeep);
        header.setPadding(Theme.dp(this, 12), Theme.dp(this, 14),
                Theme.dp(this, 20), Theme.dp(this, 14));

        Button back = new Button(this);
        back.setText(Strings.t(this, "back_profiles"));
        back.setTextColor(theme.headerText);
        back.setAllCaps(false);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setMinimumHeight(Theme.dp(this, 48));
        back.setOnClickListener(v -> finish());
        header.addView(back);

        OrbitView orbit = new OrbitView(this, theme);
        header.addView(orbit, new LinearLayout.LayoutParams(
                Theme.dp(this, 44), Theme.dp(this, 44)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(Theme.dp(this, 12), 0, 0, 0);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        titles.addView(text(Strings.t(this, "skill_catalog_title"), 24,
                theme.headerText, true));
        TextView tagline = text(Strings.t(this, "skills_tagline"), 11,
                theme.headerAccent, true);
        tagline.setTypeface(theme.labelTypeface());
        tagline.setLetterSpacing(0.12f);
        titles.addView(tagline);

        TextView version = text("v1.2.1", 12, theme.badgeInk, true);
        version.setTypeface(theme.labelTypeface());
        version.setPadding(Theme.dp(this, 10), Theme.dp(this, 5),
                Theme.dp(this, 10), Theme.dp(this, 5));
        version.setBackground(theme.filled(theme.badgeBg, 999, this));
        header.addView(version);
        return header;
    }

    // --- Memuat katalog: cache dulu (instan/offline), lalu fetch segar ---

    private void loadCatalog() {
        if (loading) return;
        loading = true;
        loadError = null;
        refreshButton.setEnabled(false);
        refreshListUi();
        executor.execute(() -> {
            Catalog cached = null;
            try {
                File cache = new File(getFilesDir(), CACHE_FILE);
                if (cache.isFile()) {
                    cached = parseCatalog(readAll(new FileInputStream(cache)));
                }
            } catch (Exception ignored) {
                cached = null; // cache rusak: abaikan, fetch akan menggantinya
            }
            if (cached != null && !cached.skills.isEmpty()) {
                Catalog fromCache = cached;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (catalog == null) {
                        catalog = fromCache;
                        showingCache = true;
                        applyFilter();
                    }
                });
            }
            try {
                String json = fetchCatalogJson();
                Catalog fresh = parseCatalog(json);
                if (fresh.skills.isEmpty()) {
                    throw new IOException("catalog_empty");
                }
                saveCache(json);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    catalog = fresh;
                    showingCache = false;
                    loading = false;
                    refreshButton.setEnabled(true);
                    // Kategori terpilih bisa hilang dari katalog baru.
                    if (selectedCategory != null
                            && !fresh.categories.containsKey(selectedCategory)) {
                        selectedCategory = null;
                        updateCategoryButton();
                    }
                    applyFilter();
                });
            } catch (Exception e) {
                String message = friendlyError(e);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading = false;
                    refreshButton.setEnabled(true);
                    loadError = message;
                    if (catalog != null) {
                        showingCache = true;
                        Toast.makeText(this,
                                Strings.f(this, "catalog_refresh_failed", message),
                                Toast.LENGTH_LONG).show();
                    }
                    refreshListUi();
                });
            }
        });
    }

    private String fetchCatalogJson() throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(CATALOG_URL).openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "Rustiverse/2.10 (Android)");
        conn.setInstanceFollowRedirects(true);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            if (!"https".equalsIgnoreCase(conn.getURL().getProtocol())) {
                throw new IOException("catalog_insecure");
            }
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private String readAll(InputStream in) throws IOException {
        try (InputStream input = in;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > MAX_CATALOG_BYTES) {
                    throw new IOException("catalog_too_large");
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void saveCache(String json) {
        try {
            File tmp = new File(getFilesDir(), CACHE_FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            File dest = new File(getFilesDir(), CACHE_FILE);
            if (!tmp.renameTo(dest)) {
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
                tmp.delete();
            }
        } catch (IOException ignored) {
            // Cache gagal disimpan tidak fatal; katalog segar tetap tampil.
        }
    }

    private String friendlyError(Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.equals("catalog_empty") || msg.equals("catalog_insecure")
                || msg.equals("catalog_too_large")) {
            return Strings.t(this, msg);
        }
        if (msg.contains("HTTP 404")) {
            return Strings.t(this, "catalog_404");
        }
        if (msg.startsWith("HTTP")) {
            return Strings.f(this, "catalog_server_error", msg);
        }
        return Strings.t(this, "catalog_fetch_failed");
    }

    /**
     * Parse schema katalog:
     * {schema_version, generated_at, count, categories:[{name,count}],
     *  skills:[{id,name,description,category,license,source_url,skill_url,verified}]}
     */
    private Catalog parseCatalog(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        Catalog out = new Catalog();
        out.generatedAt = root.optString("generated_at", "");
        out.declaredCount = root.optInt("count", -1);

        JSONArray skills = root.optJSONArray("skills");
        if (skills != null) {
            for (int i = 0; i < skills.length(); i++) {
                JSONObject o = skills.optJSONObject(i);
                if (o == null) continue;
                String name = o.optString("name", "").trim();
                if (name.isEmpty()) continue;
                String id = o.optString("id", "").trim();
                if (id.isEmpty()) id = name;
                List<String> risk = new ArrayList<>();
                JSONArray riskArray = o.optJSONArray("risk_labels");
                if (riskArray != null) {
                    for (int j = 0; j < riskArray.length(); j++) {
                        String label = riskArray.optString(j, "").trim();
                        if (!label.isEmpty()) risk.add(label);
                    }
                }
                String cleanCategory = o.optString("category_clean", "").trim();
                boolean verified = o.optBoolean("verified", false);
                String level = o.optString("reviewed_level", "").trim();
                if (level.isEmpty()) level = verified ? "legacy-verified" : "community";
                out.skills.add(new Skill(
                        id,
                        name,
                        o.optString("description", "").trim(),
                        cleanCategory.isEmpty()
                                ? o.optString("category", "").trim() : cleanCategory,
                        o.optString("license", "").trim(),
                        o.optString("source_url", "").trim(),
                        o.optString("skill_url", "").trim(),
                        verified,
                        o.optBoolean("curated", false),
                        level,
                        risk,
                        o.optBoolean("license_clear", false),
                        o.optString("source_owner", "").trim(),
                        o.optBoolean("description_broken", false),
                        o.optInt("variants_count", 0),
                        o.optBoolean("is_variant", false)));
            }
        }

        JSONArray categories = root.optJSONArray("categories");
        if (categories != null) {
            for (int i = 0; i < categories.length(); i++) {
                JSONObject o = categories.optJSONObject(i);
                if (o == null) continue;
                String name = o.optString("name", "").trim();
                if (!name.isEmpty()) {
                    out.categories.put(name, o.optInt("count", 0));
                }
            }
        }
        if (out.categories.isEmpty()) {
            // Katalog tanpa daftar kategori: hitung sendiri dari skill-nya.
            for (Skill s : out.skills) {
                if (!s.category.isEmpty()) {
                    Integer prev = out.categories.get(s.category);
                    out.categories.put(s.category, prev == null ? 1 : prev + 1);
                }
            }
        }
        return out;
    }

    // --- Filter, pencarian, tampilan daftar ---

    private void applyFilter() {
        filtered.clear();
        if (catalog != null) {
            String query = searchInput == null ? ""
                    : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
            String[] tokens = query.isEmpty() ? new String[0] : query.split("\\s+");
            searchingFromPicks = !fullCatalogTab && tokens.length > 0;
            for (Skill s : catalog.skills) {
                if (!fullCatalogTab && !searchingFromPicks && !s.curated) continue;
                if (clearLicenseOnly && !s.licenseClear) continue;
                if (hideRisk != null && s.riskLabels.contains(hideRisk)) continue;
                if (selectedCategory != null && !selectedCategory.equals(s.category)) {
                    continue;
                }
                if (tokens.length > 0) {
                    String haystack = (s.name + " " + s.description + " "
                            + s.category + " " + s.id + " " + s.sourceOwner)
                            .toLowerCase(Locale.ROOT);
                    boolean match = true;
                    for (String token : tokens) {
                        if (!haystack.contains(token)) {
                            match = false;
                            break;
                        }
                    }
                    if (!match) continue;
                }
                filtered.add(s);
            }
            if (searchingFromPicks) {
                // Pilihan duluan, hasil katalog penuh di bawahnya;
                // urutan asli katalog dipertahankan di dalam tiap kelompok.
                filtered.sort((a, b) -> Boolean.compare(b.curated, a.curated));
            }
        } else {
            searchingFromPicks = false;
        }
        refreshListUi();
    }

    /** Footer ListView yang GONE bisa menyisakan ruang kosong; nolkan tingginya. */
    private void setFooterVisible(LinearLayout footer, boolean visible) {
        if (footer == null) return;
        footer.setVisibility(visible ? View.VISIBLE : View.GONE);
        ViewGroup.LayoutParams params = footer.getLayoutParams();
        if (params != null) {
            params.height = visible
                    ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
            footer.setLayoutParams(params);
        }
    }

    private void refreshListUi() {
        if (adapter == null) return;
        refreshTabs();
        adapter.notifyDataSetChanged();

        int shown = Math.min(visibleCount, filtered.size());
        if (catalog == null) {
            statusLabel.setText(Strings.t(this, loading
                    ? "loading_catalog" : "catalog_not_loaded_status"));
        } else {
            StringBuilder status = new StringBuilder();
            status.append(Strings.f(this, "skills_status_count",
                    formatCount(filtered.size())));
            if (selectedCategory != null) {
                status.append(" • ").append(selectedCategory.toUpperCase(Locale.ROOT));
            }
            if (showingCache) status.append(Strings.t(this, "offline_cache_suffix"));
            else if (loading) status.append(Strings.t(this, "updating_suffix"));
            if (!catalog.generatedAt.isEmpty()) {
                status.append(" • ").append(shortDate(catalog.generatedAt));
            }
            statusLabel.setText(status.toString());
        }

        boolean empty = filtered.isEmpty();
        setFooterVisible(stateFooter, empty);
        if (empty) {
            if (catalog == null && loading) {
                stateProgress.setVisibility(View.VISIBLE);
                stateRetry.setVisibility(View.GONE);
                stateText.setText(Strings.t(this, "fetching_catalog"));
            } else if (catalog == null) {
                stateProgress.setVisibility(View.GONE);
                stateRetry.setVisibility(View.VISIBLE);
                stateText.setText((loadError == null
                        ? Strings.t(this, "catalog_load_failed") : loadError)
                        + "\n\n" + Strings.t(this, "no_offline_cache"));
            } else {
                stateProgress.setVisibility(View.GONE);
                stateRetry.setVisibility(View.GONE);
                stateText.setText(Strings.t(this, searchingFromPicks
                        ? "no_matching_skills_search" : "no_matching_skills"));
            }
        }

        int remaining = filtered.size() - shown;
        setFooterVisible(moreFooter, remaining > 0);
        if (remaining > 0) {
            moreButton.setText(Strings.f(this, "show_more_remaining",
                    formatCount(remaining)));
        }
    }

    private void showCategoryDialog() {
        if (catalog == null || catalog.categories.isEmpty()) {
            Toast.makeText(this, Strings.t(this, "catalog_not_loaded"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> names = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        names.add(null);
        int tabCount = 0;
        for (Skill s : catalog.skills) if (fullCatalogTab || s.curated) tabCount++;
        labels.add(Strings.f(this, "all_categories", formatCount(tabCount)));
        for (Map.Entry<String, Integer> e : catalog.categories.entrySet()) {
            names.add(e.getKey());
            labels.add(e.getKey() + " (" + formatCount(e.getValue()) + ")");
        }
        int checked = Math.max(0, names.indexOf(selectedCategory));
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "filter_category_title"))
                .setSingleChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which) -> {
                            selectedCategory = names.get(which);
                            visibleCount = PAGE_SIZE;
                            updateCategoryButton();
                            applyFilter();
                            dialog.dismiss();
                        })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void updateCategoryButton() {
        categoryButton.setText(Strings.f(this, "category_button",
                selectedCategory == null
                        ? Strings.t(this, "category_all") : selectedCategory));
    }

    private void showSkillDetail(Skill skill) {
        StringBuilder message = new StringBuilder();
        message.append(Strings.t(this, skill.verified
                ? "detail_label_verified" : "detail_label_community"));
        message.append(Strings.f(this, "detail_risk", riskSummary(skill)));
        if (!skill.sourceOwner.isEmpty()) {
            message.append(Strings.f(this, "source_owner", skill.sourceOwner))
                    .append("\n");
        }
        if (!skill.category.isEmpty()) {
            message.append(Strings.f(this, "detail_category", skill.category));
        }
        message.append(Strings.f(this, "detail_license",
                skill.license.isEmpty()
                        ? Strings.t(this, "license_unstated") : skill.license));
        if (!skill.description.isEmpty()) {
            message.append('\n').append(skill.description).append('\n');
        }
        if (!skill.sourceUrl.isEmpty()) {
            message.append(Strings.f(this, "detail_source", skill.sourceUrl));
        }
        if (!skill.skillUrl.isEmpty()) {
            message.append(Strings.f(this, "detail_skillmd", skill.skillUrl));
        }
        String installed = installedLabel(skill);
        if (installed != null) {
            message.append("\n\n").append(installed);
        }
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(skill.name)
                .setMessage(message.toString())
                .setPositiveButton(Strings.t(this, "install"),
                        (d, w) -> startInstall(skill))
                .setNeutralButton(Strings.t(this, "report_skill"),
                        (d, w) -> openReport())
                .setNegativeButton(Strings.t(this, "close"), null)
                .show(), this);
    }

    // --- Alur install: pilih profil -> (peringatan komunitas) -> salin -> buka profil ---

    private void openReport() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://github.com/whyudontteachme/rustiverse/discussions/categories/q-a")));
        } catch (Exception ignored) {
            // Tidak ada browser: diam, jangan crash.
        }
    }

    private void startInstall(Skill skill) {
        if (!isHttps(skill.skillUrl)) {
            Toast.makeText(this, Strings.t(this, "skill_no_valid_url"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        List<Profiles.Profile> profiles = Profiles.load(this);
        if (profiles.isEmpty()) {
            theme.styleDialog(new AlertDialog.Builder(this)
                    .setTitle(Strings.t(this, "no_profile_title"))
                    .setMessage(Strings.f(this, "no_profile_message", skill.name))
                    .setPositiveButton(Strings.t(this, "go_to_profiles"),
                            (d, w) -> finish())
                    .setNegativeButton(Strings.t(this, "cancel"), null)
                    .show(), this);
            return;
        }

        // Default: profil yang terakhir dipakai.
        int defaultIndex = 0;
        long bestLastUsed = -1;
        String[] labels = new String[profiles.size()];
        for (int i = 0; i < profiles.size(); i++) {
            Profiles.Profile p = profiles.get(i);
            labels[i] = p.name;
            long lastUsed = Profiles.lastUsed(this, p.id);
            if (lastUsed > bestLastUsed) {
                bestLastUsed = lastUsed;
                defaultIndex = i;
            }
        }
        int[] chosen = {defaultIndex};
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.f(this, "install_to_which", skill.name))
                .setMessage(Strings.t(this, "install_dialog_message"))
                .setSingleChoiceItems(labels, defaultIndex,
                        (dialog, which) -> chosen[0] = which)
                .setPositiveButton(Strings.t(this, "continue_button"), (d, w) -> {
                    Profiles.Profile target = profiles.get(chosen[0]);
                    if (skill.verified) {
                        doInstall(skill, target);
                    } else {
                        confirmCommunityInstall(skill, target);
                    }
                })
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void confirmCommunityInstall(Skill skill, Profiles.Profile target) {
        theme.styleDialog(new AlertDialog.Builder(this)
                .setTitle(Strings.t(this, "community_warning_title"))
                .setMessage(Strings.f(this, "community_warning_message",
                        skill.name, target.name)
                        + Strings.f(this, "dialog_summary", riskSummary(skill),
                                skill.license.isEmpty()
                                        ? Strings.t(this, "license_unstated")
                                        : skill.license,
                                skill.sourceOwner.isEmpty()
                                        ? skill.sourceUrl : skill.sourceOwner))
                .setNeutralButton(Strings.t(this, "report_skill"),
                        (d, w) -> openReport())
                .setPositiveButton(Strings.t(this, "understand_continue"),
                        (d, w) -> doInstall(skill, target))
                .setNegativeButton(Strings.t(this, "cancel"), null)
                .show(), this);
    }

    private void doInstall(Skill skill, Profiles.Profile target) {
        String command = buildInstallCommand(skill);
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                            Strings.f(this, "install_clip_label", skill.name), command));
        }
        recordInstalled(target.id, skill.id);
        refreshInstalledCache();
        adapter.notifyDataSetChanged();

        Toast.makeText(this,
                Strings.f(this, "install_copied_toast", skill.name, target.name),
                Toast.LENGTH_LONG).show();

        Intent intent = new Intent(this, WebActivity.class);
        intent.putExtra(WebActivity.EXTRA_PROFILE_ID, target.id);
        intent.putExtra(WebActivity.EXTRA_PROFILE_NAME, target.name);
        intent.putExtra(WebActivity.EXTRA_WEBVIEW_PROFILE, target.webViewProfileName());
        startActivity(intent);
    }

    /**
     * Sebagian skill katalog diterbitkan sebagai zip per pack: skill_url
     * berakhir .zip dan fragment-nya nama folder skill di dalam zip itu.
     * Mengembalikan {urlZipTanpaFragment, folder} atau null bila bukan zip.
     */
    static String[] zipSkillParts(String skillUrl) {
        if (skillUrl == null) return null;
        String url = skillUrl.trim();
        int hash = url.indexOf('#');
        String base = hash >= 0 ? url.substring(0, hash) : url;
        if (!base.toLowerCase(Locale.ROOT).endsWith(".zip")) return null;
        String folder = hash >= 0 ? url.substring(hash + 1) : "";
        try {
            folder = java.net.URLDecoder.decode(folder, "UTF-8");
        } catch (Exception ignored) {
            // Fragment tidak ter-decode: pakai apa adanya.
        }
        return new String[]{base, folder};
    }

    /**
     * Perintah install yang ditempel pengguna ke Muse akun tujuan,
     * dalam bahasa UI terpilih (EN/ID dari tabel Strings, instruksi
     * keamanan setara: tinjau dulu, buang/tolak unduh-jalankan binary
     * atau script asing, minta kredensial, kirim data keluar; berhenti
     * dan laporkan bila bagian berbahaya tidak bisa dipisahkan;
     * atribusi lisensi + sumber; verifikasi terdaftar/aktif).
     */
    static String buildInstallCommand(Skill skill) {
        String name = oneLine(skill.name);
        String license = skill.license.isEmpty()
                ? Strings.t("license_unstated") : oneLine(skill.license);
        String source = isHttps(skill.sourceUrl)
                ? oneLine(skill.sourceUrl) : Strings.t("source_none");
        String[] zip = zipSkillParts(skill.skillUrl);
        String readStep;
        if (zip != null) {
            readStep = Strings.f("install_read_zip", oneLine(zip[0]),
                    zip[1].isEmpty()
                            ? Strings.t("install_read_zip_find")
                            : Strings.f("install_read_zip_folder", oneLine(zip[1])));
        } else {
            readStep = Strings.t("install_read_plain");
        }
        return Strings.f("install_command", name, oneLine(skill.skillUrl),
                source, license, readStep);
    }

    private static boolean isHttps(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).startsWith("https://");
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    // --- Catatan installed lokal per profil (SharedPreferences) ---

    private Map<String, Set<String>> loadInstalled() {
        Map<String, Set<String>> out = new HashMap<>();
        String json = prefs().getString(KEY_INSTALLED, "{}");
        try {
            JSONObject root = new JSONObject(json);
            JSONArray profileIds = root.names();
            if (profileIds != null) {
                for (int i = 0; i < profileIds.length(); i++) {
                    String profileId = profileIds.getString(i);
                    JSONObject skills = root.optJSONObject(profileId);
                    Set<String> set = new HashSet<>();
                    if (skills != null) {
                        JSONArray skillIds = skills.names();
                        if (skillIds != null) {
                            for (int j = 0; j < skillIds.length(); j++) {
                                set.add(skillIds.getString(j));
                            }
                        }
                    }
                    out.put(profileId, set);
                }
            }
        } catch (JSONException ignored) {
            // Catatan rusak: mulai dari kosong daripada crash.
        }
        return out;
    }

    private void recordInstalled(String profileId, String skillId) {
        try {
            JSONObject root = new JSONObject(prefs().getString(KEY_INSTALLED, "{}"));
            JSONObject skills = root.optJSONObject(profileId);
            if (skills == null) skills = new JSONObject();
            skills.put(skillId, System.currentTimeMillis());
            root.put(profileId, skills);
            prefs().edit().putString(KEY_INSTALLED, root.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private void refreshInstalledCache() {
        installedByProfile = loadInstalled();
        profileNames = new HashMap<>();
        for (Profiles.Profile p : Profiles.load(this)) {
            profileNames.put(p.id, p.name);
        }
    }

    /** Label catatan lokal, atau null bila belum pernah diminta install. */
    private String installedLabel(Skill skill) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : installedByProfile.entrySet()) {
            String profileName = profileNames.get(e.getKey());
            if (profileName != null && e.getValue().contains(skill.id)) {
                names.add(profileName);
            }
        }
        if (names.isEmpty()) return null;
        return Strings.f(this, "installed_note", TextUtils.join(", ", names));
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // --- Adapter daftar: recycling view, maks PAGE_SIZE bertahap ---

    private final class SkillAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return Math.min(visibleCount, filtered.size());
        }

        @Override
        public Skill getItem(int position) {
            return filtered.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Holder holder;
            if (convertView == null) {
                convertView = buildRow();
                holder = (Holder) convertView.getTag();
            } else {
                holder = (Holder) convertView.getTag();
            }
            Skill skill = getItem(position);
            holder.name.setText(skill.name);
            holder.source.setText(Strings.t(SkillsActivity.this,
                    skill.curated ? "search_source_picks" : "search_source_full"));
            holder.source.setVisibility(
                    searchingFromPicks ? View.VISIBLE : View.GONE);
            holder.description.setText(skill.description.isEmpty()
                    ? Strings.t(SkillsActivity.this, skill.descriptionBroken
                            ? "broken_description" : "broken_description")
                    : skill.description);
            holder.description.setVisibility(View.VISIBLE);
            StringBuilder meta = new StringBuilder();
            if (!skill.riskLabels.isEmpty()) meta.append(riskSummary(skill));
            if (!skill.licenseClear) {
                if (meta.length() > 0) meta.append(" \u00b7 ");
                meta.append(Strings.t(SkillsActivity.this, "license_unclear"));
            }
            if (!skill.sourceOwner.isEmpty()) {
                if (meta.length() > 0) meta.append(" \u00b7 ");
                meta.append(Strings.f(SkillsActivity.this, "source_owner",
                        skill.sourceOwner));
            }
            if (skill.variantsCount > 0 && !skill.isVariant) {
                if (meta.length() > 0) meta.append(" \u00b7 ");
                meta.append(Strings.f(SkillsActivity.this, "variants_badge",
                        skill.variantsCount));
            }
            if (skill.isVariant) {
                if (meta.length() > 0) meta.append(" \u00b7 ");
                meta.append(Strings.t(SkillsActivity.this, "variant_badge"));
            }
            holder.risk.setText(meta.toString());
            holder.risk.setVisibility(meta.length() == 0 ? View.GONE : View.VISIBLE);

            holder.badge.setText(Strings.t(SkillsActivity.this,
                    badgeKey(skill)));
            holder.badge.setBackground(theme.filled(
                    skill.verified ? theme.accent : theme.low, 999, SkillsActivity.this));
            holder.badge.setTextColor(skill.verified
                    ? theme.accentInk : Color.WHITE);
            holder.category.setText(skill.category);
            holder.category.setVisibility(
                    skill.category.isEmpty() ? View.GONE : View.VISIBLE);
            holder.license.setText(skill.license.isEmpty()
                    ? Strings.t(SkillsActivity.this, "license_unstated_chip")
                    : Strings.f(SkillsActivity.this, "license_chip", skill.license));

            String installed = installedLabel(skill);
            holder.installed.setText(installed == null ? "" : installed);
            holder.installed.setVisibility(installed == null ? View.GONE : View.VISIBLE);

            holder.install.setText(Strings.t(SkillsActivity.this,
                    installed == null ? "install" : "install_again"));
            holder.install.setOnClickListener(v -> startInstall(skill));
            convertView.setContentDescription(
                    Strings.f(SkillsActivity.this, "skill_cd", skill.name));
            return convertView;
        }

        private String badgeKey(Skill skill) {
            switch (skill.reviewedLevel) {
                case "reviewed": return "badge_verified";
                case "reviewed-with-risk": return "badge_reviewed_risk";
                case "legacy-verified": return "badge_legacy";
                case "conditional": return "badge_conditional";
                case "candidate": return "badge_candidate";
                default: return "badge_community";
            }
        }

        private View buildRow() {
            LinearLayout card = new LinearLayout(SkillsActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Theme.dp(SkillsActivity.this, 14),
                    Theme.dp(SkillsActivity.this, 14),
                    Theme.dp(SkillsActivity.this, 14),
                    Theme.dp(SkillsActivity.this, 14));
            card.setBackground(theme.surface(18, SkillsActivity.this));

            Holder holder = new Holder();

            holder.name = text("", 17, theme.text, true);
            holder.name.setSingleLine(true);
            holder.name.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(holder.name);

            holder.source = monoLabel("");
            holder.source.setPadding(0, Theme.dp(SkillsActivity.this, 4), 0, 0);
            holder.source.setVisibility(View.GONE);
            card.addView(holder.source);

            LinearLayout chips = new LinearLayout(SkillsActivity.this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams chipsParams = matchWrap();
            chipsParams.topMargin = Theme.dp(SkillsActivity.this, 8);
            card.addView(chips, chipsParams);

            holder.badge = chip(Color.WHITE, true);
            chips.addView(holder.badge);
            holder.category = chip(theme.text, false);
            GradientDrawable categoryBg = theme.surface(999, SkillsActivity.this);
            holder.category.setBackground(categoryBg);
            LinearLayout.LayoutParams categoryParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            categoryParams.leftMargin = Theme.dp(SkillsActivity.this, 6);
            chips.addView(holder.category, categoryParams);
            holder.license = text("", 12, theme.muted, false);
            holder.license.setTypeface(Typeface.MONOSPACE);
            holder.license.setSingleLine(true);
            holder.license.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams licenseParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            licenseParams.leftMargin = Theme.dp(SkillsActivity.this, 8);
            chips.addView(holder.license, licenseParams);

            holder.description = text("", 14, theme.muted, false);
            holder.description.setMaxLines(3);
            holder.description.setEllipsize(TextUtils.TruncateAt.END);
            holder.description.setLineSpacing(0, 1.25f);
            holder.description.setPadding(0, Theme.dp(SkillsActivity.this, 8), 0, 0);
            card.addView(holder.description);

            holder.risk = text("", 12, theme.low, true);
            holder.risk.setPadding(0, Theme.dp(SkillsActivity.this, 8), 0, 0);
            card.addView(holder.risk);

            holder.installed = text("", 12, theme.accentSoft, false);
            holder.installed.setPadding(0, Theme.dp(SkillsActivity.this, 8), 0, 0);
            card.addView(holder.installed);

            holder.install = new Button(SkillsActivity.this);
            holder.install.setText(Strings.t(SkillsActivity.this, "install"));
            holder.install.setTextColor(theme.accentInk);
            holder.install.setTypeface(Typeface.DEFAULT_BOLD);
            holder.install.setAllCaps(false);
            holder.install.setBackground(theme.filled(theme.accent, 12, SkillsActivity.this));
            LinearLayout.LayoutParams installParams = matchWrap();
            installParams.height = Theme.dp(SkillsActivity.this, 48);
            installParams.topMargin = Theme.dp(SkillsActivity.this, 12);
            card.addView(holder.install, installParams);

            card.setTag(holder);
            return card;
        }

        private TextView chip(int color, boolean bold) {
            TextView view = text("", 11, color, bold);
            view.setTypeface(bold ? theme.labelTypeface()
                    : Typeface.create(theme.serifLabels
                            ? Typeface.SERIF : Typeface.MONOSPACE,
                            Typeface.NORMAL));
            view.setLetterSpacing(0.08f);
            view.setSingleLine(true);
            view.setPadding(Theme.dp(SkillsActivity.this, 9),
                    Theme.dp(SkillsActivity.this, 4),
                    Theme.dp(SkillsActivity.this, 9),
                    Theme.dp(SkillsActivity.this, 4));
            return view;
        }
    }

    private static final class Holder {
        TextView name;
        TextView source;
        TextView badge;
        TextView category;
        TextView license;
        TextView description;
        TextView risk;
        TextView installed;
        Button install;
    }

    // --- Helper tampilan (mengikuti pola MainActivity) ---

    private Button secondaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(theme.accentSoft);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setBackground(theme.surface(14, this));
        button.setMinimumHeight(Theme.dp(this, 48));
        button.setPadding(Theme.dp(this, 14), 0, Theme.dp(this, 14), 0);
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

    private static String formatCount(int value) {
        // Pemisah ribuan mengikuti bahasa UI: 1,234 (EN) / 1.234 (ID).
        return String.format(
                Strings.isId() ? new Locale("id", "ID") : Locale.US, "%,d", value);
    }

    private static String shortDate(String generatedAt) {
        // generated_at ISO (mis. 2026-12-20T16:00:00Z): tampilkan tanggalnya saja.
        int t = generatedAt.indexOf('T');
        String date = t > 0 ? generatedAt.substring(0, t) : generatedAt;
        return date.length() > 20 ? date.substring(0, 20) : date;
    }
}
