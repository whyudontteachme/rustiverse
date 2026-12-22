package app.rustiverse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.Window;

/**
 * Token design system Rustiverse. Empat tema yang bisa dipilih pengguna
 * (persisten di SharedPreferences "rustiverse_settings", kunci "theme"),
 * sejak revisi "tema beda jauh" tiap tema punya karakter sendiri yang
 * langsung kelihatan tanpa baca label — tabel token yang sama dipakai
 * Android, desktop (styles.css), dan website (site/index.html):
 *
 * - "pine" (default): jangkar "orbit bengkel", header tinta pinus,
 *   mengikuti mode terang/gelap sistem.
 * - "warm-paper": kertas editorial krem menyeluruh, aksen terracotta,
 *   radius lembut, label serif.
 * - "midnight-violet": malam nila pekat, aksen violet (latar tombol),
 *   teks aksen cyan, avatar neon pastel.
 * - "mono-ink": hitam-putih tegas, sudut tajam, satu hijau terminal,
 *   label mono dominan, avatar monokrom + 1 hijau.
 *
 * Kontras pasangan kunci tiap tema terhitung lolos WCAG AA. Semua
 * Activity mengambil palet
 * aktif lewat {@link #of(Context)} dan menggambar ulang (recreate aman,
 * pool WebView tidak dibunuh) bila tema berubah saat di latar — pola
 * yang sama seperti toggle bahasa v1.0.
 */
final class Theme {

    static final String ID_PINE = "pine";
    static final String ID_WARM_PAPER = "warm-paper";
    static final String ID_MIDNIGHT_VIOLET = "midnight-violet";
    static final String ID_MONO_INK = "mono-ink";
    static final String[] IDS = {
            ID_PINE, ID_WARM_PAPER, ID_MIDNIGHT_VIOLET, ID_MONO_INK};

    private static final String PREFS = "rustiverse_settings";
    private static final String KEY_THEME = "theme";

    // Warna inti pine (juga dipakai OrbitView/RustCore lama).
    static final int INK = Color.parseColor("#10201C");       // tinta pinus
    static final int TEAL = Color.parseColor("#0E7C6B");      // aksen utama
    static final int TEAL_DARK = Color.parseColor("#0A5F52");
    static final int RUST = Color.parseColor("#A84A2D");      // aksen rust
    static final int PAPER = Color.parseColor("#F4EFE6");     // latar light
    static final int SURFACE_LIGHT = Color.parseColor("#FFFCF5");
    static final int MUTED_LIGHT = Color.parseColor("#4E5D56");
    static final int BORDER_LIGHT = Color.parseColor("#C9BBA0");
    static final int NIGHT = Color.parseColor("#0E1714");     // latar dark
    static final int SURFACE_DARK = Color.parseColor("#182420");
    static final int TEXT_DARK = Color.parseColor("#EEF3EC");
    static final int MUTED_DARK = Color.parseColor("#A9B8AE");
    static final int BORDER_DARK = Color.parseColor("#2E4038");
    static final int WARN_BG = Color.parseColor("#FDF0DC");
    static final int WARN_BORDER = Color.parseColor("#D9A441");
    static final int WARN_TEXT = Color.parseColor("#6B3A08");
    static final int WARN_BG_DARK = Color.parseColor("#2C2110");
    static final int WARN_TEXT_DARK = Color.parseColor("#F2C879");

    /** Palet avatar pine, urutan sama dengan AVATAR_PALETTE di core Rust. */
    static final int[] AVATAR_COLORS = {
            Color.parseColor("#7ED3B2"), Color.parseColor("#F2B880"),
            Color.parseColor("#F4D35E"), Color.parseColor("#A8C3E8"),
            Color.parseColor("#E8A2B8"), Color.parseColor("#B8D98A"),
            Color.parseColor("#D9B8E6"), Color.parseColor("#F0A868"),
    };

    final String id;
    final boolean dark;
    final int bg;           // --bg-app
    final int bgDeep;       // --bg-deep (header/status bar)
    final int surface;      // --surface-card
    final int text;
    final int muted;
    final int border;
    final int accent;       // --accent (tombol utama)
    final int accentInk;    // --accent-ink (teks di atas accent)
    final int accentSoft;   // --accent-soft (label mono, tautan aksen)
    final int bar;          // --bar (bar kuota sehat)
    final int barTrack;     // --bar-track
    final int low;          // --low (kuota <20% + destruktif)
    final int activeBg;     // --active-bg (kartu/baris aktif)
    final int warnBg;
    final int warnBorder;
    final int warnText;
    final int badgeBg;      // --badge-bg (badge versi)
    final int badgeInk;
    final int headerText;   // teks di atas bgDeep
    final int headerAccent; // tagline/chevron di header
    final int toggleTrack;  // trek toggle EN|ID di header
    final int toggleOff;    // teks bahasa non-aktif
    final int logo1;
    final int logo2;
    final int logo3;
    final int avatarInk;
    final int[] avatarColors;
    final int inputBg;
    final int fieldLabel;
    /** Radius permukaan khas tema (dp); pine 14 = acuan skala. */
    final int radiusDp;
    /** Radius sudut atas bottom sheet (dp). */
    final int sheetRadiusDp;
    /** Ketebalan garis tepi permukaan (dp, boleh pecahan). */
    final float borderWidthDp;
    /** true = label serif (Warm Paper), false = label mono. */
    final boolean serifLabels;

    private Theme(String id, boolean dark, int bg, int bgDeep, int surface,
                  int text, int muted, int border, int accent, int accentInk,
                  int accentSoft, int bar, int barTrack, int low, int activeBg,
                  int warnBg, int warnBorder, int warnText, int badgeBg,
                  int badgeInk, int headerText, int headerAccent,
                  int toggleTrack, int toggleOff, int logo1, int logo2,
                  int logo3, int avatarInk, int[] avatarColors, int inputBg,
                  int fieldLabel, int radiusDp, int sheetRadiusDp,
                  float borderWidthDp, boolean serifLabels) {
        this.id = id;
        this.dark = dark;
        this.bg = bg;
        this.bgDeep = bgDeep;
        this.surface = surface;
        this.text = text;
        this.muted = muted;
        this.border = border;
        this.accent = accent;
        this.accentInk = accentInk;
        this.accentSoft = accentSoft;
        this.bar = bar;
        this.barTrack = barTrack;
        this.low = low;
        this.activeBg = activeBg;
        this.warnBg = warnBg;
        this.warnBorder = warnBorder;
        this.warnText = warnText;
        this.badgeBg = badgeBg;
        this.badgeInk = badgeInk;
        this.headerText = headerText;
        this.headerAccent = headerAccent;
        this.toggleTrack = toggleTrack;
        this.toggleOff = toggleOff;
        this.logo1 = logo1;
        this.logo2 = logo2;
        this.logo3 = logo3;
        this.avatarInk = avatarInk;
        this.avatarColors = avatarColors;
        this.inputBg = inputBg;
        this.fieldLabel = fieldLabel;
        this.radiusDp = radiusDp;
        this.sheetRadiusDp = sheetRadiusDp;
        this.borderWidthDp = borderWidthDp;
        this.serifLabels = serifLabels;
    }

    /** Typeface label kecil khas tema (serif Warm Paper, mono lainnya). */
    android.graphics.Typeface labelTypeface() {
        return android.graphics.Typeface.create(
                serifLabels ? android.graphics.Typeface.SERIF
                        : android.graphics.Typeface.MONOSPACE,
                android.graphics.Typeface.BOLD);
    }

    /** Radius efektif: skala dari acuan pine 14, pill 999 tetap pill. */
    int scaledRadius(int requestedDp) {
        if (requestedDp >= 999) return 999;
        return Math.max(2, Math.round(requestedDp * radiusDp / 14f));
    }

    private static int c(String hex) {
        return Color.parseColor(hex);
    }

    /** Tema tersimpan ("pine" bila belum ada / tidak dikenal). */
    static String savedId(Context context) {
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_THEME, ID_PINE);
        for (String id : IDS) {
            if (id.equals(value)) return id;
        }
        return ID_PINE;
    }

    /** Simpan pilihan tema (persisten). */
    static void setId(Context context, String id) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_THEME, id).apply();
    }

    /** Palet aktif sesuai pilihan pengguna (pine mengikuti mode sistem). */
    static Theme of(Context context) {
        String id = savedId(context);
        switch (id) {
            case ID_WARM_PAPER:
                return warmPaper();
            case ID_MIDNIGHT_VIOLET:
                return midnightViolet();
            case ID_MONO_INK:
                return monoInk();
            default:
                int mode = context.getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK;
                return pine(mode == Configuration.UI_MODE_NIGHT_YES);
        }
    }

    /** Palet contoh untuk swatch pemilih tema (pine = terang). */
    static Theme preview(String id) {
        switch (id) {
            case ID_WARM_PAPER:
                return warmPaper();
            case ID_MIDNIGHT_VIOLET:
                return midnightViolet();
            case ID_MONO_INK:
                return monoInk();
            default:
                return pine(false);
        }
    }

    private static Theme pine(boolean dark) {
        // Perilaku lama persis: header selalu tinta pinus, badge rust,
        // permukaan mengikuti terang/gelap sistem.
        return new Theme(ID_PINE, dark,
                dark ? NIGHT : PAPER, INK,
                dark ? SURFACE_DARK : SURFACE_LIGHT,
                dark ? TEXT_DARK : INK,
                dark ? MUTED_DARK : MUTED_LIGHT,
                dark ? BORDER_DARK : BORDER_LIGHT,
                TEAL, Color.WHITE,
                dark ? c("#7ED3B2") : TEAL_DARK,
                TEAL, Color.argb(46, 0x0E, 0x7C, 0x6B),
                dark ? c("#FF9E57") : c("#B3261E"),
                dark ? c("#1E3A30") : c("#E2F2EA"),
                dark ? WARN_BG_DARK : WARN_BG, WARN_BORDER,
                dark ? WARN_TEXT_DARK : WARN_TEXT,
                RUST, Color.WHITE,
                c("#F4EFE6"), c("#7ED3B2"),
                c("#22332C"), c("#A9B8AE"),
                c("#7ED3B2"), RUST, c("#F4EFE6"),
                INK, AVATAR_COLORS,
                dark ? NIGHT : Color.WHITE,
                dark ? c("#7ED3B2") : TEAL_DARK,
                14, 20, 1f, false);
    }

    private static Theme warmPaper() {
        // Kertas editorial: krem menyeluruh, terracotta, radius lembut.
        return new Theme(ID_WARM_PAPER, false,
                c("#F6E7CC"), c("#EFD3A7"), c("#FFF9ED"),
                c("#3A2313"), c("#6E4B32"), c("#D8B98C"),
                c("#9A3F22"), c("#FFFFFF"), c("#8A3A1E"),
                c("#9A3F22"), Color.argb(46, 0x9A, 0x3F, 0x22),
                c("#B3261E"), Color.argb(31, 0x9A, 0x3F, 0x22),
                c("#FDF0DC"), c("#D9A441"), c("#6B3A08"),
                c("#9A3F22"), c("#FFFFFF"),
                c("#3A2313"), c("#8A3A1E"),
                c("#FFF9ED"), c("#6E4B32"),
                c("#9A3F22"), c("#D98E6A"), c("#3A2313"),
                c("#3A2313"),
                new int[]{c("#E8B98A"), c("#D98E6A"), c("#C9A86A"),
                        c("#A8B07E"), c("#E3C878"), c("#C97B5A"),
                        c("#B5C4A0"), c("#E0A899")},
                c("#FFF9ED"), c("#8A3A1E"),
                20, 30, 1f, true);
    }

    private static Theme midnightViolet() {
        // Malam nila pekat; aksen violet hanya latar tombol (teks putih
        // di atasnya lolos AA), teks aksen memakai soft cyan.
        return new Theme(ID_MIDNIGHT_VIOLET, true,
                c("#120E2E"), c("#0A0620"), c("#1F1849"),
                c("#F1EEFF"), c("#BDB6E6"), c("#3D3478"),
                c("#6D4DE0"), c("#FFFFFF"), c("#4DE3FF"),
                c("#4DE3FF"), Color.argb(46, 0x4D, 0xE3, 0xFF),
                c("#FF9E57"), Color.argb(56, 0x6D, 0x4D, 0xE0),
                c("#3A2A12"), c("#D9A441"), c("#FFD9A0"),
                c("#6D4DE0"), c("#FFFFFF"),
                c("#F1EEFF"), c("#4DE3FF"),
                c("#1F1849"), c("#BDB6E6"),
                c("#4DE3FF"), c("#B79CFF"), c("#F1EEFF"),
                c("#120E2E"),
                new int[]{c("#4DE3FF"), c("#B79CFF"), c("#7C9CFF"),
                        c("#FF9EC6"), c("#FFD166"), c("#8EF2C8"),
                        c("#C4B5FD"), c("#FDA4AF")},
                c("#120E2E"), c("#4DE3FF"),
                16, 24, 1f, false);
    }

    private static Theme monoInk() {
        // Hitam-putih tegas, sudut tajam, satu hijau terminal.
        return new Theme(ID_MONO_INK, true,
                c("#0A0A0A"), c("#000000"), c("#171717"),
                c("#F5F5F5"), c("#B8B8B8"), c("#383838"),
                c("#B6F09C"), c("#0A0A0A"), c("#B6F09C"),
                c("#B6F09C"), Color.argb(41, 0xFF, 0xFF, 0xFF),
                c("#FF6B57"), Color.argb(23, 0xFF, 0xFF, 0xFF),
                c("#2A1A12"), c("#8A4B2A"), c("#FFC4A3"),
                c("#B6F09C"), c("#0A0A0A"),
                c("#F5F5F5"), c("#B6F09C"),
                c("#171717"), c("#B8B8B8"),
                c("#B6F09C"), c("#F5F5F5"), c("#8A8A8A"),
                c("#0A0A0A"),
                new int[]{c("#F5F5F5"), c("#D4D4D4"), c("#B6F09C"),
                        c("#8A8A8A"), c("#E8E8E8"), c("#C2C2C2"),
                        c("#9E9E9E"), c("#F0F0F0")},
                c("#0A0A0A"), c("#B6F09C"),
                4, 6, 1.5f, false);
    }

    /** Warna avatar profil ini dalam palet tema aktif. */
    int avatarColor(String profileId) {
        int index = RustCore.colorIndex(profileId);
        return avatarColors[Math.floorMod(index, avatarColors.length)];
    }

    /** Warna status/navigation bar + ikon terang/gelap mengikuti tema. */
    void applyWindow(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(bgDeep);
        window.setNavigationBarColor(bg);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        // Header terang (warm-paper) butuh ikon status gelap; tema lain
        // headernya gelap. Pine header selalu gelap walau mode terang.
        boolean lightHeader = ID_WARM_PAPER.equals(id);
        if (lightHeader) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        if (!dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        } else {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
    }

    /**
     * Samakan dialog sistem dengan palet aktif: latar permukaan
     * tema, judul/pesan/tombol/item daftar memakai warna tema. Tanpa
     * ini dialog mengikuti terang/gelap sistem dan teks form berwarna
     * tema gelap bisa tak terbaca di dialog terang (atau sebaliknya).
     * Panggil setelah dialog.show(); mengembalikan dialog yang sama.
     */
    AlertDialog styleDialog(AlertDialog dialog, Context context) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(filled(surface, 18, context));
        }
        android.view.View title = dialog.findViewById(
                context.getResources().getIdentifier(
                        "alertTitle", "id", "android"));
        if (title instanceof android.widget.TextView) {
            ((android.widget.TextView) title).setTextColor(text);
        }
        android.view.View message = dialog.findViewById(android.R.id.message);
        if (message instanceof android.widget.TextView) {
            ((android.widget.TextView) message).setTextColor(muted);
        }
        int[] buttons = {AlertDialog.BUTTON_POSITIVE,
                AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL};
        for (int which : buttons) {
            android.widget.Button button = dialog.getButton(which);
            if (button != null) button.setTextColor(accentSoft);
        }
        android.widget.ListView list = dialog.getListView();
        if (list != null) {
            list.setBackgroundColor(surface);
            list.post(() -> {
                for (int i = 0; i < list.getChildCount(); i++) {
                    android.view.View child = list.getChildAt(i);
                    if (child instanceof android.widget.CheckedTextView) {
                        android.widget.CheckedTextView item =
                                (android.widget.CheckedTextView) child;
                        item.setTextColor(text);
                        item.setCheckMarkTintList(
                                android.content.res.ColorStateList.valueOf(accent));
                    } else if (child instanceof android.widget.TextView) {
                        ((android.widget.TextView) child).setTextColor(text);
                    }
                }
            });
        }
        return dialog;
    }

    /** Latar membulat dengan garis tepi, ciri permukaan Rustiverse. */
    GradientDrawable surface(int radiusDp, Context context) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(surface);
        d.setCornerRadius(dp(context, scaledRadius(radiusDp)));
        d.setStroke(Math.max(1, Math.round(dp(context, 1) * borderWidthDp)),
                border);
        return d;
    }

    /** Kartu profil; yang aktif/terakhir dipakai diberi aksen tema. */
    GradientDrawable card(boolean active, int radiusDp, Context context) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(active ? activeBg : surface);
        d.setCornerRadius(dp(context, scaledRadius(radiusDp)));
        d.setStroke(Math.max(1, Math.round(
                        dp(context, active ? 2 : 1) * borderWidthDp)),
                active ? accent : border);
        return d;
    }

    GradientDrawable filled(int color, int radiusDp, Context context) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(context, scaledRadius(radiusDp)));
        return d;
    }

    GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
