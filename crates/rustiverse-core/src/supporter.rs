//! Kode supporter Rustiverse: verifikasi offline Ed25519.
//!
//! Format kode (tetap, sama di semua platform):
//! - Payload `P` 8 byte: `[0x01, tier, serial 6 byte acak]`;
//!   tier 1 = supporter (maks 8 akun), tier 2 = unlimited.
//! - Signature Ed25519 atas `P`, 64 byte. Byte kode = `P + signature`
//!   (72 byte).
//! - Encoding Crockford base32 (alfabet
//!   `0123456789ABCDEFGHJKMNPQRSTVWXYZ`, tanpa padding) menjadi
//!   116 karakter, prefix `RVS1-`, dikelompokkan 4 karakter dipisah
//!   `-`. Bit dibaca MSB-first (streaming base32 biasa); grup
//!   terakhir hanya memuat 1 bit data di posisi paling signifikan,
//!   jadi karakter terakhir yang sah hanya `0` atau `G` — decoder
//!   menolak bit sisa bukan-nol supaya satu kode tidak punya banyak
//!   ejaan yang sama-sama valid.
//! - Decoder membuang spasi dan `-`, uppercase, memetakan `O -> 0`
//!   dan `I`/`L -> 1`, dan menerima kode tanpa prefix `RVS1`.
//!
//! Verifikasi sepenuhnya offline memakai kunci publik di bawah:
//! tidak ada server/akun Rustiverse, dan versi aplikasi yang sudah
//! dimiliki pengguna tidak bisa dimatikan dari jauh. Kode adalah
//! bearer key — siapa pun yang memegangnya bisa menebusnya — jadi
//! yang disimpan aplikasi hanya tier + serial, bukan kode utuh.

use ed25519_dalek::{Signature, VerifyingKey};

/// Tier gratis (tanpa kode supporter): maks 3 akun.
pub const TIER_FREE: u8 = 0;
/// Tier supporter: maks 8 akun.
pub const TIER_SUPPORTER: u8 = 1;
/// Tier unlimited: tanpa batas akun.
pub const TIER_UNLIMITED: u8 = 2;

/// Versi format payload kode supporter (byte pertama payload).
const CODE_VERSION: u8 = 0x01;
/// Panjang payload: versi + tier + serial 6 byte.
const PAYLOAD_LEN: usize = 8;
/// Panjang byte kode utuh: payload + signature Ed25519.
const CODE_BYTES_LEN: usize = PAYLOAD_LEN + 64;
/// Panjang hasil encoding base32 tanpa prefix: ceil(72*8/5) = 116.
const ENCODED_LEN: usize = 116;
/// Prefix kode setelah normalisasi (tanpa `-`).
const PREFIX: &str = "RVS1";
/// Alfabet Crockford base32.
const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";

/// Kunci publik Ed25519 penandatangan kode supporter (hex
/// `7e50d7ce7216dcbc03a9c8e990f95930ca824a2f109eec67a86df5138780de0e`).
/// Kunci privatnya tidak pernah ada di repo/aplikasi; aplikasi hanya
/// bisa memverifikasi, tidak bisa membuat kode baru.
pub const SUPPORTER_PUBLIC_KEY: [u8; 32] = [
    0x7e, 0x50, 0xd7, 0xce, 0x72, 0x16, 0xdc, 0xbc, 0x03, 0xa9, 0xc8, 0xe9, 0x90, 0xf9, 0x59, 0x30,
    0xca, 0x82, 0x4a, 0x2f, 0x10, 0x9e, 0xec, 0x67, 0xa8, 0x6d, 0xf5, 0x13, 0x87, 0x80, 0xde, 0x0e,
];

/// Hasil verifikasi kode supporter yang valid.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SupporterCodeInfo {
    /// Tier dari payload: [`TIER_SUPPORTER`] atau [`TIER_UNLIMITED`].
    pub tier: u8,
    /// Serial 6 byte dari payload; cukup disimpan bersama tier
    /// sebagai bukti penebusan lokal (bukan kode utuh).
    pub serial: [u8; 6],
}

impl SupporterCodeInfo {
    /// Serial sebagai hex huruf kecil 12 karakter, untuk disimpan
    /// di file state lokal (mis. `supporter.json` desktop).
    pub fn serial_hex(&self) -> String {
        let mut out = String::with_capacity(12);
        for byte in self.serial {
            out.push(char::from_digit(u32::from(byte >> 4), 16).expect("nibble hex"));
            out.push(char::from_digit(u32::from(byte & 0x0f), 16).expect("nibble hex"));
        }
        out
    }
}

/// Batas jumlah akun untuk tier: free 3, supporter 8, unlimited
/// `None`. Tier tak dikenal diperlakukan sebagai free (fail-closed)
/// supaya state lokal yang rusak tidak diam-diam jadi unlimited.
pub fn account_limit(tier: u8) -> Option<usize> {
    match tier {
        TIER_SUPPORTER => Some(8),
        TIER_UNLIMITED => None,
        _ => Some(3),
    }
}

/// True bila profil baru boleh ditambah pada jumlah profil `count`
/// dan `tier` ini. Profil lama di atas batas tetap jalan
/// (grandfather): fungsi ini hanya menahan penambahan baru.
pub fn can_add_profile(count: usize, tier: u8) -> bool {
    match account_limit(tier) {
        None => true,
        Some(limit) => count < limit,
    }
}

/// Normalisasi teks kode dari pengguna: buang spasi (termasuk tab/
/// newline hasil paste) dan `-`, uppercase, petakan `O -> 0` dan
/// `I`/`L -> 1` (karakter mirip yang tidak ada di alfabet
/// Crockford). Prefix `RVS1` dibuang hanya bila total panjangnya
/// memang prefix + 116 karakter, supaya kode tanpa prefix yang
/// kebetulan diawali `RVS1` tidak ikut terpotong.
fn normalize_code(code: &str) -> Option<String> {
    let mut normalized = String::with_capacity(PREFIX.len() + ENCODED_LEN);
    for ch in code.chars() {
        if ch.is_whitespace() || ch == '-' {
            continue;
        }
        let mapped = match ch.to_ascii_uppercase() {
            'O' => '0',
            'I' | 'L' => '1',
            other => other,
        };
        normalized.push(mapped);
    }
    if normalized.len() == PREFIX.len() + ENCODED_LEN && normalized.starts_with(PREFIX) {
        normalized.drain(..PREFIX.len());
    }
    if normalized.len() == ENCODED_LEN {
        Some(normalized)
    } else {
        None
    }
}

/// Decode 116 karakter Crockford base32 menjadi 72 byte, MSB-first.
/// Menolak karakter di luar alfabet dan bit sisa bukan-nol pada
/// karakter terakhir (hanya `0`/`G` yang sah di sana).
fn decode_base32(text: &str) -> Option<[u8; CODE_BYTES_LEN]> {
    let mut out = [0u8; CODE_BYTES_LEN];
    let mut buffer: u32 = 0;
    let mut bits: u32 = 0;
    let mut written = 0usize;
    for ch in text.bytes() {
        let value = ALPHABET.iter().position(|&c| c == ch)? as u32;
        buffer = (buffer << 5) | value;
        bits += 5;
        if bits >= 8 {
            bits -= 8;
            out[written] = (buffer >> bits) as u8;
            written += 1;
            buffer &= (1u32 << bits) - 1;
        }
    }
    // 116*5 = 580 bit = 72 byte + 4 bit sisa; sisa harus nol.
    if written != CODE_BYTES_LEN || buffer != 0 {
        return None;
    }
    Some(out)
}

/// Encode payload + signature menjadi kode tampil
/// `RVS1-XXXX-...` (116 karakter base32 berkelompok 4). Dipakai
/// tool pembuat kode dan test; aplikasi sendiri tidak menandatangani
/// apa pun (tidak punya kunci privat).
pub fn encode_supporter_code(payload: &[u8; PAYLOAD_LEN], signature: &[u8; 64]) -> String {
    let mut bytes = [0u8; CODE_BYTES_LEN];
    bytes[..PAYLOAD_LEN].copy_from_slice(payload);
    bytes[PAYLOAD_LEN..].copy_from_slice(signature);

    let mut encoded = String::with_capacity(ENCODED_LEN);
    let mut buffer: u32 = 0;
    let mut bits: u32 = 0;
    for &byte in &bytes {
        buffer = (buffer << 8) | u32::from(byte);
        bits += 8;
        while bits >= 5 {
            bits -= 5;
            encoded.push(ALPHABET[((buffer >> bits) & 0x1f) as usize] as char);
        }
        buffer &= (1u32 << bits) - 1;
    }
    if bits > 0 {
        // Grup terakhir: bit data digeser ke posisi paling signifikan.
        encoded.push(ALPHABET[((buffer << (5 - bits)) & 0x1f) as usize] as char);
    }
    debug_assert_eq!(encoded.len(), ENCODED_LEN);

    let mut out = String::from("RVS1");
    for (index, ch) in encoded.chars().enumerate() {
        if index % 4 == 0 {
            out.push('-');
        }
        out.push(ch);
    }
    out
}

/// Verifikasi kode supporter terhadap kunci publik tertentu.
/// Dipisah dari [`verify_supporter_code_info`] supaya test bisa
/// memakai kunci uji tanpa menyentuh kunci produksi.
fn verify_with_key(code: &str, public_key: &[u8; 32]) -> Option<SupporterCodeInfo> {
    let normalized = normalize_code(code)?;
    let bytes = decode_base32(&normalized)?;
    let payload: [u8; PAYLOAD_LEN] = bytes[..PAYLOAD_LEN].try_into().ok()?;
    if payload[0] != CODE_VERSION {
        return None;
    }
    let tier = payload[1];
    if tier != TIER_SUPPORTER && tier != TIER_UNLIMITED {
        return None;
    }
    let signature_bytes: [u8; 64] = bytes[PAYLOAD_LEN..].try_into().ok()?;
    let verifying_key = VerifyingKey::from_bytes(public_key).ok()?;
    let signature = Signature::from_bytes(&signature_bytes);
    // verify_strict menolak signature malleable / kunci orde kecil.
    verifying_key.verify_strict(&payload, &signature).ok()?;
    let serial: [u8; 6] = payload[2..].try_into().ok()?;
    Some(SupporterCodeInfo { tier, serial })
}

/// Verifikasi kode supporter (offline, kunci publik produksi).
/// Mengembalikan tier + serial bila kode valid, `None` bila format/
/// versi/tier/signature tidak sah.
pub fn verify_supporter_code_info(code: &str) -> Option<SupporterCodeInfo> {
    verify_with_key(code, &SUPPORTER_PUBLIC_KEY)
}

/// Verifikasi kode supporter, hanya tier-nya: `Some(1)` supporter,
/// `Some(2)` unlimited, `None` kode tidak valid.
pub fn verify_supporter_code(code: &str) -> Option<u8> {
    verify_supporter_code_info(code).map(|info| info.tier)
}

#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};

    /// Kunci uji deterministik dari seed tetap — BUKAN kunci produksi.
    fn test_signing_key() -> SigningKey {
        SigningKey::from_bytes(&[0x42; 32])
    }

    fn make_code(tier: u8, serial: [u8; 6]) -> (String, [u8; 32]) {
        let signing_key = test_signing_key();
        let mut payload = [0u8; PAYLOAD_LEN];
        payload[0] = CODE_VERSION;
        payload[1] = tier;
        payload[2..].copy_from_slice(&serial);
        let signature = signing_key.sign(&payload).to_bytes();
        (
            encode_supporter_code(&payload, &signature),
            signing_key.verifying_key().to_bytes(),
        )
    }

    #[test]
    fn valid_codes_verify_with_tier_and_serial() {
        for tier in [TIER_SUPPORTER, TIER_UNLIMITED] {
            let (code, public_key) = make_code(tier, [1, 2, 3, 4, 5, 6]);
            // Bentuk tampil: prefix + 116 char berkelompok 4.
            assert!(code.starts_with("RVS1-"), "{code}");
            let body: String = code.chars().filter(|c| *c != '-').collect();
            assert_eq!(body.len(), PREFIX.len() + ENCODED_LEN);
            let info = verify_with_key(&code, &public_key).expect("kode valid");
            assert_eq!(info.tier, tier);
            assert_eq!(info.serial, [1, 2, 3, 4, 5, 6]);
            assert_eq!(info.serial_hex(), "010203040506");
        }
    }

    #[test]
    fn decoder_accepts_sloppy_paste() {
        let (code, public_key) = make_code(TIER_SUPPORTER, [9; 6]);
        // Huruf kecil, spasi, tanpa prefix, tanpa dash.
        let bare: String = code
            .trim_start_matches("RVS1-")
            .chars()
            .filter(|c| *c != '-')
            .collect::<String>()
            .to_lowercase();
        assert_eq!(
            verify_with_key(&bare, &public_key).map(|i| i.tier),
            Some(TIER_SUPPORTER)
        );
        let spaced = format!("  {} \n", code.replace('-', " "));
        assert_eq!(
            verify_with_key(&spaced, &public_key).map(|i| i.tier),
            Some(TIER_SUPPORTER)
        );
        // Karakter mirip: 0 diketik O, 1 diketik I/L (termasuk prefix).
        let sloppy = code.replace('0', "O").replace('1', "l");
        assert_eq!(
            verify_with_key(&sloppy, &public_key).map(|i| i.tier),
            Some(TIER_SUPPORTER)
        );
    }

    #[test]
    fn damaged_or_forged_codes_are_rejected() {
        let (code, public_key) = make_code(TIER_UNLIMITED, [7; 6]);
        // Satu karakter payload diubah (karakter pertama body).
        let mut chars: Vec<char> = code.chars().collect();
        let pos = code.find('-').unwrap() + 1;
        chars[pos] = if chars[pos] == '0' { '1' } else { '0' };
        let damaged: String = chars.into_iter().collect();
        assert_eq!(verify_with_key(&damaged, &public_key), None);
        // Kunci publik lain (kode ditandatangani kunci berbeda).
        let other_key = SigningKey::from_bytes(&[0x24; 32])
            .verifying_key()
            .to_bytes();
        assert_eq!(verify_with_key(&code, &other_key), None);
        // Kode uji tidak valid terhadap kunci produksi.
        assert_eq!(verify_supporter_code(&code), None);
        // Format rusak: kosong, kependekan, karakter di luar alfabet
        // (U tidak ada di Crockford), bit sisa bukan-nol.
        assert_eq!(verify_with_key("", &public_key), None);
        assert_eq!(verify_with_key("RVS1-AAAA", &public_key), None);
        let mut bad_char = code.clone();
        bad_char.replace_range(pos..pos + 1, "U");
        assert_eq!(verify_with_key(&bad_char, &public_key), None);
        let mut bad_tail = code.clone();
        bad_tail.replace_range(bad_tail.len() - 1.., "1");
        assert_eq!(verify_with_key(&bad_tail, &public_key), None);
    }

    #[test]
    fn wrong_version_or_tier_is_rejected_even_when_signed() {
        let signing_key = test_signing_key();
        let public_key = signing_key.verifying_key().to_bytes();
        for (version, tier) in [(0x02, TIER_SUPPORTER), (CODE_VERSION, 0), (CODE_VERSION, 3)] {
            let mut payload = [0u8; PAYLOAD_LEN];
            payload[0] = version;
            payload[1] = tier;
            payload[2..].copy_from_slice(&[3; 6]);
            let signature = signing_key.sign(&payload).to_bytes();
            let code = encode_supporter_code(&payload, &signature);
            assert_eq!(
                verify_with_key(&code, &public_key),
                None,
                "versi {version} tier {tier} harus ditolak"
            );
        }
    }

    #[test]
    fn account_limits_and_grandfathering() {
        assert_eq!(account_limit(TIER_FREE), Some(3));
        assert_eq!(account_limit(TIER_SUPPORTER), Some(8));
        assert_eq!(account_limit(TIER_UNLIMITED), None);
        // Tier tak dikenal fail-closed ke batas free.
        assert_eq!(account_limit(99), Some(3));

        assert!(can_add_profile(2, TIER_FREE));
        assert!(!can_add_profile(3, TIER_FREE));
        // Grandfather: sudah di atas batas tetap tidak boleh tambah,
        // tapi profil lamanya sendiri tidak disentuh fungsi ini.
        assert!(!can_add_profile(6, TIER_FREE));
        assert!(can_add_profile(7, TIER_SUPPORTER));
        assert!(!can_add_profile(8, TIER_SUPPORTER));
        assert!(can_add_profile(10_000, TIER_UNLIMITED));
    }
}
