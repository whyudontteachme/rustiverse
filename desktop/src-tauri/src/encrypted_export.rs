//! Ekspor/impor terenkripsi (.rvsx): inti kripto + validasi dokumen,
//! murni tanpa Tauri/webview supaya bisa dites dengan fixture
//! sintetis. Adapter cookie webview dan command ada di `lib.rs`;
//! padanan Android ada di `EncryptedBackup.java` +
//! `EncryptedExportCrypto.java` dengan format yang sama persis:
//!
//! ```json
//! {"app":"rustiverse","format":"rustiverse-encrypted-export","version":1,
//!  "kdf":{"name":"PBKDF2-HMAC-SHA256","iterations":600000,"salt":"<b64 16B>"},
//!  "cipher":{"name":"AES-256-GCM","nonce":"<b64 12B>"},
//!  "ciphertext":"<b64 ciphertext||tag16B>"}
//! ```
//!
//! AAD = string kanonis header tanpa ciphertext:
//! `rustiverse-encrypted-export:v1:PBKDF2-HMAC-SHA256:<iterations>:<salt_b64>:AES-256-GCM:<nonce_b64>`
//! sehingga mengubah iterasi/salt/nonce di file menggagalkan
//! dekripsi sama seperti mengubah ciphertext.
//!
//! Plaintext = dokumen ekspor schema 1 yang sudah ada
//! (`build_export_document`) plus root `sessions_included` dan per
//! profil opsional `session_cookies`. Cookie HANYA domain
//! `muse.ai`/`.muse.ai`/`auth.meta.com`/`.auth.meta.com` — filter
//! murni di modul ini dipakai jalur baca (ekspor) maupun jalur
//! pasang (impor), jadi file buatan tangan pun tidak bisa menanam
//! cookie domain lain.
//!
//! Passphrase tidak pernah dilog/disimpan; kunci turunan ditimpa nol
//! setelah dipakai sebisa mungkin. Error berupa kode stabil
//! `err:<kode>` tanpa isi dokumen: passphrase salah dan tamper
//! sengaja tidak dibedakan (`encrypted_export_auth_failed`).

use std::collections::{HashMap, HashSet};

use aes_gcm::aead::{Aead, Payload};
use aes_gcm::{Aes256Gcm, KeyInit, Nonce};
use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;
use hmac::Hmac;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::Sha256;

pub(crate) const ENCRYPTED_FORMAT: &str = "rustiverse-encrypted-export";
pub(crate) const ENCRYPTED_VERSION: u64 = 1;
pub(crate) const KDF_NAME: &str = "PBKDF2-HMAC-SHA256";
pub(crate) const CIPHER_NAME: &str = "AES-256-GCM";
pub(crate) const KDF_ITERATIONS: u32 = 600_000;
/// Rentang iterasi yang diterima saat dekripsi: file jahat tidak
/// boleh memaksa PBKDF2 raksasa (DoS) atau melemahkan KDF diam-diam.
pub(crate) const MIN_KDF_ITERATIONS: u32 = 100_000;
pub(crate) const MAX_KDF_ITERATIONS: u32 = 2_000_000;
pub(crate) const SALT_BYTES: usize = 16;
pub(crate) const NONCE_BYTES: usize = 12;
pub(crate) const MIN_PASSPHRASE_CHARS: usize = 12;
/// Batas ukuran file envelope yang diterima command dekripsi.
pub(crate) const MAX_ENVELOPE_CHARS: usize = 16 * 1024 * 1024;
/// Batas plaintext dokumen ekspor (JSON + cookie sesi).
const MAX_PLAINTEXT_BYTES: usize = 12 * 1024 * 1024;
const MAX_PROFILES_PER_FILE: usize = 200;
const MAX_COOKIES_PER_PROFILE: usize = 256;
const MAX_COOKIE_NAME_CHARS: usize = 256;
const MAX_COOKIE_VALUE_CHARS: usize = 16_384;
const MAX_COOKIE_TOTAL_BYTES: usize = 512 * 1024;
const MAX_COOKIE_PATH_CHARS: usize = 1024;
/// Cookie kedaluwarsa lebih dari ~10 tahun dianggap tidak wajar.
const MAX_COOKIE_FUTURE_SECS: i64 = 10 * 366 * 24 * 3600;

fn err(code: &str) -> String {
    crate::err_code(code)
}

/// Satu cookie sesi dalam dokumen ekspor terenkripsi. Atribut persis
/// yang bisa dipasang ulang lewat `Webview::set_cookie` desktop /
/// `CookieManager.setCookie` Android. `expires_unix: None` = cookie
/// sesi (tanpa kedaluwarsa persisten); `same_site: None` = atribut
/// tidak ada/tidak dikenal platform asal.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub(crate) struct SessionCookie {
    pub(crate) name: String,
    pub(crate) value: String,
    pub(crate) domain: String,
    pub(crate) path: String,
    pub(crate) expires_unix: Option<i64>,
    pub(crate) secure: bool,
    pub(crate) http_only: bool,
    pub(crate) same_site: Option<String>,
}

/// Domain cookie yang boleh ikut ekspor/impor sesi, persis empat
/// bentuk ini (case-insensitive): host-only dan domain-cookie untuk
/// muse.ai dan auth.meta.com. Subdomain lain (mis. `www.muse.ai`,
/// `.meta.com`, `muse.ai.evil.example`) ditolak — cookie untuk URL
/// muse.ai/auth.meta.com memang hanya bisa berdomain ini.
pub(crate) fn cookie_domain_allowed(domain: &str) -> bool {
    matches!(
        domain.trim().to_ascii_lowercase().as_str(),
        "muse.ai" | ".muse.ai" | "auth.meta.com" | ".auth.meta.com"
    )
}

fn cookie_name_valid(name: &str) -> bool {
    // Token RFC 6265-ish: tanpa pemisah/kontrol/spasi. Nama cookie
    // server sungguhan selalu bentuk ini.
    !name.is_empty()
        && name.chars().count() <= MAX_COOKIE_NAME_CHARS
        && name.chars().all(|c| {
            c.is_ascii_alphanumeric()
                || matches!(
                    c,
                    '!' | '#'
                        | '$'
                        | '%'
                        | '&'
                        | '\''
                        | '*'
                        | '+'
                        | '-'
                        | '.'
                        | '^'
                        | '_'
                        | '`'
                        | '|'
                        | '~'
                )
        })
}

fn cookie_value_valid(value: &str) -> bool {
    // Nilai boleh memuat '=' dan spasi internal (mis. base64/JWT),
    // tapi tidak kontrol/DEL/';' yang bisa memecah header Set-Cookie
    // saat dipasang lewat string (Android), dan tidak spasi tepi.
    value.chars().count() <= MAX_COOKIE_VALUE_CHARS
        && value.trim() == value
        && value
            .chars()
            .all(|c| !c.is_control() && c != ';' && c != '\u{7f}')
}

fn cookie_path_valid(path: &str) -> bool {
    path.starts_with('/')
        && path.chars().count() <= MAX_COOKIE_PATH_CHARS
        && path
            .chars()
            .all(|c| !c.is_control() && c != ';' && c != ' ' && c != '\u{7f}')
}

/// Saring + normalisasi daftar cookie dari sumber mana pun (webview
/// saat ekspor, file impor saat pasang): hanya domain allowlist,
/// atribut wajar, belum kedaluwarsa, dedupe (name,domain,path)
/// dengan yang terakhir menang, urutan deterministik, jumlah dan
/// total ukuran dibatasi. Cookie rusak dibuang satu-satu, tidak
/// menggagalkan profilnya.
pub(crate) fn sanitize_session_cookies(
    cookies: Vec<SessionCookie>,
    now_unix: i64,
) -> Vec<SessionCookie> {
    let mut by_key: HashMap<(String, String, String), SessionCookie> = HashMap::new();
    for mut cookie in cookies {
        cookie.domain = cookie.domain.trim().to_ascii_lowercase();
        if !cookie_domain_allowed(&cookie.domain) {
            continue;
        }
        if !cookie_name_valid(&cookie.name) || !cookie_value_valid(&cookie.value) {
            continue;
        }
        if cookie.path.is_empty() {
            cookie.path = "/".to_string();
        }
        if !cookie_path_valid(&cookie.path) {
            continue;
        }
        if let Some(expires) = cookie.expires_unix {
            if expires <= now_unix || expires > now_unix + MAX_COOKIE_FUTURE_SECS {
                continue;
            }
        }
        cookie.same_site = match cookie
            .same_site
            .as_deref()
            .map(|s| s.trim().to_ascii_lowercase())
            .as_deref()
        {
            Some("strict") => Some("strict".to_string()),
            Some("lax") => Some("lax".to_string()),
            Some("none") => Some("none".to_string()),
            _ => None,
        };
        by_key.insert(
            (
                cookie.name.clone(),
                cookie.domain.clone(),
                cookie.path.clone(),
            ),
            cookie,
        );
    }
    let mut out: Vec<SessionCookie> = by_key.into_values().collect();
    out.sort_by(|a, b| {
        a.domain
            .cmp(&b.domain)
            .then(a.name.cmp(&b.name))
            .then(a.path.cmp(&b.path))
    });
    out.truncate(MAX_COOKIES_PER_PROFILE);
    let mut total = 0_usize;
    out.retain(|cookie| {
        total += cookie.name.len() + cookie.value.len();
        total <= MAX_COOKIE_TOTAL_BYTES
    });
    out
}

pub(crate) fn validate_passphrase(passphrase: &str) -> Result<(), String> {
    if passphrase.chars().count() < MIN_PASSPHRASE_CHARS {
        return Err(err("passphrase_too_short"));
    }
    Ok(())
}

fn aad(iterations: u32, salt_b64: &str, nonce_b64: &str) -> String {
    format!(
        "{ENCRYPTED_FORMAT}:v{ENCRYPTED_VERSION}:{KDF_NAME}:{iterations}:{salt_b64}:{CIPHER_NAME}:{nonce_b64}"
    )
}

fn derive_key(passphrase: &str, salt: &[u8], iterations: u32) -> [u8; 32] {
    let mut key = [0_u8; 32];
    // pbkdf2 0.12 hanya error bila panjang output tidak valid;
    // 32 byte selalu valid untuk HMAC-SHA256.
    let _ = pbkdf2::pbkdf2::<Hmac<Sha256>>(passphrase.as_bytes(), salt, iterations, &mut key);
    key
}

fn random_bytes<const N: usize>() -> Result<[u8; N], String> {
    let mut out = [0_u8; N];
    getrandom::fill(&mut out).map_err(|_| err("encrypted_export_random"))?;
    Ok(out)
}

/// Enkripsi dokumen ekspor menjadi teks envelope .rvsx.
/// Salt/nonce acak OS, iterasi selalu 600.000.
pub(crate) fn encrypt_export_document(
    document: &Value,
    passphrase: &str,
) -> Result<String, String> {
    let salt = random_bytes::<SALT_BYTES>()?;
    let nonce = random_bytes::<NONCE_BYTES>()?;
    encrypt_export_document_with(document, passphrase, &salt, &nonce, KDF_ITERATIONS)
}

/// Varian parameter eksplisit untuk fixture tes lintas platform
/// (salt/nonce tetap) dan tes cepat iterasi minimum.
fn encrypt_export_document_with(
    document: &Value,
    passphrase: &str,
    salt: &[u8; SALT_BYTES],
    nonce: &[u8; NONCE_BYTES],
    iterations: u32,
) -> Result<String, String> {
    validate_passphrase(passphrase)?;
    if !(MIN_KDF_ITERATIONS..=MAX_KDF_ITERATIONS).contains(&iterations) {
        return Err(err("encrypted_export_invalid"));
    }
    let plaintext = serde_json::to_vec(document).map_err(|_| err("encrypted_export_invalid"))?;
    encrypt_plaintext_with(&plaintext, passphrase, salt, nonce, iterations)
}

/// Enkripsi byte plaintext persis (fixture tes lintas platform
/// membandingkan ciphertext byte-per-byte dengan Java; urutan kunci
/// JSON hasil serialisasi serde tidak relevan untuk interop karena
/// penerima mem-parse JSON-nya).
fn encrypt_plaintext_with(
    plaintext: &[u8],
    passphrase: &str,
    salt: &[u8; SALT_BYTES],
    nonce: &[u8; NONCE_BYTES],
    iterations: u32,
) -> Result<String, String> {
    validate_passphrase(passphrase)?;
    if !(MIN_KDF_ITERATIONS..=MAX_KDF_ITERATIONS).contains(&iterations) {
        return Err(err("encrypted_export_invalid"));
    }
    if plaintext.len() > MAX_PLAINTEXT_BYTES {
        return Err(err("encrypted_export_too_large"));
    }
    let salt_b64 = BASE64.encode(salt);
    let nonce_b64 = BASE64.encode(nonce);
    let aad = aad(iterations, &salt_b64, &nonce_b64);
    let mut key = derive_key(passphrase, salt, iterations);
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| err("encrypted_export_invalid"))?;
    key.fill(0);
    let ciphertext = cipher
        .encrypt(
            Nonce::from_slice(nonce),
            Payload {
                msg: plaintext,
                aad: aad.as_bytes(),
            },
        )
        .map_err(|_| err("encrypted_export_invalid"))?;
    // Envelope dirakit manual supaya urutan field persis format
    // bersama; semua nilai sisipan adalah base64/angka aman.
    Ok(format!(
        "{{\n  \"app\": \"rustiverse\",\n  \"format\": \"{ENCRYPTED_FORMAT}\",\n  \"version\": {ENCRYPTED_VERSION},\n  \"kdf\": {{\"name\": \"{KDF_NAME}\", \"iterations\": {iterations}, \"salt\": \"{salt_b64}\"}},\n  \"cipher\": {{\"name\": \"{CIPHER_NAME}\", \"nonce\": \"{nonce_b64}\"}},\n  \"ciphertext\": \"{}\"\n}}\n",
        BASE64.encode(ciphertext)
    ))
}

/// Decode base64 kanonis: hasil encode ulang harus persis string
/// asal, jadi whitespace/padding aneh ditolak dan string di AAD
/// tidak bisa punya dua ejaan untuk byte yang sama.
fn decode_b64_canonical(text: &str) -> Option<Vec<u8>> {
    let decoded = BASE64.decode(text).ok()?;
    if BASE64.encode(&decoded) != text {
        return None;
    }
    Some(decoded)
}

/// Dekripsi envelope .rvsx menjadi dokumen ekspor. Validasi header
/// ketat (termasuk rentang iterasi anti-DoS) sebelum PBKDF2 jalan.
/// Passphrase salah / tamper ciphertext / tamper header semuanya
/// `err:encrypted_export_auth_failed` tanpa isi bocor.
pub(crate) fn decrypt_export_envelope(text: &str, passphrase: &str) -> Result<Value, String> {
    validate_passphrase(passphrase)?;
    if text.chars().count() > MAX_ENVELOPE_CHARS {
        return Err(err("encrypted_export_too_large"));
    }
    let invalid = || err("encrypted_export_invalid");
    let envelope: Value = serde_json::from_str(text).map_err(|_| invalid())?;
    let root = envelope.as_object().ok_or_else(invalid)?;
    if root.get("app").and_then(Value::as_str) != Some("rustiverse")
        || root.get("format").and_then(Value::as_str) != Some(ENCRYPTED_FORMAT)
    {
        return Err(invalid());
    }
    match root.get("version").and_then(Value::as_u64) {
        Some(ENCRYPTED_VERSION) => {}
        Some(_) => return Err(err("encrypted_export_unsupported")),
        None => return Err(invalid()),
    }
    let kdf = root
        .get("kdf")
        .and_then(Value::as_object)
        .ok_or_else(invalid)?;
    let cipher_obj = root
        .get("cipher")
        .and_then(Value::as_object)
        .ok_or_else(invalid)?;
    if kdf.get("name").and_then(Value::as_str) != Some(KDF_NAME)
        || cipher_obj.get("name").and_then(Value::as_str) != Some(CIPHER_NAME)
    {
        return Err(invalid());
    }
    let iterations = kdf
        .get("iterations")
        .and_then(Value::as_u64)
        .ok_or_else(invalid)?;
    if iterations < u64::from(MIN_KDF_ITERATIONS) || iterations > u64::from(MAX_KDF_ITERATIONS) {
        return Err(invalid());
    }
    let iterations = iterations as u32;
    let salt_b64 = kdf
        .get("salt")
        .and_then(Value::as_str)
        .ok_or_else(invalid)?;
    let nonce_b64 = cipher_obj
        .get("nonce")
        .and_then(Value::as_str)
        .ok_or_else(invalid)?;
    let ciphertext_b64 = root
        .get("ciphertext")
        .and_then(Value::as_str)
        .ok_or_else(invalid)?;
    let salt = decode_b64_canonical(salt_b64).ok_or_else(invalid)?;
    let nonce = decode_b64_canonical(nonce_b64).ok_or_else(invalid)?;
    let ciphertext = decode_b64_canonical(ciphertext_b64).ok_or_else(invalid)?;
    if salt.len() != SALT_BYTES
        || nonce.len() != NONCE_BYTES
        || ciphertext.len() <= 16
        || ciphertext.len() > MAX_PLAINTEXT_BYTES + 16
    {
        return Err(invalid());
    }
    let aad = aad(iterations, salt_b64, nonce_b64);
    let mut key = derive_key(passphrase, &salt, iterations);
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| err("encrypted_export_invalid"))?;
    key.fill(0);
    let plaintext = cipher
        .decrypt(
            Nonce::from_slice(&nonce),
            Payload {
                msg: &ciphertext,
                aad: aad.as_bytes(),
            },
        )
        .map_err(|_| err("encrypted_export_auth_failed"))?;
    serde_json::from_slice(&plaintext).map_err(|_| invalid())
}

/// Satu profil dari dokumen impor yang sudah lolos validasi.
/// `proxy_url` selalu tanpa kredensial (direduksi saat parse, sama
/// seperti impor Android); `session_cookies` sudah tersaring domain.
#[derive(Debug, Clone)]
pub(crate) struct ImportProfile {
    pub(crate) name: String,
    pub(crate) role: String,
    pub(crate) task_note: String,
    pub(crate) label: String,
    pub(crate) country: String,
    pub(crate) proxy_url: String,
    pub(crate) proxy_redacted: bool,
    pub(crate) proxy_dropped: bool,
    pub(crate) sort_order: i64,
    pub(crate) pinned: bool,
    pub(crate) session_cookies: Vec<SessionCookie>,
}

/// Dokumen impor schema 1 tervalidasi. `theme`/`language`/
/// `sort_mode` None bila tidak ada/tidak valid di file (pengaturan
/// saat ini tidak disentuh untuk field itu).
#[derive(Debug, Clone)]
pub(crate) struct ImportDocument {
    pub(crate) theme: Option<String>,
    pub(crate) language: Option<String>,
    pub(crate) sort_mode: Option<String>,
    pub(crate) sessions_included: bool,
    pub(crate) profiles: Vec<ImportProfile>,
    /// Entri profil yang dilewati karena tidak valid/berlebih.
    pub(crate) invalid_count: usize,
}

fn opt_string<'a>(object: &'a serde_json::Map<String, Value>, key: &str) -> Option<&'a str> {
    object.get(key).and_then(Value::as_str)
}

fn parse_session_cookies(raw: Option<&Value>, now_unix: i64) -> Vec<SessionCookie> {
    let Some(items) = raw.and_then(Value::as_array) else {
        return Vec::new();
    };
    let cookies: Vec<SessionCookie> = items
        .iter()
        .filter_map(|item| {
            let object = item.as_object()?;
            Some(SessionCookie {
                name: opt_string(object, "name")?.to_string(),
                value: opt_string(object, "value")?.to_string(),
                domain: opt_string(object, "domain")?.to_string(),
                path: opt_string(object, "path").unwrap_or("/").to_string(),
                expires_unix: match object.get("expires_unix") {
                    Some(Value::Null) | None => None,
                    Some(value) => Some(value.as_i64()?),
                },
                secure: object
                    .get("secure")
                    .and_then(Value::as_bool)
                    .unwrap_or(false),
                http_only: object
                    .get("http_only")
                    .and_then(Value::as_bool)
                    .unwrap_or(false),
                same_site: opt_string(object, "same_site").map(str::to_string),
            })
        })
        .collect();
    sanitize_session_cookies(cookies, now_unix)
}

/// Parse + validasi dokumen ekspor schema 1 hasil dekripsi, dengan
/// semantik yang sama seperti `Backup.parseImport` Android: struktur
/// root salah = error, entri profil rusak dilewati dan dihitung,
/// field asing diabaikan, proxy direduksi kredensialnya dan yang
/// tetap tidak valid dibuang (profil tetap diimpor tanpa proxy).
/// Urutan hasil: pinned dulu lalu sort_order (urutan tampil file).
pub(crate) fn parse_import_document(
    document: &Value,
    now_unix: i64,
) -> Result<ImportDocument, String> {
    let invalid = || err("import_invalid");
    let root = document.as_object().ok_or_else(invalid)?;
    if root.get("app").and_then(Value::as_str) != Some("rustiverse") {
        return Err(invalid());
    }
    match root.get("schema_version") {
        Some(Value::Number(n)) if n.as_u64() == Some(1) => {}
        _ => return Err(err("import_unsupported_schema")),
    }
    let raw_profiles = root
        .get("profiles")
        .and_then(Value::as_array)
        .ok_or_else(invalid)?;

    let mut parsed = ImportDocument {
        theme: None,
        language: None,
        sort_mode: None,
        sessions_included: root
            .get("sessions_included")
            .and_then(Value::as_bool)
            .unwrap_or(false),
        profiles: Vec::new(),
        invalid_count: 0,
    };
    if let Some(settings) = root.get("settings").and_then(Value::as_object) {
        parsed.theme = opt_string(settings, "theme")
            .filter(|theme| {
                matches!(
                    *theme,
                    "pine" | "warm-paper" | "midnight-violet" | "mono-ink"
                )
            })
            .map(str::to_string);
        parsed.language = opt_string(settings, "language")
            .filter(|language| matches!(*language, "en" | "id"))
            .map(str::to_string);
        parsed.sort_mode = opt_string(settings, "sort_mode")
            .filter(|mode| matches!(*mode, "manual" | "name" | "role" | "status" | "recent"))
            .map(str::to_string);
    }

    for (index, raw) in raw_profiles.iter().enumerate() {
        if parsed.profiles.len() + parsed.invalid_count >= MAX_PROFILES_PER_FILE {
            parsed.invalid_count += 1;
            continue;
        }
        let Some(entry) = raw.as_object() else {
            parsed.invalid_count += 1;
            continue;
        };
        let name = opt_string(entry, "name")
            .and_then(|raw| rustiverse_core::normalize_profile_name(raw).ok());
        let role = opt_string(entry, "role");
        let task_note = opt_string(entry, "task_note");
        let label = opt_string(entry, "label");
        let country = opt_string(entry, "country");
        let proxy_url = opt_string(entry, "proxy_url");
        let mut sort_order = index as i64;
        let mut pinned = false;
        let mut order_valid = true;
        if let Some(raw_order) = entry.get("sort_order") {
            match raw_order.as_i64() {
                Some(order) if (0..=100_000).contains(&order) => sort_order = order,
                _ => order_valid = false,
            }
        }
        if let Some(raw_pinned) = entry.get("pinned") {
            match raw_pinned.as_bool() {
                Some(value) => pinned = value,
                None => order_valid = false,
            }
        }
        // Field yang ada tapi bukan string = entri rusak (sama
        // seperti Android), bukan diam-diam dianggap kosong.
        let field_type_broken = ["role", "task_note", "label", "country", "proxy_url"]
            .iter()
            .any(|key| entry.contains_key(*key) && opt_string(entry, key).is_none());
        let Some(name) = name else {
            parsed.invalid_count += 1;
            continue;
        };
        if field_type_broken || !order_valid {
            parsed.invalid_count += 1;
            continue;
        }
        let (clean_proxy, redacted) = crate::proxy_export(proxy_url.unwrap_or(""));
        let (proxy_url, proxy_dropped) = if clean_proxy.is_empty() {
            (
                String::new(),
                redacted && !proxy_url.unwrap_or("").trim().is_empty(),
            )
        } else if crate::validate_proxy_url(&clean_proxy).is_ok() {
            (clean_proxy, false)
        } else {
            (String::new(), true)
        };
        parsed.profiles.push(ImportProfile {
            name,
            role: crate::sanitize_profile_text(role.unwrap_or(""), crate::ROLE_MAX_CHARS),
            task_note: crate::sanitize_profile_text(
                task_note.unwrap_or(""),
                crate::TASK_NOTE_MAX_CHARS,
            ),
            label: crate::sanitize_profile_text(label.unwrap_or(""), 60),
            country: crate::sanitize_profile_text(country.unwrap_or(""), 40),
            proxy_url,
            proxy_redacted: redacted,
            proxy_dropped,
            sort_order,
            pinned,
            session_cookies: parse_session_cookies(entry.get("session_cookies"), now_unix),
        });
    }
    parsed.profiles.sort_by(|a, b| {
        b.pinned
            .cmp(&a.pinned)
            .then(a.sort_order.cmp(&b.sort_order))
    });
    Ok(parsed)
}

/// Nama impor yang tidak bentrok: nama asli bila bebas, selain itu
/// "Nama (2)", "Nama (3)", ... tetap dalam batas 40 karakter nama
/// profil (sama seperti `Backup.planImport` Android). `taken`
/// berisi kunci duplikat core semua nama yang sudah dipakai;
/// pemanggil menambahkan hasil ke `taken`. None bila 999 percobaan
/// habis (praktis tidak terjadi).
/// Kunci perbandingan nama bentrok: normalisasi core + huruf kecil,
/// sama seperti `rustiverse_core::is_duplicate_name` dan
/// `RustCore.duplicateKey` Android.
pub(crate) fn duplicate_name_key(name: &str) -> String {
    rustiverse_core::normalize_profile_name(name)
        .map(|normalized| normalized.to_lowercase())
        .unwrap_or_else(|_| name.trim().to_lowercase())
}

pub(crate) fn unique_import_name(name: &str, taken: &HashSet<String>) -> Option<String> {
    let key = duplicate_name_key;
    if !taken.contains(&key(name)) {
        return Some(name.to_string());
    }
    for n in 2..=999 {
        let suffix = format!(" ({n})");
        let max_base = 40_usize.saturating_sub(suffix.chars().count());
        let base: String = name.chars().take(max_base).collect();
        let candidate = format!("{}{suffix}", base.trim_end());
        if !taken.contains(&key(&candidate)) {
            return Some(candidate);
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    const NOW: i64 = 1_800_000_000; // 2027-01-15, fixture tetap

    fn cookie(name: &str, domain: &str) -> SessionCookie {
        SessionCookie {
            name: name.to_string(),
            value: "synthetic-value".to_string(),
            domain: domain.to_string(),
            path: "/".to_string(),
            expires_unix: Some(NOW + 86_400),
            secure: true,
            http_only: true,
            same_site: Some("lax".to_string()),
        }
    }

    fn sample_document() -> Value {
        json!({
            "app": "rustiverse",
            "schema_version": 1,
            "exported_at": "2026-12-24T00:00:00Z",
            "sessions_included": true,
            "settings": {"theme": "pine", "language": "id", "sort_mode": "manual"},
            "profiles": [{
                "name": "Fixture Alpha",
                "role": "Tester",
                "task_note": "",
                "label": "",
                "country": "",
                "proxy_url": "",
                "sort_order": 0,
                "pinned": true,
                "session_cookies": [{
                    "name": "fixture_session",
                    "value": "synthetic-value-123",
                    "domain": ".muse.ai",
                    "path": "/",
                    "expires_unix": 1893456000_i64,
                    "secure": true,
                    "http_only": true,
                    "same_site": "lax"
                }]
            }]
        })
    }

    #[test]
    fn crypto_roundtrip_hides_plaintext() {
        // Iterasi minimum supaya tes cepat; jalur 600k diuji terpisah.
        let salt = [7_u8; SALT_BYTES];
        let nonce = [9_u8; NONCE_BYTES];
        let envelope = encrypt_export_document_with(
            &sample_document(),
            "fixture-passphrase-42",
            &salt,
            &nonce,
            MIN_KDF_ITERATIONS,
        )
        .unwrap();
        assert!(envelope.contains("\"format\": \"rustiverse-encrypted-export\""));
        assert!(!envelope.contains("Fixture Alpha"));
        assert!(!envelope.contains("synthetic-value-123"));
        assert!(!envelope.contains("session_cookies"));
        let back = decrypt_export_envelope(&envelope, "fixture-passphrase-42").unwrap();
        assert_eq!(back, sample_document());
    }

    #[test]
    fn crypto_default_iterations_roundtrip() {
        let envelope =
            encrypt_export_document(&sample_document(), "fixture-passphrase-42").unwrap();
        assert!(envelope.contains("\"iterations\": 600000"));
        let back = decrypt_export_envelope(&envelope, "fixture-passphrase-42").unwrap();
        assert_eq!(back["profiles"][0]["name"], "Fixture Alpha");
    }

    #[test]
    fn crypto_wrong_passphrase_and_tamper_share_error() {
        let salt = [7_u8; SALT_BYTES];
        let nonce = [9_u8; NONCE_BYTES];
        let envelope = encrypt_export_document_with(
            &sample_document(),
            "fixture-passphrase-42",
            &salt,
            &nonce,
            MIN_KDF_ITERATIONS,
        )
        .unwrap();
        assert_eq!(
            decrypt_export_envelope(&envelope, "wrong-passphrase-42").unwrap_err(),
            "err:encrypted_export_auth_failed"
        );
        // Tamper ciphertext: balik satu karakter base64 di tengah
        // (tetap kanonis karena bukan karakter padding terakhir).
        let marker = "\"ciphertext\": \"";
        let start = envelope.find(marker).unwrap() + marker.len();
        let mut tampered = envelope.clone();
        let original = tampered.as_bytes()[start + 10] as char;
        let flipped = if original == 'A' { 'B' } else { 'A' };
        tampered.replace_range(start + 10..start + 11, &flipped.to_string());
        assert_eq!(
            decrypt_export_envelope(&tampered, "fixture-passphrase-42").unwrap_err(),
            "err:encrypted_export_auth_failed"
        );
        // Tamper header: iterasi diubah -> AAD berubah -> gagal auth,
        // bukan diam-diam memakai iterasi baru.
        let tampered_header = envelope.replace("\"iterations\": 100000", "\"iterations\": 100001");
        assert_eq!(
            decrypt_export_envelope(&tampered_header, "fixture-passphrase-42").unwrap_err(),
            "err:encrypted_export_auth_failed"
        );
        // Tamper salt di header juga gagal auth.
        let tampered_salt =
            envelope.replace(&BASE64.encode(salt), &BASE64.encode([8_u8; SALT_BYTES]));
        assert_eq!(
            decrypt_export_envelope(&tampered_salt, "fixture-passphrase-42").unwrap_err(),
            "err:encrypted_export_auth_failed"
        );
    }

    #[test]
    fn crypto_rejects_short_passphrase_and_bad_header() {
        assert_eq!(
            encrypt_export_document(&sample_document(), "short").unwrap_err(),
            "err:passphrase_too_short"
        );
        assert_eq!(
            decrypt_export_envelope("{}", "short").unwrap_err(),
            "err:passphrase_too_short"
        );
        // Iterasi di luar rentang ditolak sebelum PBKDF2 (anti-DoS).
        for iterations in [99_999_u32, 2_000_001] {
            let envelope = format!(
                "{{\"app\":\"rustiverse\",\"format\":\"{ENCRYPTED_FORMAT}\",\"version\":1,\
                 \"kdf\":{{\"name\":\"{KDF_NAME}\",\"iterations\":{iterations},\"salt\":\"{}\"}},\
                 \"cipher\":{{\"name\":\"{CIPHER_NAME}\",\"nonce\":\"{}\"}},\
                 \"ciphertext\":\"{}\"}}",
                BASE64.encode([0_u8; SALT_BYTES]),
                BASE64.encode([0_u8; NONCE_BYTES]),
                BASE64.encode([0_u8; 32]),
            );
            assert_eq!(
                decrypt_export_envelope(&envelope, "fixture-passphrase-42").unwrap_err(),
                "err:encrypted_export_invalid"
            );
        }
        // Versi asing dan JSON polos dokumen ekspor bukan envelope.
        let future =
            "{\"app\":\"rustiverse\",\"format\":\"rustiverse-encrypted-export\",\"version\":2}";
        assert_eq!(
            decrypt_export_envelope(future, "fixture-passphrase-42").unwrap_err(),
            "err:encrypted_export_unsupported"
        );
        assert_eq!(
            decrypt_export_envelope(&sample_document().to_string(), "fixture-passphrase-42")
                .unwrap_err(),
            "err:encrypted_export_invalid"
        );
    }

    #[test]
    fn crypto_decrypts_android_fixture_envelope() {
        // Fixture dibuat EncryptedExportCrypto (Java/JVM) dengan
        // salt 00..0f, nonce a0..ab, iterasi 100000, passphrase
        // "fixture-passphrase-42". Dekripsi di sini membuktikan
        // envelope Android terbaca desktop byte-per-byte; enkripsi
        // Rust dengan parameter sama harus menghasilkan ciphertext
        // yang sama persis (AES-GCM deterministik per kunci/nonce).
        let envelope = "{\"app\":\"rustiverse\",\"format\":\"rustiverse-encrypted-export\",\"version\":1,\"kdf\":{\"name\":\"PBKDF2-HMAC-SHA256\",\"iterations\":100000,\"salt\":\"AAECAwQFBgcICQoLDA0ODw==\"},\"cipher\":{\"name\":\"AES-256-GCM\",\"nonce\":\"oKGio6Slpqeoqaqr\"},\"ciphertext\":\"hMFPeseD4uoc8HvVGTeh5QrDLvVAsKHOXkWCHe9kZL4dLnwqLFP9489nhalx0Rwso3r9tYOSIQj6PEngaZe0ucTsszrCTcE3c/wljw8shNJ3YaTxjaTRof/igAITxVK0atEtosLaTvcyGx5tv/6yTbvn5Vv7ntEkhFFvSmD07+rCvGegPSatd4LnWR3kBwqTpgB3opAVofYEJfkijG75GffwUtXloFsYumTnq8ylXkdQV/JE3uWBG/Rzyn1sFlVaUUxq8TUfpranNUbNiy4iuzE+H27m+U54LShOwyFxEm618hvvgcb/ARRkz+JNP4HTld5LPqDozhRPP4J3++Wd0Dc1Q99+C+NdQRepcn5QCyjp4tmo8AIh1nXwHE9qFTqgAC1gKJXI7ro1Q3MBc1RdhIxpfwadv7KkXYLjUp1NulJOhlZJ2dM0bcE4M45A9fOR21r2tm3vSLZbtLfLf2Ec9WsxV+K22Qg/FFmSK2XfEDqo9qvvMx8MiCYYZuoNI1pShxHnfLBf6gS1oQMlhEJlonBFOg8kHSV/Ky4Cmfd2ufFtV69+rKf6v87DK5+nXMXVA908Dm8L9p19WykQOCFH04KnM5UdZtIU0HQvQI12hwOtnA==\"}";
        let document = decrypt_export_envelope(envelope, "fixture-passphrase-42").unwrap();
        assert_eq!(document["profiles"][0]["name"], "Fixture Alpha");
        assert_eq!(
            document["profiles"][0]["session_cookies"][0]["value"],
            "synthetic-value-123"
        );
        let salt: [u8; SALT_BYTES] = std::array::from_fn(|i| i as u8);
        let nonce: [u8; NONCE_BYTES] = std::array::from_fn(|i| 0xa0 + i as u8);
        // Plaintext persis yang dienkripsi fixture Java.
        let fixture_plaintext = "{\"app\":\"rustiverse\",\"schema_version\":1,\"sessions_included\":true,\"settings\":{\"theme\":\"pine\",\"language\":\"en\",\"sort_mode\":\"manual\"},\"profiles\":[{\"name\":\"Fixture Alpha\",\"role\":\"Tester\",\"task_note\":\"\",\"label\":\"\",\"country\":\"\",\"proxy_url\":\"\",\"sort_order\":0,\"pinned\":false,\"session_cookies\":[{\"name\":\"fixture_session\",\"value\":\"synthetic-value-123\",\"domain\":\".muse.ai\",\"path\":\"/\",\"expires_unix\":1893456000,\"secure\":true,\"http_only\":true,\"same_site\":\"lax\"}]}]}";
        let reencrypted = encrypt_plaintext_with(
            fixture_plaintext.as_bytes(),
            "fixture-passphrase-42",
            &salt,
            &nonce,
            MIN_KDF_ITERATIONS,
        )
        .unwrap();
        let fixture: Value = serde_json::from_str(envelope).unwrap();
        let ours: Value = serde_json::from_str(&reencrypted).unwrap();
        assert_eq!(ours["ciphertext"], fixture["ciphertext"]);
    }

    #[test]
    fn cookie_domain_filter_fixture() {
        let cookies = vec![
            cookie("a", "muse.ai"),
            cookie("b", ".muse.ai"),
            cookie("c", "auth.meta.com"),
            cookie("d", ".auth.meta.com"),
            cookie("e", "AUTH.META.COM"),
            cookie("f", "www.muse.ai"),
            cookie("g", ".meta.com"),
            cookie("h", "muse.ai.evil.example"),
            cookie("i", "evil-muse.ai"),
            cookie("j", ".sub.muse.ai"),
            cookie("k", "meta.com"),
            cookie("l", ""),
        ];
        let kept = sanitize_session_cookies(cookies, NOW);
        let names: Vec<&str> = kept.iter().map(|c| c.name.as_str()).collect();
        // Urutan deterministik domain lalu nama:
        // .auth.meta.com, .muse.ai, auth.meta.com, muse.ai.
        assert_eq!(names, vec!["d", "b", "c", "e", "a"]);
        // Domain ternormalisasi huruf kecil, titik depan dipertahankan.
        assert!(kept.iter().any(|c| c.domain == "auth.meta.com"));
        assert!(kept.iter().any(|c| c.domain == ".auth.meta.com"));
    }

    #[test]
    fn cookie_sanitize_drops_expired_and_broken_and_dedupes() {
        let mut expired = cookie("old", "muse.ai");
        expired.expires_unix = Some(NOW - 1);
        let mut bad_name = cookie("bad name", "muse.ai");
        bad_name.value = "x".to_string();
        let mut bad_value = cookie("badvalue", "muse.ai");
        bad_value.value = "a;b".to_string();
        let mut first = cookie("dup", ".muse.ai");
        first.value = "first".to_string();
        let mut last = cookie("dup", ".muse.ai");
        last.value = "last".to_string();
        last.same_site = Some("Bogus".to_string());
        let kept = sanitize_session_cookies(vec![expired, bad_name, bad_value, first, last], NOW);
        assert_eq!(kept.len(), 1);
        assert_eq!(kept[0].value, "last");
        assert_eq!(kept[0].same_site, None);
    }

    #[test]
    fn parse_import_document_filters_cookies_and_redacts_proxy() {
        let document = json!({
            "app": "rustiverse",
            "schema_version": 1,
            "sessions_included": true,
            "settings": {"theme": "mono-ink", "language": "xx", "sort_mode": "name"},
            "profiles": [
                {
                    "name": "Beta", "role": "Dev", "task_note": "tugas",
                    "label": "VPN SG", "country": "SG",
                    "proxy_url": "socks5://user:secret@proxy.example:1080",
                    "sort_order": 1, "pinned": false,
                    "session_cookies": [
                        {"name": "ok", "value": "v1", "domain": ".muse.ai",
                         "path": "/", "expires_unix": NOW + 3600,
                         "secure": true, "http_only": true, "same_site": "lax"},
                        {"name": "foreign", "value": "v2", "domain": ".example.com",
                         "path": "/", "expires_unix": null,
                         "secure": true, "http_only": false, "same_site": null}
                    ]
                },
                {"name": "Alpha", "sort_order": 0, "pinned": true},
                {"name": "", "sort_order": 2},
                {"name": "Gamma", "role": 42}
            ]
        });
        let parsed = parse_import_document(&document, NOW).unwrap();
        assert!(parsed.sessions_included);
        assert_eq!(parsed.theme.as_deref(), Some("mono-ink"));
        assert_eq!(parsed.language, None);
        assert_eq!(parsed.sort_mode.as_deref(), Some("name"));
        assert_eq!(parsed.invalid_count, 2);
        // Pinned dulu walau sort_order file lebih besar.
        assert_eq!(parsed.profiles[0].name, "Alpha");
        let beta = &parsed.profiles[1];
        assert_eq!(beta.proxy_url, "socks5://proxy.example:1080");
        assert!(beta.proxy_redacted);
        assert_eq!(beta.session_cookies.len(), 1);
        assert_eq!(beta.session_cookies[0].name, "ok");
    }

    #[test]
    fn unique_import_name_renames_collisions() {
        let mut taken: HashSet<String> = ["alpha", "alpha (2)"]
            .iter()
            .map(|name| duplicate_name_key(name))
            .collect();
        assert_eq!(unique_import_name("Beta", &taken).as_deref(), Some("Beta"));
        let renamed = unique_import_name("Alpha", &taken).unwrap();
        assert_eq!(renamed, "Alpha (3)");
        taken.insert(duplicate_name_key(&renamed));
        // Nama 40 karakter yang bentrok dipotong supaya suffix muat.
        let long = "A".repeat(40);
        taken.insert(duplicate_name_key(&long));
        let renamed_long = unique_import_name(&long, &taken).unwrap();
        assert!(renamed_long.chars().count() <= 40);
        assert!(renamed_long.ends_with(" (2)"));
    }
}
