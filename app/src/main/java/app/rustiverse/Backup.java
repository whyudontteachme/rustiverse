package app.rustiverse;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Ekspor/impor profil + pengaturan sebagai JSON:
 * <pre>
 * {"app":"rustiverse","schema_version":1,"exported_at":"...Z",
 *  "settings":{"theme":"pine","language":"en","sort_mode":"manual"},
 *  "profiles":[{"name":"...","role":"...","task_note":"...",
 *               "label":"...","country":"...",
 *               "proxy_url":"http://host:port",
 *               "sort_order":0,"pinned":true}]}
 *
 * Schema 1 aditif dan sama persis dengan desktop Windows/macOS/
 * Linux: file lama tanpa sort_order/pinned/sort_mode tetap terbaca,
 * versi lama mengabaikan field baru itu.
 * </pre>
 *
 * Yang TIDAK PERNAH ikut: sesi login WebView, password apa pun, kode
 * supporter/tier/serial. Profil hasil impor adalah profil baru dengan
 * sesi kosong — pengguna login lagi di perangkat tujuan.
 *
 * proxy_url selalu tanpa kredensial: userinfo (user:password@) dibuang
 * saat ekspor maupun impor dan jumlahnya dilaporkan ke pengguna.
 * (Android memang menolak proxy ber-kredensial saat disimpan, ini
 * jaga-jaga untuk data lama/asing dan file impor buatan tangan.)
 * Proxy yang tetap tidak valid setelah redaksi dibuang (profilnya
 * tetap diimpor tanpa proxy), tidak pernah disimpan apa adanya.
 *
 * Impor tidak menyentuh profil lama: nama yang bentrok (dengan profil
 * ada atau sesama isi file) diganti nama "Nama (2)", "Nama (3)", ...,
 * dan batas tier saat ini tetap berlaku — profil berlebih dilewati
 * dan dilaporkan, bukan dipaksakan masuk.
 */
final class Backup {

    static final int SCHEMA_VERSION = 1;
    static final int MAX_PROFILES_PER_FILE = 200;
    static final int MAX_FILE_BYTES = 1024 * 1024;

    private Backup() {}

    // ------------------------------------------------------------------
    // Ekspor
    // ------------------------------------------------------------------

    static final class ExportResult {
        final String json;
        final int profileCount;
        /** Profil yang kredensial proxynya dibuang dari file ekspor. */
        final int proxyRedacted;
        /** Profil yang proxy-nya tidak valid dan diekspor tanpa proxy. */
        final int proxyDropped;

        ExportResult(String json, int profileCount, int proxyRedacted,
                     int proxyDropped) {
            this.json = json;
            this.profileCount = profileCount;
            this.proxyRedacted = proxyRedacted;
            this.proxyDropped = proxyDropped;
        }
    }

    static ExportResult buildExport(Context context) {
        int redacted = 0;
        int dropped = 0;
        JSONArray profiles = new JSONArray();
        List<Profiles.Profile> list = Profiles.sortedForDisplay(
                context, Profiles.load(context), "manual", null);
        int exportIndex = 0;
        for (Profiles.Profile profile : list) {
            Profiles.Meta meta = Profiles.meta(context, profile.id);
            CleanProxy clean = cleanProxy(meta.proxyUrl);
            if (clean.hadCredentials) redacted++;
            if (clean.dropped) dropped++;
            try {
                JSONObject entry = new JSONObject();
                entry.put("name", profile.name);
                entry.put("role", Profiles.sanitizeText(meta.role, 40));
                entry.put("task_note",
                        Profiles.sanitizeText(meta.taskNote, 120));
                entry.put("label", meta.proxyLabel == null
                        ? "" : meta.proxyLabel);
                entry.put("country", meta.proxyCountry == null
                        ? "" : meta.proxyCountry);
                entry.put("proxy_url", clean.url);
                entry.put("sort_order", exportIndex++);
                entry.put("pinned", meta.pinned);
                profiles.put(entry);
            } catch (JSONException ignored) {
                // JSONObject dari string biasa tidak melempar di praktik.
            }
        }
        JSONObject root = new JSONObject();
        String json;
        try {
            JSONObject settings = new JSONObject();
            settings.put("theme", Theme.savedId(context));
            settings.put("language", Strings.lang(context));
            settings.put("sort_mode", Profiles.sortMode(context));
            root.put("app", "rustiverse");
            root.put("schema_version", SCHEMA_VERSION);
            root.put("exported_at", isoNow());
            root.put("settings", settings);
            root.put("profiles", profiles);
            json = root.toString(2);
        } catch (JSONException e) {
            json = root.toString();
        }
        return new ExportResult(json, list.size(), redacted, dropped);
    }

    private static String isoNow() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    // ------------------------------------------------------------------
    // Impor: parse + validasi
    // ------------------------------------------------------------------

    /** Satu profil dari file impor yang sudah lolos validasi. */
    static final class Entry {
        final String name;
        final String role;
        final String taskNote;
        final String label;
        final String country;
        final String proxyUrl; // "" = tanpa proxy, selalu tanpa kredensial
        final boolean proxyRedacted;
        final boolean proxyDropped;
        final long sortOrder;
        final boolean pinned;

        Entry(String name, String role, String taskNote, String label,
              String country, String proxyUrl,
              boolean proxyRedacted, boolean proxyDropped,
              long sortOrder, boolean pinned) {
            this.name = name;
            this.role = role;
            this.taskNote = taskNote;
            this.label = label;
            this.country = country;
            this.proxyUrl = proxyUrl;
            this.proxyRedacted = proxyRedacted;
            this.proxyDropped = proxyDropped;
            this.sortOrder = sortOrder;
            this.pinned = pinned;
        }
    }

    static final class ParsedImport {
        String theme;    // null bila tidak ada/tidak valid di file
        String language; // null bila tidak ada/tidak valid di file
        String sortMode; // null bila tidak ada/tidak valid di file
        final List<Entry> entries = new ArrayList<>();
        /** Entri profil yang dilewati karena tidak valid. */
        int invalidCount;
    }

    /**
     * Parse + validasi ketat isi file impor. Melempar
     * IllegalArgumentException bila struktur file bukan backup
     * Rustiverse schema 1; entri profil individual yang rusak
     * dilewati dan dihitung, bukan menggagalkan seluruh impor.
     * Field asing (termasuk yang berbau sesi/password/kode supporter)
     * diabaikan total — tidak pernah dibaca apalagi diterapkan.
     */
    static ParsedImport parseImport(String json) {
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (JSONException e) {
            throw new IllegalArgumentException("not json", e);
        }
        if (!"rustiverse".equals(root.optString("app", ""))) {
            throw new IllegalArgumentException("not a rustiverse backup");
        }
        Object schema = root.opt("schema_version");
        if (!(schema instanceof Number)
                || ((Number) schema).intValue() != SCHEMA_VERSION
                || ((Number) schema).doubleValue() != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported schema_version");
        }
        JSONArray profiles = root.optJSONArray("profiles");
        if (profiles == null) {
            throw new IllegalArgumentException("profiles missing");
        }

        ParsedImport parsed = new ParsedImport();
        JSONObject settings = root.optJSONObject("settings");
        if (settings != null) {
            String theme = optStringOrNull(settings, "theme");
            if (theme != null) {
                for (String id : Theme.IDS) {
                    if (id.equals(theme)) parsed.theme = theme;
                }
            }
            String language = optStringOrNull(settings, "language");
            if ("en".equals(language) || "id".equals(language)) {
                parsed.language = language;
            }
            String sortMode = optStringOrNull(settings, "sort_mode");
            if (sortMode != null) {
                for (String known : Profiles.SORT_MODES) {
                    if (known.equals(sortMode)) parsed.sortMode = sortMode;
                }
            }
        }

        for (int i = 0; i < profiles.length(); i++) {
            if (parsed.entries.size() + parsed.invalidCount
                    >= MAX_PROFILES_PER_FILE) {
                parsed.invalidCount++;
                continue;
            }
            JSONObject entry = profiles.optJSONObject(i);
            if (entry == null) {
                parsed.invalidCount++;
                continue;
            }
            String rawName = optStringOrNull(entry, "name");
            String name = rawName == null
                    ? null : RustCore.normalizeName(rawName);
            String role = optStringOrNull(entry, "role");
            String taskNote = optStringOrNull(entry, "task_note");
            String label = optStringOrNull(entry, "label");
            String country = optStringOrNull(entry, "country");
            String proxyUrl = optStringOrNull(entry, "proxy_url");
            Object rawOrder = entry.opt("sort_order");
            Object rawPinned = entry.opt("pinned");
            long sortOrder = i;
            boolean pinned = false;
            boolean orderValid = true;
            if (rawOrder != null) {
                if (rawOrder instanceof Number
                        && ((Number) rawOrder).doubleValue()
                            == Math.floor(((Number) rawOrder).doubleValue())
                        && ((Number) rawOrder).longValue() >= 0
                        && ((Number) rawOrder).longValue() <= 100000) {
                    sortOrder = ((Number) rawOrder).longValue();
                } else {
                    orderValid = false;
                }
            }
            if (rawPinned != null) {
                if (rawPinned instanceof Boolean) {
                    pinned = (Boolean) rawPinned;
                } else {
                    orderValid = false;
                }
            }
            // Field yang ada tapi bukan string = entri rusak.
            if (name == null
                    || (entry.has("role") && role == null)
                    || (entry.has("task_note") && taskNote == null)
                    || (entry.has("label") && label == null)
                    || (entry.has("country") && country == null)
                    || (entry.has("proxy_url") && proxyUrl == null)
                    || !orderValid) {
                parsed.invalidCount++;
                continue;
            }
            CleanProxy clean = cleanProxy(proxyUrl == null ? "" : proxyUrl);
            parsed.entries.add(new Entry(name,
                    sanitizeText(role, 40), sanitizeText(taskNote, 120),
                    sanitizeText(label, 60), sanitizeText(country, 40),
                    clean.url, clean.hadCredentials, clean.dropped,
                    sortOrder, pinned));
        }
        // File ekspor sudah urut manual; sort_order/pinned membuat
        // urutan itu eksplisit. File lama memakai indeks file.
        parsed.entries.sort((a, b) -> {
            int pinned = Boolean.compare(b.pinned, a.pinned);
            return pinned != 0 ? pinned
                    : Long.compare(a.sortOrder, b.sortOrder);
        });
        return parsed;
    }

    private static String optStringOrNull(JSONObject object, String key) {
        Object value = object.opt(key);
        return value instanceof String ? (String) value : null;
    }

    /** Rapikan teks bebas label/negara: tanpa kontrol, dibatasi panjang. */
    static String sanitizeText(String raw, int maxLength) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("\\p{Cntrl}", " ")
                .trim().replaceAll("\\s+", " ");
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength).trim();
        }
        return cleaned;
    }

    // ------------------------------------------------------------------
    // Proxy: redaksi kredensial + validasi (murni, bisa disimulasikan)
    // ------------------------------------------------------------------

    static final class CleanProxy {
        final String url; // kanonis scheme://host:port, atau ""
        final boolean hadCredentials;
        final boolean dropped; // ada isinya tapi tidak valid -> dibuang

        CleanProxy(String url, boolean hadCredentials, boolean dropped) {
            this.url = url;
            this.hadCredentials = hadCredentials;
            this.dropped = dropped;
        }
    }

    /**
     * Buang userinfo dari URL proxy lalu validasi dengan aturan yang
     * sama seperti dialog rute (Proxy.parse). Hasil tidak pernah
     * mengandung kredensial; yang tidak valid menjadi "" + dropped.
     */
    static CleanProxy cleanProxy(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return new CleanProxy("", false, false);
        }
        String value = raw.trim();
        boolean hadCredentials = false;
        int schemeEnd = value.indexOf("://");
        int at = value.lastIndexOf('@');
        if (schemeEnd > 0 && at > schemeEnd + 3) {
            hadCredentials = true;
            value = value.substring(0, schemeEnd + 3)
                    + value.substring(at + 1);
        }
        Proxy.ParseResult parsed = Proxy.parse(value);
        if (parsed.errorKey != null || parsed.empty) {
            return new CleanProxy("", hadCredentials, true);
        }
        return new CleanProxy(parsed.parsed.url(), hadCredentials, false);
    }

    // ------------------------------------------------------------------
    // Impor: rencana (murni) + terapkan
    // ------------------------------------------------------------------

    static final class PlannedEntry {
        final Entry entry;
        final String finalName;
        final boolean renamed;

        PlannedEntry(Entry entry, String finalName, boolean renamed) {
            this.entry = entry;
            this.finalName = finalName;
            this.renamed = renamed;
        }
    }

    static final class Plan {
        final List<PlannedEntry> toAdd = new ArrayList<>();
        int skippedLimit;
    }

    /**
     * Rencanakan impor tanpa menyentuh penyimpanan: nama bentrok
     * diganti "Nama (2)"/"(3)"/... (tetap dalam batas 40 karakter
     * nama profil), dan penambahan berhenti di batas tier — sisanya
     * dihitung skippedLimit. existingKeys = RustCore.duplicateKey
     * semua profil yang sudah ada.
     */
    static Plan planImport(List<Entry> entries, Set<String> existingKeys,
                           int currentCount, int limit) {
        Plan plan = new Plan();
        Set<String> taken = new HashSet<>(existingKeys);
        int count = currentCount;
        for (Entry entry : entries) {
            if (count >= limit) {
                plan.skippedLimit++;
                continue;
            }
            String finalName = entry.name;
            boolean renamed = false;
            if (taken.contains(RustCore.duplicateKey(finalName))) {
                renamed = true;
                for (int n = 2; ; n++) {
                    String suffix = " (" + n + ")";
                    String base = entry.name;
                    int maxBase = 40 - suffix.length();
                    if (base.length() > maxBase) {
                        base = base.substring(0, maxBase).trim();
                    }
                    finalName = base + suffix;
                    if (!taken.contains(RustCore.duplicateKey(finalName))) {
                        break;
                    }
                }
            }
            taken.add(RustCore.duplicateKey(finalName));
            plan.toAdd.add(new PlannedEntry(entry, finalName, renamed));
            count++;
        }
        return plan;
    }

    static final class Summary {
        int added;
        int renamed;
        int skippedLimit;
        int skippedInvalid;
        int proxyRedacted;
        int proxyDropped;
        boolean settingsApplied;
        final List<String> renamedNames = new ArrayList<>();
    }

    /**
     * Terapkan hasil parse: buat profil baru (sesi kosong) + metadata
     * rute, lalu tema/bahasa bila valid. Profil lama, sesi, dan tier
     * supporter tidak disentuh. Batas tier dibaca ulang di sini.
     */
    static Summary applyImport(Context context, ParsedImport parsed) {
        Summary summary = new Summary();
        summary.skippedInvalid = parsed.invalidCount;

        List<Profiles.Profile> existing = Profiles.load(context);
        Set<String> existingKeys = new HashSet<>();
        for (Profiles.Profile profile : existing) {
            String key = RustCore.duplicateKey(profile.name);
            if (key != null) existingKeys.add(key);
        }
        Plan plan = planImport(parsed.entries, existingKeys,
                existing.size(), Supporter.limit(context));
        summary.skippedLimit = plan.skippedLimit;

        Profiles.ensureOrder(context, existing);
        long importBaseOrder = 0;
        for (Profiles.Profile profile : existing) {
            importBaseOrder = Math.max(importBaseOrder,
                    Profiles.meta(context, profile.id).sortOrder + 1);
        }
        int importIndex = 0;
        for (PlannedEntry planned : plan.toAdd) {
            Profiles.Profile created = Profiles.add(context,
                    planned.finalName);
            Profiles.Meta meta = new Profiles.Meta();
            meta.role = planned.entry.role;
            meta.taskNote = planned.entry.taskNote;
            meta.proxyUrl = planned.entry.proxyUrl;
            meta.proxyLabel = planned.entry.label;
            meta.proxyCountry = planned.entry.country;
            // Menempel setelah profil existing di grup pinnya;
            // urutan relatif + pin dari file dipertahankan.
            meta.sortOrder = importBaseOrder + importIndex++;
            meta.pinned = planned.entry.pinned;
            Profiles.saveMeta(context, created.id, meta);
            summary.added++;
            if (planned.renamed) {
                summary.renamed++;
                summary.renamedNames.add(planned.finalName);
            }
            if (planned.entry.proxyRedacted) summary.proxyRedacted++;
            if (planned.entry.proxyDropped) summary.proxyDropped++;
        }

        if (parsed.theme != null) {
            Theme.setId(context, parsed.theme);
            summary.settingsApplied = true;
        }
        if (parsed.language != null) {
            Strings.setLang(context, "id".equals(parsed.language));
            summary.settingsApplied = true;
        }
        if (parsed.sortMode != null) {
            Profiles.setSortMode(context, parsed.sortMode);
            summary.settingsApplied = true;
        }
        return summary;
    }
}
