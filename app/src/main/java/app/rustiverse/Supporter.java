package app.rustiverse;

import android.content.Context;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Model supporter Rustiverse: tier membatasi JUMLAH profil akun
 * saja (Free 3 / Supporter 8 / Unlimited tanpa batas). Semua fitur lain
 * terbuka di semua tier. Profil lama di atas batas tetap bisa dibuka dan
 * dipakai (grandfather) — batas hanya untuk menambah profil baru, jadi
 * kelas ini hanya ditanya saat menambah, tidak pernah saat membuka.
 *
 * Kode supporter diverifikasi OFFLINE di perangkat: tidak ada akun, tidak
 * ada server, tidak ada yang dikirim ke mana pun. Format kode (sama di
 * semua platform):
 *
 *   Payload P = 8 byte: [0x01, tier, serial 6 byte acak]
 *               tier 1 = supporter (maks 8 akun), 2 = unlimited.
 *   Signature = Ed25519 sign(P), 64 byte.
 *   Code bytes = P + signature (72 byte), di-encode Crockford base32
 *   (alfabet 0123456789ABCDEFGHJKMNPQRSTVWXYZ, tanpa padding, 116 char),
 *   prefix "RVS1-", grup 4 char dipisah '-'.
 *
 * Verifikasi Ed25519 ditulis murni Java (BigInteger + SHA-512) sebagai
 * satu-satunya jalur: java.security Ed25519 baru ada di API 33 sedangkan
 * minSdk aplikasi ini 26, dan jalur native (bila core Rust suatu saat
 * menyediakan nativeVerifySupporterCode) tidak diandalkan supaya hasil
 * verifikasi deterministik sama di semua perangkat. Redeem hanya terjadi
 * saat pengguna menempel kode, jadi biaya hitungnya tidak terasa.
 *
 * Yang disimpan persisten hanya tier + serial (hex) di SharedPreferences
 * "rustiverse_settings" — kode utuhnya tidak pernah disimpan.
 */
final class Supporter {

    static final int TIER_FREE = 0;
    static final int TIER_SUPPORTER = 1;
    static final int TIER_UNLIMITED = 2;

    static final int LIMIT_FREE = 3;
    static final int LIMIT_SUPPORTER = 8;

    // URL donasi resmi — satu-satunya tempat. Ko-fi belum punya link
    // asli, jadi tidak ada tombol Ko-fi di UI sampai linknya ada.
    static final String DONATE_SAWERIA_URL =
            "https://saweria.co/whyudontteachme";
    static final String TELEGRAM_URL = "https://t.me/btwpay_id";

    /** Kunci publik Ed25519 penanda tangan kode supporter (hex, 32 byte). */
    private static final String PUBLIC_KEY_HEX =
            "7e50d7ce7216dcbc03a9c8e990f95930ca824a2f109eec67a86df5138780de0e";

    private static final String PREFS = "rustiverse_settings";
    private static final String KEY_TIER = "supporter_tier";
    private static final String KEY_SERIAL = "supporter_serial";

    private Supporter() {}

    // ------------------------------------------------------------------
    // API tier / batas / redeem
    // ------------------------------------------------------------------

    /** Tier tersimpan: 0 free, 1 supporter, 2 unlimited. */
    static int tier(Context context) {
        int value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_TIER, TIER_FREE);
        return (value == TIER_SUPPORTER || value == TIER_UNLIMITED)
                ? value : TIER_FREE;
    }

    /**
     * Serial kode yang terakhir di-redeem (hex 12 karakter), atau ""
     * bila belum ada/tidak berbentuk serial. Ini BUKAN kode supporter
     * penuh (kode tidak pernah disimpan), hanya penanda untuk status
     * "sudah ter-redeem" di dialog.
     */
    static String serial(Context context) {
        String value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SERIAL, "");
        return value != null && value.matches("[0-9a-f]{12}") ? value : "";
    }

    /** Batas jumlah profil untuk tier ini. */
    static int limitForTier(int tier) {
        switch (tier) {
            case TIER_SUPPORTER:
                return LIMIT_SUPPORTER;
            case TIER_UNLIMITED:
                return Integer.MAX_VALUE;
            default:
                return LIMIT_FREE;
        }
    }

    /** Batas jumlah profil sesuai tier tersimpan. */
    static int limit(Context context) {
        return limitForTier(tier(context));
    }

    /**
     * Boleh menambah profil baru bila jumlah sekarang di bawah batas.
     * Profil yang sudah ada tidak pernah dikunci oleh batas ini.
     */
    static boolean canAddProfile(Context context, int currentCount) {
        return currentCount < limit(context);
    }

    /**
     * Tukar kode supporter. Mengembalikan tier hasil redeem (tier yang
     * berlaku setelahnya), atau 0 bila kode tidak valid. Kode valid yang
     * tier-nya tidak lebih tinggi dari tier tersimpan tidak menurunkan
     * tier — tier lama dipertahankan dan dikembalikan.
     */
    static int redeem(Context context, String code) {
        Parsed parsed = parseAndVerify(code, hexToBytes(PUBLIC_KEY_HEX));
        if (parsed == null) return 0;
        int current = tier(context);
        if (parsed.tier <= current) return current;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_TIER, parsed.tier)
                .putString(KEY_SERIAL, parsed.serialHex)
                .apply();
        return parsed.tier;
    }

    // ------------------------------------------------------------------
    // Decode kode + verifikasi tanda tangan
    // ------------------------------------------------------------------

    private static final class Parsed {
        final int tier;
        final String serialHex;

        Parsed(int tier, String serialHex) {
            this.tier = tier;
            this.serialHex = serialHex;
        }
    }

    /**
     * Verifikasi kode terhadap kunci publik tertentu; mengembalikan tier
     * (1/2) atau 0 bila tidak valid. Dipisah dari redeem() supaya logika
     * yang sama bisa diuji mandiri dengan pasangan kunci uji.
     */
    static int verifyCode(String code, byte[] publicKey) {
        Parsed parsed = parseAndVerify(code, publicKey);
        return parsed == null ? 0 : parsed.tier;
    }

    private static Parsed parseAndVerify(String code, byte[] publicKey) {
        byte[] bytes = decodeCode(code);
        if (bytes == null || bytes.length != 72) return null;
        byte[] payload = new byte[8];
        byte[] signature = new byte[64];
        System.arraycopy(bytes, 0, payload, 0, 8);
        System.arraycopy(bytes, 8, signature, 0, 64);
        if (payload[0] != 0x01) return null;
        int tier = payload[1] & 0xff;
        if (tier != TIER_SUPPORTER && tier != TIER_UNLIMITED) return null;
        if (!Ed25519.verify(payload, signature, publicKey)) return null;
        StringBuilder serial = new StringBuilder(12);
        for (int i = 2; i < 8; i++) {
            serial.append(String.format(Locale.ROOT, "%02x", payload[i] & 0xff));
        }
        return new Parsed(tier, serial.toString());
    }

    private static final String BASE32_ALPHABET =
            "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    /**
     * Decode Crockford base32 kode supporter menjadi 72 byte, atau null
     * bila tidak valid. Spasi dan '-' dibuang, huruf di-uppercase, alias
     * Crockford O->0 dan I/L->1 diterima, prefix "RVS1" boleh ada boleh
     * tidak (dibedakan dari panjang: 120 char berprefix, 116 tanpa).
     * Bit padding di akhir (116*5 - 72*8 = 4 bit) harus nol supaya
     * encoding non-kanonis ditolak.
     */
    static byte[] decodeCode(String code) {
        if (code == null) return null;
        StringBuilder cleaned = new StringBuilder(code.length());
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '-' || Character.isWhitespace(c)) continue;
            cleaned.append(c);
        }
        String text = cleaned.toString().toUpperCase(Locale.ROOT)
                .replace('O', '0').replace('I', '1').replace('L', '1');
        if (text.length() == 120) {
            if (!text.startsWith("RVS1")) return null;
            text = text.substring(4);
        }
        if (text.length() != 116) return null;

        byte[] out = new byte[72];
        int buffer = 0;
        int bits = 0;
        int pos = 0;
        for (int i = 0; i < text.length(); i++) {
            int value = BASE32_ALPHABET.indexOf(text.charAt(i));
            if (value < 0) return null;
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                out[pos++] = (byte) ((buffer >> bits) & 0xff);
                buffer &= (1 << bits) - 1;
            }
        }
        if (pos != 72 || bits != 4 || buffer != 0) return null;
        return out;
    }

    private static byte[] hexToBytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(
                    hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Ed25519 murni Java (verifikasi saja, RFC 8032)
    // ------------------------------------------------------------------

    /**
     * Verifikasi tanda tangan Ed25519 dengan aritmetika kurva Edwards
     * terpuntir (-x^2 + y^2 = 1 + d x^2 y^2 mod p, p = 2^255 - 19) dalam
     * koordinat extended, jadi perkalian skalar tidak butuh inversi
     * modular di tiap langkah. Persamaan yang dicek persis RFC 8032:
     * [S]B = R + [H(R || A || M)]A, dengan penolakan tambahan untuk
     * encoding non-kanonis (y >= p), S >= L, dan titik A/R berorde kecil
     * atau di luar subgrup prima (kunci publik dan R asli selalu di dalam
     * subgrup itu, jadi penolakan ini tidak menolak kode sah).
     */
    private static final class Ed25519 {

        private static final BigInteger P = BigInteger.ONE.shiftLeft(255)
                .subtract(BigInteger.valueOf(19));
        /** Orde subgrup prima: 2^252 + 27742317777372353535851937790883648493. */
        private static final BigInteger L = BigInteger.ONE.shiftLeft(252)
                .add(new BigInteger("27742317777372353535851937790883648493"));
        /** d = -121665 / 121666 mod p. */
        private static final BigInteger D = mod(BigInteger.valueOf(-121665)
                .multiply(BigInteger.valueOf(121666).modInverse(P)));
        /** sqrt(-1) mod p = 2^((p-1)/4). */
        private static final BigInteger I = BigInteger.valueOf(2)
                .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);

        private Ed25519() {}

        static boolean verify(byte[] message, byte[] signature, byte[] publicKey) {
            if (message == null || signature == null || publicKey == null
                    || signature.length != 64 || publicKey.length != 32) {
                return false;
            }
            try {
                byte[] rEncoded = new byte[32];
                byte[] sEncoded = new byte[32];
                System.arraycopy(signature, 0, rEncoded, 0, 32);
                System.arraycopy(signature, 32, sEncoded, 0, 32);
                BigInteger s = littleEndian(sEncoded);
                if (s.compareTo(L) >= 0) return false;

                Point a = decodePoint(publicKey);
                Point r = decodePoint(rEncoded);
                if (a == null || r == null) return false;
                if (a.isIdentity() || r.isIdentity()) return false;
                if (!scalarMult(L, a).isIdentity()
                        || !scalarMult(L, r).isIdentity()) {
                    return false;
                }

                MessageDigest sha512 = MessageDigest.getInstance("SHA-512");
                sha512.update(rEncoded);
                sha512.update(publicKey);
                sha512.update(message);
                BigInteger h = littleEndian(sha512.digest()).mod(L);

                Point left = scalarMult(s, basePoint());
                Point right = add(r, scalarMult(h, a));
                return left.equalsProjective(right);
            } catch (Exception e) {
                // Encoding rusak / inversi nol / SHA-512 tidak ada:
                // semuanya berarti tanda tangan tidak bisa diterima.
                return false;
            }
        }

        /** Titik basis B dari encoding kanonisnya (0x58 lalu 0x66 x31). */
        private static Point basePoint() {
            byte[] encoded = new byte[32];
            encoded[0] = 0x58;
            for (int i = 1; i < 32; i++) encoded[i] = 0x66;
            Point base = decodePoint(encoded);
            if (base == null) throw new IllegalStateException("base point");
            return base;
        }

        /**
         * Decode titik terkompresi: y little-endian 255 bit + bit tanda x
         * di bit tertinggi. Null bila y non-kanonis atau bukan titik kurva.
         */
        private static Point decodePoint(byte[] encoded) {
            boolean xNegative = (encoded[31] & 0x80) != 0;
            byte[] yBytes = encoded.clone();
            yBytes[31] &= 0x7f;
            BigInteger y = littleEndian(yBytes);
            if (y.compareTo(P) >= 0) return null;

            BigInteger y2 = mod(y.multiply(y));
            BigInteger u = mod(y2.subtract(BigInteger.ONE));       // y^2 - 1
            BigInteger v = mod(D.multiply(y2).add(BigInteger.ONE)); // d y^2 + 1
            if (v.signum() == 0) return null;
            BigInteger xx = mod(u.multiply(v.modInverse(P)));
            // p = 5 (mod 8): akar kandidat xx^((p+3)/8), koreksi dengan I.
            BigInteger x = xx.modPow(
                    P.add(BigInteger.valueOf(3)).shiftRight(3), P);
            if (!mod(x.multiply(x)).equals(xx)) {
                x = mod(x.multiply(I));
            }
            if (!mod(x.multiply(x)).equals(xx)) return null;
            if (x.signum() == 0 && xNegative) return null;
            if (x.testBit(0) != xNegative) x = P.subtract(x);
            return new Point(x, y, BigInteger.ONE, mod(x.multiply(y)));
        }

        private static BigInteger littleEndian(byte[] bytes) {
            BigInteger value = BigInteger.ZERO;
            for (int i = bytes.length - 1; i >= 0; i--) {
                value = value.shiftLeft(8)
                        .or(BigInteger.valueOf(bytes[i] & 0xff));
            }
            return value;
        }

        private static BigInteger mod(BigInteger value) {
            BigInteger result = value.mod(P);
            return result;
        }

        /** Titik koordinat extended (X, Y, Z, T) dengan x=X/Z, y=Y/Z, T=XY/Z. */
        private static final class Point {
            final BigInteger x;
            final BigInteger y;
            final BigInteger z;
            final BigInteger t;

            Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
                this.x = x;
                this.y = y;
                this.z = z;
                this.t = t;
            }

            boolean isIdentity() {
                return mod(x).signum() == 0 && mod(y).equals(mod(z));
            }

            boolean equalsProjective(Point other) {
                return mod(x.multiply(other.z)).equals(mod(other.x.multiply(z)))
                        && mod(y.multiply(other.z)).equals(mod(other.y.multiply(z)));
            }
        }

        /** Penjumlahan extended untuk a = -1 (Hisil et al.). */
        private static Point add(Point p1, Point p2) {
            BigInteger a = mod(p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)));
            BigInteger b = mod(p1.y.add(p1.x).multiply(p2.y.add(p2.x)));
            BigInteger c = mod(BigInteger.valueOf(2).multiply(D)
                    .multiply(p1.t).multiply(p2.t));
            BigInteger d = mod(BigInteger.valueOf(2)
                    .multiply(p1.z).multiply(p2.z));
            BigInteger e = mod(b.subtract(a));
            BigInteger f = mod(d.subtract(c));
            BigInteger g = mod(d.add(c));
            BigInteger h = mod(b.add(a));
            return new Point(mod(e.multiply(f)), mod(g.multiply(h)),
                    mod(f.multiply(g)), mod(e.multiply(h)));
        }

        /** Penggandaan extended untuk a = -1 (Hisil et al.). */
        private static Point twice(Point p) {
            BigInteger a = mod(p.x.multiply(p.x));
            BigInteger b = mod(p.y.multiply(p.y));
            BigInteger c = mod(BigInteger.valueOf(2).multiply(p.z).multiply(p.z));
            BigInteger d = mod(a.negate());
            BigInteger e = mod(p.x.add(p.y).multiply(p.x.add(p.y))
                    .subtract(a).subtract(b));
            BigInteger g = mod(d.add(b));
            BigInteger f = mod(g.subtract(c));
            BigInteger h = mod(d.subtract(b));
            return new Point(mod(e.multiply(f)), mod(g.multiply(h)),
                    mod(f.multiply(g)), mod(e.multiply(h)));
        }

        private static Point scalarMult(BigInteger scalar, Point point) {
            Point result = new Point(BigInteger.ZERO, BigInteger.ONE,
                    BigInteger.ONE, BigInteger.ZERO);
            Point addend = point;
            for (int i = 0; i < scalar.bitLength(); i++) {
                if (scalar.testBit(i)) result = add(result, addend);
                addend = twice(addend);
            }
            return result;
        }
    }
}
