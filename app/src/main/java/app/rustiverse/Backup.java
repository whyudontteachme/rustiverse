package app.rustiverse;

import android.content.Context;
import android.webkit.CookieManager;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * Ekspor polos TIDAK PERNAH membawa sesi login WebView, password apa
 * pun, atau kode supporter/tier/serial. Sesi hanya ikut lewat ekspor
 * terenkripsi (.rvsx, lihat EncryptedBackup) bila pengguna memilihnya:
 * dokumen plaintext di dalam envelope lalu punya root
 * "sessions_included":true dan per profil "session_cookies" berisi
 * cookie HANYA domain muse.ai/.muse.ai/auth.meta.com/.auth.meta.com.
 * Plaintext bersesi tidak pernah ditulis ke file apa adanya.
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
        /** Dokumen polos, atau teks envelope .rvsx untuk ekspor terenkripsi. */
        final String json;
        final int profileCount;
        /** Profil yang kredensial proxynya dibuang dari file ekspor. */
        final int proxyRedacted;
        /** Profil yang proxy-nya tidak valid dan diekspor tanpa proxy. */
        final int proxyDropped;
        /** Pengguna meminta sesi ikut (hanya ekspor terenkripsi). */
        final boolean sessionsIncluded;
        /** Profil yang benar-benar membawa cookie sesi di file. */
        final int profilesWithSessions;
        /** Profil tanpa cookie sesi di file (kosong/gagal baca/tidak diminta). */
        final int profilesWithoutSessions;

        ExportResult(String json, int profileCount, int proxyRedacted,
                     int proxyDropped) {
            this(json, profileCount, proxyRedacted, proxyDropped,
                    false, 0, profileCount);
        }

        ExportResult(String json, int profileCount, int proxyRedacted,
                     int proxyDropped, boolean sessionsIncluded,
                     int profilesWithSessions, int profilesWithoutSessions) {
            this.json = json;
            this.profileCount = profileCount;
            this.proxyRedacted = proxyRedacted;
            this.proxyDropped = proxyDropped;
            this.sessionsIncluded = sessionsIncluded;
            this.profilesWithSessions = profilesWithSessions;
            this.profilesWithoutSessions = profilesWithoutSessions;
        }
    }

    static ExportResult buildExport(Context context) {
        return buildExportDocument(context, false);
    }

    /**
     * Bangun dokumen ekspor schema 1. includeSessions=true membaca
     * cookie sesi per profil dan menyertakannya sebagai
     * session_cookies — hasil plaintext-nya HANYA boleh langsung
     * dienkripsi (EncryptedBackup.buildEncryptedExport), tidak
     * pernah ditulis ke file. Profil yang cookie-nya kosong/gagal
     * dibaca dihitung profilesWithoutSessions, bukan diklaim ikut.
     * Multi-profile tidak didukung perangkat = sesi per profil tidak
     * bisa dibaca jujur (CookieManager global tercampur), semua
     * profil dihitung without.
     */
    static ExportResult buildExportDocument(Context context,
                                            boolean includeSessions) {
        int redacted = 0;
        int dropped = 0;
        int withSessions = 0;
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
                if (includeSessions) {
                    List<SessionCookie> cookies =
                            readSessionCookies(profile);
                    if (!cookies.isEmpty()) {
                        JSONArray cookieArray = new JSONArray();
                        for (SessionCookie cookie : cookies) {
                            cookieArray.put(cookie.toJson());
                        }
                        entry.put("session_cookies", cookieArray);
                        withSessions++;
                    }
                }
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
            root.put("sessions_included", includeSessions);
            root.put("exported_at", isoNow());
            root.put("settings", settings);
            root.put("profiles", profiles);
            json = root.toString(2);
        } catch (JSONException e) {
            json = root.toString();
        }
        return new ExportResult(json, list.size(), redacted, dropped,
                includeSessions, withSessions, list.size() - withSessions);
    }

    private static String isoNow() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    // ------------------------------------------------------------------
    // Cookie sesi (hanya di dalam ekspor terenkripsi)
    // ------------------------------------------------------------------

    static final int MAX_COOKIES_PER_PROFILE = 256;
    private static final int MAX_COOKIE_NAME_LENGTH = 256;
    private static final int MAX_COOKIE_VALUE_LENGTH = 16384;
    private static final int MAX_COOKIE_TOTAL_LENGTH = 512 * 1024;
    private static final int MAX_COOKIE_PATH_LENGTH = 1024;
    /** Cookie kedaluwarsa lebih dari ~10 tahun dianggap tidak wajar. */
    private static final long MAX_COOKIE_FUTURE_SECS = 10L * 366 * 24 * 3600;

    /**
     * Satu cookie sesi dalam dokumen ekspor terenkripsi; bentuk JSON
     * sama persis dengan desktop:
     * {name,value,domain,path,expires_unix|null,secure,http_only,
     * same_site|null}.
     */
    static final class SessionCookie {
        final String name;
        final String value;
        final String domain;
        final String path;
        final Long expiresUnix; // null = cookie sesi
        final boolean secure;
        final boolean httpOnly;
        final String sameSite; // "strict"/"lax"/"none" atau null

        SessionCookie(String name, String value, String domain, String path,
                      Long expiresUnix, boolean secure, boolean httpOnly,
                      String sameSite) {
            this.name = name;
            this.value = value;
            this.domain = domain;
            this.path = path;
            this.expiresUnix = expiresUnix;
            this.secure = secure;
            this.httpOnly = httpOnly;
            this.sameSite = sameSite;
        }

        JSONObject toJson() throws JSONException {
            JSONObject object = new JSONObject();
            object.put("name", name);
            object.put("value", value);
            object.put("domain", domain);
            object.put("path", path);
            object.put("expires_unix",
                    expiresUnix == null ? JSONObject.NULL : expiresUnix);
            object.put("secure", secure);
            object.put("http_only", httpOnly);
            object.put("same_site",
                    sameSite == null ? JSONObject.NULL : sameSite);
            return object;
        }
    }

    /**
     * Domain cookie yang boleh ikut ekspor/impor sesi, persis empat
     * bentuk ini (case-insensitive). Subdomain lain ditolak; filter
     * yang sama dipakai jalur baca maupun pasang, jadi file buatan
     * tangan tidak bisa menanam cookie domain lain.
     */
    static boolean cookieDomainAllowed(String domain) {
        if (domain == null) return false;
        String normalized = domain.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("muse.ai")
                || normalized.equals(".muse.ai")
                || normalized.equals("auth.meta.com")
                || normalized.equals(".auth.meta.com");
    }

    private static boolean cookieNameValid(String name) {
        if (name == null || name.isEmpty()
                || name.length() > MAX_COOKIE_NAME_LENGTH) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
            if (!ok) return false;
        }
        return true;
    }

    private static boolean cookieValueValid(String value) {
        if (value == null || value.length() > MAX_COOKIE_VALUE_LENGTH
                || !value.trim().equals(value)) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7f || c == ';') return false;
        }
        return true;
    }

    private static boolean cookiePathValid(String path) {
        if (path == null || !path.startsWith("/")
                || path.length() > MAX_COOKIE_PATH_LENGTH) {
            return false;
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 0x20 || c == 0x7f || c == ';' || c == ' ') return false;
        }
        return true;
    }

    /**
     * Saring + normalisasi cookie dari sumber mana pun (CookieManager
     * saat ekspor, file impor saat pasang), cermin
     * sanitize_session_cookies desktop: allowlist domain, atribut
     * wajar, belum kedaluwarsa, dedupe (name,domain,path) terakhir
     * menang, urutan deterministik, jumlah/ukuran dibatasi.
     */
    static List<SessionCookie> sanitizeSessionCookies(
            List<SessionCookie> cookies, long nowUnix) {
        Map<String, SessionCookie> byKey = new LinkedHashMap<>();
        for (SessionCookie raw : cookies) {
            if (raw == null || raw.domain == null) continue;
            String domain = raw.domain.trim().toLowerCase(Locale.ROOT);
            if (!cookieDomainAllowed(domain)
                    || !cookieNameValid(raw.name)
                    || !cookieValueValid(raw.value)) {
                continue;
            }
            String path = raw.path == null || raw.path.isEmpty()
                    ? "/" : raw.path;
            if (!cookiePathValid(path)) continue;
            if (raw.expiresUnix != null
                    && (raw.expiresUnix <= nowUnix
                            || raw.expiresUnix
                                    > nowUnix + MAX_COOKIE_FUTURE_SECS)) {
                continue;
            }
            String sameSite = null;
            if (raw.sameSite != null) {
                String normalized =
                        raw.sameSite.trim().toLowerCase(Locale.ROOT);
                if (normalized.equals("strict") || normalized.equals("lax")
                        || normalized.equals("none")) {
                    sameSite = normalized;
                }
            }
            SessionCookie cookie = new SessionCookie(raw.name, raw.value,
                    domain, path, raw.expiresUnix, raw.secure,
                    raw.httpOnly, sameSite);
            byKey.put(cookie.name + "\0" + cookie.domain + "\0" + cookie.path,
                    cookie);
        }
        List<SessionCookie> out = new ArrayList<>(byKey.values());
        out.sort((a, b) -> {
            int domain = a.domain.compareTo(b.domain);
            if (domain != 0) return domain;
            int name = a.name.compareTo(b.name);
            return name != 0 ? name : a.path.compareTo(b.path);
        });
        if (out.size() > MAX_COOKIES_PER_PROFILE) {
            out = new ArrayList<>(
                    out.subList(0, MAX_COOKIES_PER_PROFILE));
        }
        List<SessionCookie> capped = new ArrayList<>();
        long total = 0;
        for (SessionCookie cookie : out) {
            total += cookie.name.length() + cookie.value.length();
            if (total > MAX_COOKIE_TOTAL_LENGTH) break;
            capped.add(cookie);
        }
        return capped;
    }

    /**
     * Baca cookie sesi satu profil dari CookieManager profil WebView
     * pemiliknya. Android hanya memberi pasangan name=value lewat
     * getCookie(url) — atribut asli (Domain/Path/Expires/HttpOnly/
     * SameSite) TIDAK tersedia. Atribut disintesis jujur: domain =
     * host URL query (host-only, lebih sempit dari domain-cookie
     * .muse.ai aslinya), path "/", secure true, http_only false,
     * same_site null, tanpa kedaluwarsa (cookie persisten jadi
     * cookie sesi di tujuan). Konsekuensi: cookie hasil ekspor
     * Android yang dipasang ulang bisa terbaca JavaScript origin itu
     * (HttpOnly hilang) dan bisa hilang saat WebView ditutup penuh;
     * login tetap terbawa selama cookie-nya masih diterima server.
     * Multi-profile tidak didukung / profil WebView belum ada /
     * error apa pun = daftar kosong (dihitung without, bukan gagal
     * ekspor). CookieManager global tidak pernah dibaca di sini:
     * isinya bisa milik profil lain.
     */
    private static List<SessionCookie> readSessionCookies(
            Profiles.Profile profile) {
        if (!MainActivity.multiProfileSupported()) {
            return Collections.emptyList();
        }
        try {
            Profile webViewProfile = ProfileStore.getInstance()
                    .getProfile(profile.webViewProfileName());
            if (webViewProfile == null) return Collections.emptyList();
            CookieManager manager = webViewProfile.getCookieManager();
            List<SessionCookie> collected = new ArrayList<>();
            String[][] urls = {
                    {"https://muse.ai/", "muse.ai"},
                    {"https://auth.meta.com/", "auth.meta.com"}};
            for (String[] url : urls) {
                collected.addAll(parseCookieHeader(
                        manager.getCookie(url[0]), url[1]));
            }
            return sanitizeSessionCookies(collected,
                    System.currentTimeMillis() / 1000);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /** Parse header "name=value; name2=value2" dari getCookie. */
    static List<SessionCookie> parseCookieHeader(String header,
                                                 String domain) {
        List<SessionCookie> out = new ArrayList<>();
        if (header == null) return out;
        for (String part : header.split(";")) {
            String pair = part.trim();
            int equals = pair.indexOf('=');
            if (equals <= 0) continue;
            String name = pair.substring(0, equals).trim();
            String value = pair.substring(equals + 1).trim();
            out.add(new SessionCookie(name, value, domain, "/",
                    null, true, false, null));
        }
        return out;
    }

    /** Parse array session_cookies file impor; cookie rusak dibuang. */
    private static List<SessionCookie> parseSessionCookies(
            JSONArray array, long nowUnix) {
        if (array == null) return Collections.emptyList();
        List<SessionCookie> collected = new ArrayList<>();
        int limit = Math.min(array.length(), 4096);
        for (int i = 0; i < limit; i++) {
            JSONObject object = array.optJSONObject(i);
            if (object == null) continue;
            String name = optStringOrNull(object, "name");
            String value = optStringOrNull(object, "value");
            String domain = optStringOrNull(object, "domain");
            if (name == null || value == null || domain == null) continue;
            String path = optStringOrNull(object, "path");
            Long expiresUnix = null;
            Object rawExpires = object.opt("expires_unix");
            if (rawExpires instanceof Number) {
                double asDouble = ((Number) rawExpires).doubleValue();
                if (asDouble != Math.floor(asDouble)) continue;
                expiresUnix = ((Number) rawExpires).longValue();
            } else if (rawExpires != null
                    && rawExpires != JSONObject.NULL) {
                continue;
            }
            collected.add(new SessionCookie(name, value, domain,
                    path == null ? "/" : path, expiresUnix,
                    object.optBoolean("secure", false),
                    object.optBoolean("http_only", false),
                    optStringOrNull(object, "same_site")));
        }
        return sanitizeSessionCookies(collected, nowUnix);
    }

    /**
     * Pasang cookie sesi ke profil yang baru dibuat, best-effort per
     * cookie. Multi-profile tidak didukung = false jujur (profil
     * tetap terimpor; CookieManager global tidak disentuh supaya
     * sesi tidak tercampur ke profil lain). setCookie Android tidak
     * memberi konfirmasi per cookie, jadi true berarti semua panggilan
     * diterima API tanpa exception, bukan bukti server menerima sesi.
     */
    private static boolean installSessionCookies(
            Profiles.Profile created, List<SessionCookie> cookies) {
        List<SessionCookie> sanitized = sanitizeSessionCookies(cookies,
                System.currentTimeMillis() / 1000);
        if (sanitized.isEmpty() || !MainActivity.multiProfileSupported()) {
            return false;
        }
        try {
            Profile webViewProfile = ProfileStore.getInstance()
                    .getOrCreateProfile(created.webViewProfileName());
            if (webViewProfile == null) return false;
            CookieManager manager = webViewProfile.getCookieManager();
            boolean ok = true;
            for (SessionCookie cookie : sanitized) {
                try {
                    manager.setCookie(cookieInstallUrl(cookie),
                            cookieSetValue(cookie));
                } catch (Exception e) {
                    ok = false;
                }
            }
            try {
                manager.flush();
            } catch (Exception ignored) {
                // Flush gagal tidak membatalkan cookie yang terpasang.
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    private static String cookieInstallUrl(SessionCookie cookie) {
        String host = cookie.domain.startsWith(".")
                ? cookie.domain.substring(1) : cookie.domain;
        return "https://" + host + cookie.path;
    }

    /**
     * String Set-Cookie untuk CookieManager.setCookie. Domain attr
     * hanya untuk domain-cookie (titik depan); host-only dipertahankan
     * dengan mengandalkan host URL, tidak dilebarkan jadi
     * domain-cookie.
     */
    static String cookieSetValue(SessionCookie cookie) {
        StringBuilder value = new StringBuilder();
        value.append(cookie.name).append('=').append(cookie.value);
        value.append("; Path=").append(cookie.path);
        if (cookie.domain.startsWith(".")) {
            value.append("; Domain=").append(cookie.domain);
        }
        if (cookie.expiresUnix != null) {
            SimpleDateFormat format = new SimpleDateFormat(
                    "EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            value.append("; Expires=")
                    .append(format.format(new Date(cookie.expiresUnix * 1000)));
        }
        if (cookie.secure || "none".equals(cookie.sameSite)) {
            value.append("; Secure");
        }
        if (cookie.httpOnly) value.append("; HttpOnly");
        if (cookie.sameSite != null) {
            value.append("; SameSite=")
                    .append(Character.toUpperCase(cookie.sameSite.charAt(0)))
                    .append(cookie.sameSite.substring(1));
        }
        return value.toString();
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
        /** Cookie sesi tersaring domain; kosong = tanpa sesi. */
        final List<SessionCookie> sessionCookies;

        Entry(String name, String role, String taskNote, String label,
              String country, String proxyUrl,
              boolean proxyRedacted, boolean proxyDropped,
              long sortOrder, boolean pinned,
              List<SessionCookie> sessionCookies) {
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
            this.sessionCookies = sessionCookies == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(sessionCookies);
        }

        boolean hasSession() {
            return !sessionCookies.isEmpty();
        }
    }

    static final class ParsedImport {
        String theme;    // null bila tidak ada/tidak valid di file
        String language; // null bila tidak ada/tidak valid di file
        String sortMode; // null bila tidak ada/tidak valid di file
        /** File menyatakan sesi disertakan (root sessions_included). */
        boolean sessionsIncluded;
        final List<Entry> entries = new ArrayList<>();
        /** Entri profil yang dilewati karena tidak valid. */
        int invalidCount;
    }

    /**
     * Parse + validasi ketat isi file impor. Melempar
     * IllegalArgumentException bila struktur file bukan backup
     * Rustiverse schema 1; entri profil individual yang rusak
     * dilewati dan dihitung, bukan menggagalkan seluruh impor.
     * Field asing (termasuk password/kode supporter) diabaikan total.
     * session_cookies hanya dibaca dari plaintext hasil dekripsi
     * envelope .rvsx dan selalu disaring allowlist domain
     * muse.ai/auth.meta.com sebelum diterapkan.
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
        parsed.sessionsIncluded = root.optBoolean("sessions_included", false);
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
                    sortOrder, pinned,
                    parseSessionCookies(
                            entry.optJSONArray("session_cookies"),
                            System.currentTimeMillis() / 1000)));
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
        /** Profil ditambahkan yang cookie sesinya terpasang. */
        int sessionsRestored;
        /** Profil ditambahkan yang sesinya gagal dipasang (termasuk
         *  multi-profile tidak didukung perangkat). */
        int sessionsFailed;
        boolean settingsApplied;
        final List<String> renamedNames = new ArrayList<>();
    }

    /**
     * Terapkan hasil parse: buat profil baru + metadata rute, pasang
     * cookie sesi per profil best-effort bila file membawanya (hanya
     * dari envelope terenkripsi), lalu tema/bahasa/sort bila valid.
     * Profil lama dan tier supporter tidak disentuh. Batas tier
     * dibaca ulang di sini; profil yang dilewati batas tidak dicoba
     * dipasang sesinya.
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
            if (!planned.entry.sessionCookies.isEmpty()) {
                if (installSessionCookies(created,
                        planned.entry.sessionCookies)) {
                    summary.sessionsRestored++;
                } else {
                    summary.sessionsFailed++;
                }
            }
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
