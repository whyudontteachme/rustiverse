//! Rustiverse desktop — shell Tauri v2 di sekeliling core Rust.
//!
//! SATU jendela aplikasi: sidebar profil di kiri (frontend lokal) dan
//! webview muse.ai resmi profil aktif di kanan sebagai webview anak
//! (multiwebview Tauri, fitur `unstable`). Pindah profil menukar webview
//! yang tampil; webview profil lain dipertahankan hidup (hide, bukan
//! destroy) jadi tidak reload. Data browsing tiap profil terisolasi:
//! - Windows: `profile_identifier` (profil bernama WebView2, satu proses
//!   browser bersama, cookies/storage terpisah per profil).
//! - macOS 14+: `profile_identifier` (WKWebsiteDataStore per profil).
//!   `data_directory` tidak didukung WKWebView, karena itu
//!   `minimumSystemVersion` di tauri.conf.json dipasang 14.0.
//! - Linux: `profile_identifier` tidak didukung WebKitGTK, jadi tiap
//!   profil memakai `data_directory` sendiri di app data dir.
//!
//! Aplikasi tidak punya form password dan tidak menyimpan password.
//! Yang disimpan lokal hanya daftar nama profil (profiles.json) dan data
//! sesi webview masing-masing profil, seperti di browser.
//!
//! v1.0 menambah halaman Katalog Skill di frontend lokal: saat aktif,
//! webview profil disembunyikan (tetap hidup, tidak reload) dan area
//! konten menampilkan katalog; kembali ke profil menampilkannya lagi.
//! Katalog diambil frontend dari API statis Rustiverse, bukan Rust.
//!
//! v1.0 dwibahasa EN (default) / ID: string UI hidup di frontend.
//! Error command dikembalikan sebagai kode stabil
//! `err:<kode>[:detail]` yang diterjemahkan frontend, jadi backend
//! tidak perlu tahu bahasa untuk pesan error. Satu-satunya string
//! backend yang tampil ke pengguna adalah judul jendela halaman
//! katalog; bahasanya disimpan lewat command `set_language`.
//!
//! Tab per profil: bar tab selalu tampil di bawah toolbar (webview
//! anak selalu digeser turun setinggi bar, layout stabil). Tab
//! pertama muse.ai tidak bisa ditutup; link eksternal main-frame,
//! window.open/target=_blank (termasuk popup konektor/OAuth), Tes IP,
//! dan tombol +/Ctrl+T membuka tab ekstra baru milik profil yang
//! sama (sesi/cookie/proxy/zoom ikut pemilik), hidup tanpa reload
//! saat pindah tab/profil. Maks 8 tab/profil termasuk tab utama:
//! membuka tab ke-9 menutup tab ekstra non-aktif paling lama tidak
//! dipakai (bukan tab utama/aktif/pembuka) dengan sinkronisasi
//! `closed` ke jendela palsunya — dipilih tutup, bukan tidurkan,
//! supaya state OAuth basi tidak hidup lagi diam-diam. Callback
//! muse.ai tab otorisasi (armed/from_main per tab) kembali ke
//! tab/profil yang memulai lalu tabnya tertutup sendiri.
//!
//! v1.0 unduhan desktop: handler `on_download` di semua webview tab
//! menyimpan file ke folder Downloads pengguna dengan nama
//! saran server yang disanitasi dan anti-tabrakan (tidak menimpa file
//! lama diam-diam, tidak ada eksekusi otomatis). Statusnya dikirim ke
//! frontend utama sebagai event `download-changed` untuk toast kecil
//! di sidebar. Tab perantara yang isinya ternyata unduhan (halaman
//! belum termuat) ditutup lagi supaya tidak menyisakan tab kosong.
//!
//! v1.0 proxy per profil: proxy http/socks5 opsional per profil
//! dipasang ke semua webview tab profil lewat
//! `WebviewBuilder::proxy_url`.
//! Default tanpa proxy. Proxy yang mati membuat halaman gagal dimuat
//! (fail-closed), tidak pernah diam-diam jatuh ke koneksi langsung:
//! proxy tersimpan yang tidak valid pun menolak membuat webview.
//! Password proxy tidak pernah dikirim balik ke frontend (hanya
//! bentuk tersamar `proxy_display`) dan tidak pernah di-log.
//!
//! Hemat RAM desktop (lokal, belum rilis): tab ekstra yang lama
//! tidak dibuka ditidurkan (webview ditutup, hanya URL + flag tab
//! yang disimpan; dibuka lagi = muat ulang URL itu dengan sesi/
//! proxy/zoom profil yang sama, draft/scroll tidak dipertahankan).
//! Profil lama tidak aktif ditidurkan utuh (semua webview-nya
//! ditutup, sesi login tetap di disk; bangun hanya memuat ulang
//! tab aktifnya, tab lain tetap tidur sampai dipilih). Tab aktif
//! profil aktif dan tab utama profil aktif tidak pernah tidur.
//! Tab otorisasi yang belum selesai (token jendela palsu, atau
//! armed + from_main) dan tab/profil dengan unduhan berjalan tidak
//! ditidurkan, supaya callback MCP/OAuth dan unduhan tidak rusak.
//! Mode Hemat/Seimbang/Tanpa tidur + ambang menit persisten di
//! memory-settings.json; default Seimbang (tab 30 mnt, profil
//! 60 mnt), Hemat tab 2/profil 5. Pemeriksa berkala 30 detik di
//! thread terpisah, tidak memblokir UI. Di Windows, jendela yang
//! di-minimize membekukan webview profil/tab (WebView2
//! `ICoreWebView2_3::TrySuspend`) dan menurunkan target memori
//! (`ICoreWebView2_19::SetMemoryUsageTargetLevel` Low); restore
//! me-Resume tanpa reload. Tab otorisasi belum selesai dan tab
//! dengan unduhan berjalan tidak dibekukan. Webview profil/tab
//! yang tidak aktif juga ditargetkan Low oleh pemeriksa berkala.
//! macOS/Linux tidak punya padanan suspend ini (no-op jujur);
//! tidur berbasis waktu tetap jalan di semua platform.
//!
//! v1.0 model supporter: free maks 3 akun, supporter maks 8,
//! unlimited tanpa batas; semua fitur lain terbuka di semua tier.
//! Kode supporter diverifikasi offline oleh core Rust (Ed25519,
//! kunci publik tertanam) — tidak ada server/akun Rustiverse dan
//! tidak ada penonaktifan jarak jauh. Yang disimpan lokal hanya
//! tier + serial di supporter.json, bukan kode utuh. Profil lama
//! di atas batas tetap jalan (grandfather); hanya penambahan
//! profil baru yang ditahan saat jumlah profil mencapai batas.

use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::webview::{DownloadEvent, PageLoadEvent, WebviewBuilder};
use tauri::{
    AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, State, WebviewUrl, WindowEvent,
};
use tauri_plugin_deep_link::DeepLinkExt;

mod encrypted_export;

use encrypted_export::{
    decrypt_export_envelope, duplicate_name_key, encrypt_export_document, parse_import_document,
    sanitize_session_cookies, unique_import_name, validate_passphrase, ImportDocument,
    SessionCookie,
};

const HOME_URL: &str = "https://muse.ai";
const MAIN_LABEL: &str = "main";
/// Rustiverse Mail di dalam aplikasi: webview anak khusus dengan
/// label + sesi sendiri (bukan tab profil Muse mana pun), koneksi
/// langsung tanpa proxy profil. Identifier sesinya di-hash dari
/// seed khusus ini (Windows/macOS `profile_identifier`), yang tidak
/// pernah sama dengan id profil (`rv…x…` dari core); di Linux
/// folder datanya `app_data/mail`, terpisah dari `app_data/profiles`.
const MAIL_URL: &str = "https://mail.rustiverse.my.id";
const MAIL_LABEL: &str = "rustiverse-mail";
#[cfg(any(windows, target_os = "macos", test))]
const MAIL_PROFILE_SEED: &str = "rustiverse-mail:webview-v1";
/// Lebar sidebar profil (px logis), harus sama dengan CSS frontend.
/// 300px supaya nama profil panjang + label jalur proxy + tombol
/// aksi baris tetap rapi untuk banyak akun.
const SIDEBAR_WIDTH: f64 = 300.0;
/// Tinggi toolbar konten di atas webview profil (px logis), sama dengan CSS.
const TOOLBAR_HEIGHT: f64 = 48.0;
/// Tinggi bar tab di bawah toolbar (px logis), sama dengan CSS.
/// Bar selalu tampil dan webview anak selalu di bawahnya.
const TAB_BAR_HEIGHT: f64 = 40.0;
/// Maks tab per profil termasuk tab utama muse.ai.
const MAX_TABS_PER_PROFILE: usize = 8;
/// Id tab utama muse.ai (tidak bisa ditutup); tab ekstra mulai 1.
const MAIN_TAB_ID: u64 = 0;
/// Host penanda window.close() dari halaman tab ekstra.
const POPUP_CLOSE_HOST: &str = "popup-close.rustiverse.invalid";
/// Host penanda window.open() dari halaman tab mana pun: script
/// `popup_open.js` mengembalikan objek jendela palsu ke halaman lalu
/// meneruskan URL tujuan lewat navigasi ke host ini, yang dicegat
/// on_navigation. Tanpa ini window.open bawaan mengembalikan null
/// (handler menjawab Deny) dan halaman connect connector muse.ai
/// menyimpulkan popup diblokir ("Please allow pop-ups").
const POPUP_OPEN_HOST: &str = "popup-open.rustiverse.invalid";
/// Script pencegat window.open, dipasang di semua webview tab.
const POPUP_OPEN_SCRIPT: &str = include_str!("popup_open.js");

#[derive(Clone, Serialize, Deserialize)]
struct Profile {
    id: String,
    name: String,
    created_at_ms: u64,
    // Field lama yang sudah tidak dipakai di profiles.json versi
    // sebelumnya diabaikan serde (unknown fields), jadi file lama
    // tetap terbaca apa adanya tanpa migrasi.
    /// URL proxy profil ini (`http://`/`socks5://`, tervalidasi saat
    /// disimpan). Kosong = tanpa proxy (default, "No VPN"). Bisa
    /// memuat password: jangan pernah di-log atau dikirim utuh ke
    /// frontend (lihat `proxy_display`).
    #[serde(default)]
    proxy_url: String,
    /// Label jalur buatan pengguna, mis. "VPN US".
    #[serde(default)]
    proxy_label: String,
    /// Negara proxy buatan pengguna, mis. "US".
    #[serde(default)]
    proxy_country: String,
    /// Zoom webview profil ini (1.0 = 100%), persisten di
    /// profiles.json. File lama tanpa field ini = 1.0; nilai di
    /// luar 0.5..=2.0 / tidak finite disanitasi saat dipakai
    /// (`sanitize_zoom`), jadi edit tangan tidak merusak sesi.
    #[serde(default = "default_zoom")]
    zoom: f64,
    /// Label peran bebas Tim Profil, mis. "Software Engineer".
    /// Profil lama tanpa field ini = kosong aman.
    #[serde(default)]
    role: String,
    /// Catatan tugas manual satu baris per profil.
    #[serde(default)]
    task_note: String,
    /// Urutan manual persisten. -1 = profil lama/belum dinormalisasi;
    /// urutan vektor profiles.json dipakai sebagai urutan awal stabil.
    #[serde(default = "default_sort_order")]
    sort_order: i64,
    /// Profil disematkan: selalu grup atas, urutan manual tetap
    /// berlaku di dalam grup pinned/unpinned masing-masing.
    #[serde(default)]
    pinned: bool,
    /// Terakhir profil diaktifkan (epoch ms), untuk sort Terakhir
    /// dipakai. 0 = belum pernah dibuka di versi ini.
    #[serde(default)]
    last_used_at_ms: u64,
}

fn default_sort_order() -> i64 {
    -1
}

/// Normalisasi urutan manual tanpa mengubah urutan relatif yang
/// sudah ada: nilai hilang/negatif/duplikat membuat seluruh daftar
/// dinomori ulang mengikuti urutan vektor saat ini (urutan existing
/// profil lama). Nilai valid unik dipertahankan apa adanya.
fn normalize_profile_order(profiles: &mut [Profile]) {
    let mut seen = std::collections::HashSet::new();
    let valid = profiles
        .iter()
        .all(|p| p.sort_order >= 0 && seen.insert(p.sort_order));
    if !valid {
        for (index, profile) in profiles.iter_mut().enumerate() {
            profile.sort_order = index as i64;
        }
    }
}

/// Urutan manual tampil: pinned dulu, lalu sort_order, lalu nama
/// sebagai tie-break stabil untuk data edit tangan.
fn manual_profile_order(profiles: &mut [Profile]) {
    normalize_profile_order(profiles);
    profiles.sort_by(|a, b| {
        b.pinned
            .cmp(&a.pinned)
            .then(a.sort_order.cmp(&b.sort_order))
            .then(a.name.to_lowercase().cmp(&b.name.to_lowercase()))
    });
}

/// Rapikan teks bebas peran/catatan: kontrol jadi spasi, spasi
/// beruntun diciutkan, dibatasi panjang (karakter).
fn sanitize_profile_text(raw: &str, max_chars: usize) -> String {
    let cleaned: String = raw
        .chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect();
    cleaned
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .chars()
        .take(max_chars)
        .collect::<String>()
        .trim_end()
        .to_string()
}

const ROLE_MAX_CHARS: usize = 40;
const TASK_NOTE_MAX_CHARS: usize = 120;
/// Jendela heuristik aktivitas: sinyal generik halaman muse.ai
/// (judul berubah/navigasi/selesai muat) dalam rentang ini =
/// status "active". Bukan klaim Muse sedang bekerja.
const ACTIVITY_WINDOW_MS: u64 = 90_000;

/// Status heuristik jujur: sleeping / active / idle.
fn activity_status(
    sleeping: bool,
    loaded: bool,
    is_active_profile: bool,
    last_activity_ms: u64,
    now: u64,
) -> &'static str {
    if sleeping {
        "sleeping"
    } else if loaded
        && (is_active_profile
            || (last_activity_ms > 0 && now.saturating_sub(last_activity_ms) <= ACTIVITY_WINDOW_MS))
    {
        "active"
    } else {
        "idle"
    }
}

/// Cap waktu sinyal aktivitas generik terakhir per profil.
/// Isi halaman/judul tidak pernah disimpan, hanya cap waktunya.
struct ActivityTracker(Mutex<HashMap<String, u64>>);

fn mark_profile_activity(app: &AppHandle, profile_id: &str) {
    let now = now_ms();
    let transitioned = {
        let tracker = app.state::<ActivityTracker>();
        let mut map = tracker.0.lock().expect("kunci aktivitas profil");
        let previous = map.insert(profile_id.to_string(), now).unwrap_or(0);
        previous == 0 || now.saturating_sub(previous) > ACTIVITY_WINDOW_MS
    };
    // Hanya transisi idle->active yang membangunkan frontend;
    // sinyal beruntun tidak membanjiri event.
    if transitioned {
        notify_profiles_changed(app);
    }
}

fn default_zoom() -> f64 {
    1.0
}

/// Zoom hanya dipercaya di rentang UI 50%..200%; selain itu
/// (termasuk NaN/inf dari profiles.json edit tangan) kembali 100%.
fn sanitize_zoom(zoom: f64) -> f64 {
    if zoom.is_finite() && (0.5..=2.0).contains(&zoom) {
        (zoom * 100.0).round() / 100.0
    } else {
        1.0
    }
}

/// Debug manual: `proxy_url` bisa memuat password, jadi yang tampil
/// hanya bentuk tersamarnya. Mencegah password bocor lewat log/panic
/// yang mencetak struct profil.
impl std::fmt::Debug for Profile {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Profile")
            .field("id", &self.id)
            .field("name", &self.name)
            .field("created_at_ms", &self.created_at_ms)
            .field("proxy_url", &proxy_display(&self.proxy_url))
            .field("proxy_label", &self.proxy_label)
            .field("proxy_country", &self.proxy_country)
            .field("zoom", &self.zoom)
            .field("role", &self.role)
            .field("task_note", &self.task_note)
            .field("sort_order", &self.sort_order)
            .field("pinned", &self.pinned)
            .field("last_used_at_ms", &self.last_used_at_ms)
            .finish()
    }
}

#[derive(Debug, Clone, Serialize)]
struct ProfileView {
    id: String,
    name: String,
    initials: String,
    color: String,
    /// Profil yang webview-nya sedang tampil di area konten.
    active: bool,
    /// Webview profil sudah dibuat dan dipertahankan hidup.
    loaded: bool,
    /// Profil ditidurkan hemat RAM: semua webview-nya ditutup,
    /// sesi login tetap di disk, klik profil memuat ulang tab
    /// aktifnya saja. Profil yang belum pernah dibuka bukan
    /// tidur (`loaded` false, `sleeping` false).
    sleeping: bool,
    /// True bila profil ini punya proxy tersimpan.
    has_proxy: bool,
    /// Proxy tersamar untuk ditampilkan/di-prefill modal, mis.
    /// `socks5://user:••••••@proxy.example:1080`. Password asli tidak
    /// pernah meninggalkan backend.
    proxy_display: String,
    proxy_label: String,
    proxy_country: String,
    /// Zoom tersimpan profil ini (tersanitasi 0.5..=2.0).
    zoom: f64,
    role: String,
    task_note: String,
    sort_order: i64,
    pinned: bool,
    last_used_at_ms: u64,
    /// "active" | "idle" | "sleeping" (heuristik aktivitas,
    /// bukan status pekerjaan Muse di dalam).
    activity_status: String,
}

/// Id profil aktif yang tampil di area konten jendela utama.
struct ActiveProfile(Mutex<Option<String>>);

/// True saat halaman Katalog Skill frontend lokal menempati area konten.
/// Webview profil aktif disembunyikan tapi dipertahankan hidup; profil
/// aktif tidak berubah, jadi kembali ke profil tidak reload.
struct SkillMode(Mutex<bool>);

/// True saat modal frontend lokal (konfirmasi hapus profil) terbuka.
/// Webview profil anak menutupi area konten di atas frontend, jadi
/// selama modal tampil webview profil disembunyikan (tetap hidup)
/// supaya modal tidak tertutup; ditampilkan lagi saat modal tutup.
struct OverlayMode(Mutex<bool>);

/// State webview Rustiverse Mail: `visible` = mode mail aktif
/// (webview mail menempati area konten, webview profil diparkir
/// seperti mode skill); `creating` = reservasi pembuatan webview
/// mail supaya klik Open Mail beruntun tidak membuat dua webview
/// label sama. Overlay modal hanya menyembunyikan webview mail
/// sementara tanpa mengubah `visible`.
#[derive(Default)]
struct MailState {
    visible: bool,
    creating: bool,
}

struct MailMode(Mutex<MailState>);

/// Bahasa UI ("en" default / "id") dari frontend, hanya untuk judul
/// jendela halaman katalog. Pesan error tidak memakai ini: error
/// dikembalikan sebagai kode `err:<kode>[:detail]` (lihat `err_code`)
/// dan diterjemahkan frontend sesuai bahasanya.
struct UiLang(Mutex<String>);

/// Kunci siklus hidup webview: pemeriksa hemat RAM memegangnya
/// saat menutup webview tab/profil tidur, `activate_profile`
/// memegangnya saat memastikan webview tab aktif ada. Tanpa ini
/// ada balapan sempit: pemeriksa memutuskan menidurkan profil,
/// pengguna mengklik profil itu (webview masih ada jadi tidak
/// dibuat ulang), lalu pemeriksa menutup webview yang baru saja
/// ditampilkan. Kunci hanya dipegang selama penutupan/pembuatan
/// webview, tidak pernah sambil memegang kunci tab.
struct WebviewLifecycle(Mutex<()>);

fn ui_lang(app: &AppHandle) -> String {
    app.state::<UiLang>()
        .0
        .lock()
        .expect("kunci bahasa UI")
        .clone()
}

fn skill_window_title(app: &AppHandle) -> &'static str {
    if ui_lang(app) == "id" {
        "Katalog Skill — Rustiverse"
    } else {
        "Skill Catalog — Rustiverse"
    }
}

/// Kode error stabil untuk frontend: `err:<kode>` atau
/// `err:<kode>:<detail>` (detail boleh memuat titik dua).
fn err_code(code: &str) -> String {
    format!("err:{code}")
}

fn err_code_detail(code: &str, detail: impl std::fmt::Display) -> String {
    format!("err:{code}:{detail}")
}

/// Error validasi nama dari core -> kode, supaya frontend yang
/// menerjemahkan (core dipakai bersama Android, tidak diubah).
fn profile_name_error(error: rustiverse_core::ProfileError) -> String {
    use rustiverse_core::ProfileError;
    match error {
        ProfileError::EmptyName => err_code("name_empty"),
        ProfileError::NameTooLong { max } => err_code_detail("name_too_long", max),
        ProfileError::ControlCharacters => err_code("name_control"),
    }
}

/// Validasi ketat URL proxy per profil: hanya skema `http`
/// atau `socks5` (dua skema yang didukung `WebviewBuilder::proxy_url`
/// Tauri/wry), host dan port eksplisit wajib, tanpa path/query/
/// fragment, password hanya boleh bila ada username. Mengembalikan
/// URL ternormalisasi dari parser (yang dipasang ke webview persis
/// yang divalidasi di sini). Error sebagai kode `err:<kode>` untuk
/// diterjemahkan frontend; isi URL tidak pernah ikut di pesan error
/// karena bisa memuat password.
fn validate_proxy_url(text: &str) -> Result<tauri::Url, String> {
    let text = text.trim();
    if text.is_empty() || text.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err(err_code("proxy_invalid"));
    }
    let url: tauri::Url = text.parse().map_err(|_| err_code("proxy_invalid"))?;
    if !matches!(url.scheme(), "http" | "socks5") {
        return Err(err_code("proxy_scheme"));
    }
    match url.host_str() {
        Some(host) if !host.is_empty() => {}
        _ => return Err(err_code("proxy_host")),
    }
    match url.port() {
        Some(port) if port != 0 => {}
        _ => return Err(err_code("proxy_port")),
    }
    if !matches!(url.path(), "" | "/") || url.query().is_some() || url.fragment().is_some() {
        return Err(err_code("proxy_extra"));
    }
    if url.username().is_empty() && url.password().is_some() {
        return Err(err_code("proxy_invalid"));
    }
    Ok(url)
}

/// Bentuk string tersimpan proxy ternormalisasi:
/// `skema://[user[:pass]@]host:port` tanpa "/" ekor dari parser.
fn proxy_url_string(url: &tauri::Url) -> String {
    url.to_string().trim_end_matches('/').to_string()
}

/// Bentuk tersamar proxy untuk frontend: password diganti `••••••`,
/// sisanya (skema/user/host/port) tetap terbaca supaya pengguna tahu
/// proxy mana yang tersimpan. Kosong tetap kosong. Proxy tersimpan
/// yang tidak bisa diparse (profiles.json diedit tangan) ditampilkan
/// sebagai titik-titik saja — isinya tidak pernah bocor apa adanya.
fn proxy_display(proxy_url: &str) -> String {
    if proxy_url.trim().is_empty() {
        return String::new();
    }
    let Ok(url) = proxy_url.parse::<tauri::Url>() else {
        return "••••••".to_string();
    };
    // Rakit manual, bukan set_password("••••••"): setter URL akan
    // mem-persen-encode titik-titiknya jadi %E2%80%A2... yang tidak
    // terbaca. Host IPv6 perlu kurung siku.
    let Some(host) = url.host_str() else {
        return "••••••".to_string();
    };
    // host_str parser url sudah memberi kurung siku untuk IPv6.
    let host = if host.contains(':') && !host.starts_with('[') {
        format!("[{host}]")
    } else {
        host.to_string()
    };
    let auth = if url.username().is_empty() {
        String::new()
    } else if url.password().is_some() {
        format!("{}:••••••@", url.username())
    } else {
        format!("{}@", url.username())
    };
    match url.port() {
        Some(port) => format!("{}://{auth}{host}:{port}", url.scheme()),
        None => format!("{}://{auth}{host}", url.scheme()),
    }
}

/// Bentuk proxy untuk ekspor profil: kredensial (user dan/atau
/// password) dibuang seluruhnya, tersisa `skema://host:port`.
/// Mengembalikan (url, teredaksi): `teredaksi` true bila ada
/// kredensial yang dibuang atau proxy tersimpan tidak bisa diparse
/// (diekspor kosong, isinya tidak pernah bocor apa adanya).
fn proxy_export(proxy_url: &str) -> (String, bool) {
    if proxy_url.trim().is_empty() {
        return (String::new(), false);
    }
    let Ok(url) = proxy_url.parse::<tauri::Url>() else {
        return (String::new(), true);
    };
    let Some(host) = url.host_str() else {
        return (String::new(), true);
    };
    let host = if host.contains(':') && !host.starts_with('[') {
        format!("[{host}]")
    } else {
        host.to_string()
    };
    let redacted = !url.username().is_empty() || url.password().is_some();
    let clean = match url.port() {
        Some(port) => format!("{}://{host}:{port}", url.scheme()),
        None => format!("{}://{host}", url.scheme()),
    };
    (clean, redacted)
}

/// Pasang proxy profil ke builder webview tab mana pun. Tanpa proxy = builder apa adanya (koneksi langsung,
/// default). Proxy tersimpan yang tidak valid adalah error, BUKAN
/// fallback diam-diam ke koneksi langsung (fail-closed): pemanggil
/// membatalkan pembuatan webview dan frontend menampilkan errornya.
fn with_profile_proxy<R: tauri::Runtime>(
    builder: WebviewBuilder<R>,
    profile: &Profile,
) -> Result<WebviewBuilder<R>, String> {
    if profile.proxy_url.trim().is_empty() {
        return Ok(builder);
    }
    let url = validate_proxy_url(&profile.proxy_url)?;
    Ok(builder.proxy_url(url))
}

/// Folder data WebView2 khusus profil ber-proxy di Windows.
/// Akar bug v1.0.1: di WebView2 proxy diteruskan wry sebagai
/// `--proxy-server` pada argumen browser *environment*, dan satu
/// user-data folder hanya boleh dipakai satu environment dengan
/// argumen yang sama selama prosesnya hidup. Semua profil dulu
/// berbagi folder data bawaan, jadi profil ber-proxy pertama yang
/// dibuat setelah profil langsung (atau sebaliknya) gagal dengan
/// HRESULT 0x8007139F. Profil ber-proxy karena itu memakai folder
/// environment sendiri; hash endpoint di nama folder membuat
/// ganti proxy = environment baru (tanpa restart), dengan konsekuensi
/// jujur sesi login profil ber-proxy terpisah dari sesi langsungnya
/// dan berubah endpoint berarti login lagi. Profil langsung tidak
/// disentuh: folder + profile_identifier lama, sesi terbawa.
#[cfg(windows)]
fn proxy_env_dir(store: &ProfileStore, profile: &Profile) -> Option<PathBuf> {
    if profile.proxy_url.trim().is_empty() {
        return None;
    }
    // FNV-1a atas endpoint ternormalisasi tanpa kredensial: cukup
    // membedakan environment, bukan untuk keamanan.
    let endpoint = validate_proxy_url(&profile.proxy_url)
        .map(|url| {
            format!(
                "{}://{}:{}",
                url.scheme(),
                url.host_str().unwrap_or_default(),
                url.port().unwrap_or_default()
            )
        })
        .unwrap_or_else(|_| profile.proxy_url.clone());
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in endpoint.bytes() {
        hash ^= u64::from(byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    Some(
        store
            .app_data
            .join("profiles")
            .join(&profile.id)
            .join(format!("wv2-proxy-{hash:016x}")),
    )
}

/// Pasang folder data per profil ke builder: Linux selalu folder
/// profil sendiri (isolasi sesi), Windows hanya profil ber-proxy
/// (environment WebView2 sendiri, lihat `proxy_env_dir`).
fn with_profile_data_dir<R: tauri::Runtime>(
    builder: WebviewBuilder<R>,
    store: &ProfileStore,
    profile: &Profile,
) -> Result<WebviewBuilder<R>, String> {
    #[cfg(target_os = "linux")]
    {
        let dir = store.app_data.join("profiles").join(&profile.id);
        fs::create_dir_all(&dir).map_err(|e| err_code_detail("profile_dir", e))?;
        Ok(builder.data_directory(dir))
    }
    #[cfg(windows)]
    {
        match proxy_env_dir(store, profile) {
            Some(dir) => {
                fs::create_dir_all(&dir).map_err(|e| err_code_detail("profile_dir", e))?;
                Ok(builder.data_directory(dir))
            }
            None => Ok(builder),
        }
    }
    #[cfg(not(any(target_os = "linux", windows)))]
    {
        let _ = store;
        Ok(builder)
    }
}

/// Validasi field teks pendek modal rute (label, negara):
/// dipangkas, tanpa karakter kontrol, panjang dibatasi.
fn validate_short_field(text: &str, max_chars: usize) -> Result<String, String> {
    let text = text.trim();
    if text.chars().any(|c| c.is_control()) {
        return Err(err_code("field_control"));
    }
    if text.chars().count() > max_chars {
        return Err(err_code_detail("field_too_long", max_chars));
    }
    Ok(text.to_string())
}

/// Satu tab dalam set tab satu profil. Tab utama (`MAIN_TAB_ID`)
/// adalah muse.ai profil itu dan tidak bisa ditutup; tab ekstra
/// dibuka link eksternal main-frame, window.open/target=_blank
/// (popup konektor/OAuth), Tes IP, atau tombol +/Ctrl+T (tab
/// muse.ai kedua). Semua tab satu profil memakai
/// profile_identifier/data_directory/proxy/zoom yang sama persis,
/// jadi sesi/cookie menempel ke akun pemiliknya.
#[derive(Clone)]
struct TabState {
    id: u64,
    /// URL terakhir yang diketahui (awal dibuka, lalu tiap
    /// `on_page_load` Finished). Dipakai label/tooltip bar tab dan
    /// memuat ulang tab saat webview-nya dibuat ulang (proxy).
    url: String,
    /// Tab sudah pernah mengunjungi host selain muse.ai (atau dibuka
    /// ke host selain muse.ai). Tab otorisasi hanya otomatis
    /// tertutup setelah navigasi balik ke muse.ai selesai dimuat
    /// DAN armed, supaya tab yang memang dibuka ke muse.ai (Ctrl+T)
    /// tidak langsung tertutup, sedangkan callback OAuth
    /// (code/state di query) diterima dulu sebelum tab ditutup.
    armed: bool,
    /// Tab dibuka dari navigasi main-frame tab utama (link eksternal
    /// dari chat / redirect login), bukan window.open. Navigasi
    /// balik ke muse.ai dari tab seperti ini diteruskan ke tab
    /// utama apa adanya (callback login diterima halaman utama),
    /// lalu tab ini (dan rantai tab bersarang di atasnya) ditutup.
    /// Tab bersarang mewarisi flag ini dari tab pembukanya.
    from_main: bool,
    /// URL awal tab ini dibuka (direset tiap tab diarahkan ulang
    /// oleh jendela palsu pemiliknya). Dipakai handler unduhan:
    /// unduhan yang URL-nya persis URL awal berarti tab ini memang
    /// dibuka hanya untuk mengunduh.
    initial_url: String,
    /// True setelah halaman tab selesai dimuat (`on_page_load`
    /// Finished). Tab yang belum loaded dan langsung mengunduh
    /// adalah tab kosong sisa link unduhan, jadi ditutup lagi
    /// setelah unduhan dimulai; tab yang halamannya sudah termuat
    /// (demo/OAuth) tidak ditutup saat unduhan dari dalamnya.
    loaded: bool,
    /// Token objek jendela palsu (popup_open.js) yang membuka tab
    /// ini, bila dibuka lewat window.open. Dipakai menolak
    /// location/close dari jendela palsu yang tab-nya sudah
    /// ditutup, dan menyinkronkan popup.closed /
    /// popup.location.href ke halaman pembuka.
    open_token: Option<String>,
    /// Tab yang membuka tab ini (tab utama untuk link eksternal /
    /// Ctrl+T / Tes IP). Callback/penutupan kembali ke tab ini;
    /// sinkronisasi jendela palsu dieval ke webview tab ini.
    opener_tab_id: Option<u64>,
    /// Urutan pemakaian terakhir (naik tiap tab dibuat/diaktifkan)
    /// untuk memilih korban cap tab: yang paling lama tidak dipakai.
    last_used_seq: u64,
    /// Webview tab sedang dibuat thread lain: pengarahan ulang
    /// cukup memperbarui `url`, pembuat webview yang menavigasikan
    /// ke URL terbaru setelah webview jadi.
    creating: bool,
    /// Tab ditidurkan hemat RAM: webview-nya ditutup, yang
    /// disimpan hanya URL + flag tab ini. Dibuka lagi membuat
    /// ulang webview (sesi/proxy/zoom profil sama) dan memuat
    /// ulang URL-nya; draft/scroll halaman lama hilang jujur.
    sleeping: bool,
    /// Terakhir tab ini benar-benar dibuka/dilihat (ms epoch):
    /// dibuat, diaktifkan, atau ditinggalkan saat pindah tab/
    /// profil. Dasar ambang tidur tab; 0 = belum diketahui
    /// (pemeriksa mengisinya dengan waktu sekarang, tidak
    /// langsung menidurkan).
    last_seen_ms: u64,
    /// Generasi webview tab: naik tiap proxy profil berubah dan
    /// webview lama ditutup. Pembuatan yang selesai dengan
    /// generasi lama (proxy lama) menutup webview-nya dan membuat
    /// ulang dengan generasi/proxy terbaru, bukan menimpa label
    /// yang sama atau meninggalkan proxy lama diam-diam.
    generation: u64,
}

impl TabState {
    fn main() -> Self {
        Self {
            id: MAIN_TAB_ID,
            url: HOME_URL.to_string(),
            armed: false,
            from_main: false,
            initial_url: HOME_URL.to_string(),
            loaded: false,
            open_token: None,
            opener_tab_id: None,
            last_used_seq: 1,
            creating: false,
            sleeping: false,
            last_seen_ms: 0,
            generation: 0,
        }
    }

    fn is_main(&self) -> bool {
        self.id == MAIN_TAB_ID
    }
}

/// Set tab satu profil: urutan tampil di bar tab + tab aktifnya.
/// Pindah profil mengganti set yang tampil; set lain tetap hidup
/// (webview hide, bukan destroy) jadi tidak reload. Logika di sini
/// murni (tanpa webview) supaya cap/aktivasi/tutup/token bisa
/// diuji unit; pemanggil yang menutup/menampilkan webview-nya.
struct ProfileTabs {
    tabs: Vec<TabState>,
    active_tab_id: u64,
    next_tab_id: u64,
    seq: u64,
    /// Terakhir profil ini jadi profil aktif / ditinggalkan
    /// (ms epoch). Dasar ambang tidur profil; 0 = belum
    /// diketahui (pemeriksa mengisinya, tidak langsung tidur).
    last_active_ms: u64,
    /// Profil ditidurkan utuh hemat RAM: semua webview tabnya
    /// ditutup. Bangun (`activate_profile`) hanya memuat ulang
    /// tab aktif; tab lain tetap `sleeping` sampai dipilih.
    sleeping: bool,
}

impl ProfileTabs {
    fn new() -> Self {
        Self {
            tabs: vec![TabState::main()],
            active_tab_id: MAIN_TAB_ID,
            next_tab_id: MAIN_TAB_ID + 1,
            seq: 1,
            last_active_ms: 0,
            sleeping: false,
        }
    }

    fn tab(&self, tab_id: u64) -> Option<&TabState> {
        self.tabs.iter().find(|tab| tab.id == tab_id)
    }

    fn tab_mut(&mut self, tab_id: u64) -> Option<&mut TabState> {
        self.tabs.iter_mut().find(|tab| tab.id == tab_id)
    }

    fn touch(&mut self, tab_id: u64, now_ms: u64) {
        self.seq += 1;
        let seq = self.seq;
        if let Some(tab) = self.tab_mut(tab_id) {
            tab.last_used_seq = seq;
            if now_ms > 0 {
                tab.last_seen_ms = now_ms;
            }
        }
    }

    /// Aktifkan tab: tab yang ditinggalkan dan tab yang dibuka
    /// sama-sama dicap `now_ms`, supaya ambang tidur tab yang
    /// ditinggalkan dihitung dari saat terakhir benar-benar
    /// dilihat, bukan dari saat pertama dibuka.
    fn activate(&mut self, tab_id: u64, now_ms: u64) -> bool {
        if self.tab(tab_id).is_none() {
            return false;
        }
        let outgoing = self.active_tab_id;
        if outgoing != tab_id && now_ms > 0 {
            if let Some(tab) = self.tab_mut(outgoing) {
                tab.last_seen_ms = now_ms;
            }
        }
        self.active_tab_id = tab_id;
        self.touch(tab_id, now_ms);
        true
    }

    /// Tambah tab ekstra dan jadikan aktif. Bila sudah
    /// `MAX_TABS_PER_PROFILE`, tab ekstra non-aktif paling lama
    /// tidak dipakai ditutup dulu (dikembalikan sebagai korban
    /// supaya pemanggil menutup webview + menyinkronkan `closed`
    /// ke jendela palsunya); tab utama, tab aktif, dan tab pembuka
    /// tidak pernah jadi korban selama masih ada pilihan lain.
    /// Tidur/restore sengaja tidak dipakai untuk korban cap:
    /// state OAuth basi yang hidup lagi lebih berbahaya daripada
    /// tab lama tertutup jujur. (Tidur hemat RAM beda: tabnya
    /// tetap ada di bar dan hanya dimuat ulang saat dipilih.)
    fn add_tab(
        &mut self,
        mut tab: TabState,
        protect_opener: Option<u64>,
    ) -> (u64, Option<TabState>) {
        let evicted = if self.tabs.len() >= MAX_TABS_PER_PROFILE {
            let victim = self
                .tabs
                .iter()
                .filter(|candidate| {
                    !candidate.is_main()
                        && candidate.id != self.active_tab_id
                        && Some(candidate.id) != protect_opener
                })
                .min_by_key(|candidate| candidate.last_used_seq)
                .or_else(|| {
                    self.tabs
                        .iter()
                        .filter(|candidate| {
                            !candidate.is_main() && candidate.id != self.active_tab_id
                        })
                        .min_by_key(|candidate| candidate.last_used_seq)
                })
                .map(|candidate| candidate.id);
            victim.and_then(|victim_id| {
                let pos = self.tabs.iter().position(|tab| tab.id == victim_id)?;
                Some(self.tabs.remove(pos))
            })
        } else {
            None
        };
        // Tab aktif yang ditinggalkan dicap waktu tab baru dibuat
        // (`last_seen_ms` tab baru), supaya ambang tidurnya
        // dihitung dari saat terakhir dilihat.
        if tab.last_seen_ms > 0 {
            let outgoing = self.active_tab_id;
            if let Some(previous) = self.tab_mut(outgoing) {
                previous.last_seen_ms = tab.last_seen_ms;
            }
        }
        tab.id = self.next_tab_id;
        self.next_tab_id += 1;
        self.seq += 1;
        tab.last_used_seq = self.seq;
        let tab_id = tab.id;
        self.tabs.push(tab);
        self.active_tab_id = tab_id;
        (tab_id, evicted)
    }

    /// Tutup tab ekstra. Tab utama tidak bisa ditutup (`None`).
    /// Bila tab aktif yang ditutup, tab tetangga sebelumnya (atau
    /// berikutnya, atau tab utama) jadi aktif; `preferred_next`
    /// (tab pembuka) menang bila masih ada.
    fn close_tab(
        &mut self,
        tab_id: u64,
        preferred_next: Option<u64>,
        now_ms: u64,
    ) -> Option<TabState> {
        if tab_id == MAIN_TAB_ID {
            return None;
        }
        let pos = self.tabs.iter().position(|tab| tab.id == tab_id)?;
        let removed = self.tabs.remove(pos);
        if self.active_tab_id == tab_id {
            let next = preferred_next
                .filter(|next| self.tab(*next).is_some())
                .or_else(|| {
                    pos.checked_sub(1)
                        .and_then(|before| self.tabs.get(before))
                        .map(|tab| tab.id)
                })
                .or_else(|| self.tabs.get(pos).map(|tab| tab.id))
                .unwrap_or(MAIN_TAB_ID);
            self.active_tab_id = next;
            self.touch(next, now_ms);
        }
        Some(removed)
    }

    fn find_by_token(&self, token: &str) -> Option<u64> {
        self.tabs
            .iter()
            .find(|tab| tab.open_token.as_deref() == Some(token))
            .map(|tab| tab.id)
    }
}

/// Set tab semua profil yang pernah dibuka, dikunci id profil.
struct Tabs(Mutex<HashMap<String, ProfileTabs>>);

/// Preset menit ambang tidur tab yang boleh dipilih UI.
const MEMORY_TAB_PRESETS: [u64; 6] = [2, 5, 10, 15, 30, 60];
/// Preset menit ambang tidur profil yang boleh dipilih UI.
const MEMORY_PROFILE_PRESETS: [u64; 6] = [5, 15, 30, 60, 120, 240];
/// Jeda pemeriksa hemat RAM berkala. Cukup jarang supaya tidak
/// terasa di CPU, cukup sering supaya ambang menit dihormati.
const MEMORY_SWEEP_INTERVAL_SECS: u64 = 30;

/// Pengaturan hemat RAM desktop, persisten di
/// memory-settings.json di app data dir. `mode` = "saving"
/// (Hemat, preset tab 2/profil 5), "balanced" (Seimbang,
/// default, tab 30/profil 60 — ambang lama supaya perilaku
/// lama tidak berubah diam-diam), atau "off" (Tanpa tidur).
/// Menitnya bisa dipilih pengguna dari preset; mengganti mode
/// di UI memasang preset mode itu, mengganti menit sesudahnya
/// tetap memakai menit pilihan itu.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
struct MemorySettings {
    #[serde(default = "default_memory_mode")]
    mode: String,
    #[serde(default = "default_memory_tab_minutes")]
    tab_minutes: u64,
    #[serde(default = "default_memory_profile_minutes")]
    profile_minutes: u64,
}

fn default_memory_mode() -> String {
    "balanced".to_string()
}

fn default_memory_tab_minutes() -> u64 {
    30
}

fn default_memory_profile_minutes() -> u64 {
    60
}

impl Default for MemorySettings {
    fn default() -> Self {
        Self {
            mode: default_memory_mode(),
            tab_minutes: default_memory_tab_minutes(),
            profile_minutes: default_memory_profile_minutes(),
        }
    }
}

impl MemorySettings {
    /// Preset menit satu mode: Hemat 2/5, Seimbang (dan mode
    /// asing) 30/60. Tanpa tidur tidak punya preset sendiri:
    /// menit terakhir dipertahankan untuk saat dihidupkan lagi.
    fn preset_minutes(mode: &str) -> (u64, u64) {
        match mode {
            "saving" => (2, 5),
            _ => (30, 60),
        }
    }

    /// Nilai asing/rusak (file edit tangan, frontend lama)
    /// jatuh ke default mode itu, tidak pernah ke ambang 0
    /// yang menidurkan semuanya seketika.
    fn sanitized(self) -> Self {
        let mode = match self.mode.as_str() {
            "saving" | "balanced" | "off" => self.mode,
            _ => default_memory_mode(),
        };
        let (preset_tab, preset_profile) = Self::preset_minutes(&mode);
        Self {
            tab_minutes: if MEMORY_TAB_PRESETS.contains(&self.tab_minutes) {
                self.tab_minutes
            } else {
                preset_tab
            },
            profile_minutes: if MEMORY_PROFILE_PRESETS.contains(&self.profile_minutes) {
                self.profile_minutes
            } else {
                preset_profile
            },
            mode,
        }
    }

    fn enabled(&self) -> bool {
        self.mode != "off"
    }
}

/// Store pengaturan hemat RAM (memory-settings.json), pola
/// muat/simpan yang sama dengan supporter.json.
struct MemoryStore {
    settings: Mutex<MemorySettings>,
    file: PathBuf,
}

impl MemoryStore {
    fn load(app_data: &Path) -> Self {
        let file = app_data.join("memory-settings.json");
        let settings = fs::read_to_string(&file)
            .ok()
            .and_then(|text| serde_json::from_str::<MemorySettings>(&text).ok())
            .map(MemorySettings::sanitized)
            .unwrap_or_default();
        Self {
            settings: Mutex::new(settings),
            file,
        }
    }

    fn snapshot(&self) -> MemorySettings {
        self.settings
            .lock()
            .expect("kunci pengaturan hemat RAM")
            .clone()
    }

    /// Simpan ke disk (tulis sementara lalu rename) sebelum
    /// state di memori diganti, supaya gagal tulis tidak
    /// mengubah pengaturan yang berjalan.
    fn save(&self, settings: &MemorySettings) -> Result<(), String> {
        if let Some(parent) = self.file.parent() {
            fs::create_dir_all(parent).map_err(|e| err_code_detail("data_dir", e))?;
        }
        let text = serde_json::to_string_pretty(settings)
            .map_err(|e| err_code_detail("save_memory_settings", e))?;
        let tmp = self.file.with_extension("json.tmp");
        fs::write(&tmp, text).map_err(|e| err_code_detail("save_memory_settings", e))?;
        fs::rename(&tmp, &self.file).map_err(|e| err_code_detail("save_memory_settings", e))
    }
}

/// Tab otorisasi yang belum selesai tidak boleh ditidurkan:
/// tab window.open (token jendela palsu masih hidup — popup
/// konektor/MCP, halaman pembuka mem-polling `popup.closed`)
/// atau tab rantai login dari tab utama (`armed` + `from_main`:
/// sudah mengunjungi host selain muse.ai dan callback-nya
/// harus kembali ke tab utama apa adanya). `armed` saja bukan
/// otorisasi — tab Tes IP dan link target=_blank juga armed —
/// jadi tab ekstra biasa tetap bisa tidur.
fn tab_auth_protected(tab: &TabState) -> bool {
    tab.open_token.is_some() || (tab.armed && tab.from_main)
}

/// Keputusan murni menidurkan satu tab ekstra. Tidak pernah:
/// mode Tanpa tidur, tab yang sudah tidur/sedang dibuat, tab
/// utama (hanya tidur lewat tidur profil, dan tab utama profil
/// aktif tidak pernah tidur), tab aktif profil aktif (sedang
/// dilihat), tab otorisasi belum selesai, tab dengan unduhan
/// berjalan. Selain itu tidur bila terakhir dilihat sudah
/// melewati ambang menit tab. `last_seen_ms` 0 (belum
/// diketahui) tidak pernah langsung tidur.
fn tab_should_sleep(
    settings: &MemorySettings,
    now_ms: u64,
    tab: &TabState,
    is_active_tab: bool,
    profile_is_active: bool,
    has_download: bool,
) -> bool {
    if !settings.enabled()
        || tab.sleeping
        || tab.creating
        || tab.is_main()
        || (profile_is_active && is_active_tab)
        || tab_auth_protected(tab)
        || has_download
        || tab.last_seen_ms == 0
    {
        return false;
    }
    now_ms.saturating_sub(tab.last_seen_ms) >= settings.tab_minutes * 60_000
}

/// Keputusan murni menidurkan satu profil utuh. Tidak pernah:
/// mode Tanpa tidur, profil aktif, profil yang sudah tidur,
/// profil yang salah satu tabnya otorisasi belum selesai /
/// sedang dibuat / punya unduhan berjalan, profil yang semua
/// tabnya sudah tidur (tidak ada webview yang perlu ditutup).
/// Selain itu tidur bila terakhir aktif sudah melewati ambang
/// menit profil. `last_active_ms` 0 tidak pernah langsung tidur.
fn profile_should_sleep(
    settings: &MemorySettings,
    now_ms: u64,
    tabs: &ProfileTabs,
    profile_is_active: bool,
    has_download: bool,
) -> bool {
    if !settings.enabled()
        || profile_is_active
        || tabs.sleeping
        || has_download
        || tabs.last_active_ms == 0
        || tabs.tabs.iter().all(|tab| tab.sleeping)
        || tabs
            .tabs
            .iter()
            .any(|tab| tab.creating || tab_auth_protected(tab))
    {
        return false;
    }
    now_ms.saturating_sub(tabs.last_active_ms) >= settings.profile_minutes * 60_000
}

/// State suspend minimize (Windows): jendela sedang minimize dan
/// label webview yang TrySuspend-nya berhasil. Resume hanya untuk
/// label di set ini, supaya webview yang gagal suspend (halaman
/// sibuk, runtime lama) tidak di-Resume membabi buta.
#[derive(Default)]
struct SuspendState {
    minimized: bool,
    suspended: HashSet<String>,
}

/// State suspend + generasi event jendela terakhir. Tiap event
/// Resized/Focused menaikkan generasi dan thread pemeriksanya
/// hanya menerapkan hasil bila generasinya masih yang terbaru:
/// thread minimize yang terlambat tidak boleh membekukan webview
/// di jendela yang sudah di-restore (kartu persetujuan yang
/// datang lalu tidak tampil sampai pengguna pindah chat).
struct SuspendStore(Mutex<SuspendState>, AtomicU64);

/// Keputusan murni membekukan satu tab saat minimize. Tidak
/// pernah: tab sudah tidur (webview-nya tidak ada), sedang
/// dibuat, otorisasi konektor/MCP belum selesai (callback harus
/// tetap hidup), atau unduhan berjalan. Tab utama dan tab aktif
/// BOLEH dibekukan: suspend mempertahankan state halaman persis
/// (draft/scroll utuh, resume tanpa reload), beda dengan tidur
/// berbasis waktu yang menutup webview.
fn tab_suspend_eligible(tab: &TabState, has_download: bool) -> bool {
    !tab.sleeping && !tab.creating && !tab_auth_protected(tab) && !has_download
}

/// Label webview profil/tab yang layak dibekukan sekarang.
fn suspendable_labels(app: &AppHandle) -> Vec<String> {
    let downloads = active_download_tabs(app);
    let tabs_state = app.state::<Tabs>();
    let tabs = tabs_state.0.lock().expect("kunci tab");
    let mut labels = Vec::new();
    for (profile_id, profile_tabs) in tabs.iter() {
        for tab in &profile_tabs.tabs {
            if tab_suspend_eligible(tab, downloads.contains(&(profile_id.clone(), tab.id))) {
                labels.push(tab_label(profile_id, tab.id));
            }
        }
    }
    drop(tabs);
    // Webview mail ikut dibekukan saat minimize seperti tab profil
    // (sesi/halaman utuh, dicairkan lagi saat restore).
    if app.get_webview(MAIL_LABEL).is_some() {
        labels.push(MAIL_LABEL.to_string());
    }
    labels
}

/// Pasang target memori WebView2 satu webview: Low saat tidak
/// aktif/minimize, Normal saat dipakai lagi. API
/// `ICoreWebView2_19::SetMemoryUsageTargetLevel` lewat
/// `with_webview` Tauri -> controller; runtime lama yang tidak
/// punya interface itu dilewati diam-diam. Non-Windows no-op.
#[cfg(windows)]
fn set_webview_memory_level(app: &AppHandle, label: &str, low: bool) {
    use webview2_com::Microsoft::Web::WebView2::Win32::{
        ICoreWebView2_19, COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL,
    };
    use windows_core::Interface;
    if let Some(webview) = app.get_webview(label) {
        let _ = webview.with_webview(move |platform| {
            if let Ok(core) = unsafe { platform.controller().CoreWebView2() } {
                if let Ok(core19) = core.cast::<ICoreWebView2_19>() {
                    // 0 = Normal, 1 = Low (nilai enum WebView2).
                    let level = COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL(if low { 1 } else { 0 });
                    unsafe {
                        let _ = core19.SetMemoryUsageTargetLevel(level);
                    }
                }
            }
        });
    }
}

#[cfg(not(windows))]
fn set_webview_memory_level(_app: &AppHandle, _label: &str, _low: bool) {}

/// Bekukan satu webview (Windows): target memori Low lalu
/// `ICoreWebView2_3::TrySuspend`. Hasil async dicatat ke
/// SuspendStore; bila jendela keburu di-restore sebelum suspend
/// selesai, halaman langsung di-Resume lagi di handler supaya
/// tidak ada webview beku di jendela yang terlihat. Kegagalan
/// suspend (halaman sibuk/media/unduhan) jujur dibiarkan hidup;
/// target Low tetap terpasang. Non-Windows no-op.
#[cfg(windows)]
fn suspend_webview(app: &AppHandle, label: &str) {
    use webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2_3;
    use webview2_com::TrySuspendCompletedHandler;
    use windows_core::Interface;
    set_webview_memory_level(app, label, true);
    let Some(webview) = app.get_webview(label) else {
        return;
    };
    // TrySuspend mensyaratkan webview tersembunyi; jendela sedang
    // minimize dan restore memasang ulang visibilitas tab.
    let _ = webview.hide();
    let handle = app.clone();
    let label_owned = label.to_string();
    let _ = webview.with_webview(move |platform| {
        let Ok(core) = (unsafe { platform.controller().CoreWebView2() }) else {
            return;
        };
        let Ok(core3) = core.cast::<ICoreWebView2_3>() else {
            return;
        };
        let handler_handle = handle.clone();
        let handler_label = label_owned.clone();
        let core3_for_handler = core3.clone();
        let handler = TrySuspendCompletedHandler::create(Box::new(move |result, suspended| {
            let succeeded = result.is_ok() && suspended;
            if succeeded {
                let still_minimized = {
                    let store = handler_handle.state::<SuspendStore>();
                    let mut state = store.0.lock().expect("kunci suspend");
                    if state.minimized {
                        state.suspended.insert(handler_label.clone());
                    }
                    state.minimized
                };
                if !still_minimized {
                    unsafe {
                        let _ = core3_for_handler.Resume();
                    }
                }
            }
            Ok(())
        }));
        unsafe {
            let _ = core3.TrySuspend(&handler);
        }
    });
}

#[cfg(not(windows))]
fn suspend_webview(_app: &AppHandle, _label: &str) {}

/// Cairkan satu webview yang dibekukan (Windows): Resume tanpa
/// reload + target memori Normal. Non-Windows no-op.
#[cfg(windows)]
fn resume_webview(app: &AppHandle, label: &str) {
    use webview2_com::Microsoft::Web::WebView2::Win32::ICoreWebView2_3;
    use windows_core::Interface;
    if let Some(webview) = app.get_webview(label) {
        let _ = webview.with_webview(move |platform| {
            if let Ok(core) = unsafe { platform.controller().CoreWebView2() } {
                if let Ok(core3) = core.cast::<ICoreWebView2_3>() {
                    unsafe {
                        let _ = core3.Resume();
                    }
                }
            }
        });
    }
    set_webview_memory_level(app, label, false);
}

#[cfg(not(windows))]
fn resume_webview(_app: &AppHandle, _label: &str) {}

/// Jendela berubah minimize/restore (dipanggil dari thread
/// pemeriksa kejadian jendela, bukan handler UI): minimize
/// membekukan semua webview profil/tab yang layak + target Low
/// untuk shell utama; restore me-Resume yang benar-benar beku,
/// mengembalikan target Normal, dan memasang ulang visibilitas
/// tab (suspend menyembunyikan webview-nya), jadi event yang
/// datang selagi minimize (kartu persetujuan) langsung tampil
/// tanpa reload/pindah chat. Keadaan yang sama berulang tidak
/// melakukan apa-apa, kecuali `force_restore` (jendela dapat
/// fokus lagi): jalur restore tetap dijalankan supaya tidak ada
/// webview beku/tersembunyi yang tertinggal di jendela terlihat.
fn apply_minimized_state(app: &AppHandle, minimized: bool, force_restore: bool) {
    {
        let store = app.state::<SuspendStore>();
        let mut state = store.0.lock().expect("kunci suspend");
        if state.minimized == minimized && !(force_restore && !minimized) {
            return;
        }
        state.minimized = minimized;
    }
    if minimized {
        set_webview_memory_level(app, MAIN_LABEL, true);
        for label in suspendable_labels(app) {
            suspend_webview(app, &label);
        }
    } else {
        set_webview_memory_level(app, MAIN_LABEL, false);
        let suspended: Vec<String> = {
            let store = app.state::<SuspendStore>();
            let mut state = store.0.lock().expect("kunci suspend");
            state.suspended.drain().collect()
        };
        // Webview yang gagal suspend tetap target Low saat
        // minimize; kembalikan Normal untuk semua yang layak.
        let mut resumed: HashSet<String> = HashSet::new();
        for label in suspendable_labels(app) {
            if suspended.contains(&label) {
                resume_webview(app, &label);
                resumed.insert(label);
            } else {
                set_webview_memory_level(app, &label, false);
            }
        }
        for label in &suspended {
            // Label beku yang tab-nya keburu ditutup/ditidurkan
            // tetap di-Resume bila webview-nya masih ada.
            if !resumed.contains(label) {
                resume_webview(app, label);
            }
        }
        let profile_ids: Vec<String> = {
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            tabs.keys().cloned().collect()
        };
        for profile_id in &profile_ids {
            apply_tab_visibility(app, profile_id, false);
        }
        reposition_profile_webviews(app);
    }
}

/// Target memori berkala dari pemeriksa hemat RAM: tab aktif
/// profil aktif Normal, webview profil/tab lain Low. Saat
/// jendela minimize semua Low (suspend yang menangani sisanya).
/// Hanya Windows yang punya API-nya; platform lain no-op lewat
/// `set_webview_memory_level`.
fn refresh_memory_levels(app: &AppHandle) {
    let minimized = app
        .state::<SuspendStore>()
        .0
        .lock()
        .expect("kunci suspend")
        .minimized;
    let active = active_id(app);
    let rows: Vec<(String, bool)> = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        let mut rows = Vec::new();
        for (profile_id, profile_tabs) in tabs.iter() {
            for tab in &profile_tabs.tabs {
                if tab.sleeping || tab.creating {
                    continue;
                }
                let is_visible_tab = !minimized
                    && active.as_deref() == Some(profile_id.as_str())
                    && tab.id == profile_tabs.active_tab_id;
                rows.push((tab_label(profile_id, tab.id), !is_visible_tab));
            }
        }
        rows
    };
    for (label, low) in rows {
        set_webview_memory_level(app, &label, low);
    }
    // Webview mail: Normal hanya saat benar-benar tampil di area
    // konten, Low saat disembunyikan/minimize/overlay.
    if app.get_webview(MAIL_LABEL).is_some() {
        let mail_visible = !minimized && mail_mode(app) && !overlay_mode(app);
        set_webview_memory_level(app, MAIL_LABEL, !mail_visible);
    }
}

fn tab_label(profile_id: &str, tab_id: u64) -> String {
    format!("tab-{profile_id}-{tab_id}")
}

fn main_tab_label(profile_id: &str) -> String {
    tab_label(profile_id, MAIN_TAB_ID)
}

/// State tab profil aktif untuk frontend (event `tabs-changed` /
/// command `get_tabs`): bar tab dirender apa adanya dari sini.
#[derive(Clone, Serialize)]
struct TabView {
    id: u64,
    url: String,
    domain: String,
    is_main: bool,
    active: bool,
    /// Tab ditidurkan hemat RAM: chip redup + label tidur di
    /// frontend, klik memuat ulang URL-nya.
    sleeping: bool,
}

#[derive(Clone, Serialize)]
struct TabsView {
    profile_id: String,
    active_tab_id: u64,
    tabs: Vec<TabView>,
}

fn tabs_view(profile_id: &str, tabs: &ProfileTabs) -> TabsView {
    TabsView {
        profile_id: profile_id.to_string(),
        active_tab_id: tabs.active_tab_id,
        tabs: tabs
            .tabs
            .iter()
            .map(|tab| TabView {
                id: tab.id,
                domain: tab
                    .url
                    .parse::<tauri::Url>()
                    .ok()
                    .and_then(|u| u.host_str().map(str::to_string))
                    .unwrap_or_default(),
                url: tab.url.clone(),
                is_main: tab.is_main(),
                active: tab.id == tabs.active_tab_id,
                sleeping: tab.sleeping,
            })
            .collect(),
    }
}

/// Beri tahu frontend set tab profil aktif. Bar tab selalu tampil
/// (termasuk mode skill/overlay: webview-nya disembunyikan, bar-nya
/// tetap jadi jalan kembali), jadi payload hanya null bila belum
/// ada profil aktif. Profil aktif yang set tab-nya belum dibuat
/// (fallback hapus profil di mode skill) tampil sebagai tab utama
/// saja sampai benar-benar dibuka.
fn emit_tabs_state(app: &AppHandle) {
    let payload = active_id(app).map(|id| {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get(&id) {
            Some(tabs) => tabs_view(&id, tabs),
            None => tabs_view(&id, &ProfileTabs::new()),
        }
    });
    let _ = app.emit("tabs-changed", payload);
}

/// Sinkronkan keadaan tab ke objek jendela palsu di halaman tab
/// pembuka (popup_open.js): "closed" supaya polling popup.closed
/// akhir OAuth berhenti, "navigated" supaya popup.location.href
/// akurat. Eval satu arah, tanpa IPC/capability ke halaman itu.
/// Tab pembuka yang sudah tertutup dilewati diam-diam.
fn sync_fake_popup(
    app: &AppHandle,
    profile_id: &str,
    opener_tab_id: Option<u64>,
    action: &str,
    token: &str,
    url: &str,
) {
    let opener = opener_tab_id.unwrap_or(MAIN_TAB_ID);
    if let Some(webview) = app.get_webview(&tab_label(profile_id, opener)) {
        let script = format!(
            "window.__rustiversePopupSync&&window.__rustiversePopupSync({},{},{})",
            serde_json::to_string(action).unwrap_or_else(|_| "\"\"".to_string()),
            serde_json::to_string(token).unwrap_or_else(|_| "\"\"".to_string()),
            serde_json::to_string(url).unwrap_or_else(|_| "\"\"".to_string()),
        );
        let _ = webview.eval(&script);
    }
}

fn sync_tab_closed(app: &AppHandle, profile_id: &str, tab: &TabState) {
    if let Some(token) = &tab.open_token {
        sync_fake_popup(app, profile_id, tab.opener_tab_id, "closed", token, "");
    }
}

/// Penempatan satu webview tab. Tab Muse yang tidak sedang
/// dilihat TIDAK di-`hide`: hide membuat
/// `document.visibilityState` halaman jadi `hidden`, dan UI
/// muse.ai menunda render event latar (kartu persetujuan) sampai
/// profil/chat itu dibuka lagi — mode Never sleep tidak menolong
/// karena webview-nya hidup tapi tetap hidden. Tab Muse nonaktif
/// karena itu diparkir di luar jendela dengan controller tetap
/// visible (ukuran layout utuh, tidak bisa diklik, tidak menutupi
/// konten), jadi halaman tetap merasa terlihat dan event latar
/// ter-render apa adanya tanpa membaca isi chat. Tab
/// eksternal/otorisasi tetap di-hide seperti sebelumnya.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum TabPlacement {
    Content,
    OffscreenVisible,
    Hidden,
}

fn tab_placement(is_shown_tab: bool, keep_visible: bool) -> TabPlacement {
    if is_shown_tab {
        TabPlacement::Content
    } else if keep_visible {
        TabPlacement::OffscreenVisible
    } else {
        TabPlacement::Hidden
    }
}

/// Tab ini halaman Muse yang harus tetap merasa terlihat walau
/// profil/tab lain yang tampil: tab utama, atau tab ekstra yang
/// sedang di host muse.ai dan belum armed (tab +/Ctrl+T; tab
/// otorisasi yang balik ke muse.ai armed dan akan tertutup
/// sendiri, tidak perlu diparkir).
fn tab_keep_visible(tab: &TabState) -> bool {
    tab.is_main()
        || (!tab.armed
            && tab
                .url
                .parse::<tauri::Url>()
                .is_ok_and(|url| is_muse_host(&url)))
}

/// Tampilkan tab aktif satu profil di area konten; tab Muse lain
/// diparkir di luar jendela tapi tetap visible (lihat
/// `TabPlacement`), tab eksternal disembunyikan. Mengikuti profil
/// aktif + mode skill/overlay. Tab aktif ditampilkan DULU baru
/// yang lain diparkir/disembunyikan (tanpa frame kosong). Fokus
/// hanya bila diminta dan tab benar-benar tampil, supaya kejadian
/// latar (callback profil lain, overlay tutup) tidak mencuri
/// fokus dari sidebar/modal.
fn apply_tab_visibility(app: &AppHandle, profile_id: &str, focus_active: bool) {
    let (tab_rows, active_tab_id) = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get(profile_id) {
            Some(tabs) => (
                tabs.tabs
                    .iter()
                    .map(|tab| (tab.id, tab_keep_visible(tab)))
                    .collect::<Vec<_>>(),
                tabs.active_tab_id,
            ),
            None => return,
        }
    };
    let visible = active_id(app).as_deref() == Some(profile_id)
        && !skill_mode(app)
        && !overlay_mode(app)
        && !mail_mode(app);
    let (position, size) = content_rect(app);
    // Parkir sepenuhnya di kiri jendela: tidak terlihat, tidak
    // menerima klik, ukuran sama dengan area konten supaya layout
    // halaman tidak berubah saat kembali ditampilkan.
    let offscreen = LogicalPosition::new(-(size.width + 200.0), position.y);
    if visible {
        if let Some(webview) = app.get_webview(&tab_label(profile_id, active_tab_id)) {
            place_webview(app, &webview, position, size);
            let _ = webview.show();
            if focus_active {
                let _ = webview.set_focus();
            }
        }
    }
    for (tab_id, keep_visible) in tab_rows {
        let is_shown_tab = visible && tab_id == active_tab_id;
        if is_shown_tab {
            continue;
        }
        if let Some(webview) = app.get_webview(&tab_label(profile_id, tab_id)) {
            match tab_placement(is_shown_tab, keep_visible) {
                TabPlacement::Content => {}
                TabPlacement::OffscreenVisible => {
                    place_webview(app, &webview, offscreen, size);
                    let _ = webview.show();
                    // Webview terparkir tidak boleh menahan fokus
                    // keyboard (modal/sidebar shell yang menerima
                    // ketikan); blur generik, tanpa membaca isi
                    // halaman.
                    let _ = webview.eval(
                        "document.activeElement&&document.activeElement.blur&&document.activeElement.blur()",
                    );
                }
                TabPlacement::Hidden => {
                    let _ = webview.hide();
                }
            }
        }
    }
}

/// Tutup satu tab ekstra: keluarkan dari state, hancurkan
/// webview-nya, sinkronkan `closed` ke jendela palsu pembuka,
/// tampilkan tab aktif berikutnya. Tab utama / tab yang sudah
/// tidak ada = `None` tanpa efek. Pemanggil dari handler
/// navigasi/page-load/unduhan wajib memanggil ini dari thread
/// terpisah (menutup webview dari handler bisa deadlock Windows);
/// command frontend memanggilnya langsung dari thread command
/// lama.
fn close_tab_internal(
    app: &AppHandle,
    profile_id: &str,
    tab_id: u64,
    preferred_next: Option<u64>,
    focus_next: bool,
) -> Option<TabState> {
    let (removed, was_active) = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let profile_tabs = tabs.get_mut(profile_id)?;
        let was_active = profile_tabs.active_tab_id == tab_id;
        (
            profile_tabs.close_tab(tab_id, preferred_next, now_ms())?,
            was_active,
        )
    };
    if let Some(webview) = app.get_webview(&tab_label(profile_id, tab_id)) {
        let _ = webview.close();
    }
    sync_tab_closed(app, profile_id, &removed);
    apply_tab_visibility(app, profile_id, focus_next && was_active);
    // Tab aktif berikutnya bisa tab tidur (webview-nya tidak
    // ada): bangunkan supaya area konten tidak kosong.
    if was_active {
        wake_active_tab_if_missing(app, profile_id);
    }
    emit_tabs_state(app);
    Some(removed)
}

/// Tutup tab ini beserta rantai tab pembuka ekstra di atasnya
/// sampai tab utama (callback from_main yang termuat di tab
/// bersarang: tab perantara otorisasi tidak ditinggal basi).
/// Tab utama jadi aktif. Dipanggil dari thread terpisah.
fn close_tab_chain_to_main(app: &AppHandle, profile_id: &str, tab_id: u64) {
    let removed = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let Some(profile_tabs) = tabs.get_mut(profile_id) else {
            return;
        };
        let mut chain = Vec::new();
        let mut current = Some(tab_id);
        while let Some(id) = current {
            if id == MAIN_TAB_ID {
                break;
            }
            let Some(tab) = profile_tabs.tab(id) else {
                break;
            };
            current = tab.opener_tab_id;
            chain.push(id);
        }
        let mut removed = Vec::new();
        for id in chain {
            if let Some(pos) = profile_tabs.tabs.iter().position(|tab| tab.id == id) {
                removed.push(profile_tabs.tabs.remove(pos));
            }
        }
        profile_tabs.active_tab_id = MAIN_TAB_ID;
        profile_tabs.touch(MAIN_TAB_ID, now_ms());
        removed
    };
    for tab in &removed {
        if let Some(webview) = app.get_webview(&tab_label(profile_id, tab.id)) {
            let _ = webview.close();
        }
        sync_tab_closed(app, profile_id, tab);
    }
    apply_tab_visibility(app, profile_id, true);
    wake_active_tab_if_missing(app, profile_id);
    emit_tabs_state(app);
}

/// Tutup semua tab + webview satu profil dan buang set-nya (hapus
/// profil). Sinkronisasi jendela palsu dilewati: halaman pembuka
/// ikut hilang bersama profilnya.
fn close_all_tabs_for(app: &AppHandle, profile_id: &str) {
    let removed = app
        .state::<Tabs>()
        .0
        .lock()
        .expect("kunci tab")
        .remove(profile_id);
    if let Some(tabs) = removed {
        for tab in &tabs.tabs {
            if let Some(webview) = app.get_webview(&tab_label(profile_id, tab.id)) {
                let _ = webview.close();
            }
        }
    }
    // Webview tab utama bisa ada walau set tab belum tercatat
    // (balapan pembuatan): tutup labelnya juga.
    if let Some(webview) = app.get_webview(&main_tab_label(profile_id)) {
        let _ = webview.close();
    }
}

/// Bangunkan tab aktif profil aktif bila webview-nya tidak ada
/// (tab tidur yang jadi aktif karena tab sebelumnya ditutup,
/// atau tab aktif profil tidur yang gagal dibuat ulang).
/// Pembuatan webview di thread terpisah (deadlock Windows bila
/// dari handler/command sinkron); tab ekstra yang gagal dibuat
/// ditutup jujur, tab utama yang gagal dilaporkan ke frontend
/// dengan jalan keluar edit rute. Bukan profil aktif / webview
/// sudah ada / sedang dibuat thread lain = tidak ada efek.
fn wake_active_tab_if_missing(app: &AppHandle, profile_id: &str) {
    if active_id(app).as_deref() != Some(profile_id) {
        return;
    }
    let active_tab_id = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get(profile_id) {
            Some(tabs) => match tabs.tab(tabs.active_tab_id) {
                Some(tab) if !tab.creating => tabs.active_tab_id,
                _ => return,
            },
            None => return,
        }
    };
    if app
        .get_webview(&tab_label(profile_id, active_tab_id))
        .is_some()
    {
        return;
    }
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        // Profil/tab aktif bisa sudah berganti selama thread
        // menunggu; hanya bangunkan yang masih aktif.
        if active_id(&app).as_deref() != Some(profile_id.as_str()) {
            return;
        }
        let still_active_tab = {
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            tabs.get(&profile_id)
                .map(|tabs| tabs.active_tab_id == active_tab_id)
                .unwrap_or(false)
        };
        if !still_active_tab {
            return;
        }
        let store = app.state::<ProfileStore>();
        if let Err(e) = ensure_tab_webview(&app, &store, &profile_id, active_tab_id) {
            if active_tab_id == MAIN_TAB_ID {
                emit_profile_open_failed(&app, &profile_id, &e);
            } else {
                fail_extra_tab(&app, &profile_id, active_tab_id, &e);
            }
        }
        apply_tab_visibility(&app, &profile_id, false);
        emit_tabs_state(&app);
        notify_profiles_changed(&app);
    });
}

/// Permintaan dari script popup_open.js lewat host penanda.
enum PopupMarker {
    Open {
        url: tauri::Url,
        token: String,
        /// True untuk penerusan pertama satu jendela palsu (boleh
        /// mengganti tab yang ada); false untuk location berikutnya
        /// (hanya boleh bila token masih pemilik tab).
        first: bool,
    },
    Close {
        token: Option<String>,
    },
}

/// Parse navigasi host penanda popup. Hanya https ke host penanda
/// persis, token alfanumerik terbatas, URL tujuan http(s) — query
/// callback (code/state) di dalam parameter `u` diteruskan utuh.
fn parse_popup_marker(url: &tauri::Url) -> Option<PopupMarker> {
    if url.scheme() != "https" {
        return None;
    }
    let host = url.host_str()?;
    if host != POPUP_OPEN_HOST && host != POPUP_CLOSE_HOST {
        return None;
    }
    let mut token: Option<String> = None;
    let mut first = false;
    let mut target: Option<String> = None;
    for (key, value) in url.query_pairs() {
        match key.as_ref() {
            "t" => token = Some(value.into_owned()),
            "f" => first = value == "1",
            "u" => target = Some(value.into_owned()),
            _ => {}
        }
    }
    if let Some(token) = &token {
        if token.is_empty() || token.len() > 64 || !token.bytes().all(|b| b.is_ascii_alphanumeric())
        {
            return None;
        }
    }
    if host == POPUP_CLOSE_HOST {
        return Some(PopupMarker::Close { token });
    }
    let target: tauri::Url = target?.parse().ok()?;
    if !matches!(target.scheme(), "http" | "https") {
        return None;
    }
    Some(PopupMarker::Open {
        url: target,
        token: token?,
        first,
    })
}

/// Host muse.ai atau subdomainnya: satu-satunya host yang boleh
/// dimuat di tab utama profil.
fn is_muse_host(url: &tauri::Url) -> bool {
    match url.host_str() {
        Some(host) => host == "muse.ai" || host.ends_with(".muse.ai"),
        None => false,
    }
}

/// Unduhan yang sedang berjalan, dikunci per URL unduhan:
/// nilai = antrean path tujuan yang sudah dijanjikan ke engine
/// webview. Fungsinya dua: nama file yang sedang diunduh tidak
/// dipakai ulang unduhan lain (anti-tabrakan, lihat
/// `unique_download_name`), dan nama file tetap diketahui saat
/// unduhan selesai di macOS, di mana `DownloadEvent::Finished`
/// selalu membawa path `None`. Kunci bukan URL mentah melainkan
/// (hash FNV-1a, panjang) karena URL `data:` bisa sangat panjang.
/// Entri dibuang saat `Finished` tiba; unduhan yang ditolak handler
/// tidak pernah masuk sini, jadi `Finished` susulannya diabaikan.
/// Satu unduhan berjalan: path tujuan yang dijanjikan ke
/// engine + tab pemiliknya (untuk hemat RAM: tab/profil dengan
/// unduhan berjalan tidak ditidurkan).
struct DownloadRecord {
    path: PathBuf,
    tab_ref: Option<(String, u64)>,
}

struct Downloads(Mutex<HashMap<(u64, usize), Vec<DownloadRecord>>>);

/// Tab yang sedang mengunduh (profil + tab), untuk keputusan
/// tidur hemat RAM.
fn active_download_tabs(app: &AppHandle) -> std::collections::HashSet<(String, u64)> {
    let downloads_state = app.state::<Downloads>();
    let downloads = downloads_state.0.lock().expect("kunci unduhan");
    downloads
        .values()
        .flatten()
        .filter_map(|record| record.tab_ref.clone())
        .collect()
}

fn download_key(url: &str) -> (u64, usize) {
    let mut hash = 0xcbf2_9ce4_8422_2325_u64;
    for &b in url.as_bytes() {
        hash ^= u64::from(b);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    (hash, url.len())
}

/// Payload event `download-changed` ke frontend utama saja: toast
/// kecil di sidebar. `state` = "started" | "saved" | "failed",
/// `file` = nama file saja (bukan path), teksnya diterjemahkan
/// frontend sesuai bahasa terpilih.
#[derive(Clone, Serialize)]
struct DownloadToast {
    state: String,
    file: String,
}

fn emit_download_toast(app: &AppHandle, state: &str, file: &str) {
    let _ = app.emit_to(
        MAIN_LABEL,
        "download-changed",
        DownloadToast {
            state: state.to_string(),
            file: file.to_string(),
        },
    );
}

/// Batas panjang nama file hasil sanitasi (byte). Jauh di bawah batas
/// 255 byte filesystem umum, jadi suffix anti-tabrakan " (n)" masih
/// muat tanpa memotong ekstensi.
const MAX_DOWNLOAD_NAME_BYTES: usize = 200;
/// Ekstensi lebih panjang dari ini dianggap bukan ekstensi (nama file
/// utuh diperlakukan sebagai batang nama saat pemotongan/penomoran).
const MAX_DOWNLOAD_EXT_BYTES: usize = 32;

/// Pisah nama file jadi (batang, ekstensi tanpa titik) pada titik
/// terakhir. Batang bisa kosong (".txt"); pemanggil yang
/// menggantinya bila perlu.
fn split_download_extension(name: &str) -> (&str, Option<&str>) {
    match name.rfind('.') {
        Some(dot) => {
            let ext = &name[dot + 1..];
            if !ext.is_empty() && ext.len() <= MAX_DOWNLOAD_EXT_BYTES {
                (&name[..dot], Some(ext))
            } else {
                (name, None)
            }
        }
        None => (name, None),
    }
}

/// Nama perangkat reserved Windows: tidak boleh jadi nama file (atau
/// komponen pertama sebelum titik, mis. "CON.txt" dan "con.tar.gz"
/// sama-sama reserved), jadi diberi underscore oleh sanitasi.
fn is_windows_reserved_name(head: &str) -> bool {
    let upper = head.to_ascii_uppercase();
    if matches!(upper.as_str(), "CON" | "PRN" | "AUX" | "NUL") {
        return true;
    }
    // COM1-9 / LPT1-9; COM0, COM10, dan sejenisnya bukan reserved.
    let bytes = upper.as_bytes();
    bytes.len() == 4
        && (upper.starts_with("COM") || upper.starts_with("LPT"))
        && (b'1'..=b'9').contains(&bytes[3])
}

/// Sanitasi nama file saran server supaya aman ditulis di semua
/// platform: hanya komponen nama terakhir (tanpa path traversal,
/// pemisah `/` maupun `\`), karakter ilegal Windows `<>:"/\|?*` dan
/// karakter kontrol dibuang, titik/spasi di akhir dipangkas, nama
/// reserved Windows diberi underscore, panjang dibatasi dengan
/// ekstensi dipertahankan, dan nama kosong jatuh ke "download".
/// Fungsi murni supaya bisa diuji tanpa webview/filesystem.
fn sanitize_download_name(suggested: &str) -> String {
    let segment = suggested
        .rsplit(['/', '\\'])
        .find(|part| !part.is_empty())
        .unwrap_or("");
    let cleaned: String = segment
        .chars()
        .filter(|c| {
            !c.is_control() && !matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*')
        })
        .collect();
    let cleaned = cleaned.trim().trim_end_matches(['.', ' ']);
    if cleaned.is_empty() {
        return "download".to_string();
    }
    let (stem, ext) = split_download_extension(cleaned);
    let mut stem = stem.trim_end_matches(['.', ' ']).to_string();
    if stem.is_empty() {
        // ".txt" dan sejenisnya: batang kosong diganti, ekstensi tetap.
        stem = "download".to_string();
    }
    // Reserved dicek pada komponen pertama batang ("con.tar" -> "con").
    let head_end = stem.find('.').unwrap_or(stem.len());
    let head = stem[..head_end].trim_end_matches(['.', ' ']);
    if is_windows_reserved_name(head) {
        stem = format!("{head}_{}", &stem[head_end..]);
    }
    let ext_part = ext.map(|e| format!(".{e}")).unwrap_or_default();
    let budget = MAX_DOWNLOAD_NAME_BYTES - ext_part.len();
    if stem.len() > budget {
        let mut cut = budget;
        while !stem.is_char_boundary(cut) {
            cut -= 1;
        }
        stem.truncate(cut);
        stem = stem.trim_end_matches(['.', ' ']).to_string();
        if stem.is_empty() {
            stem = "download".to_string();
        }
    }
    format!("{stem}{ext_part}")
}

/// Nama unik anti-tabrakan: bila `name` sudah dipakai (`taken`),
/// tambah " (1)", " (2)", dst sebelum ekstensi sampai bebas. Tidak
/// pernah menimpa file lama diam-diam. Fungsi murni; pemanggil yang
/// menentukan arti "sudah dipakai" (ada di disk / sedang diunduh).
fn unique_download_name(name: &str, taken: impl Fn(&str) -> bool) -> String {
    if !taken(name) {
        return name.to_string();
    }
    let (stem, ext) = split_download_extension(name);
    let ext_part = ext.map(|e| format!(".{e}")).unwrap_or_default();
    let mut n = 1_u32;
    loop {
        let candidate = format!("{stem} ({n}){ext_part}");
        if !taken(&candidate) {
            return candidate;
        }
        n += 1;
    }
}

/// Tab yang ternyata hanya perantara unduhan ditutup lagi setelah
/// unduhan dimulai, supaya link unduhan host eksternal dari chat
/// (dialihkan `on_navigation` tab utama ke tab baru) tidak
/// menyisakan tab kosong dan chat di belakang tetap utuh.
/// Syaratnya ketat: tab ekstra, halamannya belum pernah selesai
/// dimuat, DAN (dibuka dari navigasi main-frame ATAU URL unduhan
/// persis URL awal tab). Tab utama dan tab yang halamannya sudah
/// termuat (demo, OAuth) tidak pernah ditutup dari sini. Tab aktif
/// berikutnya adalah tab pembukanya. Penutupan di thread terpisah.
fn maybe_close_download_tab(
    app: &AppHandle,
    profile_id: &str,
    tab_id: u64,
    download_url: &tauri::Url,
) {
    if tab_id == MAIN_TAB_ID {
        return;
    }
    let initial_url = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get(profile_id).and_then(|tabs| tabs.tab(tab_id)) {
            Some(tab)
                if !tab.loaded && (tab.from_main || tab.initial_url == download_url.as_str()) =>
            {
                tab.initial_url.clone()
            }
            _ => return,
        }
    };
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        // Tab bisa sudah diarahkan ulang oleh jendela palsu
        // pemiliknya di antara keputusan dan thread ini jalan;
        // hanya tutup bila masih tab perantara yang sama.
        let opener = {
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            match tabs.get(&profile_id).and_then(|tabs| tabs.tab(tab_id)) {
                Some(tab) if tab.initial_url == initial_url && !tab.loaded => tab.opener_tab_id,
                _ => return,
            }
        };
        close_tab_internal(&app, &profile_id, tab_id, opener, true);
    });
}

/// Permintaan unduhan dari webview tab mana pun. Hanya skema
/// http/https/blob/data yang diterima; selain itu ditolak (return
/// false) tanpa toast. Tujuan selalu folder Downloads pengguna
/// (`download_dir`, fallback folder dari path saran engine), dibuat
/// bila belum ada; nama dari saran server yang disanitasi dan dibuat
/// unik terhadap file di disk maupun unduhan yang sedang berjalan.
/// File tidak pernah dieksekusi otomatis. Return true = engine
/// melanjutkan unduhan ke `destination` yang sudah diganti di sini.
fn handle_download_requested(
    app: &AppHandle,
    tab_ref: Option<(&str, u64)>,
    url: &tauri::Url,
    destination: &mut PathBuf,
) -> bool {
    if !matches!(url.scheme(), "http" | "https" | "blob" | "data") {
        return false;
    }
    let suggested = destination
        .file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_default();
    let name = sanitize_download_name(&suggested);
    let dir = app
        .path()
        .download_dir()
        .ok()
        .filter(|dir| dir.is_absolute())
        .or_else(|| {
            destination
                .parent()
                .filter(|parent| parent.is_absolute())
                .map(Path::to_path_buf)
        });
    let Some(dir) = dir else {
        // Tidak ada folder tujuan yang aman: tolak daripada membiarkan
        // engine menulis ke path saran yang belum disanitasi.
        emit_download_toast(app, "failed", &name);
        return false;
    };
    if fs::create_dir_all(&dir).is_err() {
        emit_download_toast(app, "failed", &name);
        return false;
    }
    // Cek tabrakan + catat pending dalam satu kunci supaya dua
    // unduhan bersamaan tidak menjanjikan path yang sama.
    let final_path = {
        let downloads_state = app.state::<Downloads>();
        let mut downloads = downloads_state.0.lock().expect("kunci unduhan");
        let pending: Vec<String> = downloads
            .values()
            .flatten()
            .map(|record| record.path.to_string_lossy().to_lowercase())
            .collect();
        let unique = unique_download_name(&name, |candidate| {
            let path = dir.join(candidate);
            // symlink_metadata (bukan exists) supaya symlink rusak dan
            // folder bernama sama juga dihitung sudah dipakai.
            // Perbandingan pending tidak peka huruf besar/kecil karena
            // filesystem Windows/macOS umumnya begitu.
            path.symlink_metadata().is_ok()
                || pending.contains(&path.to_string_lossy().to_lowercase())
        });
        let path = dir.join(unique);
        downloads
            .entry(download_key(url.as_str()))
            .or_default()
            .push(DownloadRecord {
                path: path.clone(),
                tab_ref: tab_ref.map(|(id, tab)| (id.to_string(), tab)),
            });
        path
    };
    let file = final_path
        .file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_else(|| name.clone());
    *destination = final_path;
    emit_download_toast(app, "started", &file);
    if let Some((profile_id, tab_id)) = tab_ref {
        maybe_close_download_tab(app, profile_id, tab_id, url);
    }
    true
}

/// Unduhan selesai: lepas catatan pending dan beri tahu frontend.
/// Nama file dari path akhir engine bila ada (Windows/Linux); di
/// macOS path selalu `None`, jadi pakai tujuan yang diingat saat
/// `Requested`. `Finished` tanpa catatan pending (unduhan yang
/// ditolak handler, atau tidak dikenal) diabaikan tanpa toast.
fn handle_download_finished(
    app: &AppHandle,
    url: &tauri::Url,
    path: Option<PathBuf>,
    success: bool,
) {
    let remembered = {
        let downloads_state = app.state::<Downloads>();
        let mut downloads = downloads_state.0.lock().expect("kunci unduhan");
        let key = download_key(url.as_str());
        let remembered = downloads
            .get_mut(&key)
            .and_then(|queue| (!queue.is_empty()).then(|| queue.remove(0).path));
        if downloads.get(&key).is_some_and(|queue| queue.is_empty()) {
            downloads.remove(&key);
        }
        remembered
    };
    let Some(remembered) = remembered else {
        return;
    };
    let file = path
        .as_deref()
        .and_then(Path::file_name)
        .or_else(|| remembered.file_name())
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_else(|| "download".to_string());
    emit_download_toast(app, if success { "saved" } else { "failed" }, &file);
}

/// Pasang handler unduhan v1.0 ke builder webview satu tab
/// (`tab_ref` = profil + tab pemilik, supaya tab perantara unduhan
/// bisa ditutup lagi). Sesi/cookie unduhan mengikuti webview-nya,
/// jadi unduhan dari tab mana pun memakai akun profil yang benar.
fn with_download_handler<R: tauri::Runtime>(
    builder: WebviewBuilder<R>,
    app: AppHandle,
    tab_ref: Option<(String, u64)>,
) -> WebviewBuilder<R> {
    builder.on_download(move |_webview, event| match event {
        DownloadEvent::Requested { url, destination } => handle_download_requested(
            &app,
            tab_ref.as_ref().map(|(id, tab)| (id.as_str(), *tab)),
            &url,
            destination,
        ),
        DownloadEvent::Finished { url, path, success } => {
            handle_download_finished(&app, &url, path, success);
            true
        }
        // DownloadEvent non-exhaustive: varian masa depan ditolak aman.
        _ => false,
    })
}

fn overlay_mode(app: &AppHandle) -> bool {
    *app.state::<OverlayMode>()
        .0
        .lock()
        .expect("kunci mode overlay")
}

fn skill_mode(app: &AppHandle) -> bool {
    *app.state::<SkillMode>().0.lock().expect("kunci mode skill")
}

fn set_skill_mode_state(app: &AppHandle, visible: bool) {
    *app.state::<SkillMode>().0.lock().expect("kunci mode skill") = visible;
    let _ = app.emit("skill-mode-changed", visible);
}

fn mail_mode(app: &AppHandle) -> bool {
    app.state::<MailMode>()
        .0
        .lock()
        .expect("kunci mode mail")
        .visible
}

fn set_mail_mode_state(app: &AppHandle, visible: bool) {
    app.state::<MailMode>()
        .0
        .lock()
        .expect("kunci mode mail")
        .visible = visible;
    let _ = app.emit("mail-mode-changed", visible);
}

/// Pasang penempatan webview mail mengikuti mode mail + overlay:
/// tampil di `content_rect` hanya saat mode mail aktif dan tidak
/// ada modal overlay; selain itu disembunyikan (tetap hidup, sesi
/// dan halaman utuh). Fokus hanya bila diminta dan benar tampil.
fn apply_mail_visibility(app: &AppHandle, focus: bool) {
    let Some(webview) = app.get_webview(MAIL_LABEL) else {
        return;
    };
    if mail_mode(app) && !overlay_mode(app) {
        let (position, size) = content_rect(app);
        place_webview(app, &webview, position, size);
        let _ = webview.show();
        if focus {
            let _ = webview.set_focus();
        }
    } else {
        let _ = webview.hide();
    }
}

/// Matikan mode mail + sembunyikan webview-nya (tidak dihancurkan).
/// Dipanggil saat profil diaktifkan / halaman lokal lain dibuka,
/// supaya webview mail tidak pernah menutupi konten berikutnya.
/// Urutan event dijaga pemanggil (skill-mode dulu) bila perlu.
fn turn_off_mail(app: &AppHandle) {
    if mail_mode(app) {
        if let Some(webview) = app.get_webview(MAIL_LABEL) {
            let _ = webview.hide();
        }
        set_mail_mode_state(app, false);
    }
}

/// Buat webview anak Rustiverse Mail bila belum ada: label khusus,
/// sesi terisolasi sendiri (profile_identifier dari seed khusus di
/// Windows/macOS, data_directory `app_data/mail` di Linux), tanpa
/// proxy profil (builder tidak pernah diberi `proxy_url`), dan
/// tanpa capability IPC apa pun (capabilities hanya untuk label
/// `main`), jadi halaman mail tidak bisa memanggil command
/// Rustiverse. Harus dipanggil dari thread terpisah atau command
/// async: membuat webview dari handler/command sinkron bisa
/// deadlock di Windows (WebView2), pola yang sama dengan
/// `ensure_tab_webview`. Penyelesaian pembuatan menghormati mode
/// mail terbaru: bila pengguna keburu pindah profil/halaman,
/// webview yang baru jadi langsung disembunyikan.
fn ensure_mail_webview(app: &AppHandle, store: &ProfileStore) -> Result<(), String> {
    if app.get_webview(MAIL_LABEL).is_some() {
        return Ok(());
    }
    {
        let mail_state = app.state::<MailMode>();
        let mut state = mail_state.0.lock().expect("kunci mode mail");
        if state.creating {
            return Ok(()); // thread lain sedang membuat; dia yang menampilkan
        }
        state.creating = true;
    }
    let clear_creating = |app: &AppHandle| {
        app.state::<MailMode>()
            .0
            .lock()
            .expect("kunci mode mail")
            .creating = false;
    };
    let window = match app.get_window(MAIN_LABEL) {
        Some(window) => window,
        None => {
            clear_creating(app);
            return Err(err_code("main_window_missing"));
        }
    };
    let url: tauri::Url = MAIL_URL.parse().expect("URL Rustiverse Mail valid");
    let mut builder = WebviewBuilder::new(MAIL_LABEL, WebviewUrl::External(url));
    #[cfg(any(windows, target_os = "macos"))]
    {
        builder = builder.profile_identifier(profile_identifier(MAIL_PROFILE_SEED));
    }
    #[cfg(target_os = "linux")]
    {
        let dir = store.app_data.join("mail");
        if let Err(e) = fs::create_dir_all(&dir) {
            clear_creating(app);
            return Err(err_code_detail("mail_open_failed", e));
        }
        builder = builder.data_directory(dir);
    }
    #[cfg(not(target_os = "linux"))]
    {
        let _ = store;
    }
    // Navigasi hanya http(s) di webview ini sendiri (webmail +
    // tautan di dalamnya); skema aplikasi lain ditolak, tidak
    // membuka aplikasi eksternal diam-diam. window.open/target
    // _blank (mis. tautan Telegram/Saweria dari webmail) dibuka di
    // browser sistem lewat jalur tervalidasi yang sama dengan
    // tautan sumber katalog, bukan tab profil Muse mana pun.
    builder = builder.on_navigation(|url| {
        url.as_str() == "about:blank" || matches!(url.scheme(), "http" | "https")
    });
    builder = builder.on_new_window(|url, _features| {
        if url.scheme() == "https" {
            let _ = open_external_url(url.to_string());
        }
        tauri::webview::NewWindowResponse::Deny
    });
    // Unduhan lampiran mail memakai handler yang sama (folder
    // Downloads + toast), tanpa tab perantara profil.
    builder = with_download_handler(builder, app.clone(), None);
    let (position, size) = content_rect(app);
    if let Err(e) = window.add_child(builder, position, size) {
        if let Some(webview) = app.get_webview(MAIL_LABEL) {
            let _ = webview.close();
        }
        clear_creating(app);
        return Err(err_code_detail("mail_open_failed", e));
    }
    clear_creating(app);
    apply_mail_visibility(app, true);
    Ok(())
}

struct ProfileStore {
    profiles: Mutex<Vec<Profile>>,
    file: PathBuf,
    app_data: PathBuf,
}

impl ProfileStore {
    fn load(app_data: PathBuf) -> Self {
        let file = app_data.join("profiles.json");
        let mut profiles = fs::read_to_string(&file)
            .ok()
            .and_then(|text| serde_json::from_str::<Vec<Profile>>(&text).ok())
            .unwrap_or_default();
        // Profil lama tanpa sort_order mendapat urutan stabil dari
        // urutan existing di profiles.json.
        normalize_profile_order(&mut profiles);
        Self {
            profiles: Mutex::new(profiles),
            file,
            app_data,
        }
    }

    fn save(&self, profiles: &[Profile]) -> Result<(), String> {
        if let Some(parent) = self.file.parent() {
            fs::create_dir_all(parent).map_err(|e| err_code_detail("data_dir", e))?;
        }
        let text = serde_json::to_string_pretty(profiles)
            .map_err(|e| err_code_detail("write_profiles", e))?;
        // Tulis ke file sementara lalu rename supaya profiles.json tidak
        // pernah setengah tertulis bila aplikasi mati di tengah jalan.
        let tmp = self.file.with_extension("json.tmp");
        fs::write(&tmp, text).map_err(|e| err_code_detail("save_profile", e))?;
        fs::rename(&tmp, &self.file).map_err(|e| err_code_detail("save_profile", e))
    }

    fn snapshot(&self) -> Vec<Profile> {
        let mut profiles = self.profiles.lock().expect("kunci profil").clone();
        manual_profile_order(&mut profiles);
        profiles
    }
}

/// State supporter tersimpan lokal (supporter.json di app data dir):
/// tier hasil penebusan kode + serial kodenya. Kode utuh tidak
/// disimpan (kode adalah bearer key), dan tidak ada server/akun
/// Rustiverse yang memeriksa state ini — verifikasi kode murni
/// offline di core saat penebusan.
#[derive(Debug, Clone, Serialize, Deserialize)]
struct SupporterRecord {
    /// 0 free, 1 supporter, 2 unlimited (lihat core).
    #[serde(default)]
    tier: u8,
    /// Serial kode yang ditebus, hex 12 karakter; kosong bila free.
    #[serde(default)]
    serial: String,
}

impl Default for SupporterRecord {
    fn default() -> Self {
        Self {
            tier: rustiverse_core::TIER_FREE,
            serial: String::new(),
        }
    }
}

impl SupporterRecord {
    /// Record hanya dipercaya bila tier dikenal dan (untuk tier
    /// berbayar) serialnya hex 12 karakter; selain itu free.
    /// Fail-closed: file rusak/asing tidak jadi unlimited.
    fn sanitized(self) -> Self {
        let serial_ok =
            self.serial.len() == 12 && self.serial.chars().all(|c| c.is_ascii_hexdigit());
        match self.tier {
            rustiverse_core::TIER_SUPPORTER | rustiverse_core::TIER_UNLIMITED if serial_ok => self,
            _ => Self::default(),
        }
    }
}

/// State supporter untuk frontend: tier aktif, batas akun tier itu
/// (`None` = unlimited), dan jumlah profil saat ini.
#[derive(Debug, Clone, Serialize)]
struct SupporterView {
    tier: u8,
    limit: Option<usize>,
    count: usize,
    /// Serial kode yang ditebus (hex 12) untuk ditampilkan di modal
    /// sebagai bukti tier; `None` saat free. Bukan kode utuh — kode
    /// tidak pernah disimpan.
    serial: Option<String>,
}

struct SupporterStore {
    record: Mutex<SupporterRecord>,
    file: PathBuf,
}

impl SupporterStore {
    fn load(app_data: &Path) -> Self {
        let file = app_data.join("supporter.json");
        let record = fs::read_to_string(&file)
            .ok()
            .and_then(|text| serde_json::from_str::<SupporterRecord>(&text).ok())
            .map(SupporterRecord::sanitized)
            .unwrap_or_default();
        Self {
            record: Mutex::new(record),
            file,
        }
    }

    fn tier(&self) -> u8 {
        self.record.lock().expect("kunci supporter").tier
    }

    /// Simpan record ke disk (tulis sementara lalu rename, pola yang
    /// sama dengan profiles.json) sebelum state di memori diganti,
    /// supaya kegagalan tulis tidak mengubah tier yang berjalan.
    fn save(&self, record: &SupporterRecord) -> Result<(), String> {
        if let Some(parent) = self.file.parent() {
            fs::create_dir_all(parent).map_err(|e| err_code_detail("data_dir", e))?;
        }
        let text = serde_json::to_string_pretty(record)
            .map_err(|e| err_code_detail("save_supporter", e))?;
        let tmp = self.file.with_extension("json.tmp");
        fs::write(&tmp, text).map_err(|e| err_code_detail("save_supporter", e))?;
        fs::rename(&tmp, &self.file).map_err(|e| err_code_detail("save_supporter", e))
    }

    fn view(&self, count: usize) -> SupporterView {
        let record = self.record.lock().expect("kunci supporter").clone();
        SupporterView {
            tier: record.tier,
            limit: rustiverse_core::account_limit(record.tier),
            count,
            serial: if record.tier == rustiverse_core::TIER_FREE || record.serial.is_empty() {
                None
            } else {
                Some(record.serial)
            },
        }
    }
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn random_u64() -> u64 {
    // Cukup untuk membedakan id profil yang dibuat pada milidetik sama;
    // bukan untuk keamanan. Waktu nano + pid dicampur xorshift.
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos() as u64)
        .unwrap_or(0);
    let mut x = nanos ^ (u64::from(std::process::id()) << 32) ^ 0x9e37_79b9_7f4a_7c15;
    x ^= x << 13;
    x ^= x >> 7;
    x ^= x << 17;
    x
}

/// Identifier 16 byte deterministik dari id profil untuk
/// `profile_identifier` (Windows/macOS). Profil yang sama selalu
/// mendapat identifier yang sama, jadi sesinya awet antar restart.
/// Di Linux tidak dipakai (isolasi lewat data_directory), hanya diuji.
#[cfg(any(windows, target_os = "macos", test))]
fn profile_identifier(profile_id: &str) -> [u8; 16] {
    fn fnv1a(seed: u64, bytes: &[u8]) -> u64 {
        let mut hash = seed;
        for &b in bytes {
            hash ^= u64::from(b);
            hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
        }
        hash
    }
    let hi = fnv1a(0xcbf2_9ce4_8422_2325, profile_id.as_bytes());
    let lo = fnv1a(0x8422_2325_cbf2_9ce4, profile_id.as_bytes());
    let mut out = [0u8; 16];
    out[..8].copy_from_slice(&hi.to_be_bytes());
    out[8..].copy_from_slice(&lo.to_be_bytes());
    out
}

fn profile_view(app: &AppHandle, profile: &Profile, active_id: Option<&str>) -> ProfileView {
    // Flag tidur profil (webview ditutup hemat RAM; profil
    // belum pernah dibuka bukan tidur). Profil aktif normalnya
    // sudah dibersihkan flag-nya di activate_profile; fallback
    // hapus profil di mode skill bisa aktif tapi masih tidur
    // sampai dibuka, dan itu ditampilkan jujur.
    let sleeping = app
        .state::<Tabs>()
        .0
        .lock()
        .expect("kunci tab")
        .get(&profile.id)
        .map(|tabs| tabs.sleeping)
        .unwrap_or(false);
    let loaded = app.get_webview(&main_tab_label(&profile.id)).is_some();
    let last_activity_ms = app
        .state::<ActivityTracker>()
        .0
        .lock()
        .expect("kunci aktivitas profil")
        .get(&profile.id)
        .copied()
        .unwrap_or(0);
    ProfileView {
        id: profile.id.clone(),
        name: profile.name.clone(),
        initials: rustiverse_core::initials(&profile.name),
        color: rustiverse_core::avatar_color(&profile.id).to_string(),
        active: active_id == Some(profile.id.as_str()),
        loaded,
        sleeping,
        has_proxy: !profile.proxy_url.trim().is_empty(),
        proxy_display: proxy_display(&profile.proxy_url),
        proxy_label: profile.proxy_label.clone(),
        proxy_country: profile.proxy_country.clone(),
        zoom: sanitize_zoom(profile.zoom),
        role: sanitize_profile_text(&profile.role, ROLE_MAX_CHARS),
        task_note: sanitize_profile_text(&profile.task_note, TASK_NOTE_MAX_CHARS),
        sort_order: profile.sort_order,
        pinned: profile.pinned,
        last_used_at_ms: profile.last_used_at_ms,
        activity_status: activity_status(
            sleeping,
            loaded,
            active_id == Some(profile.id.as_str()),
            last_activity_ms,
            now_ms(),
        )
        .to_string(),
    }
}

fn active_id(app: &AppHandle) -> Option<String> {
    app.state::<ActiveProfile>()
        .0
        .lock()
        .expect("kunci profil aktif")
        .clone()
}

/// Rect area konten webview anak (kanan sidebar, bawah toolbar +
/// bar tab yang selalu tampil) dalam px logis. Semua tab semua
/// profil memakai rect yang sama; yang tampil hanya tab aktif
/// profil aktif.
fn content_rect(app: &AppHandle) -> (LogicalPosition<f64>, LogicalSize<f64>) {
    let (mut width, mut height) = (1280.0, 800.0);
    if let Some(window) = app.get_window(MAIN_LABEL) {
        if let (Ok(size), Ok(scale)) = (window.inner_size(), window.scale_factor()) {
            if scale > 0.0 {
                width = f64::from(size.width) / scale;
                height = f64::from(size.height) / scale;
            }
        }
    }
    (
        LogicalPosition::new(SIDEBAR_WIDTH, TOOLBAR_HEIGHT + TAB_BAR_HEIGHT),
        LogicalSize::new(
            (width - SIDEBAR_WIDTH).max(200.0),
            (height - TOOLBAR_HEIGHT - TAB_BAR_HEIGHT).max(200.0),
        ),
    )
}

/// Pasang ulang penempatan semua webview tab semua profil
/// mengikuti area konten saat ini. Dipanggil saat jendela
/// di-resize: tab aktif mengikuti ukuran jendela, tab Muse
/// nonaktif tetap diparkir di luar jendela dengan ukuran baru
/// (tetap visible, tidak menutupi konten), tab eksternal tetap
/// tersembunyi.
fn reposition_profile_webviews(app: &AppHandle) {
    let profile_ids: Vec<String> = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.keys().cloned().collect()
    };
    for profile_id in &profile_ids {
        apply_tab_visibility(app, profile_id, false);
    }
    // Webview mail mengikuti rect konten yang sama saat resize.
    apply_mail_visibility(app, false);
}

/// Tangani navigasi host penanda dari popup_open.js di tab
/// `source_tab_id`. Mengembalikan true bila URL adalah penanda
/// (navigasi aslinya harus dibatalkan pemanggil). Reservasi state
/// tab sinkron di sini supaya penerusan location berikutnya dari
/// jendela palsu yang sama tidak kalah balapan dengan thread
/// pembuat webview; pembuatan/penutupan webview sendiri tetap di
/// thread terpisah (deadlock Windows).
fn handle_popup_marker(
    app: &AppHandle,
    profile_id: &str,
    source_tab_id: u64,
    url: &tauri::Url,
) -> bool {
    let Some(marker) = parse_popup_marker(url) else {
        return false;
    };
    match marker {
        PopupMarker::Close { token } => {
            // Token = popup.close() dari halaman pembuka: tutup tab
            // milik token itu. Tanpa token = window.close() halaman
            // tab ekstra itu sendiri: tutup tab sumbernya. Tab
            // utama tidak pernah tertutup dari sini.
            let target = match &token {
                Some(token) => {
                    let tabs_state = app.state::<Tabs>();
                    let tabs = tabs_state.0.lock().expect("kunci tab");
                    tabs.get(profile_id)
                        .and_then(|tabs| tabs.find_by_token(token))
                }
                None if source_tab_id != MAIN_TAB_ID => Some(source_tab_id),
                None => None,
            };
            if let Some(tab_id) = target {
                let opener = {
                    let tabs_state = app.state::<Tabs>();
                    let tabs = tabs_state.0.lock().expect("kunci tab");
                    tabs.get(profile_id)
                        .and_then(|tabs| tabs.tab(tab_id))
                        .and_then(|tab| tab.opener_tab_id)
                };
                let app = app.clone();
                let profile_id = profile_id.to_string();
                std::thread::spawn(move || {
                    close_tab_internal(&app, &profile_id, tab_id, opener, true);
                });
            }
        }
        PopupMarker::Open {
            url: target,
            token,
            first,
        } => {
            if first {
                // Tiap window.open = tab baru. Tab bersarang
                // mewarisi from_main tab pembukanya, supaya callback
                // rantai redirect login tetap kembali ke tab utama.
                let from_main = {
                    let tabs_state = app.state::<Tabs>();
                    let tabs = tabs_state.0.lock().expect("kunci tab");
                    tabs.get(profile_id)
                        .and_then(|tabs| tabs.tab(source_tab_id))
                        .map(|tab| !tab.is_main() && tab.from_main)
                        .unwrap_or(false)
                };
                open_extra_tab(
                    app,
                    profile_id,
                    target,
                    from_main,
                    Some(source_tab_id),
                    Some(token),
                );
            } else {
                // Location berikutnya jendela palsu yang sama
                // (termasuk target bernama yang dipakai ulang):
                // arahkan tab milik token itu, jangan buka tab baru.
                // Token yang tab-nya sudah ditutup manual / kena cap
                // diabaikan: location-nya tidak menghidupkan tab.
                redirect_tab_by_token(app, profile_id, &token, target);
            }
        }
    }
    true
}

/// Arahkan ulang tab milik satu token jendela palsu ke `target`
/// dan jadikan aktif. State diperbarui sinkron; navigasi webview
/// di thread terpisah. Tab yang webview-nya masih dibuat cukup
/// diperbarui URL-nya: pembuat webview menavigasikan ke URL
/// terbaru setelah webview jadi.
fn redirect_tab_by_token(app: &AppHandle, profile_id: &str, token: &str, target: tauri::Url) {
    let tab_id = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let Some(profile_tabs) = tabs.get_mut(profile_id) else {
            return;
        };
        let Some(tab_id) = profile_tabs.find_by_token(token) else {
            return;
        };
        if let Some(tab) = profile_tabs.tab_mut(tab_id) {
            // Armed dipertahankan bila tab yang sama diarahkan
            // balik ke muse.ai (itu callback-nya, tab harus tetap
            // bisa tutup otomatis setelah termuat).
            tab.armed = tab.armed || !is_muse_host(&target);
            tab.url = target.to_string();
            tab.initial_url = target.to_string();
            tab.loaded = false;
        }
        profile_tabs.activate(tab_id, now_ms());
        tab_id
    };
    emit_tabs_state(app);
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        if let Some(webview) = app.get_webview(&tab_label(&profile_id, tab_id)) {
            let _ = webview.navigate(target);
            let still_active = {
                let tabs_state = app.state::<Tabs>();
                let tabs = tabs_state.0.lock().expect("kunci tab");
                tabs.get(&profile_id)
                    .map(|tabs| tabs.active_tab_id == tab_id)
                    .unwrap_or(false)
            };
            apply_tab_visibility(&app, &profile_id, still_active);
        } else {
            let store = app.state::<ProfileStore>();
            if let Err(e) = ensure_tab_webview(&app, &store, &profile_id, tab_id) {
                fail_extra_tab(&app, &profile_id, tab_id, &e);
            }
        }
        emit_tabs_state(&app);
    });
}

/// Buka tab ekstra baru profil ini ke `url` dan jadikan aktif:
/// reservasi state sinkron (termasuk menutup korban cap di state),
/// pembuatan webview + penutupan webview korban di thread
/// terpisah. Webview tab memakai profile_identifier/
/// data_directory/proxy/zoom yang sama persis dengan tab utama,
/// jadi cookie/sesi OAuth menempel ke akun yang benar.
fn open_extra_tab(
    app: &AppHandle,
    profile_id: &str,
    url: tauri::Url,
    from_main: bool,
    opener_tab_id: Option<u64>,
    open_token: Option<String>,
) -> u64 {
    let (tab_id, evicted) = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let profile_tabs = tabs
            .entry(profile_id.to_string())
            .or_insert_with(ProfileTabs::new);
        profile_tabs.add_tab(
            TabState {
                id: 0, // diisi add_tab
                url: url.to_string(),
                armed: !is_muse_host(&url),
                from_main,
                initial_url: url.to_string(),
                loaded: false,
                open_token,
                opener_tab_id,
                last_used_seq: 0, // diisi add_tab
                creating: false,
                sleeping: false,
                last_seen_ms: now_ms(),
                generation: 0,
            },
            opener_tab_id,
        )
    };
    if let Some(evicted) = &evicted {
        sync_tab_closed(app, profile_id, evicted);
    }
    emit_tabs_state(app);
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        if let Some(evicted) = evicted {
            if let Some(webview) = app.get_webview(&tab_label(&profile_id, evicted.id)) {
                let _ = webview.close();
            }
        }
        let store = app.state::<ProfileStore>();
        match ensure_tab_webview(&app, &store, &profile_id, tab_id) {
            Ok(()) => {
                let still_active = {
                    let tabs_state = app.state::<Tabs>();
                    let tabs = tabs_state.0.lock().expect("kunci tab");
                    tabs.get(&profile_id)
                        .map(|tabs| tabs.active_tab_id == tab_id)
                        .unwrap_or(false)
                };
                apply_tab_visibility(&app, &profile_id, still_active);
            }
            Err(e) => fail_extra_tab(&app, &profile_id, tab_id, &e),
        }
        emit_tabs_state(&app);
    });
    tab_id
}

/// Tab ekstra gagal dibuat (mis. environment proxy): keluarkan
/// dari state, sinkronkan `closed` ke jendela palsunya, tampilkan
/// tab pembuka/tetangga, dan kabari frontend supaya kotak error
/// tampil dengan jalan keluar (edit rute) — bukan kegagalan diam
/// dan bukan tab kosong yang menelan klik. Profil yang keburu
/// dihapus tidak dilaporkan.
fn fail_extra_tab(app: &AppHandle, profile_id: &str, tab_id: u64, error: &str) {
    let profile_exists = app
        .state::<ProfileStore>()
        .snapshot()
        .iter()
        .any(|profile| profile.id == profile_id);
    let opener = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.get(profile_id)
            .and_then(|tabs| tabs.tab(tab_id))
            .and_then(|tab| tab.opener_tab_id)
    };
    close_tab_internal(app, profile_id, tab_id, opener, true);
    if profile_exists {
        emit_profile_open_failed(app, profile_id, error);
    }
}

/// Posisikan webview hanya bila rect-nya benar-benar berubah.
/// set_position/set_size tanpa syarat di tiap switch memicu repaint
/// WebView2 (kedip) padahal rect area konten tidak berubah.
fn place_webview(
    app: &AppHandle,
    webview: &tauri::Webview,
    position: LogicalPosition<f64>,
    size: LogicalSize<f64>,
) {
    let scale = app
        .get_window(MAIN_LABEL)
        .and_then(|w| w.scale_factor().ok())
        .unwrap_or(1.0);
    let same_position = webview.position().is_ok_and(|current| {
        (f64::from(current.x) - position.x * scale).abs() < 1.0
            && (f64::from(current.y) - position.y * scale).abs() < 1.0
    });
    let same_size = webview.size().is_ok_and(|current| {
        (f64::from(current.width) - size.width * scale).abs() < 1.0
            && (f64::from(current.height) - size.height * scale).abs() < 1.0
    });
    if !same_position {
        let _ = webview.set_position(position);
    }
    if !same_size {
        let _ = webview.set_size(size);
    }
}

/// Kabari frontend satu profil gagal dibuka/dibuat ulang supaya
/// kotak error tampil dengan tombol jalan keluar (edit rute),
/// bukan kegagalan diam di thread latar.
fn emit_profile_open_failed(app: &AppHandle, profile_id: &str, error: &str) {
    let _ = app.emit(
        "profile-open-failed",
        serde_json::json!({ "profile_id": profile_id, "error": error }),
    );
}

/// Buat webview anak satu tab bila belum ada (isolasi sesi persis
/// v1.0 — identifier/data directory sama untuk semua tab satu
/// profil, jadi sesi login lama terbawa; proxy + zoom profil
/// dipasang di sini dari data profil terbaru). Tidak mengubah tab
/// aktif; visibilitas diatur `apply_tab_visibility`, kecuali
/// penyelesaian pembuatan ini sendiri yang menerapkannya supaya
/// tab yang baru jadi langsung tampil bila memang tab aktif.
/// Harus dipanggil dari thread terpisah atau command async:
/// membuat webview dari handler/command sinkron bisa deadlock di
/// Windows (WebView2). Tab yang keburu ditutup/dihapus saat
/// pembuatan berjalan ditutup lagi webview-nya dan dianggap
/// selesai, bukan error.
fn ensure_tab_webview(
    app: &AppHandle,
    store: &ProfileStore,
    profile_id: &str,
    tab_id: u64,
) -> Result<(), String> {
    let profile = store
        .snapshot()
        .into_iter()
        .find(|profile| profile.id == profile_id)
        .ok_or_else(|| err_code("profile_not_found"))?;
    let label = tab_label(profile_id, tab_id);
    if app.get_webview(&label).is_some() {
        // Webview hidup berarti tab tidak tidur, apa pun flag
        // lamanya (mis. dibuat ulang jalur lain).
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        if let Some(tab) = tabs
            .get_mut(profile_id)
            .and_then(|tabs| tabs.tab_mut(tab_id))
        {
            tab.sleeping = false;
        }
        return Ok(());
    }
    // Reservasi pembuatan + URL awal/generasi dari state tab.
    let (initial_url, generation) = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let profile_tabs = tabs
            .entry(profile_id.to_string())
            .or_insert_with(ProfileTabs::new);
        let Some(tab) = profile_tabs.tab_mut(tab_id) else {
            return Ok(()); // tab sudah ditutup: tidak ada yang dibuat
        };
        if tab.creating {
            return Ok(()); // thread lain sedang membuat; dia yang menampilkan
        }
        tab.creating = true;
        (tab.url.clone(), tab.generation)
    };
    let clear_creating = |app: &AppHandle| {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        if let Some(tab) = tabs
            .get_mut(profile_id)
            .and_then(|tabs| tabs.tab_mut(tab_id))
        {
            tab.creating = false;
        }
    };
    let window = match app.get_window(MAIN_LABEL) {
        Some(window) => window,
        None => {
            clear_creating(app);
            return Err(err_code("main_window_missing"));
        }
    };
    let is_main = tab_id == MAIN_TAB_ID;
    // Tab utama hanya boleh memuat muse.ai: URL tersimpan di luar
    // itu (tidak seharusnya terjadi) jatuh ke beranda. Tab ekstra
    // memuat URL terakhirnya (pembuatan ulang setelah proxy).
    let start_url: tauri::Url = initial_url
        .parse()
        .ok()
        .filter(|url: &tauri::Url| {
            matches!(url.scheme(), "http" | "https") && (!is_main || is_muse_host(url))
        })
        .unwrap_or_else(|| HOME_URL.parse().expect("URL muse.ai valid"));
    let loaded_url = start_url.to_string();
    let mut builder = WebviewBuilder::new(&label, WebviewUrl::External(start_url));

    #[cfg(any(windows, target_os = "macos"))]
    {
        builder = builder.profile_identifier(profile_identifier(profile_id));
    }
    builder = match with_profile_data_dir(builder, store, &profile) {
        Ok(builder) => builder,
        Err(e) => {
            clear_creating(app);
            return Err(e);
        }
    };

    // window.open (mis. connect connector/MCP) dicegat script
    // popup_open.js: halaman menerima objek jendela palsu yang
    // tidak null, URL tujuannya diteruskan lewat host penanda ke
    // tab baru profil ini. Tanpa script itu jawaban Deny di bawah
    // membuat window.open mengembalikan null dan muse.ai
    // menampilkan "Please allow pop-ups and try again". Di tab
    // ekstra window.close() halaman (umum di akhir alur OAuth)
    // diarahkan ke host penanda untuk menutup tab ini; tab utama
    // tidak bisa ditutup halaman.
    builder = if is_main {
        builder.initialization_script(POPUP_OPEN_SCRIPT)
    } else {
        builder.initialization_script(format!(
            "{POPUP_OPEN_SCRIPT}\nwindow.close = function() {{ location.assign('https://{POPUP_CLOSE_HOST}/'); }};"
        ))
    };

    // target=_blank / window.open yang lolos script membuka tab
    // ekstra baru di profil ini (tiap pembukaan tab baru, tab
    // pembuka tetap hidup di belakangnya), tanpa jendela OS baru.
    let app_new_window = app.clone();
    let profile_new_window = profile_id.to_string();
    builder = builder.on_new_window(move |url, _features| {
        if handle_popup_marker(&app_new_window, &profile_new_window, tab_id, &url) {
            return tauri::webview::NewWindowResponse::Deny;
        }
        if matches!(url.scheme(), "http" | "https") {
            let from_main = {
                let tabs_state = app_new_window.state::<Tabs>();
                let tabs = tabs_state.0.lock().expect("kunci tab");
                tabs.get(&profile_new_window)
                    .and_then(|tabs| tabs.tab(tab_id))
                    .map(|tab| !tab.is_main() && tab.from_main)
                    .unwrap_or(false)
            };
            open_extra_tab(
                &app_new_window,
                &profile_new_window,
                url,
                from_main,
                Some(tab_id),
                None,
            );
        }
        tauri::webview::NewWindowResponse::Deny
    });

    // Sinyal aktivitas generik: judul dokumen berubah. Isi judul
    // sengaja dibuang, yang dicatat hanya cap waktunya.
    let app_title = app.clone();
    let profile_title = profile_id.to_string();
    builder = builder.on_document_title_changed(move |_webview, _title| {
        // Hanya tab yang URL terakhirnya di host muse.ai; judul
        // tab eksternal/otorisasi tidak menyalakan status.
        let on_muse = {
            let tabs_state = app_title.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            tabs.get(&profile_title)
                .and_then(|tabs| tabs.tab(tab_id))
                .map(|tab| {
                    tab.url
                        .parse::<tauri::Url>()
                        .map(|url| is_muse_host(&url))
                        .unwrap_or(false)
                })
                .unwrap_or(false)
        };
        if on_muse {
            mark_profile_activity(&app_title, &profile_title);
        }
    });

    let app_nav = app.clone();
    let profile_nav = profile_id.to_string();
    builder = builder.on_navigation(move |url| {
        // Penanda window.open/close dari popup_open.js: buka/tutup
        // tab profil ini, navigasi penandanya dibatalkan supaya
        // halaman tab ini tidak berpindah.
        if handle_popup_marker(&app_nav, &profile_nav, tab_id, url) {
            return false;
        }
        if url.as_str() == "about:blank" {
            return true;
        }
        if !matches!(url.scheme(), "http" | "https") {
            return false;
        }
        if is_main {
            // Navigasi main-frame tab utama ke host selain
            // muse.ai/subdomainnya (link demo dari chat tanpa
            // target=_blank, redirect login) tidak menimpa halaman
            // Muse: dibuka sebagai tab ekstra from_main, chat di
            // belakang utuh.
            if is_muse_host(url) {
                mark_profile_activity(&app_nav, &profile_nav);
                return true;
            }
            open_extra_tab(
                &app_nav,
                &profile_nav,
                url.clone(),
                true,
                Some(MAIN_TAB_ID),
                None,
            );
            return false;
        }
        // Tab ekstra bebas navigasi antar-host http(s) (OAuth
        // berantai, link di halaman demo tetap di tab ini), kecuali
        // callback from_main: balik ke muse.ai diteruskan ke tab
        // utama apa adanya (query code/state utuh, sesi profil
        // sama), rantai tab otorisasi ditutup, halaman utama yang
        // menerima callback-nya. Tab window.open (connect
        // connector) tetap memuat callback di tab-nya lalu tertutup
        // sendiri setelah termuat (on_page_load).
        if is_muse_host(url) {
            let divert = {
                let tabs_state = app_nav.state::<Tabs>();
                let tabs = tabs_state.0.lock().expect("kunci tab");
                tabs.get(&profile_nav)
                    .and_then(|tabs| tabs.tab(tab_id))
                    .map(|tab| tab.from_main && tab.armed)
                    .unwrap_or(false)
            };
            if divert {
                let app = app_nav.clone();
                let profile_id = profile_nav.clone();
                let target = url.clone();
                std::thread::spawn(move || {
                    let store = app.state::<ProfileStore>();
                    let _ = ensure_tab_webview(&app, &store, &profile_id, MAIN_TAB_ID);
                    if let Some(webview) = app.get_webview(&main_tab_label(&profile_id)) {
                        let _ = webview.navigate(target);
                    }
                    close_tab_chain_to_main(&app, &profile_id, tab_id);
                });
                return false;
            }
        }
        true
    });

    // Lacak URL untuk bar tab + tutup otomatis tab otorisasi
    // setelah callback muse.ai selesai dimuat (query code/state
    // utuh, tidak diubah).
    let app_load = app.clone();
    let profile_load = profile_id.to_string();
    builder = builder.on_page_load(move |_webview, payload| {
        if payload.event() != PageLoadEvent::Finished {
            return;
        }
        let url = payload.url().clone();
        if is_muse_host(&url) {
            mark_profile_activity(&app_load, &profile_load);
        }
        let (close, reload_main, open_token, opener, url_changed) = {
            let tabs_state = app_load.state::<Tabs>();
            let mut tabs = tabs_state.0.lock().expect("kunci tab");
            match tabs
                .get_mut(&profile_load)
                .and_then(|tabs| tabs.tab_mut(tab_id))
            {
                Some(tab) => {
                    let url_changed = tab.url != url.as_str();
                    tab.url = url.to_string();
                    tab.loaded = true;
                    let token = tab.open_token.clone();
                    let opener = tab.opener_tab_id;
                    if tab.is_main() {
                        (false, false, token, opener, url_changed)
                    } else if !is_muse_host(&url) {
                        tab.armed = true;
                        (false, false, token, opener, url_changed)
                    } else if tab.armed && tab.from_main {
                        // Callback terlanjur termuat di tab ekstra
                        // (redirect yang lolos on_navigation): tutup
                        // rantai tabnya dan muat ulang tab utama
                        // supaya sesi hasil login terbaca.
                        (true, true, token, opener, url_changed)
                    } else {
                        (tab.armed, false, token, opener, url_changed)
                    }
                }
                None => (false, false, None, None, false),
            }
        };
        if let Some(token) = &open_token {
            sync_fake_popup(
                &app_load,
                &profile_load,
                opener,
                "navigated",
                token,
                url.as_str(),
            );
        }
        if close {
            let app = app_load.clone();
            let profile_id = profile_load.clone();
            std::thread::spawn(move || {
                if reload_main {
                    if let Some(webview) = app.get_webview(&main_tab_label(&profile_id)) {
                        let _ = webview.navigate(HOME_URL.parse().expect("URL muse.ai valid"));
                    }
                    close_tab_chain_to_main(&app, &profile_id, tab_id);
                } else {
                    // Kembali ke tab yang memulai (opener), bukan
                    // sekadar tetangga.
                    close_tab_internal(&app, &profile_id, tab_id, opener, true);
                }
            });
        } else if url_changed {
            // Tab Muse yang navigasi ke host eksternal (atau
            // sebaliknya) berubah status parkirnya: pasang ulang
            // penempatan supaya tab eksternal tidak tertinggal
            // visible di luar jendela dan tab Muse tidak tertinggal
            // hidden.
            apply_tab_visibility(&app_load, &profile_load, false);
            emit_tabs_state(&app_load);
        }
    });

    // Unduhan dari tab ini disimpan handler yang sama; tab
    // perantara unduhan ditutup lagi oleh handler itu.
    builder = with_download_handler(builder, app.clone(), Some((profile_id.to_string(), tab_id)));

    // Proxy per profil: proxy tersimpan yang tidak valid
    // menggagalkan pembuatan webview (fail-closed), tidak pernah
    // diam-diam membuka halaman lewat koneksi langsung.
    builder = match with_profile_proxy(builder, &profile) {
        Ok(builder) => builder,
        Err(e) => {
            clear_creating(app);
            return Err(e);
        }
    };

    let (position, size) = content_rect(app);
    if let Err(e) = window.add_child(builder, position, size) {
        // Webview setengah jadi tidak boleh tertinggal menutupi
        // area konten dan menelan klik: tutup labelnya bila ada.
        if let Some(webview) = app.get_webview(&label) {
            let _ = webview.close();
        }
        clear_creating(app);
        let code = if profile.proxy_url.trim().is_empty() {
            "open_profile_failed"
        } else {
            "proxy_webview_failed"
        };
        return Err(err_code_detail(code, e));
    }

    // Penyelesaian: tab bisa sudah ditutup/diarahkan ulang selama
    // pembuatan berjalan.
    let (still_exists, latest_url, is_active_tab, stale_generation) = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get_mut(profile_id) {
            Some(profile_tabs) => {
                let is_active_tab = profile_tabs.active_tab_id == tab_id;
                match profile_tabs.tab_mut(tab_id) {
                    Some(tab) => {
                        tab.creating = false;
                        // Webview baru jadi = tab bangun (muat
                        // ulang URL tersimpan dengan sesi/proxy/
                        // zoom profil yang sama).
                        tab.sleeping = false;
                        (
                            true,
                            tab.url.clone(),
                            is_active_tab,
                            tab.generation != generation,
                        )
                    }
                    None => (false, String::new(), false, false),
                }
            }
            None => (false, String::new(), false, false),
        }
    };
    if stale_generation {
        // Proxy berubah selama pembuatan: webview ini memakai
        // proxy lama. Tutup dan buat ulang generasi terbaru.
        if let Some(webview) = app.get_webview(&label) {
            let _ = webview.close();
        }
        std::thread::sleep(std::time::Duration::from_millis(200));
        return ensure_tab_webview(app, store, profile_id, tab_id);
    }
    // Profil keburu dihapus selama pembuatan: jangan tinggalkan
    // webview/set tab yatim untuk profil yang sudah tidak ada.
    let profile_exists = store.snapshot().iter().any(|p| p.id == profile_id);
    if !still_exists || !profile_exists {
        if !profile_exists {
            app.state::<Tabs>()
                .0
                .lock()
                .expect("kunci tab")
                .remove(profile_id);
        }
        if let Some(webview) = app.get_webview(&label) {
            let _ = webview.close();
        }
        return Ok(());
    }
    if let Some(webview) = app.get_webview(&label) {
        // Zoom tersimpan profil diterapkan ke webview barunya; sesi/
        // identifier tidak berubah, hanya skala tampil.
        let zoom = store
            .snapshot()
            .iter()
            .find(|p| p.id == profile_id)
            .map(|p| sanitize_zoom(p.zoom))
            .unwrap_or_else(|| sanitize_zoom(profile.zoom));
        let _ = webview.set_zoom(zoom);
        // Pengarahan ulang jendela palsu selama pembuatan: kejar
        // URL terbarunya sekarang.
        if latest_url != loaded_url {
            if let Ok(target) = latest_url.parse::<tauri::Url>() {
                let _ = webview.navigate(target);
            }
        }
    }
    apply_tab_visibility(app, profile_id, is_active_tab);
    Ok(())
}

/// Pulihkan UI setelah profil gagal dibuka: semua tab profil gagal
/// disembunyikan, profil aktif sebelumnya ditampilkan lagi +
/// fokus, overlay tidak ditinggal menyala, state tab disegarkan.
/// Kegagalan satu profil tidak boleh mengunci klik profil lain /
/// area browser.
fn recover_after_open_failure(app: &AppHandle, store: &ProfileStore, failed_id: &str) {
    let tab_ids: Vec<u64> = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.get(failed_id)
            .map(|tabs| tabs.tabs.iter().map(|tab| tab.id).collect())
            .unwrap_or_else(|| vec![MAIN_TAB_ID])
    };
    for tab_id in tab_ids {
        if let Some(webview) = app.get_webview(&tab_label(failed_id, tab_id)) {
            let _ = webview.hide();
        }
    }
    if !skill_mode(app) && !overlay_mode(app) && !mail_mode(app) {
        if let Some(active) = active_id(app).filter(|id| id != failed_id) {
            apply_tab_visibility(app, &active, true);
        }
    }
    let _ = store;
    emit_tabs_state(app);
    notify_profiles_changed(app);
}

/// Aktifkan satu profil di area konten jendela utama: buat set tab
/// dan webview tab aktifnya bila belum ada (profil tidur bangun
/// hanya memuat ulang tab aktifnya; tab lain tetap tidur sampai
/// dipilih, termasuk tab utama bila tab aktifnya ekstra),
/// sembunyikan semua tab profil lain tanpa menghancurkannya
/// (yang belum tidur tidak reload). Set tab profil ini tampil apa
/// adanya seperti ditinggalkan. Kunci siklus hidup dipegang
/// selama pembuatan webview supaya pemeriksa hemat RAM tidak
/// menutup webview yang baru saja ditampilkan (lihat
/// `WebviewLifecycle`).
fn activate_profile(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
) -> Result<(), String> {
    let lifecycle_state = app.state::<WebviewLifecycle>();
    let _lifecycle = lifecycle_state
        .0
        .lock()
        .expect("kunci siklus hidup webview");
    let window = app
        .get_window(MAIN_LABEL)
        .ok_or_else(|| err_code("main_window_missing"))?;
    let now = now_ms();
    // Profil yang ditinggalkan dicap sekarang: ambang tidur
    // profil + tab aktifnya dihitung dari saat terakhir
    // benar-benar dilihat, bukan dari saat pertama dibuka.
    if let Some(previous_id) = active_id(app).filter(|id| id != &profile.id) {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        if let Some(previous) = tabs.get_mut(&previous_id) {
            previous.last_active_ms = now;
            let previous_active_tab = previous.active_tab_id;
            if let Some(tab) = previous.tab_mut(previous_active_tab) {
                tab.last_seen_ms = now;
            }
        }
    }
    let (active_tab_id, main_sleeping) = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let profile_tabs = tabs
            .entry(profile.id.clone())
            .or_insert_with(ProfileTabs::new);
        profile_tabs.last_active_ms = now;
        let active_tab_id = profile_tabs.active_tab_id;
        if let Some(tab) = profile_tabs.tab_mut(active_tab_id) {
            tab.last_seen_ms = now;
        }
        let main_sleeping = profile_tabs
            .tab(MAIN_TAB_ID)
            .map(|tab| tab.sleeping)
            .unwrap_or(false);
        (active_tab_id, main_sleeping)
    };
    // Tab utama dibuat bila belum ada — kecuali tab utama
    // sedang tidur dan tab aktifnya ekstra: bangun profil hanya
    // memuat ulang tab aktif, tab utama tetap tidur sampai
    // dipilih (hemat RAM-nya tidak dibatalkan diam-diam).
    if !main_sleeping || active_tab_id == MAIN_TAB_ID {
        if let Err(e) = ensure_tab_webview(app, store, &profile.id, MAIN_TAB_ID) {
            recover_after_open_failure(app, store, &profile.id);
            return Err(e);
        }
    }
    // Tab aktif ekstra yang webview-nya belum ada (tab tidur
    // yang bangun, atau pembuatan ulang proxy gagal di tengah)
    // dibuat lagi dengan URL tersimpan + sesi/proxy/zoom sama;
    // gagal = tab itu ditutup jujur dan tab berikutnya yang
    // tampil (dibangunkan di akhir bila ikut tidur), profil
    // tetap terbuka.
    if active_tab_id != MAIN_TAB_ID
        && app
            .get_webview(&tab_label(&profile.id, active_tab_id))
            .is_none()
    {
        if let Err(e) = ensure_tab_webview(app, store, &profile.id, active_tab_id) {
            fail_extra_tab(app, &profile.id, active_tab_id, &e);
        }
    }
    // Profil ini sekarang aktif: tidak lagi ditandai tidur
    // (tab non-aktifnya boleh tetap tidur satu per satu).
    {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        if let Some(profile_tabs) = tabs.get_mut(&profile.id) {
            profile_tabs.sleeping = false;
            profile_tabs.last_active_ms = now;
        }
    }

    // Mengaktifkan profil selalu keluar dari halaman Katalog Skill
    // (klik profil, deep link, profil baru, fallback hapus, install)
    // dan dari mode mail: webview mail disembunyikan (tetap hidup,
    // sesi utuh) sebelum tab profil tampil. Event skill dikirim
    // dulu supaya frontend tidak sempat menampilkan promo mail.
    set_skill_mode_state(app, false);
    turn_off_mail(app);
    *app.state::<ActiveProfile>()
        .0
        .lock()
        .expect("kunci profil aktif") = Some(profile.id.clone());
    apply_tab_visibility(app, &profile.id, !overlay_mode(app));
    // Semua tab profil lain ikut disembunyikan, tidak bocor tampil.
    for other in store.snapshot() {
        if other.id != profile.id {
            apply_tab_visibility(app, &other.id, false);
        }
    }
    emit_tabs_state(app);
    // Cap terakhir dipakai untuk sort Terakhir dipakai. Best-effort:
    // gagal tulis tidak boleh menggagalkan pindah profil/sesi.
    {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        if let Some(stored) = profiles.iter_mut().find(|p| p.id == profile.id) {
            stored.last_used_at_ms = now;
            let _ = store.save(&profiles);
        }
    }
    let _ = window.set_title(&format!("{} — Rustiverse", profile.name));
    // Fokus jendela hanya bila belum fokus (deep link dari luar);
    // switch biasa tidak perlu fokus ganda setelah fokus webview.
    if !window.is_focused().unwrap_or(false) {
        focus_main(app);
    }
    notify_profiles_changed(app);
    // Tab aktif hasil penutupan tab gagal di atas bisa tab tidur
    // tanpa webview: bangunkan di thread terpisah.
    wake_active_tab_if_missing(app, &profile.id);
    Ok(())
}

fn focus_main(app: &AppHandle) {
    if let Some(window) = app.get_window(MAIN_LABEL) {
        let _ = window.show();
        let _ = window.set_focus();
    }
}

fn notify_profiles_changed(app: &AppHandle) {
    let _ = app.emit("profiles-changed", ());
}

/// Parse deep link secara ketat. Hanya menerima
/// `rustiverse://open?profile=<nama>` dengan tepat satu parameter
/// profile dan nama yang lolos validasi core. URL arbitrer, host lain,
/// dan parameter tambahan ditolak — deep link hanya boleh membuka
/// profil yang sudah ada, tidak pernah membuka alamat bebas.
fn parse_deep_link(url: &tauri::Url) -> Option<String> {
    if url.scheme() != "rustiverse" {
        return None;
    }
    if url.host_str() != Some("open") {
        return None;
    }
    if !matches!(url.path(), "" | "/") {
        return None;
    }
    let mut profile_name: Option<String> = None;
    for (key, value) in url.query_pairs() {
        if key != "profile" || profile_name.is_some() {
            return None;
        }
        profile_name = Some(value.into_owned());
    }
    rustiverse_core::normalize_profile_name(&profile_name?).ok()
}

fn handle_deep_links(app: &AppHandle, urls: Vec<tauri::Url>) {
    for url in urls {
        let Some(name) = parse_deep_link(&url) else {
            continue;
        };
        let app = app.clone();
        // Membuat webview dari event handler bisa deadlock di Windows,
        // jadi kerjakan di thread terpisah.
        std::thread::spawn(move || {
            let store = app.state::<ProfileStore>();
            let found = store
                .snapshot()
                .into_iter()
                .find(|p| p.name.eq_ignore_ascii_case(&name));
            match found {
                Some(profile) => {
                    let _ = activate_profile(&app, &store, &profile);
                }
                None => focus_main(&app),
            }
            notify_profiles_changed(&app);
        });
    }
}

/// Satu putaran pemeriksa hemat RAM: segarkan cap waktu profil
/// dan tab aktif (yang sedang dilihat tidak pernah menua), lalu
/// tidurkan tab ekstra / profil tidak aktif yang melewati
/// ambang mode terpilih. Menidurkan = tutup webview-nya saja;
/// state tab (URL + flag) dan sesi login di disk tetap, bangun
/// memuat ulang URL dengan sesi/proxy/zoom yang sama.
/// Keputusan murni di `tab_should_sleep`/`profile_should_sleep`
/// (tab aktif profil aktif, tab utama profil aktif, tab
/// otorisasi belum selesai, dan unduhan berjalan terlindungi).
/// Kunci siklus hidup dipegang per profil selama penutupan
/// supaya klik profil/tab pengguna tidak balapan dengan
/// penutupan (lihat `WebviewLifecycle`); kunci tab tidak pernah
/// dipegang sambil menutup webview. Dipanggil thread pemeriksa
/// berkala dan sesudah pengaturan diganti; tidak memblokir UI.
fn sleep_sweep(app: &AppHandle) {
    let settings = app.state::<MemoryStore>().snapshot();
    let now = now_ms();
    let active = active_id(app);
    // Cap waktu yang belum diketahui (0) dimulai sekarang, dan
    // profil/tab yang sedang dilihat disegarkan, supaya ambang
    // selalu dihitung dari terakhir benar-benar dilihat.
    let profile_ids: Vec<String> = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        for (profile_id, profile_tabs) in tabs.iter_mut() {
            if profile_tabs.last_active_ms == 0 {
                profile_tabs.last_active_ms = now;
            }
            let is_active_profile = active.as_deref() == Some(profile_id.as_str());
            if is_active_profile {
                profile_tabs.last_active_ms = now;
            }
            let active_tab_id = profile_tabs.active_tab_id;
            for tab in &mut profile_tabs.tabs {
                if tab.last_seen_ms == 0 || (is_active_profile && tab.id == active_tab_id) {
                    tab.last_seen_ms = now;
                }
            }
        }
        tabs.keys().cloned().collect()
    };
    // Target memori WebView2 (Windows): yang tidak aktif Low,
    // tab yang dilihat Normal — berlaku juga mode Tanpa tidur,
    // karena ini bukan menidurkan halaman.
    refresh_memory_levels(app);
    if !settings.enabled() {
        return;
    }
    let mut changed = false;
    for profile_id in profile_ids {
        let lifecycle_state = app.state::<WebviewLifecycle>();
        let _lifecycle = lifecycle_state
            .0
            .lock()
            .expect("kunci siklus hidup webview");
        // Keputusan di bawah kunci tab, penutupan di luarnya.
        let (sleep_profile, tab_ids) = {
            let downloads = active_download_tabs(app);
            let profile_has_download = downloads.iter().any(|(id, _)| id == &profile_id);
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            let Some(profile_tabs) = tabs.get(&profile_id) else {
                continue;
            };
            let profile_is_active = active_id(app).as_deref() == Some(profile_id.as_str());
            if profile_should_sleep(
                &settings,
                now,
                profile_tabs,
                profile_is_active,
                profile_has_download,
            ) {
                (
                    true,
                    profile_tabs
                        .tabs
                        .iter()
                        .filter(|tab| !tab.sleeping)
                        .map(|tab| tab.id)
                        .collect::<Vec<_>>(),
                )
            } else {
                (
                    false,
                    profile_tabs
                        .tabs
                        .iter()
                        .filter(|tab| {
                            tab_should_sleep(
                                &settings,
                                now,
                                tab,
                                tab.id == profile_tabs.active_tab_id,
                                profile_is_active,
                                downloads.contains(&(profile_id.clone(), tab.id)),
                            )
                        })
                        .map(|tab| tab.id)
                        .collect::<Vec<_>>(),
                )
            }
        };
        if tab_ids.is_empty() {
            continue;
        }
        // Tutup webview-nya; unduhan yang baru mulai dicek ulang
        // per tab tepat sebelum penutupan.
        let mut closed: Vec<u64> = Vec::new();
        for tab_id in &tab_ids {
            if active_download_tabs(app).contains(&(profile_id.clone(), *tab_id)) {
                continue;
            }
            if let Some(webview) = app.get_webview(&tab_label(&profile_id, *tab_id)) {
                let _ = webview.close();
            }
            closed.push(*tab_id);
        }
        if closed.is_empty() {
            continue;
        }
        // Tandai tidur hanya yang masih layak: profil/tab bisa
        // keburu diaktifkan pengguna di antara keputusan dan
        // penandaan (kunci siklus hidup membuat aktivasi profil
        // menunggu, tapi aktivasi tab dalam profil aktif tidak
        // mengambil kunci itu).
        let downloads = active_download_tabs(app);
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        let Some(profile_tabs) = tabs.get_mut(&profile_id) else {
            continue;
        };
        let profile_is_active = active_id(app).as_deref() == Some(profile_id.as_str());
        if sleep_profile
            && !profile_is_active
            && closed.len() == tab_ids.len()
            && !downloads.iter().any(|(id, _)| id == &profile_id)
            && !profile_tabs
                .tabs
                .iter()
                .any(|tab| tab.creating || tab_auth_protected(tab))
        {
            profile_tabs.sleeping = true;
            for tab in &mut profile_tabs.tabs {
                tab.sleeping = true;
                tab.loaded = false;
            }
            changed = true;
        } else {
            for tab_id in closed {
                let is_active_tab = profile_tabs.active_tab_id == tab_id;
                if let Some(tab) = profile_tabs.tab_mut(tab_id) {
                    if tab_should_sleep(
                        &settings,
                        now,
                        tab,
                        is_active_tab,
                        profile_is_active,
                        downloads.contains(&(profile_id.clone(), tab_id)),
                    ) {
                        tab.sleeping = true;
                        tab.loaded = false;
                        changed = true;
                    }
                }
            }
        }
    }
    if changed {
        emit_tabs_state(app);
        notify_profiles_changed(app);
    }
}

/// State supporter saat ini untuk sidebar/modal frontend.
#[tauri::command]
fn get_supporter(
    store: State<'_, ProfileStore>,
    supporter: State<'_, SupporterStore>,
) -> SupporterView {
    supporter.view(store.snapshot().len())
}

/// Tebus kode supporter: verifikasi offline di core (Ed25519),
/// simpan tier + serial ke supporter.json, kembalikan state baru.
/// Kode tidak sah (format/versi/tier/signature) -> err:supporter_invalid.
/// Menebus kode tier lebih rendah dari yang sudah aktif tidak
/// menurunkan tier (kode lama tidak sengaja tertebus ulang tidak
/// boleh menghilangkan unlimited); state aktif dikembalikan apa adanya.
#[tauri::command]
fn redeem_supporter_code(
    store: State<'_, ProfileStore>,
    supporter: State<'_, SupporterStore>,
    code: String,
) -> Result<SupporterView, String> {
    let info = rustiverse_core::verify_supporter_code_info(&code)
        .ok_or_else(|| err_code("supporter_invalid"))?;
    if info.tier > supporter.tier() {
        let record = SupporterRecord {
            tier: info.tier,
            serial: info.serial_hex(),
        };
        supporter.save(&record)?;
        *supporter.record.lock().expect("kunci supporter") = record;
    }
    Ok(supporter.view(store.snapshot().len()))
}

#[tauri::command]
fn list_profiles(app: AppHandle, store: State<'_, ProfileStore>) -> Vec<ProfileView> {
    let active = active_id(&app);
    store
        .snapshot()
        .iter()
        .map(|p| profile_view(&app, p, active.as_deref()))
        .collect()
}

#[tauri::command]
fn add_profile(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    supporter: State<'_, SupporterStore>,
    name: String,
) -> Result<ProfileView, String> {
    let name = rustiverse_core::normalize_profile_name(&name).map_err(profile_name_error)?;
    // Batas akun tier supporter dicek sebelum profil dibuat.
    // Grandfather: profil lama di atas batas tidak disentuh sama
    // sekali, hanya penambahan baru yang ditahan di sini.
    let tier = supporter.tier();
    let mut profiles = store.profiles.lock().expect("kunci profil");
    if !rustiverse_core::can_add_profile(profiles.len(), tier) {
        return Err(err_code("account_limit"));
    }
    if rustiverse_core::is_duplicate_name(profiles.iter().map(|p| p.name.as_str()), &name) {
        return Err(err_code_detail("profile_exists", &name));
    }
    normalize_profile_order(&mut profiles);
    let next_order = profiles.iter().map(|p| p.sort_order).max().unwrap_or(-1) + 1;
    let profile = Profile {
        id: rustiverse_core::make_profile_id(now_ms(), random_u64()),
        name,
        created_at_ms: now_ms(),
        proxy_url: String::new(),
        proxy_label: String::new(),
        proxy_country: String::new(),
        zoom: default_zoom(),
        role: String::new(),
        task_note: String::new(),
        sort_order: next_order,
        pinned: false,
        last_used_at_ms: 0,
    };
    profiles.push(profile.clone());
    store.save(&profiles)?;
    drop(profiles);
    notify_profiles_changed(&app);
    Ok(profile_view(&app, &profile, active_id(&app).as_deref()))
}

/// Ganti nama (label) profil. Hanya field `name` di profiles.json yang
/// berubah: id profil tetap, jadi profile_identifier (Windows/macOS),
/// data_directory (Linux), webview yang hidup, dan sesi loginnya tidak
/// berubah sama sekali. Validasi sama seperti add_profile, kecuali nama
/// yang sama dengan profil ini sendiri bukan duplikat.
// Parameter command Tauri memang datar dari frontend (id/nama/peran/
// catatan/pin/order opsional untuk edit + impor); struct argumen akan
// mengubah kontrak IPC tanpa manfaat.
#[allow(clippy::too_many_arguments)]
#[tauri::command]
fn rename_profile(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    name: String,
    role: Option<String>,
    task_note: Option<String>,
    pinned: Option<bool>,
    sort_order: Option<i64>,
) -> Result<ProfileView, String> {
    let name = rustiverse_core::normalize_profile_name(&name).map_err(profile_name_error)?;
    let renamed = {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        if rustiverse_core::is_duplicate_name(
            profiles
                .iter()
                .filter(|p| p.id != id)
                .map(|p| p.name.as_str()),
            &name,
        ) {
            return Err(err_code_detail("profile_exists", &name));
        }
        let Some(profile) = profiles.iter_mut().find(|p| p.id == id) else {
            return Err(err_code("profile_not_found"));
        };
        profile.name = name;
        if let Some(role) = &role {
            profile.role = sanitize_profile_text(role, ROLE_MAX_CHARS);
        }
        if let Some(task_note) = &task_note {
            profile.task_note = sanitize_profile_text(task_note, TASK_NOTE_MAX_CHARS);
        }
        if let Some(pinned) = pinned {
            profile.pinned = pinned;
        }
        if let Some(sort_order) = sort_order {
            // Dipakai impor lintas platform: profil baru ditaruh
            // setelah profil existing, relatif terhadap sesama impor.
            profile.sort_order = sort_order.clamp(0, 100_000);
        }
        let renamed = profile.clone();
        store.save(&profiles)?;
        renamed
    };
    // Judul jendela mengikuti nama baru bila profil ini yang aktif dan
    // sedang tidak di halaman Katalog Skill.
    if active_id(&app).as_deref() == Some(renamed.id.as_str()) && !skill_mode(&app) {
        if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title(&format!("{} — Rustiverse", renamed.name));
        }
    }
    notify_profiles_changed(&app);
    Ok(profile_view(&app, &renamed, active_id(&app).as_deref()))
}

#[tauri::command]
fn set_profile_pinned(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    pinned: bool,
) -> Result<ProfileView, String> {
    let updated = {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        normalize_profile_order(&mut profiles);
        let Some(profile) = profiles.iter_mut().find(|p| p.id == id) else {
            return Err(err_code("profile_not_found"));
        };
        profile.pinned = pinned;
        let updated = profile.clone();
        store.save(&profiles)?;
        updated
    };
    notify_profiles_changed(&app);
    Ok(profile_view(&app, &updated, active_id(&app).as_deref()))
}

/// Simpan urutan manual hasil drag. Frontend mengirim seluruh id
/// dalam urutan tampil manual (pinned dulu); drag UI hanya boleh
/// memindah di dalam grup pinned/unpinned yang sama. Validasi set
/// persis sama supaya drag basi tidak menghilangkan profil.
#[tauri::command]
fn reorder_profiles(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    ids: Vec<String>,
) -> Result<(), String> {
    {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        if ids.len() != profiles.len() {
            return Err(err_code("profile_order_invalid"));
        }
        let mut seen = std::collections::HashSet::new();
        if ids.iter().any(|id| !seen.insert(id.as_str()))
            || profiles.iter().any(|p| !seen.contains(p.id.as_str()))
        {
            return Err(err_code("profile_order_invalid"));
        }
        for (index, id) in ids.iter().enumerate() {
            if let Some(profile) = profiles.iter_mut().find(|p| &p.id == id) {
                profile.sort_order = index as i64;
            }
        }
        store.save(&profiles)?;
    }
    notify_profiles_changed(&app);
    Ok(())
}

#[tauri::command]
async fn open_profile(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
) -> Result<(), String> {
    let profile = store
        .snapshot()
        .into_iter()
        .find(|p| p.id == id)
        .ok_or_else(|| err_code("profile_not_found"))?;
    activate_profile(&app, &store, &profile)
}

/// Buat ulang semua webview tab satu profil setelah proxynya
/// berubah: webview lama sudah ditutup pemanggil, di sini dibuat
/// lagi satu per satu dengan profile_identifier/data_directory
/// yang sama persis (sesi cookie tetap), proxy baru, dan URL
/// terakhir tiap tab — set tab, urutan, tab aktif, token jendela
/// palsu, dan flag armed/from_main dipertahankan, jadi tab lain
/// profil ini tidak rusak sebisa mungkin (halaman memang termuat
/// ulang; di Windows sesi profil ber-proxy bisa berbeda, lihat
/// catatan modal rute). Di thread terpisah dengan jeda singkat
/// supaya teardown native webview lama (WebView2/WKWebView/
/// WebKitGTK) selesai sebelum label yang sama dipakai lagi. Profil
/// lain tidak disentuh; visibilitas mengikuti keadaan saat thread
/// jalan, jadi pindah profil di tengah jeda tetap aman. Profil
/// yang keburu dihapus tidak dibuatkan webview lagi. Tab ekstra
/// yang gagal dibuat ulang ditutup jujur; tab utama yang gagal
/// memulihkan UI seperti kegagalan buka profil biasa.
fn recreate_profile_tabs(app: &AppHandle, profile_id: &str) {
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_millis(200));
        let store = app.state::<ProfileStore>();
        if !store.snapshot().iter().any(|p| p.id == profile_id) {
            return;
        }
        // Tab tidur tidak dibangunkan pembuatan ulang proxy:
        // ia bangun nanti dengan proxy baru saat dipilih.
        let tab_ids: Vec<u64> = {
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            tabs.get(&profile_id)
                .map(|tabs| {
                    tabs.tabs
                        .iter()
                        .filter(|tab| !tab.sleeping)
                        .map(|tab| tab.id)
                        .collect()
                })
                .unwrap_or_else(|| vec![MAIN_TAB_ID])
        };
        for tab_id in tab_ids {
            // Tab bisa keburu ditidurkan pemeriksa hemat RAM
            // selama jeda: jangan bangunkan lagi di sini.
            let sleeping = {
                let tabs_state = app.state::<Tabs>();
                let tabs = tabs_state.0.lock().expect("kunci tab");
                tabs.get(&profile_id)
                    .and_then(|tabs| tabs.tab(tab_id))
                    .map(|tab| tab.sleeping)
                    .unwrap_or(true)
            };
            if sleeping {
                continue;
            }
            if let Err(e) = ensure_tab_webview(&app, &store, &profile_id, tab_id) {
                if tab_id == MAIN_TAB_ID {
                    recover_after_open_failure(&app, &store, &profile_id);
                    emit_profile_open_failed(&app, &profile_id, &e);
                } else {
                    fail_extra_tab(&app, &profile_id, tab_id, &e);
                }
            }
        }
        apply_tab_visibility(&app, &profile_id, false);
        emit_tabs_state(&app);
        notify_profiles_changed(&app);
    });
}

/// Simpan rute proxy satu profil dari modal rute frontend.
/// `proxy_url` dari frontend bisa berupa:
/// kosong (hapus proxy / No VPN), bentuk tersamar yang sama persis
/// dengan yang dikirim `proxy_display` (proxy lama dipertahankan,
/// password tidak perlu diketik ulang), atau URL proxy baru utuh
/// yang divalidasi ketat. Bentuk tersamar yang diubah sebagian
/// ditolak (`proxy_masked`) supaya password tidak pernah tertimpa
/// titik-titik. Bila proxy berubah dan set tab profil ini hidup,
/// semua webview tabnya ditutup dan dibuat ulang dengan sesi yang
/// sama dan URL terakhir tiap tab; profil lain tidak disentuh.
#[tauri::command]
async fn update_profile_route(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    proxy_url: String,
    proxy_label: String,
    proxy_country: String,
) -> Result<ProfileView, String> {
    let proxy_label = validate_short_field(&proxy_label, 40)?;
    let proxy_country = validate_short_field(&proxy_country, 56)?;

    let (updated, proxy_changed) = {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        let Some(pos) = profiles.iter().position(|p| p.id == id) else {
            return Err(err_code("profile_not_found"));
        };
        let current = &profiles[pos];
        let proxy_input = proxy_url.trim();
        let new_proxy_url = if proxy_input.is_empty() {
            String::new()
        } else if !current.proxy_url.is_empty() && proxy_input == proxy_display(&current.proxy_url)
        {
            current.proxy_url.clone()
        } else if proxy_input.contains('•') {
            return Err(err_code("proxy_masked"));
        } else {
            proxy_url_string(&validate_proxy_url(proxy_input)?)
        };
        let proxy_changed = current.proxy_url != new_proxy_url;

        // Mutasi salinan dulu, simpan, baru ganti state di memori:
        // gagal tulis tidak meninggalkan state setengah berubah.
        let mut next = profiles.clone();
        let profile = &mut next[pos];
        profile.proxy_url = new_proxy_url;
        profile.proxy_label = proxy_label;
        profile.proxy_country = proxy_country;
        let updated = profile.clone();
        store.save(&next)?;
        *profiles = next;
        (updated, proxy_changed)
    };

    if proxy_changed {
        // Semua webview tab lama masih memakai proxy lama: tutup
        // webview-nya saja (state tab dipertahankan), lalu buat
        // ulang dengan proxy baru. Tab ditandai loaded supaya
        // unduhan pertama setelah pembuatan ulang tidak menutup
        // tab yang sebenarnya sudah pernah termuat.
        let tab_ids: Vec<u64> = {
            let tabs_state = app.state::<Tabs>();
            let mut tabs = tabs_state.0.lock().expect("kunci tab");
            match tabs.get_mut(&updated.id) {
                Some(profile_tabs) => {
                    for tab in &mut profile_tabs.tabs {
                        // Tab tidur tetap tidur (bangun nanti
                        // dengan proxy baru); loaded hanya untuk
                        // tab hidup yang dibuat ulang sekarang.
                        if !tab.sleeping {
                            tab.loaded = true;
                        }
                        tab.generation += 1;
                        tab.initial_url = tab.url.clone();
                    }
                    profile_tabs.tabs.iter().map(|tab| tab.id).collect()
                }
                None => Vec::new(),
            }
        };
        let mut had_webview = false;
        for tab_id in tab_ids {
            if let Some(webview) = app.get_webview(&tab_label(&updated.id, tab_id)) {
                let _ = webview.close();
                had_webview = true;
            }
        }
        if had_webview {
            recreate_profile_tabs(&app, &updated.id);
        }
    }
    notify_profiles_changed(&app);
    Ok(profile_view(&app, &updated, active_id(&app).as_deref()))
}

/// URL yang boleh dibuka sebagai tab baru profil dari modal rute:
/// hanya halaman cek IP ipapi.co (tes IP, menampilkan IP + negara
/// tanpa API key). Allowlist persis host+path https tanpa
/// kredensial/query/fragment, jadi command ini tidak bisa dipakai
/// membuka alamat bebas di sesi profil.
fn validate_profile_popup_url(text: &str) -> Result<tauri::Url, String> {
    let url: tauri::Url = text.parse().map_err(|_| err_code("popup_url_rejected"))?;
    let allowed = url.scheme() == "https"
        && url.username().is_empty()
        && url.password().is_none()
        && matches!(url.port(), None | Some(443))
        && url.query().is_none()
        && url.fragment().is_none()
        && match url.host_str() {
            Some("ipapi.co") => matches!(url.path(), "/json" | "/json/"),
            _ => false,
        };
    if allowed {
        Ok(url)
    } else {
        Err(err_code("popup_url_rejected"))
    }
}

/// Buka URL allowlist (tes IP) sebagai tab ekstra baru profil
/// ini: profilnya diaktifkan dulu supaya tab terlihat, tab memakai
/// sesi + proxy profil yang sama, halaman Muse di belakang utuh.
#[tauri::command]
async fn open_profile_popup_url(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    url: String,
) -> Result<(), String> {
    let url = validate_profile_popup_url(&url)?;
    let profile = store
        .snapshot()
        .into_iter()
        .find(|p| p.id == id)
        .ok_or_else(|| err_code("profile_not_found"))?;
    activate_profile(&app, &store, &profile)?;
    open_extra_tab(&app, &profile.id, url, false, Some(MAIN_TAB_ID), None);
    Ok(())
}

/// Navigasi tab aktif profil aktif dari toolbar konten: kembali,
/// maju, muat ulang, atau pulang ke muse.ai. Beranda di tab
/// utama menavigasikan tab itu ke muse.ai; beranda di tab ekstra
/// menavigasikan tab ekstra itu sendiri ke muse.ai (bukan
/// menutupnya) dan melepas flag otorisasinya, jadi tab itu
/// berperilaku seperti tab muse.ai kedua sesudahnya.
#[tauri::command]
fn webview_nav(app: AppHandle, action: String) -> Result<(), String> {
    // Mode mail: back/forward/reload toolbar menggerakkan webview
    // mail (tombol muse.ai disembunyikan frontend; "home" di sini
    // tetap aman = kembali ke beranda webmail).
    if mail_mode(&app) {
        let Some(webview) = app.get_webview(MAIL_LABEL) else {
            return Ok(());
        };
        return match action.as_str() {
            "back" => webview.eval("history.back()"),
            "forward" => webview.eval("history.forward()"),
            "reload" => webview.eval("location.reload()"),
            "home" => webview.navigate(MAIL_URL.parse().expect("URL Rustiverse Mail valid")),
            _ => return Err(err_code("nav_unknown")),
        }
        .map_err(|e| err_code_detail("nav_failed", e));
    }
    // Di halaman Katalog Skill toolbar navigasi tidak berlaku; jangan
    // menggerakkan webview tab yang sedang disembunyikan.
    if skill_mode(&app) {
        return Ok(());
    }
    let Some(id) = active_id(&app) else {
        return Ok(());
    };
    let active_tab_id = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.get(&id)
            .map(|tabs| tabs.active_tab_id)
            .unwrap_or(MAIN_TAB_ID)
    };
    let Some(webview) = app.get_webview(&tab_label(&id, active_tab_id)) else {
        return Ok(());
    };
    match action.as_str() {
        "back" => webview.eval("history.back()"),
        "forward" => webview.eval("history.forward()"),
        "reload" => webview.eval("location.reload()"),
        "home" => {
            if active_tab_id != MAIN_TAB_ID {
                let tabs_state = app.state::<Tabs>();
                let mut tabs = tabs_state.0.lock().expect("kunci tab");
                if let Some(tab) = tabs
                    .get_mut(&id)
                    .and_then(|tabs| tabs.tab_mut(active_tab_id))
                {
                    tab.armed = false;
                    tab.from_main = false;
                    tab.initial_url = HOME_URL.to_string();
                    tab.loaded = false;
                }
            }
            webview.navigate(HOME_URL.parse().expect("URL muse.ai valid"))
        }
        _ => return Err(err_code("nav_unknown")),
    }
    .map_err(|e| err_code_detail("nav_failed", e))
}

/// State tab profil aktif untuk muat awal frontend (sesudahnya
/// event `tabs-changed` yang menyinkronkan).
#[tauri::command]
fn get_tabs(app: AppHandle) -> Option<TabsView> {
    active_id(&app).map(|id| {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get(&id) {
            Some(tabs) => tabs_view(&id, tabs),
            None => tabs_view(&id, &ProfileTabs::new()),
        }
    })
}

/// Tab baru (tombol + / Ctrl+T): tab muse.ai kedua milik profil
/// aktif, sesi/proxy/zoom sama. Dari halaman Skill/Komunitas tab
/// baru sekaligus kembali ke profil. Cap 8 tab ditangani
/// `open_extra_tab` (tab non-aktif tertua ditutup).
#[tauri::command]
async fn new_tab(app: AppHandle, store: State<'_, ProfileStore>) -> Result<(), String> {
    let Some(id) = active_id(&app) else {
        return Ok(());
    };
    let profile = store
        .snapshot()
        .into_iter()
        .find(|p| p.id == id)
        .ok_or_else(|| err_code("profile_not_found"))?;
    // Pastikan profil benar-benar terbuka (keluar mode skill,
    // webview tab utama ada) sebelum tab ekstra dibuat.
    activate_profile(&app, &store, &profile)?;
    let opener = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.get(&id).map(|tabs| tabs.active_tab_id)
    };
    open_extra_tab(
        &app,
        &id,
        HOME_URL.parse().expect("URL muse.ai valid"),
        false,
        opener,
        None,
    );
    Ok(())
}

/// Aktifkan satu tab profil aktif (klik bar tab / Ctrl+Tab /
/// Ctrl+1..9 dari shell). Dari halaman Skill/Komunitas klik tab
/// kembali ke profil itu. Webview tab yang belum ada dibuat;
/// tab lain dipertahankan hidup tanpa reload.
#[tauri::command]
async fn activate_tab(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    tab_id: u64,
) -> Result<(), String> {
    let Some(id) = active_id(&app) else {
        return Ok(());
    };
    let profile = store
        .snapshot()
        .into_iter()
        .find(|p| p.id == id)
        .ok_or_else(|| err_code("profile_not_found"))?;
    let known = {
        let tabs_state = app.state::<Tabs>();
        let mut tabs = tabs_state.0.lock().expect("kunci tab");
        match tabs.get_mut(&id) {
            Some(profile_tabs) => profile_tabs.activate(tab_id, now_ms()),
            None => tab_id == MAIN_TAB_ID,
        }
    };
    if !known {
        return Ok(());
    }
    // Keluar mode skill + pastikan webview tab utama/aktif ada.
    activate_profile(&app, &store, &profile)?;
    if app.get_webview(&tab_label(&id, tab_id)).is_none() {
        if let Err(e) = ensure_tab_webview(&app, &store, &id, tab_id) {
            if tab_id == MAIN_TAB_ID {
                return Err(e);
            }
            fail_extra_tab(&app, &id, tab_id, &e);
            return Ok(());
        }
    }
    apply_tab_visibility(&app, &id, !overlay_mode(&app));
    emit_tabs_state(&app);
    Ok(())
}

/// Tutup satu tab ekstra profil aktif (tombol ✕ / Ctrl+W dari
/// shell). Tab utama ditolak diam-diam oleh `close_tab_internal`.
#[tauri::command]
fn close_tab(app: AppHandle, tab_id: u64) {
    if let Some(id) = active_id(&app) {
        let opener = {
            let tabs_state = app.state::<Tabs>();
            let tabs = tabs_state.0.lock().expect("kunci tab");
            tabs.get(&id)
                .and_then(|tabs| tabs.tab(tab_id))
                .and_then(|tab| tab.opener_tab_id)
        };
        close_tab_internal(&app, &id, tab_id, opener, true);
    }
}

/// Tampilkan/sembunyikan halaman Katalog Skill frontend lokal di area
/// konten. Masuk mode skill menyembunyikan semua webview tab semua
/// profil tanpa menghancurkannya (keep-alive, sesi dan halaman
/// utuh; bar tab tetap tampil sebagai jalan kembali); keluar mode
/// skill menampilkan lagi tab aktif profil aktif persis seperti
/// ditinggalkan. Profil aktif tidak pernah berubah di sini.
#[tauri::command]
fn set_skill_mode(app: AppHandle, store: State<'_, ProfileStore>, visible: bool) {
    // Halaman lokal lain (Skill/Komunitas/Tim/promo Mail) dan keluar
    // ke profil sama-sama menggantikan webview mail: matikan mode
    // mail dulu supaya webview-nya tidak menutupi halaman berikutnya.
    // Frontend sudah menutupnya sebelum invoke ini; ini penjaga
    // supaya urutan invoke yang lain pun tidak meninggalkan mail tampil.
    turn_off_mail(&app);
    if visible {
        set_skill_mode_state(&app, true);
        for profile in store.snapshot() {
            apply_tab_visibility(&app, &profile.id, false);
        }
        // Tab Muse kini diparkir visible di luar jendela, bukan
        // di-hide: fokus native harus balik ke shell supaya
        // ketikan masuk ke katalog/modal, bukan halaman terparkir.
        if let Some(shell) = app.get_webview(MAIN_LABEL) {
            let _ = shell.set_focus();
        }
        emit_tabs_state(&app);
        if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title(skill_window_title(&app));
        }
    } else {
        set_skill_mode_state(&app, false);
        if let Some(id) = active_id(&app) {
            apply_tab_visibility(&app, &id, !overlay_mode(&app));
            emit_tabs_state(&app);
            if let Some(profile) = store.snapshot().into_iter().find(|p| p.id == id) {
                if let Some(window) = app.get_window(MAIN_LABEL) {
                    let _ = window.set_title(&format!("{} — Rustiverse", profile.name));
                }
            }
        } else if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title("Rustiverse");
        }
    }
    notify_profiles_changed(&app);
}

/// Tampilkan/sembunyikan modal frontend lokal di atas area konten.
/// Modal (mis. konfirmasi hapus profil) dirender frontend lokal,
/// sedangkan webview tab aktif adalah webview anak yang menutupi
/// area konten — tanpa ini modal tertutup webview. Masuk overlay
/// menyembunyikan semua webview tab (tetap hidup, tanpa reload);
/// keluar overlay menampilkan lagi tab aktif persis seperti
/// ditinggalkan, kecuali sedang di halaman Katalog Skill. Profil
/// aktif tidak berubah. Fokus tidak dicuri dari modal/sidebar.
#[tauri::command]
fn set_overlay_mode(app: AppHandle, store: State<'_, ProfileStore>, visible: bool) {
    *app.state::<OverlayMode>()
        .0
        .lock()
        .expect("kunci mode overlay") = visible;
    if visible {
        for profile in store.snapshot() {
            apply_tab_visibility(&app, &profile.id, false);
        }
        // Webview mail juga anak di area konten: sembunyikan selama
        // modal/panel melayang tampil, mode mail-nya tidak berubah.
        apply_mail_visibility(&app, false);
        if let Some(shell) = app.get_webview(MAIN_LABEL) {
            let _ = shell.set_focus();
        }
        emit_tabs_state(&app);
    } else if mail_mode(&app) {
        // Modal tutup saat mode mail: tampilkan lagi webview mail
        // persis seperti ditinggalkan, bukan tab profil.
        apply_mail_visibility(&app, false);
    } else if !skill_mode(&app) {
        if let Some(id) = active_id(&app) {
            apply_tab_visibility(&app, &id, false);
            emit_tabs_state(&app);
        }
    }
}

/// Tampilkan/sembunyikan webview Rustiverse Mail di area konten.
/// Masuk mode mail: halaman lokal dianggap aktif (mode skill true,
/// webview profil diparkir tanpa reload) dan webview mail dibuat
/// bila belum ada — sesi sendiri, direct tanpa proxy profil, tidak
/// memakai sesi Muse mana pun. Keluar mode mail hanya
/// menyembunyikan webview mail (tetap hidup); yang tampil sesudahnya
/// ditentukan pemanggil (promo Mail tetap mode skill, profil lewat
/// `activate_profile`, halaman lokal lain lewat `set_skill_mode`).
/// Async supaya pembuatan webview tidak deadlock di Windows, pola
/// yang sama dengan `open_profile`.
#[tauri::command]
async fn set_mail_mode(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    visible: bool,
) -> Result<(), String> {
    if visible {
        set_skill_mode_state(&app, true);
        set_mail_mode_state(&app, true);
        for profile in store.snapshot() {
            apply_tab_visibility(&app, &profile.id, false);
        }
        if let Err(e) = ensure_mail_webview(&app, &store) {
            // Gagal membuat webview mail: kembali ke promo Mail
            // (mode skill tetap, profil tetap diparkir), error
            // ditampilkan frontend di kartu promo.
            set_mail_mode_state(&app, false);
            if let Some(shell) = app.get_webview(MAIN_LABEL) {
                let _ = shell.set_focus();
            }
            return Err(e);
        }
        apply_mail_visibility(&app, true);
        if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title("Rustiverse Mail — Rustiverse");
        }
    } else {
        turn_off_mail(&app);
        if skill_mode(&app) {
            // Balik ke halaman promo Mail: fokus ke shell supaya
            // ketikan tidak masuk webview mail yang tersembunyi.
            if let Some(shell) = app.get_webview(MAIN_LABEL) {
                let _ = shell.set_focus();
            }
            if let Some(window) = app.get_window(MAIN_LABEL) {
                let _ = window.set_title("Rustiverse Mail — Rustiverse");
            }
        }
    }
    notify_profiles_changed(&app);
    Ok(())
}

/// Validasi URL tautan sumber katalog sebelum dibuka di browser sistem:
/// hanya https, ada host, tanpa kredensial tertanam. Mengembalikan URL
/// ternormalisasi dari parser supaya yang dibuka persis yang divalidasi.
fn validate_external_url(text: &str) -> Result<tauri::Url, String> {
    let url: tauri::Url = text.parse().map_err(|_| err_code("external_invalid"))?;
    if url.scheme() != "https" || url.host_str().is_none() {
        return Err(err_code("external_https"));
    }
    if !url.username().is_empty() || url.password().is_some() {
        return Err(err_code("external_credentials"));
    }
    Ok(url)
}

/// Buka tautan sumber skill di browser bawaan sistem. Tanpa plugin
/// tambahan: URL tervalidasi https diteruskan sebagai satu argumen argv
/// ke pembuka bawaan OS, tidak pernah lewat shell.
#[tauri::command]
fn open_external_url(url: String) -> Result<(), String> {
    let url = validate_external_url(&url)?;
    let target = url.as_str();
    #[cfg(target_os = "macos")]
    let mut command = {
        let mut c = std::process::Command::new("open");
        c.arg(target);
        c
    };
    #[cfg(target_os = "linux")]
    let mut command = {
        let mut c = std::process::Command::new("xdg-open");
        c.arg(target);
        c
    };
    #[cfg(windows)]
    let mut command = {
        // rundll32 menerima URL sebagai argumen tunggal; `cmd /C start`
        // dihindari karena parsing cmd bisa memecah URL berisi `&`.
        let mut c = std::process::Command::new("rundll32");
        c.arg("url.dll,FileProtocolHandler").arg(target);
        c
    };
    command
        .spawn()
        .map(|_| ())
        .map_err(|e| err_code_detail("browser_open_failed", e))
}

/// Jeda antar percobaan menghapus data sesi profil yang masih
/// terkunci engine webview (Windows WebView2 melepas file profil
/// sesaat setelah webview terakhir ditutup; percobaan pertama kena
/// "Access is denied (os error 5)"). Total tunggu maks ~3,5 detik,
/// di luar thread UI.
const SESSION_DELETE_DELAYS_MS: [u64; 5] = [150, 300, 600, 1000, 1500];

fn session_delete_retryable_io(error: &std::io::Error) -> bool {
    // 5 = ERROR_ACCESS_DENIED, 32 = ERROR_SHARING_VIOLATION (Windows).
    error.kind() == std::io::ErrorKind::PermissionDenied
        || matches!(error.raw_os_error(), Some(5) | Some(32))
}

#[cfg(any(windows, target_os = "macos", test))]
fn session_delete_retryable_message(message: &str) -> bool {
    message.contains("os error 5")
        || message.contains("os error 32")
        || message.contains("Access is denied")
}

/// Jalankan `attempt` sampai sukses, error tidak bisa di-retry, atau
/// jeda habis. `sleep` dipisah supaya logikanya bisa dites tanpa
/// benar-benar menunggu.
fn retry_session_delete<E>(
    delays_ms: &[u64],
    mut attempt: impl FnMut() -> Result<(), E>,
    retryable: impl Fn(&E) -> bool,
    mut sleep: impl FnMut(u64),
) -> Result<(), E> {
    let mut delays = delays_ms.iter();
    loop {
        match attempt() {
            Ok(()) => return Ok(()),
            Err(error) => match delays.next() {
                Some(delay) if retryable(&error) => sleep(*delay),
                _ => return Err(error),
            },
        }
    }
}

/// Hapus folder sesi/environment profil dengan retry terbatas di
/// thread blocking, supaya UI tidak membeku selama menunggu kunci
/// file lepas. Folder yang sudah tidak ada = sukses.
async fn remove_dir_all_with_retry(dir: PathBuf) -> std::io::Result<()> {
    tauri::async_runtime::spawn_blocking(move || {
        retry_session_delete(
            &SESSION_DELETE_DELAYS_MS,
            || {
                if dir.exists() {
                    fs::remove_dir_all(&dir)
                } else {
                    Ok(())
                }
            },
            session_delete_retryable_io,
            |ms| std::thread::sleep(std::time::Duration::from_millis(ms)),
        )
    })
    .await
    .unwrap_or_else(|e| {
        Err(std::io::Error::other(format!(
            "session delete task failed: {e}"
        )))
    })
}

/// Tunggu sebentar tanpa memblokir executor async (untuk retry
/// `remove_profile` Windows/macOS).
#[cfg(any(windows, target_os = "macos"))]
async fn sleep_ms(ms: u64) {
    let _ = tauri::async_runtime::spawn_blocking(move || {
        std::thread::sleep(std::time::Duration::from_millis(ms))
    })
    .await;
}

#[tauri::command]
async fn delete_profile(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
) -> Result<(), String> {
    let profile = {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        let Some(pos) = profiles.iter().position(|p| p.id == id) else {
            return Err(err_code("profile_not_found"));
        };
        let profile = profiles.remove(pos);
        store.save(&profiles)?;
        profile
    };

    // Tutup semua tab + webview profil ini sebelum menghapus data
    // sesi. Set tab profil lain tidak disentuh.
    let was_active = active_id(&app).as_deref() == Some(profile.id.as_str());
    close_all_tabs_for(&app, &profile.id);
    if was_active {
        *app.state::<ActiveProfile>()
            .0
            .lock()
            .expect("kunci profil aktif") = None;
        if !skill_mode(&app) {
            if let Some(window) = app.get_window(MAIN_LABEL) {
                let _ = window.set_title("Rustiverse");
            }
        }
    }
    emit_tabs_state(&app);

    // Hapus data sesi profil ini. Semua webview tab sudah
    // ditutup di atas; engine (terutama WebView2 Windows) kadang baru
    // melepas kunci file sesaat sesudahnya, jadi penghapusan di-retry
    // terbatas dengan jeda di luar thread UI. Bila tetap terkunci,
    // kegagalan dilaporkan jujur (toast error di frontend), bukan
    // disembunyikan. Profil lain tidak disentuh.
    #[cfg(any(windows, target_os = "macos"))]
    let session_result = {
        let mut delays = SESSION_DELETE_DELAYS_MS.iter();
        loop {
            match app.remove_profile(profile_identifier(&profile.id)).await {
                Ok(()) => break Ok(()),
                Err(e) => {
                    let message = e.to_string();
                    match delays.next() {
                        Some(delay) if session_delete_retryable_message(&message) => {
                            sleep_ms(*delay).await;
                        }
                        _ => break Err(err_code_detail("session_delete_failed", message)),
                    }
                }
            }
        }
    };
    // Folder environment proxy Windows profil ini ikut dibersihkan
    // dengan retry yang sama; kegagalannya sekarang dilaporkan,
    // bukan ditelan diam-diam.
    #[cfg(windows)]
    let session_result = match session_result {
        Ok(()) => {
            let dir = store.app_data.join("profiles").join(&profile.id);
            remove_dir_all_with_retry(dir)
                .await
                .map_err(|e| err_code_detail("session_delete_failed", e))
        }
        Err(e) => Err(e),
    };
    #[cfg(target_os = "linux")]
    let session_result = {
        let dir = store.app_data.join("profiles").join(&profile.id);
        let shown = dir.display().to_string();
        // Detail = pesan OS + baris baru + path folder, supaya
        // frontend bisa menyisipkan keduanya ke template bahasa.
        remove_dir_all_with_retry(dir)
            .await
            .map_err(|e| err_code_detail("session_folder_delete_failed", format!("{e}\n{shown}")))
    };

    // Profil aktif terhapus: tampilkan profil lain yang tersisa, atau
    // empty state bila tidak ada lagi. Di halaman Katalog Skill jangan
    // melompat keluar katalog: cukup jadikan fallback profil aktif
    // (webview-nya dibuat/ditampilkan saat pengguna kembali ke profil).
    if was_active {
        if let Some(fallback) = store.snapshot().into_iter().next() {
            if skill_mode(&app) {
                *app.state::<ActiveProfile>()
                    .0
                    .lock()
                    .expect("kunci profil aktif") = Some(fallback.id.clone());
                if let Some(window) = app.get_window(MAIN_LABEL) {
                    let _ = window.set_title(skill_window_title(&app));
                }
            } else {
                let _ = activate_profile(&app, &store, &fallback);
            }
        }
    }

    notify_profiles_changed(&app);
    session_result
}

/// Hasil ekspor profil untuk frontend: nama file yang tersimpan di
/// folder Downloads, jumlah profil, dan berapa proxy yang
/// kredensialnya diredaksi (supaya UI bisa memberi tahu jujur).
#[derive(Debug, Clone, Serialize)]
struct ExportResult {
    file_name: String,
    profile_count: usize,
    redacted_count: usize,
}

/// Bangun dokumen ekspor schema 1 aditif yang sama persis dengan
/// Android: field order/pinned/sort_mode opsional untuk versi lama,
/// file lama tanpa field itu tetap bisa diimpor versi ini. Sesi,
/// cookie, password, kredensial proxy, dan kode supporter tidak
/// pernah masuk dokumen.
fn build_export_document(
    profiles: &[Profile],
    theme: &str,
    language: &str,
    sort_mode: &str,
    exported_at: &str,
) -> (serde_json::Value, usize) {
    let mut redacted_count = 0_usize;
    let exported: Vec<serde_json::Value> = profiles
        .iter()
        .enumerate()
        .map(|(index, profile)| {
            let (proxy_url, redacted) = proxy_export(&profile.proxy_url);
            if redacted {
                redacted_count += 1;
            }
            serde_json::json!({
                "name": profile.name,
                "role": sanitize_profile_text(&profile.role, ROLE_MAX_CHARS),
                "task_note": sanitize_profile_text(
                    &profile.task_note, TASK_NOTE_MAX_CHARS),
                "label": profile.proxy_label,
                "country": profile.proxy_country,
                "proxy_url": proxy_url,
                "sort_order": index,
                "pinned": profile.pinned,
            })
        })
        .collect();
    (
        serde_json::json!({
            "app": "rustiverse",
            "schema_version": 1,
            "exported_at": exported_at,
            "settings": {
                "theme": theme,
                "language": language,
                "sort_mode": sort_mode,
            },
            "profiles": exported,
        }),
        redacted_count,
    )
}

/// Validasi pengaturan ekspor dari frontend (allowlist; nilai asing
/// jatuh ke default, bukan ikut tertulis apa adanya) + cap waktu
/// ekspor yang wajar. Dipakai ekspor polos dan terenkripsi.
fn validate_export_settings(
    theme: String,
    language: String,
    sort_mode: Option<String>,
    exported_at: &str,
) -> Result<(String, String, String, String), String> {
    let theme = if matches!(
        theme.as_str(),
        "pine" | "warm-paper" | "midnight-violet" | "mono-ink"
    ) {
        theme
    } else {
        "pine".to_string()
    };
    let language = if language == "id" { "id" } else { "en" }.to_string();
    let sort_mode = match sort_mode.as_deref() {
        Some(mode @ ("manual" | "name" | "role" | "status" | "recent")) => mode.to_string(),
        _ => "manual".to_string(),
    };
    let exported_at = exported_at.trim();
    if exported_at.is_empty()
        || exported_at.chars().count() > 64
        || exported_at.chars().any(|c| c.is_control())
    {
        return Err(err_code("export_invalid"));
    }
    Ok((theme, language, sort_mode, exported_at.to_string()))
}

/// Ekspor profil + pengaturan ke file JSON di folder Downloads:
/// `{app, schema_version, exported_at, settings:{theme, language},
/// profiles:[{name, label, country, proxy_url}]}`. Proxy diekspor
/// TANPA kredensial (`proxy_export`); sesi login, password, dan
/// kode/serial supporter tidak pernah ikut. Ditulis Rust (bukan
/// unduhan blob frontend) karena handler unduhan hanya terpasang di
/// webview tab profil, bukan webview utama — file di Downloads
/// adalah jalur yang pasti tersimpan di semua OS. Nama file unik,
/// tidak menimpa ekspor lama.
#[tauri::command]
fn export_profiles(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    theme: String,
    language: String,
    sort_mode: Option<String>,
    exported_at: String,
) -> Result<ExportResult, String> {
    let (theme, language, sort_mode, exported_at) =
        validate_export_settings(theme, language, sort_mode, &exported_at)?;
    // snapshot() sudah urutan manual tampil (pinned dulu); nomor
    // ulang sort_order 0..n supaya file portabel dan stabil.
    let profiles = store.snapshot();
    let (document, redacted_count) =
        build_export_document(&profiles, &theme, &language, &sort_mode, &exported_at);
    let text =
        serde_json::to_string_pretty(&document).map_err(|e| err_code_detail("export_write", e))?;
    let dir = app
        .path()
        .download_dir()
        .map_err(|e| err_code_detail("export_write", e))?;
    fs::create_dir_all(&dir).map_err(|e| err_code_detail("export_write", e))?;
    let stamp: String = exported_at
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .take(15)
        .collect();
    let base = if stamp.is_empty() {
        "rustiverse-profiles.json".to_string()
    } else {
        format!("rustiverse-profiles-{stamp}.json")
    };
    let file_name = unique_download_name(&base, |name| dir.join(name).exists());
    fs::write(dir.join(&file_name), text).map_err(|e| err_code_detail("export_write", e))?;
    Ok(ExportResult {
        file_name,
        profile_count: profiles.len(),
        redacted_count,
    })
}

/// Hasil ekspor terenkripsi untuk frontend. `sessions_included`
/// berarti pengguna meminta sesi ikut; kebenaran per profil ada di
/// `profiles_with_sessions`/`profiles_without_sessions` (profil yang
/// cookie-nya gagal dibaca atau memang kosong dihitung without,
/// tidak pernah diklaim ikut).
#[derive(Debug, Clone, Serialize)]
struct EncryptedExportResult {
    file_name: String,
    profile_count: usize,
    sessions_included: bool,
    profiles_with_sessions: usize,
    profiles_without_sessions: usize,
    redacted_count: usize,
}

/// Pengaturan dari dokumen impor untuk frontend terapkan
/// (tema/bahasa/sort hidup di frontend; Rust tidak menyimpannya).
/// None = tidak ada/tidak valid di file, jangan disentuh.
#[derive(Debug, Clone, Serialize)]
struct ImportSettingsView {
    theme: Option<String>,
    language: Option<String>,
    sort_mode: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
struct ImportPreviewProfile {
    name: String,
    role: String,
    pinned: bool,
    sort_order: i64,
    has_session: bool,
    cookie_count: usize,
}

/// Pratinjau impor terenkripsi: cukup untuk dialog konfirmasi,
/// tanpa cookie/proxy/passphrase. Plaintext hasil dekripsi hanya
/// hidup di state Rust (`PendingEncryptedImport`) sampai
/// `apply_encrypted_import` dengan token ini.
#[derive(Debug, Clone, Serialize)]
struct EncryptedImportPreview {
    token: String,
    profiles: Vec<ImportPreviewProfile>,
    settings: ImportSettingsView,
    sessions_included: bool,
    invalid_count: usize,
}

/// Ringkasan `apply_encrypted_import`. `sessions_restored`/
/// `sessions_failed` hanya menghitung profil yang benar-benar
/// ditambahkan dan membawa cookie; profil yang dilewati batas tier
/// tidak dicoba dipasang sesinya.
#[derive(Debug, Clone, Serialize)]
struct EncryptedImportSummary {
    added: usize,
    renamed: usize,
    renamed_names: Vec<String>,
    skipped_limit: usize,
    skipped_invalid: usize,
    failed: usize,
    sessions_restored: usize,
    sessions_failed: usize,
    proxy_redacted: usize,
    proxy_dropped: usize,
    settings: ImportSettingsView,
}

/// Dokumen impor terdekripsi yang menunggu konfirmasi pengguna.
/// Satu slot saja: pratinjau baru menggantikan yang lama. Token
/// acak 32 byte sekali pakai, kedaluwarsa 10 menit; plaintext tidak
/// pernah dikirim ke frontend dan tidak ditulis ke disk.
struct PendingEncryptedImport(Mutex<Option<PendingImport>>);

struct PendingImport {
    token: String,
    document: ImportDocument,
    created_ms: u64,
}

const PENDING_IMPORT_TTL_MS: u64 = 10 * 60 * 1000;

fn now_unix() -> i64 {
    (now_ms() / 1000) as i64
}

fn session_cookie_from_native(
    cookie: &tauri::webview::cookie::Cookie<'static>,
    query_host: &str,
) -> SessionCookie {
    use tauri::webview::cookie::SameSite;
    SessionCookie {
        name: cookie.name().to_string(),
        value: cookie.value().to_string(),
        // Platform yang tidak melaporkan domain (host-only) disintesis
        // dari host URL query; filter domain tetap menyaring hasilnya.
        domain: cookie.domain().unwrap_or(query_host).to_string(),
        path: cookie.path().unwrap_or("/").to_string(),
        expires_unix: cookie
            .expires_datetime()
            .map(|expires| expires.unix_timestamp()),
        secure: cookie.secure().unwrap_or(false),
        http_only: cookie.http_only().unwrap_or(false),
        same_site: cookie.same_site().map(|same_site| {
            match same_site {
                SameSite::Strict => "strict",
                SameSite::Lax => "lax",
                SameSite::None => "none",
            }
            .to_string()
        }),
    }
}

fn native_cookie_from_session(cookie: &SessionCookie) -> tauri::webview::cookie::Cookie<'static> {
    use tauri::webview::cookie::{Cookie, SameSite};
    // SameSite=None tanpa Secure ditolak browser; kedua domain sesi
    // memang https-only, jadi Secure dipaksa untuk kombinasi itu.
    let secure = cookie.secure || cookie.same_site.as_deref() == Some("none");
    let mut builder = Cookie::build((cookie.name.clone(), cookie.value.clone()))
        .domain(cookie.domain.clone())
        .path(cookie.path.clone())
        .secure(secure)
        .http_only(cookie.http_only);
    if let Some(same_site) = match cookie.same_site.as_deref() {
        Some("strict") => Some(SameSite::Strict),
        Some("lax") => Some(SameSite::Lax),
        Some("none") => Some(SameSite::None),
        _ => None,
    } {
        builder = builder.same_site(same_site);
    }
    if let Some(expires_unix) = cookie.expires_unix {
        if let Ok(expires) =
            tauri::webview::cookie::time::OffsetDateTime::from_unix_timestamp(expires_unix)
        {
            builder = builder.expires(expires);
        }
    }
    builder.build()
}

/// Jalankan operasi cookie pada store profil yang benar: webview
/// tab utama profil bila sudah hidup, selain itu webview sementara
/// about:blank dengan profile_identifier (Windows/macOS) /
/// data_directory (Linux, Windows ber-proxy) yang sama persis
/// seperti webview tab profil, diparkir di luar jendela dan ditutup
/// setelahnya. Tanpa proxy: about:blank tidak ada jaringan dan
/// store cookie-nya sama; proxy tersimpan yang tidak valid pun
/// tidak menghalangi baca/pasang cookie. Pemanggil wajib di thread
/// terpisah dari UI (cookie Windows deadlock di command sinkron).
fn with_profile_cookie_webview<T>(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
    operation: impl FnOnce(&tauri::Webview) -> Result<T, String>,
) -> Result<T, String> {
    if let Some(webview) = app.get_webview(&main_tab_label(&profile.id)) {
        return operation(&webview);
    }
    let window = app
        .get_window(MAIN_LABEL)
        .ok_or_else(|| err_code("main_window_missing"))?;
    let label = format!("cookie-io-{}-{:x}", profile.id, random_u64());
    let mut builder = WebviewBuilder::new(
        &label,
        WebviewUrl::External("about:blank".parse().expect("about:blank valid")),
    );
    #[cfg(any(windows, target_os = "macos"))]
    {
        builder = builder.profile_identifier(profile_identifier(&profile.id));
    }
    builder = with_profile_data_dir(builder, store, profile)?;
    let webview = window
        .add_child(
            builder,
            LogicalPosition::new(-200.0, 0.0),
            LogicalSize::new(1.0, 1.0),
        )
        .map_err(|e| err_code_detail("cookie_webview_failed", e))?;
    let _ = webview.hide();
    let result = operation(&webview);
    let _ = webview.close();
    result
}

/// Baca cookie sesi satu profil (hanya muse.ai + auth.meta.com,
/// tersaring `sanitize_session_cookies`). Error dikembalikan apa
/// adanya sebagai status per profil; pemanggil menghitungnya
/// "tanpa sesi", bukan menggagalkan seluruh ekspor.
fn read_profile_session_cookies(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
) -> Result<Vec<SessionCookie>, String> {
    let cookies = with_profile_cookie_webview(app, store, profile, |webview| {
        let mut collected = Vec::new();
        for (url, host) in [
            ("https://muse.ai/", "muse.ai"),
            ("https://auth.meta.com/", "auth.meta.com"),
        ] {
            let url: tauri::Url = url.parse().expect("URL sesi valid");
            let found = webview
                .cookies_for_url(url)
                .map_err(|e| err_code_detail("cookie_read_failed", e))?;
            collected.extend(
                found
                    .iter()
                    .map(|cookie| session_cookie_from_native(cookie, host)),
            );
        }
        Ok(collected)
    })?;
    Ok(sanitize_session_cookies(cookies, now_unix()))
}

/// Pasang cookie sesi ke profil tujuan, best-effort per cookie:
/// semua dicoba walau satu gagal. Ok hanya bila semuanya terpasang;
/// kegagalan sebagian/seluruhnya Err supaya ringkasan jujur
/// menghitung profil ini sessions_failed.
fn install_profile_session_cookies(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
    cookies: &[SessionCookie],
) -> Result<(), String> {
    let cookies = sanitize_session_cookies(cookies.to_vec(), now_unix());
    if cookies.is_empty() {
        return Err(err_code("cookie_install_failed"));
    }
    with_profile_cookie_webview(app, store, profile, |webview| {
        let mut failures = 0_usize;
        for cookie in &cookies {
            if webview
                .set_cookie(native_cookie_from_session(cookie))
                .is_err()
            {
                failures += 1;
            }
        }
        if failures == 0 {
            Ok(())
        } else {
            Err(err_code_detail("cookie_install_failed", failures))
        }
    })
}

/// Ekspor terenkripsi .rvsx ke Downloads: dokumen schema 1 yang
/// sama seperti `export_profiles`, selalu terenkripsi passphrase
/// (min 12 karakter), cookie sesi hanya bila `include_sessions`.
/// Profil yang cookie-nya gagal dibaca tetap diekspor tanpa sesi
/// dan dihitung jujur. Seluruh pekerjaan (cookie + PBKDF2) di
/// thread blocking terpisah: command async supaya cookie Windows
/// tidak deadlock dan UI tidak membeku.
#[tauri::command]
async fn export_profiles_encrypted(
    app: AppHandle,
    theme: String,
    language: String,
    sort_mode: Option<String>,
    exported_at: String,
    include_sessions: bool,
    passphrase: String,
) -> Result<EncryptedExportResult, String> {
    validate_passphrase(&passphrase)?;
    let (theme, language, sort_mode, exported_at) =
        validate_export_settings(theme, language, sort_mode, &exported_at)?;
    tauri::async_runtime::spawn_blocking(move || {
        let store = app.state::<ProfileStore>();
        let profiles = store.snapshot();
        let (mut document, redacted_count) =
            build_export_document(&profiles, &theme, &language, &sort_mode, &exported_at);
        let mut profiles_with_sessions = 0_usize;
        if include_sessions {
            if let Some(entries) = document
                .get_mut("profiles")
                .and_then(serde_json::Value::as_array_mut)
            {
                for (profile, entry) in profiles.iter().zip(entries.iter_mut()) {
                    match read_profile_session_cookies(&app, &store, profile) {
                        Ok(cookies) if !cookies.is_empty() => {
                            if let Some(object) = entry.as_object_mut() {
                                object.insert(
                                    "session_cookies".to_string(),
                                    serde_json::to_value(&cookies)
                                        .unwrap_or(serde_json::Value::Null),
                                );
                                profiles_with_sessions += 1;
                            }
                        }
                        // Kosong atau gagal baca: profil diekspor
                        // tanpa sesi, dihitung without di bawah.
                        _ => {}
                    }
                }
            }
        }
        if let Some(root) = document.as_object_mut() {
            root.insert(
                "sessions_included".to_string(),
                serde_json::Value::Bool(include_sessions),
            );
        }
        let envelope = encrypt_export_document(&document, &passphrase)?;
        let dir = app
            .path()
            .download_dir()
            .map_err(|e| err_code_detail("export_write", e))?;
        fs::create_dir_all(&dir).map_err(|e| err_code_detail("export_write", e))?;
        let stamp: String = exported_at
            .chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .take(15)
            .collect();
        let base = if stamp.is_empty() {
            "rustiverse-profiles.rvsx".to_string()
        } else {
            format!("rustiverse-profiles-{stamp}.rvsx")
        };
        let file_name = unique_download_name(&base, |name| dir.join(name).exists());
        fs::write(dir.join(&file_name), envelope)
            .map_err(|e| err_code_detail("export_write", e))?;
        Ok(EncryptedExportResult {
            file_name,
            profile_count: profiles.len(),
            sessions_included: include_sessions,
            profiles_with_sessions,
            profiles_without_sessions: profiles.len() - profiles_with_sessions,
            redacted_count,
        })
    })
    .await
    .map_err(|_| err_code("export_write"))?
}

/// Dekripsi file .rvsx dan kembalikan pratinjau konfirmasi.
/// Plaintext hanya disimpan di state Rust di balik token acak
/// sekali pakai; frontend tidak pernah menerima cookie/proxy/
/// passphrase balik. Passphrase salah = `err:encrypted_export_auth_failed`.
#[tauri::command]
async fn decrypt_import_preview(
    app: AppHandle,
    file_text: String,
    passphrase: String,
) -> Result<EncryptedImportPreview, String> {
    validate_passphrase(&passphrase)?;
    if file_text.chars().count() > encrypted_export::MAX_ENVELOPE_CHARS {
        return Err(err_code("encrypted_export_too_large"));
    }
    tauri::async_runtime::spawn_blocking(move || {
        let document_value = decrypt_export_envelope(&file_text, &passphrase)?;
        let document = parse_import_document(&document_value, now_unix())?;
        let mut token_bytes = [0_u8; 32];
        getrandom::fill(&mut token_bytes).map_err(|_| err_code("encrypted_export_random"))?;
        let token: String = token_bytes.iter().map(|b| format!("{b:02x}")).collect();
        let preview = EncryptedImportPreview {
            token: token.clone(),
            profiles: document
                .profiles
                .iter()
                .map(|profile| ImportPreviewProfile {
                    name: profile.name.clone(),
                    role: profile.role.clone(),
                    pinned: profile.pinned,
                    sort_order: profile.sort_order,
                    has_session: !profile.session_cookies.is_empty(),
                    cookie_count: profile.session_cookies.len(),
                })
                .collect(),
            settings: ImportSettingsView {
                theme: document.theme.clone(),
                language: document.language.clone(),
                sort_mode: document.sort_mode.clone(),
            },
            sessions_included: document.sessions_included,
            invalid_count: document.invalid_count,
        };
        *app.state::<PendingEncryptedImport>()
            .0
            .lock()
            .expect("kunci impor tertunda") = Some(PendingImport {
            token,
            document,
            created_ms: now_ms(),
        });
        Ok(preview)
    })
    .await
    .map_err(|_| err_code("import_invalid"))?
}

/// Terapkan impor terenkripsi yang sudah dipratinjau: buat profil
/// baru menghormati batas tier supporter (profil berlebih dilewati
/// dan dihitung), nama bentrok diganti (2)/(3), urutan/pin/peran/
/// catatan/label+proxy tanpa kredensial dipertahankan, cookie sesi
/// dipasang per profil best-effort. Token sekali pakai: terhapus
/// setelah apply maupun gagal (termasuk token salah/kedaluwarsa).
/// Pengaturan dikembalikan untuk frontend terapkan.
#[tauri::command]
async fn apply_encrypted_import(
    app: AppHandle,
    token: String,
) -> Result<EncryptedImportSummary, String> {
    // Ambil pending lebih dulu: apa pun hasil validasi di bawah,
    // token tidak bisa dipakai dua kali.
    let pending = app
        .state::<PendingEncryptedImport>()
        .0
        .lock()
        .expect("kunci impor tertunda")
        .take();
    let Some(pending) = pending else {
        return Err(err_code("import_token_invalid"));
    };
    if pending.token != token {
        return Err(err_code("import_token_invalid"));
    }
    if now_ms().saturating_sub(pending.created_ms) > PENDING_IMPORT_TTL_MS {
        return Err(err_code("import_token_expired"));
    }
    tauri::async_runtime::spawn_blocking(move || {
        let store = app.state::<ProfileStore>();
        let supporter = app.state::<SupporterStore>();
        let document = pending.document;
        let mut summary = EncryptedImportSummary {
            added: 0,
            renamed: 0,
            renamed_names: Vec::new(),
            skipped_limit: 0,
            skipped_invalid: document.invalid_count,
            failed: 0,
            sessions_restored: 0,
            sessions_failed: 0,
            proxy_redacted: 0,
            proxy_dropped: 0,
            settings: ImportSettingsView {
                theme: document.theme.clone(),
                language: document.language.clone(),
                sort_mode: document.sort_mode.clone(),
            },
        };
        // Buat semua profil dalam satu kunci + satu simpan, supaya
        // batas tier dan nama bentrok konsisten terhadap sesama
        // impor. Cookie dipasang sesudahnya di luar kunci.
        let created: Vec<(Profile, Vec<SessionCookie>)> = {
            let mut profiles = store.profiles.lock().expect("kunci profil");
            normalize_profile_order(&mut profiles);
            let limit = rustiverse_core::account_limit(supporter.tier());
            let mut taken: HashSet<String> = profiles
                .iter()
                .map(|profile| duplicate_name_key(&profile.name))
                .collect();
            let mut next_order = profiles.iter().map(|p| p.sort_order).max().unwrap_or(-1) + 1;
            let mut next = profiles.clone();
            let mut created = Vec::new();
            for entry in &document.profiles {
                if limit.is_some_and(|limit| next.len() >= limit) {
                    summary.skipped_limit += 1;
                    continue;
                }
                let Some(final_name) = unique_import_name(&entry.name, &taken) else {
                    summary.failed += 1;
                    continue;
                };
                taken.insert(duplicate_name_key(&final_name));
                if final_name != entry.name {
                    summary.renamed += 1;
                    summary.renamed_names.push(final_name.clone());
                }
                if entry.proxy_redacted {
                    summary.proxy_redacted += 1;
                }
                if entry.proxy_dropped {
                    summary.proxy_dropped += 1;
                }
                let profile = Profile {
                    id: rustiverse_core::make_profile_id(now_ms(), random_u64()),
                    name: final_name,
                    created_at_ms: now_ms(),
                    proxy_url: entry.proxy_url.clone(),
                    proxy_label: entry.label.clone(),
                    proxy_country: entry.country.clone(),
                    zoom: default_zoom(),
                    role: entry.role.clone(),
                    task_note: entry.task_note.clone(),
                    // Menempel setelah profil existing; urutan
                    // relatif + pin dari file dipertahankan karena
                    // dokumen sudah urut pinned-lalu-sort_order.
                    sort_order: next_order,
                    pinned: entry.pinned,
                    last_used_at_ms: 0,
                };
                next_order += 1;
                next.push(profile.clone());
                created.push((profile, entry.session_cookies.clone()));
            }
            if !created.is_empty() {
                store.save(&next)?;
                *profiles = next;
            }
            created
        };
        summary.added = created.len();
        for (profile, cookies) in &created {
            if cookies.is_empty() {
                continue;
            }
            match install_profile_session_cookies(&app, &store, profile, cookies) {
                Ok(()) => summary.sessions_restored += 1,
                Err(_) => summary.sessions_failed += 1,
            }
        }
        if summary.added > 0 {
            notify_profiles_changed(&app);
        }
        Ok(summary)
    })
    .await
    .map_err(|_| err_code("import_invalid"))?
}

/// Simpan zoom satu profil (persisten di profiles.json) dan terapkan
/// langsung ke semua webview tab profil bila hidup. Nilai di luar
/// 0.5..=2.0 / tidak finite ditolak sebagai 100% oleh
/// `sanitize_zoom`; yang dikembalikan nilai yang benar-benar dipakai.
#[tauri::command]
fn set_profile_zoom(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    zoom: f64,
) -> Result<f64, String> {
    let zoom = sanitize_zoom(zoom);
    {
        let mut profiles = store.profiles.lock().expect("kunci profil");
        let Some(pos) = profiles.iter().position(|p| p.id == id) else {
            return Err(err_code("profile_not_found"));
        };
        // Mutasi salinan dulu, simpan, baru ganti state di memori
        // (pola update_profile_route).
        let mut next = profiles.clone();
        next[pos].zoom = zoom;
        store.save(&next)?;
        *profiles = next;
    }
    let tab_ids: Vec<u64> = {
        let tabs_state = app.state::<Tabs>();
        let tabs = tabs_state.0.lock().expect("kunci tab");
        tabs.get(&id)
            .map(|tabs| tabs.tabs.iter().map(|tab| tab.id).collect())
            .unwrap_or_else(|| vec![MAIN_TAB_ID])
    };
    for tab_id in tab_ids {
        if let Some(webview) = app.get_webview(&tab_label(&id, tab_id)) {
            let _ = webview.set_zoom(zoom);
        }
    }
    Ok(zoom)
}

/// Pengaturan hemat RAM saat ini untuk sidebar frontend.
#[tauri::command]
fn get_memory_settings(store: State<'_, MemoryStore>) -> MemorySettings {
    store.snapshot()
}

/// Simpan pengaturan hemat RAM dari sidebar (mode
/// Hemat/Seimbang/Tanpa tidur + preset menit tab/profil).
/// Nilai disanitasi di Rust (`MemorySettings::sanitized`),
/// persisten di memory-settings.json, dan pemeriksa langsung
/// dijalankan di thread terpisah supaya ambang yang baru
/// diperkecil segera berlaku tanpa menunggu putaran berkala.
/// Mengembalikan pengaturan yang benar-benar dipakai.
#[tauri::command]
fn set_memory_settings(
    app: AppHandle,
    store: State<'_, MemoryStore>,
    mode: String,
    tab_minutes: u64,
    profile_minutes: u64,
) -> Result<MemorySettings, String> {
    let settings = MemorySettings {
        mode,
        tab_minutes,
        profile_minutes,
    }
    .sanitized();
    store.save(&settings)?;
    *store.settings.lock().expect("kunci pengaturan hemat RAM") = settings.clone();
    let handle = app.clone();
    std::thread::spawn(move || sleep_sweep(&handle));
    Ok(settings)
}

/// Simpan bahasa UI dari frontend (persistensi localStorage di sana)
/// untuk judul jendela halaman katalog. Nilai selain "id" dianggap
/// English (default). Tidak menyentuh webview profil sama sekali.
#[tauri::command]
fn set_language(app: AppHandle, lang: String) {
    let lang = if lang == "id" { "id" } else { "en" };
    *app.state::<UiLang>().0.lock().expect("kunci bahasa UI") = lang.to_string();
    if skill_mode(&app) {
        if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title(skill_window_title(&app));
        }
    }
}

pub fn run() {
    let mut builder = tauri::Builder::default();

    // Single-instance harus plugin pertama: deep link di Windows/Linux
    // datang sebagai proses baru, plugin ini meneruskannya ke instance
    // yang sudah jalan (fitur deep-link) alih-alih membuka aplikasi kedua.
    builder = builder.plugin(tauri_plugin_single_instance::init(|app, _argv, _cwd| {
        focus_main(app);
    }));
    builder = builder.plugin(tauri_plugin_deep_link::init());

    builder
        .setup(|app| {
            let app_data = app.path().app_data_dir()?;
            fs::create_dir_all(&app_data)?;
            app.manage(SupporterStore::load(&app_data));
            app.manage(MemoryStore::load(&app_data));
            app.manage(SuspendStore(
                Mutex::new(SuspendState::default()),
                AtomicU64::new(0),
            ));
            app.manage(WebviewLifecycle(Mutex::new(())));
            app.manage(ProfileStore::load(app_data));
            app.manage(ActiveProfile(Mutex::new(None)));
            app.manage(SkillMode(Mutex::new(false)));
            app.manage(OverlayMode(Mutex::new(false)));
            app.manage(MailMode(Mutex::new(MailState::default())));
            app.manage(Tabs(Mutex::new(HashMap::new())));
            app.manage(ActivityTracker(Mutex::new(HashMap::new())));
            app.manage(Downloads(Mutex::new(HashMap::new())));
            app.manage(UiLang(Mutex::new("en".to_string())));
            app.manage(PendingEncryptedImport(Mutex::new(None)));

            // Webview tab mengikuti ukuran jendela: sidebar, toolbar,
            // dan bar tab tetap, area konten yang berubah.
            if let Some(window) = app.get_window(MAIN_LABEL) {
                let handle = app.handle().clone();
                window.on_window_event(move |event| {
                    let resized = matches!(
                        event,
                        WindowEvent::Resized(_) | WindowEvent::ScaleFactorChanged { .. }
                    );
                    // Fokus kembali (restore dari taskbar, alt-tab):
                    // paksa jalur restore supaya webview yang beku/
                    // tersembunyi tidak tertinggal di jendela
                    // terlihat dan kartu persetujuan yang datang
                    // selagi minimize langsung tampil.
                    let focused = matches!(event, WindowEvent::Focused(true));
                    if resized || focused {
                        if resized {
                            reposition_profile_webviews(&handle);
                        }
                        // Minimize/restore datang sebagai Resized;
                        // keadaan minimize dicek dari thread
                        // terpisah (getter jendela dari handler UI
                        // bisa deadlock), lalu webview profil/tab
                        // dibekukan/dicairkan (Windows). Generasi
                        // event menjaga thread lama yang terlambat
                        // tidak menerapkan keadaan basi.
                        let generation = handle
                            .state::<SuspendStore>()
                            .1
                            .fetch_add(1, Ordering::SeqCst)
                            + 1;
                        let handle = handle.clone();
                        std::thread::spawn(move || {
                            if let Some(window) = handle.get_window(MAIN_LABEL) {
                                if let Ok(minimized) = window.is_minimized() {
                                    let latest =
                                        handle.state::<SuspendStore>().1.load(Ordering::SeqCst);
                                    if generation == latest {
                                        apply_minimized_state(&handle, minimized, focused);
                                    }
                                }
                            }
                        });
                    }
                });
            }

            // Langsung tampilkan profil pertama yang sudah ada supaya
            // aplikasi membuka ke Muse, bukan daftar kosong. Di thread
            // terpisah: membuat webview di setup bisa deadlock di Windows.
            {
                let handle = app.handle().clone();
                std::thread::spawn(move || {
                    let store = handle.state::<ProfileStore>();
                    if let Some(first) = store.snapshot().into_iter().next() {
                        let _ = activate_profile(&handle, &store, &first);
                    }
                });
            }

            // Pemeriksa hemat RAM berkala: thread terpisah yang
            // tidur 30 detik antar putaran, tidak memblokir UI.
            // Putaran pertama setelah 30 detik; profil/tab yang
            // baru dibuka cap waktunya segar, jadi tidak ada yang
            // langsung ditidurkan saat aplikasi baru mulai.
            {
                let handle = app.handle().clone();
                std::thread::spawn(move || loop {
                    std::thread::sleep(std::time::Duration::from_secs(MEMORY_SWEEP_INTERVAL_SECS));
                    sleep_sweep(&handle);
                });
            }

            // Daftarkan skema rustiverse:// untuk executable ini di
            // Windows/Linux (installer juga mendaftarkannya; ini menolong
            // build portable/dev). macOS hanya lewat bundle terpasang.
            #[cfg(any(windows, target_os = "linux"))]
            {
                let _ = app.deep_link().register_all();
            }

            let handle = app.handle().clone();
            app.deep_link().on_open_url(move |event| {
                handle_deep_links(&handle, event.urls());
            });

            // Aplikasi dibuka lewat deep link: URL awal ada di get_current.
            if let Ok(Some(urls)) = app.deep_link().get_current() {
                handle_deep_links(app.handle(), urls);
            }

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_supporter,
            redeem_supporter_code,
            list_profiles,
            add_profile,
            rename_profile,
            set_profile_pinned,
            reorder_profiles,
            open_profile,
            update_profile_route,
            open_profile_popup_url,
            delete_profile,
            webview_nav,
            get_tabs,
            new_tab,
            activate_tab,
            close_tab,
            set_skill_mode,
            set_overlay_mode,
            set_mail_mode,
            open_external_url,
            export_profiles,
            export_profiles_encrypted,
            decrypt_import_preview,
            apply_encrypted_import,
            set_profile_zoom,
            get_memory_settings,
            set_memory_settings,
            set_language
        ])
        .run(tauri::generate_context!())
        .expect("gagal menjalankan Rustiverse desktop");
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(text: &str) -> Option<String> {
        parse_deep_link(&text.parse::<tauri::Url>().unwrap())
    }

    #[test]
    fn deep_link_accepts_open_profile() {
        assert_eq!(
            parse("rustiverse://open?profile=Akun%20Utama"),
            Some("Akun Utama".to_string())
        );
        assert_eq!(
            parse("rustiverse://open/?profile=Kerja"),
            Some("Kerja".to_string())
        );
    }

    #[test]
    fn deep_link_rejects_anything_else() {
        assert_eq!(parse("https://muse.ai"), None);
        assert_eq!(parse("rustiverse://delete?profile=Kerja"), None);
        assert_eq!(parse("rustiverse://open"), None);
        assert_eq!(parse("rustiverse://open?profile="), None);
        assert_eq!(
            parse("rustiverse://open?profile=Kerja&url=https://evil.example"),
            None
        );
        assert_eq!(parse("rustiverse://open?profile=A&profile=B"), None);
        assert_eq!(parse("rustiverse://open/extra?profile=Kerja"), None);
        assert_eq!(
            parse(&format!(
                "rustiverse://open?profile={}",
                "a".repeat(rustiverse_core::MAX_PROFILE_NAME_CHARS + 1)
            )),
            None
        );
    }

    #[test]
    fn external_url_accepts_https_only() {
        assert!(validate_external_url("https://github.com/contoh/skill").is_ok());
        assert!(validate_external_url("http://github.com/contoh/skill").is_err());
        assert!(validate_external_url("javascript:alert(1)").is_err());
        assert!(validate_external_url("file:///etc/passwd").is_err());
        assert!(validate_external_url("rustiverse://open?profile=Kerja").is_err());
        assert!(validate_external_url("https://user:pass@github.com/x").is_err());
        assert!(validate_external_url("bukan url").is_err());
    }

    #[test]
    fn download_name_strips_paths_and_illegal_characters() {
        // Hanya nama file terakhir, pemisah Unix maupun Windows.
        assert_eq!(sanitize_download_name("../../etc/passwd"), "passwd");
        assert_eq!(sanitize_download_name("..\\..\\evil.exe"), "evil.exe");
        assert_eq!(
            sanitize_download_name("/abs/path/laporan.pdf"),
            "laporan.pdf"
        );
        assert_eq!(sanitize_download_name("folder/"), "folder");
        // Karakter ilegal Windows + kontrol dibuang, bukan diganti.
        assert_eq!(
            sanitize_download_name("a<b>c:d\"e|f?g*h\u{1}\u{7f}.txt"),
            "abcdefgh.txt"
        );
        assert_eq!(
            sanitize_download_name("nama file (final).pdf"),
            "nama file (final).pdf"
        );
    }

    #[test]
    fn download_name_trims_and_falls_back() {
        assert_eq!(sanitize_download_name("laporan.pdf. . "), "laporan.pdf");
        assert_eq!(sanitize_download_name("  laporan.pdf  "), "laporan.pdf");
        assert_eq!(sanitize_download_name(""), "download");
        assert_eq!(sanitize_download_name("   "), "download");
        assert_eq!(sanitize_download_name("..."), "download");
        assert_eq!(sanitize_download_name("../.."), "download");
        // Batang kosong: ekstensi dipertahankan, batang diganti.
        assert_eq!(sanitize_download_name(".txt"), "download.txt");
        // Titik/spasi sebelum ekstensi ikut dipangkas.
        assert_eq!(sanitize_download_name("laporan .pdf"), "laporan.pdf");
    }

    #[test]
    fn download_name_escapes_windows_reserved() {
        assert_eq!(sanitize_download_name("CON"), "CON_");
        assert_eq!(sanitize_download_name("nul.txt"), "nul_.txt");
        assert_eq!(sanitize_download_name("com1.log"), "com1_.log");
        assert_eq!(sanitize_download_name("LPT9"), "LPT9_");
        assert_eq!(sanitize_download_name("con.tar.gz"), "con_.tar.gz");
        assert_eq!(sanitize_download_name("aux"), "aux_");
        // Mirip tapi bukan reserved: tidak diubah.
        assert_eq!(sanitize_download_name("console.txt"), "console.txt");
        assert_eq!(sanitize_download_name("COM10.txt"), "COM10.txt");
        assert_eq!(sanitize_download_name("com0.txt"), "com0.txt");
    }

    #[test]
    fn download_name_caps_length_keeping_extension() {
        let long = format!("{}.pdf", "a".repeat(300));
        let capped = sanitize_download_name(&long);
        assert_eq!(capped.len(), MAX_DOWNLOAD_NAME_BYTES);
        assert!(capped.ends_with(".pdf"));
        // Multibyte: batas byte dihormati tanpa memotong karakter.
        let long_unicode = format!("{}.txt", "é".repeat(300));
        let capped_unicode = sanitize_download_name(&long_unicode);
        assert!(capped_unicode.len() <= MAX_DOWNLOAD_NAME_BYTES);
        assert!(capped_unicode.ends_with(".txt"));
        // Nama wajar tidak disentuh.
        assert_eq!(sanitize_download_name("laporan.pdf"), "laporan.pdf");
    }

    #[test]
    fn download_name_avoids_collisions() {
        use std::collections::HashSet;
        let taken: HashSet<&str> = ["laporan.pdf", "laporan (1).pdf", "README", "arsip.tar.gz"]
            .into_iter()
            .collect();
        let is_taken = |name: &str| taken.contains(name);
        assert_eq!(unique_download_name("baru.pdf", is_taken), "baru.pdf");
        assert_eq!(
            unique_download_name("laporan.pdf", is_taken),
            "laporan (2).pdf"
        );
        assert_eq!(unique_download_name("README", is_taken), "README (1)");
        // Suffix sebelum ekstensi terakhir saja.
        assert_eq!(
            unique_download_name("arsip.tar.gz", is_taken),
            "arsip.tar (1).gz"
        );
    }

    #[test]
    fn proxy_url_accepts_http_and_socks5_with_host_and_port() {
        for text in [
            "socks5://user:secret@proxy.example:1080",
            "http://proxy.example:8080",
            "http://user@proxy.example:3128",
            "socks5://127.0.0.1:1080",
            "socks5://[::1]:1080",
            "socks5://user:p%40ss@proxy.example:1080/",
        ] {
            assert!(validate_proxy_url(text).is_ok(), "{text}");
        }
        // Bentuk tersimpan ternormalisasi tanpa "/" ekor.
        assert_eq!(
            proxy_url_string(&validate_proxy_url("http://proxy.example:8080/").unwrap()),
            "http://proxy.example:8080"
        );
    }

    #[test]
    fn proxy_url_rejects_anything_else() {
        // Skema selain http/socks5.
        assert_eq!(
            validate_proxy_url("https://proxy.example:443").unwrap_err(),
            "err:proxy_scheme"
        );
        assert_eq!(
            validate_proxy_url("socks4://proxy.example:1080").unwrap_err(),
            "err:proxy_scheme"
        );
        assert_eq!(
            validate_proxy_url("ftp://proxy.example:21").unwrap_err(),
            "err:proxy_scheme"
        );
        // Port wajib eksplisit dan bukan 0.
        assert_eq!(
            validate_proxy_url("socks5://proxy.example").unwrap_err(),
            "err:proxy_port"
        );
        assert_eq!(
            validate_proxy_url("socks5://proxy.example:0").unwrap_err(),
            "err:proxy_port"
        );
        // Tanpa path/query/fragment.
        assert_eq!(
            validate_proxy_url("socks5://proxy.example:1080/path").unwrap_err(),
            "err:proxy_extra"
        );
        assert_eq!(
            validate_proxy_url("socks5://proxy.example:1080?x=1").unwrap_err(),
            "err:proxy_extra"
        );
        assert_eq!(
            validate_proxy_url("socks5://proxy.example:1080#frag").unwrap_err(),
            "err:proxy_extra"
        );
        // Bukan URL / ada spasi / password tanpa username.
        assert_eq!(
            validate_proxy_url("bukan proxy").unwrap_err(),
            "err:proxy_invalid"
        );
        assert_eq!(
            validate_proxy_url("socks5://proxy .example:1080").unwrap_err(),
            "err:proxy_invalid"
        );
        assert_eq!(validate_proxy_url("").unwrap_err(), "err:proxy_invalid");
        // Pesan error tidak pernah memuat isi URL (bisa ada password).
        let error = validate_proxy_url("https://user:secret@proxy.example:443").unwrap_err();
        assert!(!error.contains("secret"));
    }

    #[test]
    fn proxy_export_strips_all_credentials() {
        assert_eq!(
            proxy_export("socks5://user:secret@proxy.example:1080"),
            ("socks5://proxy.example:1080".to_string(), true)
        );
        assert_eq!(
            proxy_export("http://user@proxy.example:8080"),
            ("http://proxy.example:8080".to_string(), true)
        );
        assert_eq!(
            proxy_export("socks5://user:secret@[::1]:1080"),
            ("socks5://[::1]:1080".to_string(), true)
        );
        assert_eq!(
            proxy_export("http://proxy.example:8080"),
            ("http://proxy.example:8080".to_string(), false)
        );
        assert_eq!(proxy_export(""), (String::new(), false));
        // Rusak: diekspor kosong + ditandai teredaksi, tidak bocor.
        assert_eq!(proxy_export("://user:secret@"), (String::new(), true));
    }

    #[test]
    fn zoom_sanitized_to_ui_range() {
        assert_eq!(sanitize_zoom(1.0), 1.0);
        assert_eq!(sanitize_zoom(0.5), 0.5);
        assert_eq!(sanitize_zoom(2.0), 2.0);
        assert_eq!(sanitize_zoom(1.25), 1.25);
        assert_eq!(sanitize_zoom(0.1), 1.0);
        assert_eq!(sanitize_zoom(3.0), 1.0);
        assert_eq!(sanitize_zoom(f64::NAN), 1.0);
        assert_eq!(sanitize_zoom(f64::INFINITY), 1.0);
    }

    #[test]
    fn proxy_display_masks_password() {
        assert_eq!(
            proxy_display("socks5://user:secret@proxy.example:1080"),
            "socks5://user:••••••@proxy.example:1080"
        );
        assert_eq!(
            proxy_display("http://proxy.example:8080"),
            "http://proxy.example:8080"
        );
        assert_eq!(
            proxy_display("http://user@proxy.example:8080"),
            "http://user@proxy.example:8080"
        );
        assert_eq!(
            proxy_display("socks5://user:secret@[::1]:1080"),
            "socks5://user:••••••@[::1]:1080"
        );
        assert_eq!(proxy_display(""), "");
        // Tersimpan rusak (edit tangan): isinya tidak bocor apa adanya.
        assert_eq!(proxy_display("://user:secret@"), "••••••");
        assert!(!proxy_display("socks5://user:secret@proxy.example:1080").contains("secret"));
    }

    #[test]
    fn profile_popup_url_allowlist_only() {
        assert!(validate_profile_popup_url("https://ipapi.co/json/").is_ok());
        assert!(validate_profile_popup_url("https://ipapi.co/json").is_ok());
        for text in [
            "https://muse.ai/",
            "https://muse.ai/settings?x=1",
            "https://evil.example/settings",
            "https://sub.muse.ai/settings",
            "http://muse.ai/settings",
            "https://user:pass@muse.ai/settings",
            "https://ipapi.co/",
            "https://ipapi.co/json/?callback=x",
            "javascript:alert(1)",
        ] {
            assert!(validate_profile_popup_url(text).is_err(), "{text}");
        }
    }

    #[test]
    fn old_profiles_json_still_loads() {
        // profiles.json lama: hanya id/name/created_at_ms.
        let profiles: Vec<Profile> =
            serde_json::from_str(r#"[{"id":"rv1","name":"Kerja","created_at_ms":123}]"#).unwrap();
        assert_eq!(profiles[0].proxy_url, "");
        assert_eq!(profiles[0].zoom, 1.0);
        // profiles.json dengan field lama yang sudah tidak dipakai:
        // field tak dikenal diabaikan serde, profil + proxy tetap utuh.
        let profiles: Vec<Profile> = serde_json::from_str(
            r#"[{"id":"rv1","name":"Kerja","created_at_ms":123,"legacy_percent":42,"legacy_reset":"2026-12-28","legacy_extra_percent":7,"legacy_updated_at_ms":999,"proxy_url":"socks5://proxy.example:1080","proxy_label":"VPN US","proxy_country":"US"}]"#,
        )
        .unwrap();
        assert_eq!(profiles[0].name, "Kerja");
        assert_eq!(profiles[0].proxy_url, "socks5://proxy.example:1080");
        assert_eq!(profiles[0].proxy_label, "VPN US");
        // Debug tidak membocorkan password proxy.
        let mut profile = profiles[0].clone();
        profile.proxy_url = "socks5://user:secret@proxy.example:1080".to_string();
        assert!(!format!("{profile:?}").contains("secret"));
    }

    #[test]
    fn supporter_record_sanitized_fail_closed() {
        let ok: SupporterRecord =
            serde_json::from_str(r#"{"tier":2,"serial":"010203040506"}"#).unwrap();
        assert_eq!(ok.sanitized().tier, 2);
        // Tier asing / serial rusak / file kosong -> free, bukan unlimited.
        for text in [
            r#"{"tier":99,"serial":"010203040506"}"#,
            r#"{"tier":1,"serial":"bukan-hex!!"}"#,
            r#"{"tier":1}"#,
            r#"{}"#,
        ] {
            let record: SupporterRecord = serde_json::from_str(text).unwrap();
            assert_eq!(record.sanitized().tier, 0, "{text}");
        }
    }

    #[test]
    fn supporter_limit_blocks_only_new_profiles() {
        // Logika batas yang dipakai add_profile (core): di batas
        // ditahan, di bawah batas boleh, unlimited selalu boleh.
        // Profil lama di atas batas (grandfather) tidak dihapus
        // siapa pun — hanya can_add_profile yang false.
        assert!(rustiverse_core::can_add_profile(2, 0));
        assert!(!rustiverse_core::can_add_profile(3, 0));
        assert!(!rustiverse_core::can_add_profile(5, 0));
        assert!(rustiverse_core::can_add_profile(7, 1));
        assert!(!rustiverse_core::can_add_profile(8, 1));
        assert!(rustiverse_core::can_add_profile(100, 2));
    }

    #[test]
    fn popup_marker_open_preserves_callback_query() {
        // URL tujuan ter-encode di parameter u; query code/state
        // callback harus kembali utuh persis.
        let marker: tauri::Url = "https://popup-open.rustiverse.invalid/?t=rvabc123&f=1&u=https%3A%2F%2Faccounts.google.com%2Fo%2Foauth2%2Fauth%3Fcode%3Da%2520b%26state%3Dx%252By"
            .parse()
            .unwrap();
        match parse_popup_marker(&marker) {
            Some(PopupMarker::Open { url, token, first }) => {
                assert_eq!(
                    url.as_str(),
                    "https://accounts.google.com/o/oauth2/auth?code=a%20b&state=x%2By"
                );
                assert_eq!(token, "rvabc123");
                assert!(first);
            }
            _ => panic!("penanda open harus terbaca"),
        }
        let marker: tauri::Url =
            "https://popup-open.rustiverse.invalid/?t=rvabc123&f=0&u=https%3A%2F%2Fmuse.ai%2Fcb%3Fcode%3Dz"
                .parse()
                .unwrap();
        match parse_popup_marker(&marker) {
            Some(PopupMarker::Open { first, .. }) => assert!(!first),
            _ => panic!("penanda open lanjutan harus terbaca"),
        }
    }

    #[test]
    fn popup_marker_rejects_anything_else() {
        for text in [
            // Bukan host penanda.
            "https://muse.ai/?t=rv1&f=1&u=https%3A%2F%2Fexample.com%2F",
            "https://popup-open.rustiverse.invalid.evil.example/?t=rv1&f=1&u=https%3A%2F%2Fexample.com%2F",
            // Skema penanda bukan https.
            "http://popup-open.rustiverse.invalid/?t=rv1&f=1&u=https%3A%2F%2Fexample.com%2F",
            // Tujuan non-http(s).
            "https://popup-open.rustiverse.invalid/?t=rv1&f=1&u=javascript%3Aalert(1)",
            "https://popup-open.rustiverse.invalid/?t=rv1&f=1&u=file%3A%2F%2F%2Fetc%2Fpasswd",
            // Tanpa token / token berkarakter asing / tanpa tujuan.
            "https://popup-open.rustiverse.invalid/?f=1&u=https%3A%2F%2Fexample.com%2F",
            "https://popup-open.rustiverse.invalid/?t=rv%2F..%2Fevil&f=1&u=https%3A%2F%2Fexample.com%2F",
            "https://popup-open.rustiverse.invalid/?t=rv1&f=1",
        ] {
            assert!(parse_popup_marker(&text.parse().unwrap()).is_none(), "{text}");
        }
        // Close tanpa token = window.close() halaman tab ekstra sendiri.
        let marker: tauri::Url = "https://popup-close.rustiverse.invalid/".parse().unwrap();
        match parse_popup_marker(&marker) {
            Some(PopupMarker::Close { token }) => assert_eq!(token, None),
            _ => panic!("penanda close harus terbaca"),
        }
        let marker: tauri::Url = "https://popup-close.rustiverse.invalid/?t=rvabc123"
            .parse()
            .unwrap();
        match parse_popup_marker(&marker) {
            Some(PopupMarker::Close { token }) => assert_eq!(token.as_deref(), Some("rvabc123")),
            _ => panic!("penanda close bertoken harus terbaca"),
        }
    }

    fn extra_tab(url: &str, opener: Option<u64>, token: Option<&str>) -> TabState {
        TabState {
            id: 0,
            url: url.to_string(),
            armed: !url.starts_with("https://muse.ai"),
            from_main: false,
            initial_url: url.to_string(),
            loaded: false,
            open_token: token.map(str::to_string),
            opener_tab_id: opener,
            last_used_seq: 0,
            creating: false,
            sleeping: false,
            last_seen_ms: 0,
            generation: 0,
        }
    }

    #[test]
    fn tabs_start_with_unclosable_main() {
        let mut tabs = ProfileTabs::new();
        assert_eq!(tabs.tabs.len(), 1);
        assert_eq!(tabs.active_tab_id, MAIN_TAB_ID);
        assert!(tabs.tab(MAIN_TAB_ID).unwrap().is_main());
        assert!(tabs.close_tab(MAIN_TAB_ID, None, 1_000).is_none());
        assert_eq!(tabs.tabs.len(), 1);
    }

    #[test]
    fn tabs_add_activate_and_close_neighbor() {
        let mut tabs = ProfileTabs::new();
        let (a, evicted) = tabs.add_tab(
            extra_tab("https://example.com/a", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        assert!(evicted.is_none());
        let (b, _) = tabs.add_tab(extra_tab("https://example.com/b", Some(a), None), Some(a));
        let (c, _) = tabs.add_tab(
            extra_tab("https://muse.ai", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        assert_eq!((a, b, c), (1, 2, 3));
        assert_eq!(tabs.active_tab_id, c);
        // Aktivasi tab lama tidak mengubah urutan tampil.
        assert!(tabs.activate(a, 1_000));
        assert_eq!(
            tabs.tabs.iter().map(|tab| tab.id).collect::<Vec<_>>(),
            vec![MAIN_TAB_ID, a, b, c]
        );
        assert!(!tabs.activate(999, 1_000));
        // Tutup tab non-aktif: tab aktif tidak berubah.
        assert_eq!(tabs.close_tab(c, None, 1_000).unwrap().id, c);
        assert_eq!(tabs.active_tab_id, a);
        // Tutup tab aktif tanpa preferensi: tetangga sebelumnya.
        assert_eq!(tabs.close_tab(a, None, 1_000).unwrap().id, a);
        assert_eq!(tabs.active_tab_id, MAIN_TAB_ID);
        // Preferensi opener menang atas tetangga.
        assert!(tabs.activate(b, 1_000));
        let (d, _) = tabs.add_tab(
            extra_tab("https://example.com/d", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        assert_eq!(tabs.close_tab(d, Some(MAIN_TAB_ID), 1_000).unwrap().id, d);
        assert_eq!(tabs.active_tab_id, MAIN_TAB_ID);
        // Id tidak pernah dipakai ulang.
        let (e, _) = tabs.add_tab(
            extra_tab("https://example.com/e", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        assert_eq!(e, 5);
    }

    #[test]
    fn tabs_cap_evicts_oldest_inactive_not_main_active_or_opener() {
        let mut tabs = ProfileTabs::new();
        let mut ids = Vec::new();
        for n in 0..(MAX_TABS_PER_PROFILE - 1) {
            let (id, evicted) = tabs.add_tab(
                extra_tab(&format!("https://example.com/{n}"), Some(MAIN_TAB_ID), None),
                Some(MAIN_TAB_ID),
            );
            assert!(evicted.is_none());
            ids.push(id);
        }
        assert_eq!(tabs.tabs.len(), MAX_TABS_PER_PROFILE);
        // Tab ekstra tertua (ids[0]) dipakai lagi -> bukan korban;
        // ids[1] yang paling lama tidak dipakai jadi korban, walau
        // tab aktif saat membuka adalah ids terakhir.
        assert!(tabs.activate(ids[0], 1_000));
        assert!(tabs.activate(*ids.last().unwrap(), 1_000));
        let (new_id, evicted) = tabs.add_tab(
            extra_tab("https://example.com/new", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        assert_eq!(evicted.unwrap().id, ids[1]);
        assert_eq!(tabs.tabs.len(), MAX_TABS_PER_PROFILE);
        assert_eq!(tabs.active_tab_id, new_id);
        assert!(tabs.tab(MAIN_TAB_ID).is_some());
        assert!(tabs.tab(ids[0]).is_some());
        // Opener dilindungi walau paling lama tidak dipakai:
        // aktifkan semua kecuali ids[0] secara bergiliran supaya
        // ids[0] tertua, lalu buka tab bersarang darinya.
        for id in tabs
            .tabs
            .iter()
            .map(|tab| tab.id)
            .filter(|id| *id != ids[0] && *id != MAIN_TAB_ID)
            .collect::<Vec<_>>()
        {
            assert!(tabs.activate(id, 1_000));
        }
        let (_, evicted) = tabs.add_tab(
            extra_tab("https://example.com/nested", Some(ids[0]), None),
            Some(ids[0]),
        );
        assert_ne!(evicted.unwrap().id, ids[0]);
        assert!(tabs.tab(ids[0]).is_some());
        assert_eq!(tabs.tabs.len(), MAX_TABS_PER_PROFILE);
    }

    #[test]
    fn tabs_token_owns_exactly_one_tab() {
        let mut tabs = ProfileTabs::new();
        let (a, _) = tabs.add_tab(
            extra_tab(
                "https://accounts.example.com/auth",
                Some(MAIN_TAB_ID),
                Some("rvtokena"),
            ),
            Some(MAIN_TAB_ID),
        );
        let (b, _) = tabs.add_tab(
            extra_tab(
                "https://accounts.example.com/auth",
                Some(MAIN_TAB_ID),
                Some("rvtokenb"),
            ),
            Some(MAIN_TAB_ID),
        );
        assert_eq!(tabs.find_by_token("rvtokena"), Some(a));
        assert_eq!(tabs.find_by_token("rvtokenb"), Some(b));
        assert_eq!(tabs.find_by_token("rvtidakada"), None);
        // Tab token yang ditutup tidak ditemukan lagi: location
        // berikutnya jendela palsu itu tidak menghidupkan tab.
        assert!(tabs.close_tab(a, Some(MAIN_TAB_ID), 1_000).is_some());
        assert_eq!(tabs.find_by_token("rvtokena"), None);
        assert_eq!(tabs.find_by_token("rvtokenb"), Some(b));
    }

    fn memory_settings(mode: &str, tab_minutes: u64, profile_minutes: u64) -> MemorySettings {
        MemorySettings {
            mode: mode.to_string(),
            tab_minutes,
            profile_minutes,
        }
        .sanitized()
    }

    /// Tab ekstra biasa (link target=_blank: armed, tanpa token,
    /// bukan from_main) terakhir dilihat pada `last_seen_ms`.
    fn idle_extra_tab(last_seen_ms: u64) -> TabState {
        let mut tab = extra_tab("https://example.com/demo", Some(MAIN_TAB_ID), None);
        tab.id = 7;
        tab.last_seen_ms = last_seen_ms;
        tab
    }

    #[test]
    fn memory_settings_default_balanced_and_sanitized() {
        // Default Seimbang 30/60: perilaku lama tidak berubah
        // diam-diam dengan ambang agresif.
        let default = MemorySettings::default();
        assert_eq!(default.mode, "balanced");
        assert_eq!((default.tab_minutes, default.profile_minutes), (30, 60));
        assert!(default.enabled());
        // Hemat preset agresif 2/5, Tanpa tidur mati tapi menit disimpan.
        assert_eq!(MemorySettings::preset_minutes("saving"), (2, 5));
        assert_eq!(MemorySettings::preset_minutes("balanced"), (30, 60));
        assert!(!memory_settings("off", 5, 15).enabled());
        assert_eq!(memory_settings("off", 5, 15).tab_minutes, 5);
        // Mode/menit asing jatuh ke default mode, tidak ke 0.
        let foreign = memory_settings("turbo", 0, 9999);
        assert_eq!(foreign.mode, "balanced");
        assert_eq!((foreign.tab_minutes, foreign.profile_minutes), (30, 60));
        let foreign_saving = memory_settings("saving", 7, 7);
        assert_eq!(
            (foreign_saving.tab_minutes, foreign_saving.profile_minutes),
            (2, 5)
        );
        // Pengaturan lama pengguna (Hemat 5/15 dari versi
        // sebelumnya) tetap terbaca apa adanya: 5 dan 15 masih
        // preset sah, tidak dipaksa turun diam-diam.
        let legacy_saving = memory_settings("saving", 5, 15);
        assert_eq!(
            (legacy_saving.tab_minutes, legacy_saving.profile_minutes),
            (5, 15)
        );
        // Preset pilihan pengguna dipertahankan apa adanya.
        let custom = memory_settings("balanced", 10, 120);
        assert_eq!((custom.tab_minutes, custom.profile_minutes), (10, 120));
        // File lama/rusak: field hilang = default Seimbang.
        let loaded: MemorySettings = serde_json::from_str("{}").unwrap();
        assert_eq!(loaded.sanitized(), MemorySettings::default());
    }

    #[test]
    fn tab_sleep_thresholds_per_mode() {
        let minute = 60_000_u64;
        let seen = 1_000_000_u64;
        let tab = idle_extra_tab(seen);
        // Seimbang: 29 mnt belum, tepat 30 mnt tidur.
        let balanced = memory_settings("balanced", 30, 60);
        assert!(!tab_should_sleep(
            &balanced,
            seen + 29 * minute,
            &tab,
            false,
            true,
            false
        ));
        assert!(tab_should_sleep(
            &balanced,
            seen + 30 * minute,
            &tab,
            false,
            true,
            false
        ));
        // Hemat agresif: ambang tab 2 mnt.
        let saving = memory_settings("saving", 2, 5);
        assert!(!tab_should_sleep(
            &saving,
            seen + minute,
            &tab,
            false,
            true,
            false
        ));
        assert!(tab_should_sleep(
            &saving,
            seen + 2 * minute,
            &tab,
            false,
            true,
            false
        ));
        // Menit pilihan pengguna menang atas preset mode.
        let custom = memory_settings("balanced", 10, 60);
        assert!(tab_should_sleep(
            &custom,
            seen + 10 * minute,
            &tab,
            false,
            true,
            false
        ));
        // Tanpa tidur: tidak pernah, seberapa lama pun.
        let off = memory_settings("off", 5, 15);
        assert!(!tab_should_sleep(
            &off,
            seen + 10_000 * minute,
            &tab,
            false,
            false,
            false
        ));
        // Cap waktu belum diketahui (0) tidak langsung tidur.
        assert!(!tab_should_sleep(
            &saving,
            seen + 10_000 * minute,
            &idle_extra_tab(0),
            false,
            true,
            false
        ));
    }

    #[test]
    fn tab_sleep_never_active_main_or_download() {
        let minute = 60_000_u64;
        let seen = 1_000_000_u64;
        let later = seen + 600 * minute;
        let saving = memory_settings("saving", 5, 15);
        let tab = idle_extra_tab(seen);
        // Tab aktif profil aktif (sedang dilihat) tidak tidur.
        assert!(!tab_should_sleep(&saving, later, &tab, true, true, false));
        // Tab aktif profil tidak aktif boleh tidur (tidak dilihat).
        assert!(tab_should_sleep(&saving, later, &tab, true, false, false));
        // Tab utama tidak tidur lewat jalur tab — termasuk tab
        // utama profil aktif yang tidak pernah tidur; tab utama
        // profil tidak aktif hanya tidur lewat tidur profil.
        let mut main = TabState::main();
        main.last_seen_ms = seen;
        assert!(!tab_should_sleep(&saving, later, &main, true, true, false));
        assert!(!tab_should_sleep(
            &saving, later, &main, false, false, false
        ));
        // Unduhan berjalan, sedang dibuat, dan sudah tidur aman.
        assert!(!tab_should_sleep(&saving, later, &tab, false, true, true));
        let mut creating = tab.clone();
        creating.creating = true;
        assert!(!tab_should_sleep(
            &saving, later, &creating, false, true, false
        ));
        let mut sleeping = tab.clone();
        sleeping.sleeping = true;
        assert!(!tab_should_sleep(
            &saving, later, &sleeping, false, true, false
        ));
    }

    #[test]
    fn tab_sleep_never_unfinished_authorization() {
        let minute = 60_000_u64;
        let seen = 1_000_000_u64;
        let later = seen + 600 * minute;
        let saving = memory_settings("saving", 5, 15);
        // Popup konektor/MCP window.open: token jendela palsu
        // masih hidup, callback belum selesai.
        let mut popup = idle_extra_tab(seen);
        popup.open_token = Some("rvtoken".to_string());
        assert!(tab_auth_protected(&popup));
        assert!(!tab_should_sleep(
            &saving, later, &popup, false, true, false
        ));
        // Rantai login dari tab utama: armed + from_main.
        let mut chain = idle_extra_tab(seen);
        chain.armed = true;
        chain.from_main = true;
        assert!(tab_auth_protected(&chain));
        assert!(!tab_should_sleep(
            &saving, later, &chain, false, false, false
        ));
        // Armed saja (Tes IP / target=_blank) bukan otorisasi.
        let mut armed_only = idle_extra_tab(seen);
        armed_only.armed = true;
        assert!(!tab_auth_protected(&armed_only));
        assert!(tab_should_sleep(
            &saving,
            later,
            &armed_only,
            false,
            true,
            false
        ));
        // from_main tanpa armed (belum keluar muse.ai) bukan
        // callback yang menunggu: boleh tidur.
        let mut from_main_only = idle_extra_tab(seen);
        from_main_only.armed = false;
        from_main_only.from_main = true;
        assert!(!tab_auth_protected(&from_main_only));
        assert!(tab_should_sleep(
            &saving,
            later,
            &from_main_only,
            false,
            true,
            false
        ));
    }

    #[test]
    fn suspend_minimize_eligibility() {
        let seen = 1_000_000_u64;
        // Tab biasa dan tab utama boleh dibekukan: suspend
        // mempertahankan state, resume tanpa reload.
        let tab = idle_extra_tab(seen);
        assert!(tab_suspend_eligible(&tab, false));
        assert!(tab_suspend_eligible(&TabState::main(), false));
        // Unduhan berjalan tidak dibekukan.
        assert!(!tab_suspend_eligible(&tab, true));
        // Otorisasi konektor/MCP belum selesai tidak dibekukan:
        // token popup maupun rantai login armed + from_main.
        let mut popup = idle_extra_tab(seen);
        popup.open_token = Some("rvtoken".to_string());
        assert!(!tab_suspend_eligible(&popup, false));
        let mut chain = idle_extra_tab(seen);
        chain.armed = true;
        chain.from_main = true;
        assert!(!tab_suspend_eligible(&chain, false));
        // Armed saja (Tes IP) bukan otorisasi: boleh beku.
        let mut armed_only = idle_extra_tab(seen);
        armed_only.armed = true;
        assert!(tab_suspend_eligible(&armed_only, false));
        // Sudah tidur / sedang dibuat: tidak ada yang dibekukan.
        let mut sleeping = tab.clone();
        sleeping.sleeping = true;
        assert!(!tab_suspend_eligible(&sleeping, false));
        let mut creating = tab.clone();
        creating.creating = true;
        assert!(!tab_suspend_eligible(&creating, false));
    }

    #[test]
    fn muse_tabs_parked_visible_not_hidden() {
        // Tab yang sedang dilihat selalu di area konten.
        assert_eq!(tab_placement(true, true), TabPlacement::Content);
        assert_eq!(tab_placement(true, false), TabPlacement::Content);
        // Tab Muse nonaktif diparkir visible di luar jendela,
        // bukan hide (hide = visibilityState hidden, kartu
        // persetujuan latar tidak ter-render walau Never sleep).
        assert_eq!(tab_placement(false, true), TabPlacement::OffscreenVisible);
        // Tab eksternal nonaktif tetap disembunyikan.
        assert_eq!(tab_placement(false, false), TabPlacement::Hidden);
        // Tab utama dan tab muse + yang belum armed dijaga visible.
        assert!(tab_keep_visible(&TabState::main()));
        let mut muse_extra = idle_extra_tab(0);
        muse_extra.url = "https://muse.ai/chat/abc".to_string();
        muse_extra.armed = false;
        assert!(tab_keep_visible(&muse_extra));
        // Tab eksternal dan tab otorisasi armed yang balik ke
        // muse.ai tidak diparkir.
        assert!(!tab_keep_visible(&idle_extra_tab(0)));
        muse_extra.armed = true;
        assert!(!tab_keep_visible(&muse_extra));
    }

    #[test]
    fn profile_sleep_thresholds_and_protection() {
        let minute = 60_000_u64;
        let seen = 1_000_000_u64;
        let mut tabs = ProfileTabs::new();
        tabs.last_active_ms = seen;
        // Seimbang profil 60 mnt: 59 belum, 60 tidur.
        let balanced = memory_settings("balanced", 30, 60);
        assert!(!profile_should_sleep(
            &balanced,
            seen + 59 * minute,
            &tabs,
            false,
            false
        ));
        assert!(profile_should_sleep(
            &balanced,
            seen + 60 * minute,
            &tabs,
            false,
            false
        ));
        // Hemat agresif profil 5 mnt; Tanpa tidur tidak pernah.
        let saving = memory_settings("saving", 2, 5);
        assert!(!profile_should_sleep(
            &saving,
            seen + 4 * minute,
            &tabs,
            false,
            false
        ));
        assert!(profile_should_sleep(
            &saving,
            seen + 5 * minute,
            &tabs,
            false,
            false
        ));
        let off = memory_settings("off", 5, 15);
        assert!(!profile_should_sleep(
            &off,
            seen + 10_000 * minute,
            &tabs,
            false,
            false
        ));
        // Profil aktif tidak pernah tidur.
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            true,
            false
        ));
        // Sudah tidur / cap waktu belum diketahui: tidak lagi.
        tabs.sleeping = true;
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            false
        ));
        tabs.sleeping = false;
        tabs.last_active_ms = 0;
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            false
        ));
        tabs.last_active_ms = seen;
        // Unduhan berjalan menahan tidur profil.
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            true
        ));
        // Tab otorisasi belum selesai menahan tidur profil utuh.
        let (auth_id, _) = tabs.add_tab(
            extra_tab(
                "https://accounts.example.com/auth",
                Some(MAIN_TAB_ID),
                Some("rvtoken"),
            ),
            Some(MAIN_TAB_ID),
        );
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            false
        ));
        assert!(tabs.close_tab(auth_id, Some(MAIN_TAB_ID), seen).is_some());
        assert!(profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            false
        ));
        // Semua tab sudah tidur: tidak ada yang perlu ditutup lagi.
        for tab in &mut tabs.tabs {
            tab.sleeping = true;
        }
        assert!(!profile_should_sleep(
            &saving,
            seen + 600 * minute,
            &tabs,
            false,
            false
        ));
    }

    #[test]
    fn tab_activation_stamps_outgoing_and_incoming() {
        let mut tabs = ProfileTabs::new();
        let (a, _) = tabs.add_tab(
            extra_tab("https://example.com/a", Some(MAIN_TAB_ID), None),
            Some(MAIN_TAB_ID),
        );
        // Pindah ke tab utama pada t=5000: tab ekstra yang
        // ditinggalkan dicap 5000 (ambang tidurnya dari sana).
        assert!(tabs.activate(MAIN_TAB_ID, 5_000));
        assert_eq!(tabs.tab(a).unwrap().last_seen_ms, 5_000);
        assert_eq!(tabs.tab(MAIN_TAB_ID).unwrap().last_seen_ms, 5_000);
        // Kembali ke tab ekstra pada t=9000: tab utama dicap 9000.
        assert!(tabs.activate(a, 9_000));
        assert_eq!(tabs.tab(MAIN_TAB_ID).unwrap().last_seen_ms, 9_000);
        assert_eq!(tabs.tab(a).unwrap().last_seen_ms, 9_000);
    }

    #[test]
    fn identifier_is_deterministic_and_distinct() {
        assert_eq!(
            profile_identifier("rv123xabc"),
            profile_identifier("rv123xabc")
        );
        assert_ne!(
            profile_identifier("rv123xabc"),
            profile_identifier("rv456xdef")
        );
    }

    #[test]
    fn mail_webview_identity_is_separate_from_profiles() {
        // Sesi mail tidak boleh berbagi identifier dengan profil
        // Muse mana pun, dan labelnya beda dari shell/tab profil.
        assert_ne!(
            profile_identifier(MAIL_PROFILE_SEED),
            profile_identifier("rv123xabc")
        );
        assert_ne!(MAIL_LABEL, MAIN_LABEL);
        assert!(!MAIL_LABEL.starts_with("tab-"));
        assert_eq!(MAIL_URL, "https://mail.rustiverse.my.id");
    }
    #[test]
    fn session_delete_retries_until_lock_releases() {
        let mut attempts = 0;
        let mut slept = Vec::new();
        let result = retry_session_delete(
            &[150, 300, 600],
            || {
                attempts += 1;
                if attempts < 3 {
                    Err(std::io::Error::from_raw_os_error(5))
                } else {
                    Ok(())
                }
            },
            session_delete_retryable_io,
            |ms| slept.push(ms),
        );
        assert!(result.is_ok());
        assert_eq!(attempts, 3);
        assert_eq!(slept, vec![150, 300]);
    }

    #[test]
    fn session_delete_stops_on_non_retryable_and_exhaustion() {
        let mut attempts = 0;
        let result = retry_session_delete(
            &[150, 300],
            || {
                attempts += 1;
                Err::<(), _>(std::io::Error::from_raw_os_error(2))
            },
            session_delete_retryable_io,
            |_| {},
        );
        assert!(result.is_err());
        assert_eq!(attempts, 1, "error bukan kunci file tidak di-retry");

        let mut attempts = 0;
        let result = retry_session_delete(
            &[150, 300],
            || {
                attempts += 1;
                Err::<(), _>(std::io::Error::from_raw_os_error(32))
            },
            session_delete_retryable_io,
            |_| {},
        );
        assert!(result.is_err());
        assert_eq!(attempts, 3, "percobaan awal + 2 jeda, lalu menyerah");
        assert!(session_delete_retryable_message(
            "failed to remove profile: Access is denied. (os error 5)"
        ));
        assert!(!session_delete_retryable_message("profile not found"));
    }

    #[test]
    fn team_profile_text_sanitized_and_old_profile_loads() {
        assert_eq!(
            sanitize_profile_text("  Software\n Engineer\t ", ROLE_MAX_CHARS),
            "Software Engineer"
        );
        assert_eq!(
            sanitize_profile_text(&"x".repeat(200), TASK_NOTE_MAX_CHARS)
                .chars()
                .count(),
            120
        );
        let old: Profile =
            serde_json::from_str(r#"{"id":"a","name":"Atlas","created_at_ms":1}"#).unwrap();
        assert_eq!(old.role, "");
        assert_eq!(old.task_note, "");
        assert_eq!(old.sort_order, -1);
        assert!(!old.pinned);
        assert_eq!(old.last_used_at_ms, 0);
    }

    #[test]
    fn manual_order_pins_first_and_old_profiles_keep_existing_order() {
        let mut profiles: Vec<Profile> = serde_json::from_str(
            r#"[{"id":"a","name":"Alpha","created_at_ms":1},{"id":"b","name":"Beta","created_at_ms":2,"pinned":true},{"id":"c","name":"Citra","created_at_ms":3}]"#,
        )
        .unwrap();
        manual_profile_order(&mut profiles);
        assert_eq!(
            profiles.iter().map(|p| p.id.as_str()).collect::<Vec<_>>(),
            vec!["b", "a", "c"]
        );
        // Urutan manual eksplisit di dalam grup dihormati.
        profiles[1].sort_order = 9;
        profiles[2].sort_order = 2;
        manual_profile_order(&mut profiles);
        assert_eq!(profiles[1].id, "c");
        assert_eq!(profiles[2].id, "a");
    }

    #[test]
    fn export_document_is_cross_platform_and_secret_free() {
        let mut profiles: Vec<Profile> = serde_json::from_str(
            r#"[{"id":"a","name":"Alpha","created_at_ms":1,"role":"Manager","task_note":"Review","proxy_url":"socks5://user:secret@proxy.example:1080","proxy_label":"VPN SG","proxy_country":"SG","sort_order":7,"pinned":true}]"#,
        )
        .unwrap();
        manual_profile_order(&mut profiles);
        let (doc, redacted) = build_export_document(
            &profiles,
            "mono-ink",
            "id",
            "manual",
            "2026-12-24T00:00:00Z",
        );
        assert_eq!(redacted, 1);
        assert_eq!(doc["schema_version"], 1);
        assert_eq!(doc["settings"]["sort_mode"], "manual");
        assert_eq!(doc["profiles"][0]["sort_order"], 0);
        assert_eq!(doc["profiles"][0]["pinned"], true);
        assert_eq!(
            doc["profiles"][0]["proxy_url"],
            "socks5://proxy.example:1080"
        );
        let text = doc.to_string();
        assert!(!text.contains("secret"));
        assert!(!text.contains("supporter"));
        assert!(!text.contains("cookie"));
    }

    #[test]
    fn activity_heuristic_statuses() {
        let now = 1_000_000;
        assert_eq!(activity_status(true, true, true, now, now), "sleeping");
        assert_eq!(
            activity_status(false, true, false, now - 1_000, now),
            "active"
        );
        assert_eq!(activity_status(false, true, true, 0, now), "active");
        assert_eq!(
            activity_status(false, true, false, now - ACTIVITY_WINDOW_MS - 1, now),
            "idle"
        );
        assert_eq!(activity_status(false, false, false, now, now), "idle");
    }
}
