package app.rustiverse;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Penyimpanan daftar profil akun (nama + id, TIDAK ada password) plus
 * metadata kuota manual & jalur proxy per profil. Kuota diisi
 * pengguna sendiri — aplikasi tidak membaca kuota dari muse.ai.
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
            String cleaned = id.replaceAll("[^A-Za-z0-9_]", "");
            return cleaned.isEmpty() ? "rustiverse_default" : "rustiverse_" + cleaned;
        }
    }

    private static final String PREFS = "rustiverse_profiles";
    private static final String KEY = "profiles_json";
    private static final String KEY_LAST_USED = "last_used_json";
    private static final String KEY_META = "profile_meta_json";

    /**
     * Metadata per profil: kuota manual + rute proxy.
     * quotaPercent/extraPercent null = belum diisi; resetDate ISO
     * "yyyy-MM-dd" atau "" bila belum diisi; updatedAt epoch ms kapan
     * kuota terakhir diubah pengguna (0 = belum pernah);
     * proxyUrl "" = tanpa proxy ("No VPN").
     */
    public static final class Meta {
        public Integer quotaPercent;
        public String resetDate = "";
        public Integer extraPercent;
        public long updatedAt;
        public String proxyUrl = "";
        public String proxyLabel = "";
        public String proxyCountry = "";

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
        String normalized = RustCore.normalizeName(name);
        Profile p = new Profile(RustCore.makeProfileId(),
                normalized != null ? normalized : name.trim());
        list.add(p);
        save(context, list);
        return p;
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

    /** Metadata kuota/proxy profil ini (objek kosong bila belum ada). */
    public static Meta meta(Context context, String id) {
        Meta meta = new Meta();
        try {
            JSONObject all = new JSONObject(
                    prefs(context).getString(KEY_META, "{}"));
            JSONObject o = all.optJSONObject(id);
            if (o == null) return meta;
            if (o.has("quotaPercent") && !o.isNull("quotaPercent")) {
                meta.quotaPercent = o.optInt("quotaPercent");
            }
            meta.resetDate = o.optString("resetDate", "");
            if (o.has("extraPercent") && !o.isNull("extraPercent")) {
                meta.extraPercent = o.optInt("extraPercent");
            }
            meta.updatedAt = o.optLong("updatedAt", 0L);
            meta.proxyUrl = o.optString("proxyUrl", "");
            meta.proxyLabel = o.optString("proxyLabel", "");
            meta.proxyCountry = o.optString("proxyCountry", "");
        } catch (JSONException ignored) {
            // Data rusak: perlakukan sebagai belum diisi.
        }
        return meta;
    }

    /** Simpan metadata kuota/proxy profil ini (lokal saja). */
    public static void saveMeta(Context context, String id, Meta meta) {
        try {
            JSONObject all = new JSONObject(
                    prefs(context).getString(KEY_META, "{}"));
            JSONObject o = new JSONObject();
            if (meta.quotaPercent != null) {
                o.put("quotaPercent", meta.quotaPercent.intValue());
            }
            o.put("resetDate", meta.resetDate == null ? "" : meta.resetDate);
            if (meta.extraPercent != null) {
                o.put("extraPercent", meta.extraPercent.intValue());
            }
            o.put("updatedAt", meta.updatedAt);
            o.put("proxyUrl", meta.proxyUrl == null ? "" : meta.proxyUrl);
            o.put("proxyLabel", meta.proxyLabel == null ? "" : meta.proxyLabel);
            o.put("proxyCountry",
                    meta.proxyCountry == null ? "" : meta.proxyCountry);
            all.put(id, o);
            prefs(context).edit().putString(KEY_META, all.toString()).apply();
        } catch (JSONException ignored) {
        }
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

    /**
     * Profil dengan sisa kuota terbanyak (yang kuotanya sudah diisi),
     * atau null bila belum ada kuota yang diisi sama sekali.
     */
    public static Profile bestByQuota(Context context) {
        Profile best = null;
        int bestPercent = -1;
        for (Profile p : load(context)) {
            Integer percent = meta(context, p.id).quotaPercent;
            if (percent != null && percent > bestPercent) {
                bestPercent = percent;
                best = p;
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
        // Metadata kuota/proxy profil yang dihapus ikut dibuang.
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
