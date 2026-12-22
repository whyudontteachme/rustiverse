package app.rustiverse;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Layar Komunitas: daftar thread GitHub Discussions (read-only).
 *
 * Daftar diambil dari JSON publik GitHub Pages
 * (api/discussions.json, diperbarui workflow berkala dari GitHub
 * Discussions) memakai HttpURLConnection di background thread, lalu
 * disimpan sebagai cache file lokal supaya tetap bisa dibuka offline.
 * Tanpa token tertanam, tanpa server/akun Rustiverse.
 *
 * Menulis tetap di GitHub Discussions dan dibuka di browser sistem
 * (ACTION_VIEW), di luar semua profil Muse: identitasnya username
 * GitHub pilihan sendiri, nama/email profil Muse tidak pernah tampil.
 * Membaca bebas tanpa akun apa pun.
 */
public class CommunityActivity extends Activity {

    static final String DISCUSSIONS_JSON_URL =
            "https://whyudontteachme.github.io/rustiverse/api/discussions.json";
    static final String DISCUSSIONS_URL =
            "https://github.com/whyudontteachme/rustiverse/discussions";
    private static final String CACHE_FILE = "discussions_cache.json";
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private static final class ThreadItem {
        String title = "";
        String url = "";
        String excerpt = "";
        String author = "";
        String category = "";
        String categorySlug = "";
        int comments;
        String updatedAt = "";
        boolean answered;
    }

    private static final class Category {
        String name = "";
        String slug = "";
        int count;
    }

    private Theme theme;
    private String lang;
    private String themeId;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private LinearLayout chipsRow;
    private LinearLayout listContainer;
    private TextView statusLabel;
    private TextView stateText;
    private ProgressBar stateProgress;
    private Button askButton;
    private final List<ThreadItem> threads = new ArrayList<>();
    private final List<Category> categories = new ArrayList<>();
    private String selectedCategory = "";
    private boolean loaded = false;
    private boolean showingCache = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lang = Strings.lang(this);
        theme = Theme.of(this);
        themeId = theme.id;
        theme.applyWindow(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.addView(header());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        body.setPadding(pad, Theme.dp(this, 16), pad, Theme.dp(this, 28));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView intro = text(Strings.t(this, "community_intro"), 14, theme.muted, false);
        intro.setLineSpacing(0, 1.25f);
        body.addView(intro);

        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(0, Theme.dp(this, 14), 0, Theme.dp(this, 4));
        chipsScroll.addView(chipsRow);
        body.addView(chipsScroll);

        statusLabel = monoLabel(Strings.t(this, "community_loading"));
        statusLabel.setTextColor(theme.muted);
        statusLabel.setPadding(0, Theme.dp(this, 10), 0, Theme.dp(this, 2));
        body.addView(statusLabel);

        stateProgress = new ProgressBar(this);
        LinearLayout.LayoutParams progressParams = matchWrap();
        progressParams.topMargin = Theme.dp(this, 18);
        body.addView(stateProgress, progressParams);

        stateText = text("", 15, theme.muted, false);
        stateText.setGravity(Gravity.CENTER);
        stateText.setLineSpacing(0, 1.3f);
        stateText.setPadding(0, Theme.dp(this, 14), 0, 0);
        stateText.setVisibility(View.GONE);
        body.addView(stateText);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        askButton = primaryButton(Strings.t(this, "community_ask"));
        LinearLayout.LayoutParams askParams = matchWrap();
        askParams.height = Theme.dp(this, 56);
        askParams.topMargin = Theme.dp(this, 18);
        body.addView(askButton, askParams);
        askButton.setOnClickListener(v -> openExternal(DISCUSSIONS_URL + "/new/choose"));

        Button openButton = secondaryButton(Strings.t(this, "community_open"));
        LinearLayout.LayoutParams openParams = matchWrap();
        openParams.height = Theme.dp(this, 52);
        openParams.topMargin = Theme.dp(this, 10);
        body.addView(openButton, openParams);
        openButton.setOnClickListener(v -> openExternal(DISCUSSIONS_URL));

        TextView note = text(Strings.t(this, "community_identity_note"),
                13, theme.muted, false);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(0, 1.25f);
        note.setPadding(0, Theme.dp(this, 12), 0, 0);
        body.addView(note);

        setContentView(root);
        loadDiscussions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private View header() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(theme.bgDeep);
        header.setPadding(Theme.dp(this, 12), Theme.dp(this, 14),
                Theme.dp(this, 20), Theme.dp(this, 14));

        Button back = new Button(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setTextColor(theme.headerText);
        back.setAllCaps(false);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setContentDescription(Strings.t(this, "community_back_cd"));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(Strings.t(this, "community_title"), 22, theme.headerText, true);
        titles.addView(title);
        TextView sub = monoLabel(Strings.t(this, "community_subtitle"));
        sub.setTextColor(theme.headerAccent);
        titles.addView(sub);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button refresh = new Button(this);
        refresh.setText("↻");
        refresh.setTextSize(22);
        refresh.setTextColor(theme.headerText);
        refresh.setAllCaps(false);
        refresh.setBackgroundColor(Color.TRANSPARENT);
        refresh.setContentDescription(Strings.t(this, "community_refresh_cd"));
        refresh.setOnClickListener(v -> loadDiscussions());
        header.addView(refresh, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));
        return header;
    }

    // --- Muat daftar: cache dulu (instan/offline), lalu fetch segar ---

    private void loadDiscussions() {
        executor.execute(() -> {
            String cachedJson = readCache();
            if (cachedJson != null) {
                try {
                    Parsed parsed = parse(cachedJson);
                    mainHandler.post(() -> {
                        if (!loaded) {
                            apply(parsed, true);
                        }
                    });
                } catch (Exception ignored) {
                    // Cache rusak: abaikan, fetch akan menggantinya.
                }
            }
            try {
                String json = fetch();
                Parsed parsed = parse(json);
                saveCache(json);
                mainHandler.post(() -> apply(parsed, false));
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (loaded) {
                        showingCache = true;
                        render();
                        Toast.makeText(this,
                                Strings.t(this, "community_stale_toast"),
                                Toast.LENGTH_LONG).show();
                    } else {
                        stateProgress.setVisibility(View.GONE);
                        statusLabel.setText("");
                        stateText.setText(Strings.t(this, "community_load_error"));
                        stateText.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private static final class Parsed {
        final List<ThreadItem> threads = new ArrayList<>();
        final List<Category> categories = new ArrayList<>();
    }

    private Parsed parse(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        Parsed parsed = new Parsed();
        JSONArray cats = root.optJSONArray("categories");
        if (cats != null) {
            for (int i = 0; i < cats.length(); i++) {
                JSONObject o = cats.optJSONObject(i);
                if (o == null) continue;
                Category c = new Category();
                c.name = o.optString("name", "");
                c.slug = o.optString("slug", "");
                c.count = o.optInt("count", 0);
                if (!c.name.isEmpty() && !c.slug.isEmpty()) parsed.categories.add(c);
            }
        }
        JSONArray items = root.optJSONArray("discussions");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                ThreadItem item = new ThreadItem();
                item.title = o.optString("title", "");
                item.url = o.optString("url", "");
                item.excerpt = o.optString("excerpt", "");
                item.author = o.optString("author", "");
                item.category = o.optString("category", "");
                item.categorySlug = o.optString("category_slug", "");
                item.comments = o.optInt("comments", 0);
                item.updatedAt = o.optString("updated_at", "");
                item.answered = o.optBoolean("answered", false);
                // Hanya URL diskusi repo ini yang boleh dibuka dari daftar.
                if (!item.title.isEmpty()
                        && item.url.startsWith(DISCUSSIONS_URL + "/")) {
                    parsed.threads.add(item);
                }
            }
        }
        return parsed;
    }

    private void apply(Parsed parsed, boolean fromCache) {
        threads.clear();
        threads.addAll(parsed.threads);
        categories.clear();
        categories.addAll(parsed.categories);
        loaded = true;
        showingCache = fromCache;
        render();
    }

    private String fetch() throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(DISCUSSIONS_JSON_URL).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + code);
            }
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_BYTES) {
                        throw new IllegalStateException("discussions.json too large");
                    }
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            conn.disconnect();
        }
    }

    private String readCache() {
        try {
            File cache = new File(getFilesDir(), CACHE_FILE);
            if (!cache.isFile()) return null;
            try (InputStream in = new FileInputStream(cache)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void saveCache(String json) {
        try (FileOutputStream out = new FileOutputStream(
                new File(getFilesDir(), CACHE_FILE))) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // Cache gagal disimpan tidak fatal.
        }
    }

    // --- Render ---

    private void render() {
        stateProgress.setVisibility(View.GONE);
        statusLabel.setText(Strings.f(this, "community_count", threads.size())
                + (showingCache
                        ? Strings.t(this, "offline_cache_suffix") : ""));

        chipsRow.removeAllViews();
        chipsRow.addView(chip("", Strings.t(this, "community_all")));
        for (Category c : categories) {
            chipsRow.addView(chip(c.slug,
                    c.count > 0 ? c.name + " · " + c.count : c.name));
        }

        listContainer.removeAllViews();
        int shown = 0;
        for (ThreadItem item : threads) {
            if (!selectedCategory.isEmpty()
                    && !selectedCategory.equals(item.categorySlug)) {
                continue;
            }
            listContainer.addView(threadCard(item));
            shown++;
        }
        if (shown == 0) {
            stateText.setText(Strings.t(this, threads.isEmpty()
                    ? "community_empty_new" : "community_empty_category"));
            stateText.setVisibility(View.VISIBLE);
        } else {
            stateText.setVisibility(View.GONE);
        }
    }

    private Button chip(String slug, String label) {
        boolean active = slug.equals(selectedCategory);
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        button.setTextColor(active ? theme.accentInk : theme.text);
        button.setBackground(active
                ? theme.filled(theme.accent, 999, this)
                : theme.surface(999, this));
        button.setMinimumHeight(Theme.dp(this, 48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(Theme.dp(this, 16), 0, Theme.dp(this, 16), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(this, 48));
        params.rightMargin = Theme.dp(this, 8);
        button.setLayoutParams(params);
        button.setOnClickListener(v -> {
            selectedCategory = slug;
            render();
        });
        return button;
    }

    private View threadCard(ThreadItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(theme.surface(16, this));
        int pad = Theme.dp(this, 16);
        card.setPadding(pad, Theme.dp(this, 14), pad, Theme.dp(this, 14));
        card.setMinimumHeight(Theme.dp(this, 48));
        card.setClickable(true);
        card.setFocusable(true);
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = Theme.dp(this, 10);
        card.setLayoutParams(params);
        card.setOnClickListener(v -> openExternal(item.url));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(item.title, 16, theme.text, true);
        title.setLineSpacing(0, 1.2f);
        head.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (item.answered) {
            TextView badge = monoLabel(Strings.t(this, "community_answered"));
            badge.setTextColor(theme.accentInk);
            badge.setBackground(theme.filled(theme.accent, 999, this));
            badge.setPadding(Theme.dp(this, 10), Theme.dp(this, 4),
                    Theme.dp(this, 10), Theme.dp(this, 4));
            LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            badgeParams.leftMargin = Theme.dp(this, 10);
            head.addView(badge, badgeParams);
        }
        card.addView(head);

        StringBuilder meta = new StringBuilder();
        if (!item.category.isEmpty()) meta.append(item.category);
        if (!item.author.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(Strings.f(this, "community_by", item.author));
        }
        if (meta.length() > 0) meta.append(" · ");
        meta.append(Strings.f(this, "community_replies", item.comments));
        if (item.updatedAt.length() >= 10) {
            meta.append(" · ").append(Strings.f(this, "community_updated",
                    item.updatedAt.substring(0, 10)));
        }
        TextView metaView = text(meta.toString(), 13, theme.muted, false);
        metaView.setPadding(0, Theme.dp(this, 6), 0, 0);
        card.addView(metaView);

        if (!item.excerpt.isEmpty()) {
            TextView excerpt = text(item.excerpt, 14, theme.muted, false);
            excerpt.setLineSpacing(0, 1.25f);
            excerpt.setPadding(0, Theme.dp(this, 6), 0, 0);
            card.addView(excerpt);
        }
        return card;
    }

    /** Buka GitHub di browser sistem, di luar profil Muse mana pun. */
    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, Strings.t(this, "community_open_failed"),
                    Toast.LENGTH_LONG).show();
        }
    }

    // --- Helper tampilan (pola sama dengan activity lain) ---

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private TextView monoLabel(String value) {
        TextView view = text(value, 12, theme.accentSoft, true);
        view.setTypeface(theme.labelTypeface());
        view.setLetterSpacing(0.12f);
        return view;
    }

    private Button primaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(16);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setTextColor(theme.accentInk);
        button.setBackground(theme.filled(theme.accent, 16, this));
        return button;
    }

    private Button secondaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setAllCaps(false);
        button.setTextColor(theme.accentSoft);
        button.setBackground(theme.surface(16, this));
        return button;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
