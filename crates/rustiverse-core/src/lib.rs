//! Core logika profil Rustiverse.
//!
//! Crate ini sengaja kecil: validasi/normalisasi nama profil, pembuatan
//! id profil, inisial avatar, warna avatar deterministik, dan verifikasi
//! offline kode supporter (satu-satunya dependensi: ed25519-dalek untuk
//! verify saja, lihat modul `supporter`). Shell Android (Java) memanggilnya lewat
//! JNI dan selalu punya fallback Java bila library native gagal dimuat.
//! Login akun Muse tetap terjadi di muse.ai resmi di dalam WebView;
//! core ini tidak pernah melihat password.

pub mod supporter;

pub use supporter::{
    account_limit, can_add_profile, encode_supporter_code, verify_supporter_code,
    verify_supporter_code_info, SupporterCodeInfo, TIER_FREE, TIER_SUPPORTER, TIER_UNLIMITED,
};

/// Panjang maksimum nama profil, dalam karakter Unicode.
pub const MAX_PROFILE_NAME_CHARS: usize = 40;

/// Palet warna avatar profil. Nilai sama dengan token design system
/// di docs/design.md dan CSS website. Teks di atasnya memakai tinta
/// `#10201C` untuk kontras yang aman di semua warna ini.
pub const AVATAR_PALETTE: [&str; 8] = [
    "#7ED3B2", "#F2B880", "#F4D35E", "#A8C3E8", "#E8A2B8", "#B8D98A", "#D9B8E6", "#F0A868",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProfileError {
    EmptyName,
    NameTooLong { max: usize },
    ControlCharacters,
}

impl std::fmt::Display for ProfileError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            ProfileError::EmptyName => write!(f, "nama profil tidak boleh kosong"),
            ProfileError::NameTooLong { max } => {
                write!(f, "nama profil maksimal {max} karakter")
            }
            ProfileError::ControlCharacters => {
                write!(f, "nama profil mengandung karakter kontrol")
            }
        }
    }
}

impl std::error::Error for ProfileError {}

/// Normalisasi nama profil: rapikan spasi, tolak kosong/terlalu panjang/
/// karakter kontrol. Mengembalikan nama bersih yang siap disimpan.
pub fn normalize_profile_name(input: &str) -> Result<String, ProfileError> {
    if input.chars().any(|c| c.is_control() && !c.is_whitespace()) {
        return Err(ProfileError::ControlCharacters);
    }
    let normalized = input.split_whitespace().collect::<Vec<_>>().join(" ");
    if normalized.is_empty() {
        return Err(ProfileError::EmptyName);
    }
    if normalized.chars().count() > MAX_PROFILE_NAME_CHARS {
        return Err(ProfileError::NameTooLong {
            max: MAX_PROFILE_NAME_CHARS,
        });
    }
    Ok(normalized)
}

/// True bila `candidate` (setelah normalisasi) sudah dipakai profil lain.
/// Perbandingan tidak peka huruf besar/kecil.
pub fn is_duplicate_name<'a, I>(existing: I, candidate: &str) -> bool
where
    I: IntoIterator<Item = &'a str>,
{
    let Ok(candidate) = normalize_profile_name(candidate) else {
        return false;
    };
    let candidate = candidate.to_lowercase();
    existing.into_iter().any(|name| {
        normalize_profile_name(name)
            .map(|n| n.to_lowercase() == candidate)
            .unwrap_or(false)
    })
}

/// Inisial avatar: huruf pertama dari maksimal dua kata pertama, huruf besar.
/// Nama kosong menghasilkan "?" supaya UI tidak pernah menampilkan avatar kosong.
pub fn initials(name: &str) -> String {
    let mut out = String::new();
    for word in name.split_whitespace().take(2) {
        if let Some(first) = word.chars().find(|c| c.is_alphanumeric()) {
            out.extend(first.to_uppercase());
        }
    }
    if out.is_empty() {
        "?".to_string()
    } else {
        out
    }
}

fn fnv1a_64(bytes: &[u8]) -> u64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for &b in bytes {
        hash ^= u64::from(b);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
}

/// Indeks warna avatar deterministik dari id profil, 0..AVATAR_PALETTE.len().
/// Profil yang sama selalu mendapat warna yang sama di semua perangkat.
pub fn color_index(profile_id: &str) -> usize {
    (fnv1a_64(profile_id.as_bytes()) % AVATAR_PALETTE.len() as u64) as usize
}

/// Warna avatar hex untuk id profil, dari AVATAR_PALETTE.
pub fn avatar_color(profile_id: &str) -> &'static str {
    AVATAR_PALETTE[color_index(profile_id)]
}

fn base36(mut value: u64) -> String {
    const DIGITS: &[u8] = b"0123456789abcdefghijklmnopqrstuvwxyz";
    if value == 0 {
        return "0".to_string();
    }
    let mut out = Vec::new();
    while value > 0 {
        out.push(DIGITS[(value % 36) as usize]);
        value /= 36;
    }
    out.reverse();
    String::from_utf8(out).expect("digit base36 selalu ASCII")
}

/// Buat id profil yang aman dipakai sebagai nama profil WebView.
/// Format `rv<waktu-base36>x<acak-base36>`, hanya huruf kecil dan angka.
/// Keunikan datang dari kombinasi waktu dan nilai acak pemanggil.
pub fn make_profile_id(timestamp_ms: u64, random: u64) -> String {
    format!("rv{}x{}", base36(timestamp_ms), base36(random))
}

/// Nama profil WebView (AndroidX WebKit) untuk id profil apa pun,
/// termasuk id UUID lama dari v1. Hasilnya selalu diawali `rustiverse_`
/// dan hanya berisi huruf, angka, dan garis bawah.
pub fn webview_profile_name(profile_id: &str) -> String {
    let cleaned: String = profile_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_')
        .collect();
    if cleaned.is_empty() {
        "rustiverse_default".to_string()
    } else {
        format!("rustiverse_{cleaned}")
    }
}

#[cfg(target_os = "android")]
mod jni_bridge {
    use super::*;
    use jni::objects::{JClass, JString};
    use jni::sys::{jint, jlong, jstring};
    use jni::JNIEnv;
    use std::ptr;

    fn to_jstring(env: &mut JNIEnv, value: &str) -> jstring {
        match env.new_string(value) {
            Ok(s) => s.into_raw(),
            Err(_) => ptr::null_mut(),
        }
    }

    fn from_jstring(env: &mut JNIEnv, value: &JString) -> Option<String> {
        env.get_string(value).ok().map(|s| s.into())
    }

    /// Kembalikan nama ternormalisasi, atau null bila nama tidak valid.
    #[no_mangle]
    pub extern "system" fn Java_app_rustiverse_RustCore_nativeNormalizeName(
        mut env: JNIEnv,
        _class: JClass,
        input: JString,
    ) -> jstring {
        let Some(input) = from_jstring(&mut env, &input) else {
            return ptr::null_mut();
        };
        match normalize_profile_name(&input) {
            Ok(name) => to_jstring(&mut env, &name),
            Err(_) => ptr::null_mut(),
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_app_rustiverse_RustCore_nativeInitials(
        mut env: JNIEnv,
        _class: JClass,
        input: JString,
    ) -> jstring {
        let input = from_jstring(&mut env, &input).unwrap_or_default();
        to_jstring(&mut env, &initials(&input))
    }

    #[no_mangle]
    pub extern "system" fn Java_app_rustiverse_RustCore_nativeColorIndex(
        mut env: JNIEnv,
        _class: JClass,
        input: JString,
    ) -> jint {
        let input = from_jstring(&mut env, &input).unwrap_or_default();
        color_index(&input) as jint
    }

    /// Tier kode supporter: 1 supporter, 2 unlimited, 0 tidak valid.
    /// Verifikasi offline di core (kunci publik tertanam); Android
    /// menyimpan tier + serial hasil penebusan, bukan kode utuh.
    #[no_mangle]
    pub extern "system" fn Java_app_rustiverse_RustCore_nativeVerifySupporterCode(
        mut env: JNIEnv,
        _class: JClass,
        input: JString,
    ) -> jint {
        let Some(input) = from_jstring(&mut env, &input) else {
            return 0;
        };
        verify_supporter_code(&input).map_or(0, jint::from)
    }

    #[no_mangle]
    pub extern "system" fn Java_app_rustiverse_RustCore_nativeMakeProfileId(
        mut env: JNIEnv,
        _class: JClass,
        timestamp_ms: jlong,
        random: jlong,
    ) -> jstring {
        let id = make_profile_id(timestamp_ms as u64, random as u64);
        to_jstring(&mut env, &id)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_trims_and_collapses_whitespace() {
        assert_eq!(
            normalize_profile_name("  Akun   Utama \n").unwrap(),
            "Akun Utama"
        );
    }

    #[test]
    fn normalize_rejects_empty_and_too_long() {
        assert_eq!(normalize_profile_name("   "), Err(ProfileError::EmptyName));
        let long = "a".repeat(MAX_PROFILE_NAME_CHARS + 1);
        assert_eq!(
            normalize_profile_name(&long),
            Err(ProfileError::NameTooLong {
                max: MAX_PROFILE_NAME_CHARS
            })
        );
    }

    #[test]
    fn duplicate_check_ignores_case_and_spacing() {
        let existing = ["Akun Utama", "Kerja"];
        assert!(is_duplicate_name(existing, " akun   utama "));
        assert!(!is_duplicate_name(existing, "Akun Kedua"));
    }

    #[test]
    fn initials_take_two_words() {
        assert_eq!(initials("Akun Utama"), "AU");
        assert_eq!(initials("kerja"), "K");
        assert_eq!(initials("  "), "?");
    }

    #[test]
    fn color_is_deterministic_and_in_palette() {
        assert_eq!(color_index("rv123xabc"), color_index("rv123xabc"));
        assert!(AVATAR_PALETTE.contains(&avatar_color("rv123xabc")));
    }

    #[test]
    fn profile_id_is_webview_safe() {
        let id = make_profile_id(1_765_000_000_000, 987_654_321);
        assert!(id.starts_with("rv"));
        assert!(id.chars().all(|c| c.is_ascii_alphanumeric()));
        assert_eq!(webview_profile_name(&id), format!("rustiverse_{id}"));
    }

    #[test]
    fn webview_name_handles_legacy_uuid_and_garbage() {
        assert_eq!(
            webview_profile_name("550e8400-e29b-41d4-a716-446655440000"),
            "rustiverse_550e8400e29b41d4a716446655440000"
        );
        assert_eq!(webview_profile_name("---"), "rustiverse_default");
    }
}
