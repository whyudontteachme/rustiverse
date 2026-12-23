package app.rustiverse;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Layar Tim Profil (tahap 4): kartu semua profil untuk semua
 * pengguna, tanpa gating supporter. Avatar inisial, nama, peran,
 * status heuristik aktivitas (Aktif/Idle/Tidur), catatan tugas
 * manual, dan rute Direct/VPN. Ketuk kartu membuka profil itu di
 * WebActivity yang sama seperti daftar profil (sesi WebView per
 * profil dipertahankan pool, tanpa login ulang).
 *
 * Status jujur heuristik aktivitas halaman (lihat ActivityTracker);
 * isi chat tidak dibaca dan akun lain tidak diorkestrasi — tiap
 * akun tetap pegang kendali sendiri.
 */
public class TeamActivity extends Activity {

    private Theme theme;
    private String lang;
    private String themeId;
    private LinearLayout body;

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
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(this, 20);
        body.setPadding(pad, Theme.dp(this, 16), pad, Theme.dp(this, 28));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!Strings.lang(this).equals(lang)
                || !Theme.savedId(this).equals(themeId)) {
            recreate();
            return;
        }
        // Status heuristik bisa berubah selagi layar ini di latar.
        render();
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
        back.setContentDescription(Strings.t(this, "team_back_cd"));
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text(Strings.t(this, "team_title"), 22,
                theme.headerText, true));
        TextView sub = monoLabel(Strings.t(this, "team_subtitle"));
        sub.setTextColor(theme.headerAccent);
        titles.addView(sub);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return header;
    }

    private void render() {
        if (body == null) return;
        body.removeAllViews();

        TextView intro = text(Strings.t(this, "team_intro"), 15,
                theme.muted, false);
        intro.setLineSpacing(0, 1.3f);
        body.addView(intro);

        List<Profiles.Profile> profiles = Profiles.load(this);
        profiles.sort((a, b) -> a.name.compareToIgnoreCase(b.name));

        int active = 0;
        int idle = 0;
        int sleeping = 0;
        for (Profiles.Profile p : profiles) {
            String status = statusOf(p);
            if ("active".equals(status)) active++;
            else if ("sleeping".equals(status)) sleeping++;
            else idle++;
        }

        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, Theme.dp(this, 14), 0, Theme.dp(this, 4));
        chips.addView(chip(Strings.f(this, "team_summary_profiles",
                profiles.size())));
        chips.addView(chip(Strings.f(this, "team_summary_active", active)));
        chips.addView(chip(Strings.f(this, "team_summary_idle", idle)));
        chips.addView(chip(Strings.f(this, "team_summary_sleeping",
                sleeping)));
        chipsScroll.addView(chips);
        body.addView(chipsScroll);

        if (profiles.isEmpty()) {
            TextView empty = text(Strings.t(this, "team_empty"), 15,
                    theme.muted, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.3f);
            empty.setPadding(Theme.dp(this, 16), Theme.dp(this, 28),
                    Theme.dp(this, 16), Theme.dp(this, 28));
            empty.setBackground(theme.surface(18, this));
            LinearLayout.LayoutParams ep = matchWrap();
            ep.topMargin = Theme.dp(this, 12);
            body.addView(empty, ep);
        } else {
            // Dua kolom di layar lebar (tablet/landscape), satu kolom
            // di HP supaya kartu tetap lega dan bisa diketuk.
            int widthDp = getResources().getConfiguration().screenWidthDp;
            int columns = widthDp >= 600 ? 2 : 1;
            for (int i = 0; i < profiles.size(); i += columns) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < columns; c++) {
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                    if (c > 0) cp.leftMargin = Theme.dp(this, 10);
                    if (i + c < profiles.size()) {
                        row.addView(teamCard(profiles.get(i + c)), cp);
                    } else {
                        row.addView(new View(this), cp);
                    }
                }
                LinearLayout.LayoutParams rp = matchWrap();
                rp.topMargin = Theme.dp(this, 10);
                body.addView(row, rp);
            }
        }

        TextView note = text(Strings.t(this, "team_note"), 13,
                theme.muted, false);
        note.setLineSpacing(0, 1.35f);
        note.setPadding(0, Theme.dp(this, 18), 0, 0);
        body.addView(note);
    }

    private String statusOf(Profiles.Profile p) {
        if (WebViewPool.isSleeping(p.id)) return "sleeping";
        return ActivityTracker.statusFor(p.id, false);
    }

    private View chip(String label) {
        TextView chip = text(label, 13, theme.muted, true);
        chip.setPadding(Theme.dp(this, 12), Theme.dp(this, 8),
                Theme.dp(this, 12), Theme.dp(this, 8));
        chip.setBackground(theme.surface(12, this));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.rightMargin = Theme.dp(this, 8);
        chip.setLayoutParams(cp);
        return chip;
    }

    private View teamCard(Profiles.Profile p) {
        Profiles.Meta meta = Profiles.meta(this, p.id);
        String status = statusOf(p);
        boolean sleeping = "sleeping".equals(status);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dp(this, 16), Theme.dp(this, 16),
                Theme.dp(this, 16), Theme.dp(this, 14));
        card.setBackground(theme.surface(18, this));
        card.setContentDescription(Strings.f(this, "team_card_cd", p.name));
        card.setOnClickListener(v -> openProfile(p));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.TOP);
        FrameLayout avatar = new FrameLayout(this);
        avatar.setBackground(theme.filled(theme.avatarColor(p.id), 14, this));
        TextView initials = text(RustCore.initials(p.name), 17,
                theme.avatarInk, true);
        initials.setGravity(Gravity.CENTER);
        avatar.addView(initials, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (sleeping) avatar.setAlpha(0.55f);
        head.addView(avatar, new LinearLayout.LayoutParams(
                Theme.dp(this, 48), Theme.dp(this, 48)));

        View spacer = new View(this);
        head.addView(spacer, new LinearLayout.LayoutParams(
                0, 1, 1f));
        head.addView(statusPill(status));
        card.addView(head);

        TextView name = text(p.name, 18, theme.text, true);
        name.setPadding(0, Theme.dp(this, 12), 0, 0);
        if (sleeping) name.setAlpha(0.55f);
        card.addView(name);

        boolean hasRole = !meta.role.isEmpty();
        TextView role = text(hasRole ? meta.role
                : Strings.t(this, "team_no_role"), 14,
                hasRole ? theme.accentSoft : theme.muted, hasRole);
        if (!hasRole) role.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        role.setPadding(0, Theme.dp(this, 2), 0, 0);
        card.addView(role);

        boolean hasTask = !meta.taskNote.isEmpty();
        TextView task = text(hasTask ? meta.taskNote
                : Strings.t(this, "team_no_task"), 14, theme.muted, false);
        if (!hasTask) task.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        task.setLineSpacing(0, 1.3f);
        task.setPadding(0, Theme.dp(this, 8), 0, 0);
        card.addView(task);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Theme.dp(this, 14), 0, 0);
        TextView route = text(meta.routeLabel(this), 13,
                meta.hasProxy() ? theme.accentSoft : theme.muted, true);
        route.setSingleLine(true);
        route.setEllipsize(android.text.TextUtils.TruncateAt.END);
        foot.addView(route, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView open = text(Strings.t(this, "team_open"), 14,
                theme.accentSoft, true);
        foot.addView(open);
        card.addView(foot);
        return card;
    }

    private View statusPill(String status) {
        String label = Strings.t(this,
                "active".equals(status) ? "activity_active"
                        : "sleeping".equals(status)
                            ? "activity_sleeping" : "activity_idle");
        int color = "active".equals(status) ? Color.rgb(29, 122, 58)
                : "sleeping".equals(status) ? theme.muted
                        : Color.rgb(138, 98, 0);
        TextView pill = text("● " + label, 12, color, true);
        pill.setPadding(Theme.dp(this, 10), Theme.dp(this, 4),
                Theme.dp(this, 10), Theme.dp(this, 4));
        int bg = Color.argb(34, Color.red(color), Color.green(color),
                Color.blue(color));
        pill.setBackground(theme.filled(bg, 999, this));
        return pill;
    }

    private void openProfile(Profiles.Profile p) {
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_PROFILE_ID, p.id);
        i.putExtra(WebActivity.EXTRA_PROFILE_NAME, p.name);
        i.putExtra(WebActivity.EXTRA_WEBVIEW_PROFILE,
                p.webViewProfileName());
        startActivity(i);
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private TextView monoLabel(String value) {
        TextView view = text(value, 11, theme.muted, true);
        view.setTypeface(theme.labelTypeface());
        view.setLetterSpacing(0.12f);
        return view;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
