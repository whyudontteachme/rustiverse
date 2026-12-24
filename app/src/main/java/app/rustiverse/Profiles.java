package app.rustiverse;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Penyimpanan daftar profil akun (nama + id, TIDAK ada password) plus
 * metadata jalur proxy per profil.
 * Proxy disimpan apa adanya TANPA kredensial: URL proxy ber-user/password
 * ditolak saat disimpan (lihat Proxy), jadi tidak ada password proxy
 * yang pernah tersimpan di sini.
 */
public final class Profiles {

    public static final class Profile {
        public final String id;
        public final String name;

        Profile(String id, String name) {
            this.id = id;
            this.name = name;
        }

        /** Nama profil WebView (AndroidX WebKit) untuk akun ini. */
        public String webViewProfileName() {
            return Profiles.webViewProfileName(id);
        }
    }

    /** Nama profil WebView (AndroidX WebKit) dari id profil. */
    public static String webViewProfileName(String id) {
        String cleaned = id == null ? "" : id.replaceAll("[^A-Za-z0-9_]", "");
        return cleaned.isEmpty() ? "rustiverse_default" : "rustiverse_" + cleaned;
    }

    private static final String PREFS = "rustiverse_profiles";
    private static final String KEY = "profiles_json";
    private static final String KEY_LAST_USED = "last_used_json";
    private static final String KEY_META = "profile_meta_json";
    private static final String KEY_SORT_MODE = "profile_sort_mode";
    public static final String[] SORT_MODES = {
            "manual", "name", "role", "status", "recent"};

    /**
     * Metadata per profil: rute proxy saja.
     * proxyUrl "" = tanpa proxy ("No VPN").
     */
    public static final class Meta {
        /** Label peran Tim Profil (bebas, maks 40). */
        public String role = "";
        /** Catatan tugas manual satu baris (maks 120). */
        public String taskNote = "";
        public String proxyUrl = "";
        public String proxyLabel = "";
        public String proxyCountry = "";
        /** Urutan manual persisten; -1 = profil lama/belum dinormalisasi. */
        public long sortOrder = -1;
        /** Disematkan: selalu grup atas di semua mode sort. */
        public boolean pinned = false;

        public boolean hasProxy() {
            return proxyUrl != null && !proxyUrl.trim().isEmpty();
        }

        /** Label jalur untuk kartu/switcher: "⬢ VPN US" / "○ No VPN". */
        public String routeLabel(Context context) {
            if (!hasProxy()) return Strings.t(context, "no_vpn");
            String label = proxyLabel == null ? "" : proxyLabel.trim();
            if (label.isEmpty() && proxyCountry != null
                    && !proxyCountry.trim().isEmpty()) {
                label = "VPN " + proxyCountry.trim();
            }
            if (label.isEmpty()) label = "VPN";
            return "⬢ " + label;
        }
    }

    private Profiles() {}

    public static List<Profile> load(Context context) {
        List<Profile> out = new ArrayList<>();
        String json = prefs(context).getString(KEY, "[]");
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Profile(o.getString("id"), o.getString("name")));
            }
        } catch (JSONException ignored) {
            // Data rusak: mulai dari daftar kosong daripada crash.
        }
        return out;
    }

    public static Profile add(Context context, String name) {
        List<Profile> list = load(context);
        ensureOrder(context, list);
        long nextOrder = 0;
        for (Profile existing : list) {
            nextOrder = Math.max(nextOrder, meta(context, existing.id).sortOrder + 1);
        }
        String normalized = RustCore.normalizeName(name);
        Profile p = new Profile(RustCore.makeProfileId(),
                normalized != null ? normalized : name.trim());
        list.add(p);
        save(context, list);
        Meta meta = new Meta();
        meta.sortOrder = nextOrder;
        saveMeta(context, p.id, meta);
        return p;
    }

    public static String sortMode(Context context) {
        String mode = prefs(context).getString(KEY_SORT_MODE, "manual");
        for (String known : SORT_MODES) if (known.equals(mode)) return mode;
        return "manual";
    }

    public static void setSortMode(Context context, String mode) {
        for (String known : SORT_MODES) {
            if (known.equals(mode)) {
                prefs(context).edit().putString(KEY_SORT_MODE, mode).apply();
                return;
            }
        }
    }

    /**
     * Normalisasi order profil lama: nilai hilang/duplikat dinomori
     * ulang mengikuti urutan daftar existing (stabil), nilai valid
     * unik dipertahankan.
     */
    public static void ensureOrder(Context context, List<Profile> list) {
        Set<Long> seen = new HashSet<>();
        boolean valid = true;
        for (Profile p : list) {
            long order = meta(context, p.id).sortOrder;
            if (order < 0 || !seen.add(order)) valid = false;
        }
        if (valid) return;
        for (int i = 0; i < list.size(); i++) {
            Meta meta = meta(context, list.get(i).id);
            meta.sortOrder = i;
            saveMeta(context, list.get(i).id, meta);
        }
    }

    public interface StatusRank {
        int rank(Profile profile);
    }

    /**
     * Urutan tampil yang sama di daftar, Tim, dan switcher. Pinned
     * selalu grup atas; mode non-manual hanya tampilan, tidak
     * menimpa sortOrder. Tie-break urutan manual.
     */
    public static List<Profile> sortedForDisplay(Context context,
            List<Profile> input, String mode, StatusRank statusRank) {
        ensureOrder(context, input);
        Map<String, Meta> metas = new HashMap<>();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < input.size(); i++) {
            metas.put(input.get(i).id, meta(context, input.get(i).id));
            index.put(input.get(i).id, i);
        }
        List<Profile> out = new ArrayList<>(input);
        out.sort((a, b) -> {
            Meta ma = metas.get(a.id);
            Meta mb = metas.get(b.id);
            int pinned = Boolean.compare(mb.pinned, ma.pinned);
            if (pinned != 0) return pinned;
            int result = 0;
            if ("name".equals(mode)) {
                result = a.name.compareToIgnoreCase(b.name);
            } else if ("role".equals(mode)) {
                result = Boolean.compare(ma.role.isEmpty(), mb.role.isEmpty());
                if (result == 0) result = ma.role.compareToIgnoreCase(mb.role);
            } else if ("status".equals(mode) && statusRank != null) {
                result = Integer.compare(statusRank.rank(a), statusRank.rank(b));
            } else if ("recent".equals(mode)) {
                result = Long.compare(lastUsed(context, b.id),
                        lastUsed(context, a.id));
            }
            if (result != 0) return result;
            result = Long.compare(ma.sortOrder, mb.sortOrder);
            return result != 0 ? result
                    : Integer.compare(index.get(a.id), index.get(b.id));
        });
        return out;
    }

    public static List<Profile> sortedForDisplay(Context context,
            List<Profile> input, StatusRank statusRank) {
        return sortedForDisplay(context, input, sortMode(context), statusRank);
    }

    public static void setPinned(Context context, String id, boolean pinned) {
        Meta meta = meta(context, id);
        meta.pinned = pinned;
        saveMeta(context, id, meta);
    }

    /** Simpan urutan manual dari daftar id lengkap; set harus persis sama. */
    public static boolean reorder(Context context, List<String> ids) {
        List<Profile> list = load(context);
        if (ids.size() != list.size()) return false;
        Set<String> seen = new HashSet<>(ids);
        if (seen.size() != ids.size()) return false;
        for (Profile p : list) if (!seen.contains(p.id)) return false;
        for (int i = 0; i < ids.size(); i++) {
            Meta meta = meta(context, ids.get(i));
            meta.sortOrder = i;
            saveMeta(context, ids.get(i), meta);
        }
        return true;
    }

    /**
     * Geser satu langkah di dalam grup pinned/unpinned yang sama.
     * Mengembalikan false bila sudah di ujung grup.
     */
    public static boolean move(Context context, String id, int delta) {
        List<Profile> manual = sortedForDisplay(
                context, load(context), "manual", null);
        int at = -1;
        for (int i = 0; i < manual.size(); i++) {
            if (manual.get(i).id.equals(id)) at = i;
        }
        int target = at + delta;
        if (at < 0 || target < 0 || target >= manual.size()) return false;
        if (meta(context, manual.get(at).id).pinned
                != meta(context, manual.get(target).id).pinned) return false;
        Profile moved = manual.remove(at);
        manual.add(target, moved);
        List<String> ids = new ArrayList<>();
        for (Profile p : manual) ids.add(p.id);
        return reorder(context, ids);
    }

    /**
     * Ganti nama (label) profil. Hanya nama yang berubah: id tetap, jadi
     * nama profil WebView dan sesi loginnya tidak berubah. Nama yang
     * disimpan adalah hasil normalisasi RustCore bila tersedia.
     */
    public static boolean rename(Context context, String id, String name) {
        String normalized = RustCore.normalizeName(name);
        if (normalized == null) return false;
        List<Profile> list = load(context);
        List<Profile> updated = new ArrayList<>();
        boolean found = false;
        for (Profile p : list) {
            if (p.id.equals(id)) {
                updated.add(new Profile(p.id, normalized));
                found = true;
            } else {
                updated.add(p);
            }
        }
        if (found) save(context, updated);
        return found;
    }

    /** Catat profil baru saja dibuka (untuk urutan preload v1.0). */
    public static void markUsed(Context context, String id) {
        try {
            JSONObject o = new JSONObject(prefs(context).getString(KEY_LAST_USED, "{}"));
            o.put(id, System.currentTimeMillis());
            prefs(context).edit().putString(KEY_LAST_USED, o.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    /** Waktu terakhir profil dibuka (epoch ms), 0 bila belum pernah. */
    public static long lastUsed(Context context, String id) {
        try {
            JSONObject o = new JSONObject(prefs(context).getString(KEY_LAST_USED, "{}"));
            return o.optLong(id, 0L);
        } catch (JSONException e) {
            return 0L;
        }
    }

    /** Metadata proxy profil ini (objek kosong bila belum ada). */
    public static Meta meta(Context context, String id) {
        Meta meta = new Meta();
        try {
            JSONObject all = new JSONObject(
                    prefs(context).getString(KEY_META, "{}"));
            JSONObject o = all.optJSONObject(id);
            if (o == null) return meta;
            // Kunci lama yang tidak dikenal diabaikan aman saat dibaca.
            meta.role = sanitizeText(o.optString("role", ""), 40);
            meta.taskNote = sanitizeText(o.optString("taskNote", ""), 120);
            meta.proxyUrl = o.optString("proxyUrl", "");
            meta.proxyLabel = o.optString("proxyLabel", "");
            meta.proxyCountry = o.optString("proxyCountry", "");
            meta.sortOrder = o.optLong("sortOrder", -1);
            meta.pinned = o.optBoolean("pinned", false);
        } catch (JSONException ignored) {
            // Data rusak: perlakukan sebagai belum diisi.
        }
        return meta;
    }

    /** Simpan metadata proxy profil ini (lokal saja). */
    public static void saveMeta(Context context, String id, Meta meta) {
        try {
            JSONObject all = new JSONObject(
                    prefs(context).getString(KEY_META, "{}"));
            JSONObject o = new JSONObject();
            o.put("role", sanitizeText(meta.role, 40));
            o.put("taskNote", sanitizeText(meta.taskNote, 120));
            o.put("proxyUrl", meta.proxyUrl == null ? "" : meta.proxyUrl);
            o.put("proxyLabel", meta.proxyLabel == null ? "" : meta.proxyLabel);
            o.put("proxyCountry",
                    meta.proxyCountry == null ? "" : meta.proxyCountry);
            o.put("sortOrder", meta.sortOrder);
            o.put("pinned", meta.pinned);
            all.put(id, o);
            prefs(context).edit().putString(KEY_META, all.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    /** Rapikan teks bebas peran/catatan: tanpa kontrol, dibatasi. */
    public static String sanitizeText(String raw, int maxLength) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("\\p{Cntrl}", " ")
                .trim().replaceAll("\\s+", " ");
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength).trim();
        }
        return cleaned;
    }

    /** true bila ada profil mana pun yang memakai proxy. */
    public static boolean anyProxy(Context context) {
        for (Profile p : load(context)) {
            if (meta(context, p.id).hasProxy()) return true;
        }
        return false;
    }

    /** Id profil terakhir dipakai, atau null bila belum ada yang dibuka. */
    public static String lastUsedProfileId(Context context) {
        String best = null;
        long bestAt = 0;
        for (Profile p : load(context)) {
            long at = lastUsed(context, p.id);
            if (at > bestAt) {
                bestAt = at;
                best = p.id;
            }
        }
        return best;
    }

    public static void remove(Context context, String id) {
        List<Profile> list = load(context);
        List<Profile> kept = new ArrayList<>();
        for (Profile p : list) {
            if (!p.id.equals(id)) kept.add(p);
        }
        save(context, kept);
        // Metadata proxy profil yang dihapus ikut dibuang.
        try {
            JSONObject all = new JSONObject(
                    prefs(context).getString(KEY_META, "{}"));
            all.remove(id);
            prefs(context).edit().putString(KEY_META, all.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private static void save(Context context, List<Profile> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Profile p : list) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                arr.put(o);
            }
        } catch (JSONException ignored) {
        }
        prefs(context).edit().putString(KEY, arr.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
