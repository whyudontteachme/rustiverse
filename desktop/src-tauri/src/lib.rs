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
//! v1.0 unduhan desktop: handler `on_download` di webview profil
//! dan popup menyimpan file ke folder Downloads pengguna dengan nama
//! saran server yang disanitasi dan anti-tabrakan (tidak menimpa file
//! lama diam-diam, tidak ada eksekusi otomatis). Statusnya dikirim ke
//! frontend utama sebagai event `download-changed` untuk toast kecil
//! di sidebar. Popup yang isinya ternyata unduhan (halaman belum
//! termuat) ditutup lagi supaya tidak menyisakan tab kosong.
//!
//! v1.0 proxy per profil: proxy http/socks5 opsional per profil
//! dipasang ke webview profil + popup-nya lewat
//! `WebviewBuilder::proxy_url`.
//! Default tanpa proxy. Proxy yang mati membuat halaman gagal dimuat
//! (fail-closed), tidak pernah diam-diam jatuh ke koneksi langsung:
//! proxy tersimpan yang tidak valid pun menolak membuat webview.
//! Password proxy tidak pernah dikirim balik ke frontend (hanya
//! bentuk tersamar `proxy_display`) dan tidak pernah di-log.
//!
//! v1.0 model supporter: free maks 3 akun, supporter maks 8,
//! unlimited tanpa batas; semua fitur lain terbuka di semua tier.
//! Kode supporter diverifikasi offline oleh core Rust (Ed25519,
//! kunci publik tertanam) — tidak ada server/akun Rustiverse dan
//! tidak ada penonaktifan jarak jauh. Yang disimpan lokal hanya
//! tier + serial di supporter.json, bukan kode utuh. Profil lama
//! di atas batas tetap jalan (grandfather); hanya penambahan
//! profil baru yang ditahan saat jumlah profil mencapai batas.

use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tauri::webview::{DownloadEvent, PageLoadEvent, WebviewBuilder};
use tauri::{
    AppHandle, Emitter, LogicalPosition, LogicalSize, Manager, State, WebviewUrl, WindowEvent,
};
use tauri_plugin_deep_link::DeepLinkExt;

const HOME_URL: &str = "https://muse.ai";
const MAIN_LABEL: &str = "main";
/// Lebar sidebar profil (px logis), harus sama dengan CSS frontend.
/// 300px supaya nama profil panjang + label jalur proxy + tombol
/// aksi baris tetap rapi untuk banyak akun.
const SIDEBAR_WIDTH: f64 = 300.0;
/// Tinggi toolbar konten di atas webview profil (px logis), sama dengan CSS.
const TOOLBAR_HEIGHT: f64 = 48.0;
/// Tinggi bar tab popup di bawah toolbar (px logis), sama dengan CSS.
const POPUP_BAR_HEIGHT: f64 = 40.0;
/// Host penanda window.close() dari halaman popup (lihat open_popup).
const POPUP_CLOSE_HOST: &str = "popup-close.rustiverse.invalid";
/// Host penanda window.open() dari halaman profil/popup: script
/// `popup_open.js` mengembalikan objek jendela palsu ke halaman lalu
/// meneruskan URL tujuan lewat navigasi ke host ini, yang dicegat
/// on_navigation. Tanpa ini window.open bawaan mengembalikan null
/// (handler menjawab Deny) dan halaman connect connector muse.ai
/// menyimpulkan popup diblokir ("Please allow pop-ups").
const POPUP_OPEN_HOST: &str = "popup-open.rustiverse.invalid";
/// Script pencegat window.open, dipasang di webview profil + popup.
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

/// Bahasa UI ("en" default / "id") dari frontend, hanya untuk judul
/// jendela halaman katalog. Pesan error tidak memakai ini: error
/// dikembalikan sebagai kode `err:<kode>[:detail]` (lihat `err_code`)
/// dan diterjemahkan frontend sesuai bahasanya.
struct UiLang(Mutex<String>);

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

/// Pasang proxy profil ke builder webview (profil utama maupun
/// popup-nya). Tanpa proxy = builder apa adanya (koneksi langsung,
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

/// Tab popup per profil: window.open/target=_blank dari halaman
/// Muse membuka webview popup sebagai lapisan di area konten profil yang
/// sama (sesi/cookie sama), bukan menimpa halaman Muse dan bukan jendela
/// OS baru. Nilai = URL popup saat ini + apakah popup sudah pernah
/// mengunjungi host selain muse.ai ("armed"): popup hanya otomatis
/// tertutup setelah navigasi balik ke muse.ai selesai dimuat DAN armed,
/// supaya popup yang memang dibuka ke muse.ai tidak langsung tertutup,
/// sedangkan callback OAuth (code/state di query) diteruskan apa adanya
/// dan diterima Muse sebelum tab ditutup.
#[derive(Clone, Serialize)]
struct PopupView {
    profile_id: String,
    url: String,
    domain: String,
}

struct PopupState {
    url: String,
    armed: bool,
    /// Popup dibuka dari navigasi main-frame webview profil (link
    /// eksternal dari chat / redirect login, v1.0), bukan
    /// window.open. Navigasi balik ke muse.ai dari popup seperti ini
    /// diteruskan ke webview profil utama apa adanya (callback login
    /// diterima halaman utama), lalu popup ditutup.
    from_main: bool,
    /// URL awal popup ini dibuka (direset tiap `open_popup`, termasuk
    /// popup bersarang yang mengganti isi tab). Dipakai handler
    /// unduhan: unduhan yang URL-nya persis URL awal berarti popup ini
    /// memang dibuka hanya untuk mengunduh.
    initial_url: String,
    /// True setelah halaman popup selesai dimuat (`on_page_load`
    /// Finished). Popup yang belum loaded dan langsung mengunduh
    /// adalah tab kosong sisa link unduhan, jadi ditutup lagi setelah
    /// unduhan dimulai; popup yang halamannya sudah termuat
    /// (demo/OAuth) tidak ditutup saat unduhan dari dalamnya.
    loaded: bool,
    /// Token objek jendela palsu (popup_open.js) yang membuka popup
    /// ini, bila dibuka lewat window.open. Dipakai menolak
    /// location/close dari jendela palsu lama yang tab-nya sudah
    /// diganti pemilik lain, dan menyinkronkan popup.closed /
    /// popup.location.href ke halaman pembuka.
    open_token: Option<String>,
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
/// dimuat di webview profil utama.
fn is_muse_host(url: &tauri::Url) -> bool {
    match url.host_str() {
        Some(host) => host == "muse.ai" || host.ends_with(".muse.ai"),
        None => false,
    }
}

struct Popups(Mutex<HashMap<String, PopupState>>);

fn popup_label(profile_id: &str) -> String {
    format!("popup-{profile_id}")
}

fn popup_view(profile_id: &str, url: &str) -> PopupView {
    PopupView {
        profile_id: profile_id.to_string(),
        domain: url
            .parse::<tauri::Url>()
            .ok()
            .and_then(|u| u.host_str().map(str::to_string))
            .unwrap_or_default(),
        url: url.to_string(),
    }
}

/// Beri tahu frontend popup profil aktif yang harus ditampilkan di bar
/// tab (atau null bila profil aktif tidak punya popup / sedang mode
/// skill / modal overlay, karena popup ikut disembunyikan).
fn emit_popup_state(app: &AppHandle) {
    let payload = if skill_mode(app) || overlay_mode(app) {
        None
    } else {
        active_id(app).and_then(|id| {
            let popups = app.state::<Popups>();
            let popups = popups.0.lock().expect("kunci popup");
            popups.get(&id).map(|state| popup_view(&id, &state.url))
        })
    };
    let _ = app.emit("popup-changed", payload);
}

/// Sinkronkan keadaan tab popup ke objek jendela palsu di halaman
/// pembuka (popup_open.js): "closed" supaya polling popup.closed
/// akhir OAuth berhenti, "navigated" supaya popup.location.href
/// akurat. Eval satu arah, tanpa IPC/capability ke halaman itu.
fn sync_fake_popup(app: &AppHandle, profile_id: &str, action: &str, token: &str, url: &str) {
    if let Some(webview) = app.get_webview(&webview_label(profile_id)) {
        let script = format!(
            "window.__rustiversePopupSync&&window.__rustiversePopupSync({},{},{})",
            serde_json::to_string(action).unwrap_or_else(|_| "\"\"".to_string()),
            serde_json::to_string(token).unwrap_or_else(|_| "\"\"".to_string()),
            serde_json::to_string(url).unwrap_or_else(|_| "\"\"".to_string()),
        );
        let _ = webview.eval(&script);
    }
}

/// Tutup tab popup satu profil: hancurkan webview popup-nya saja,
/// halaman Muse di belakang tidak disentuh/reload.
fn close_popup_for(app: &AppHandle, profile_id: &str) {
    let removed = app
        .state::<Popups>()
        .0
        .lock()
        .expect("kunci popup")
        .remove(profile_id);
    if let Some(webview) = app.get_webview(&popup_label(profile_id)) {
        let _ = webview.close();
    }
    if let Some(token) = removed.and_then(|state| state.open_token) {
        sync_fake_popup(app, profile_id, "closed", &token, "");
    }
    emit_popup_state(app);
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
struct Downloads(Mutex<HashMap<(u64, usize), Vec<PathBuf>>>);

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

/// Popup yang ternyata hanya perantara unduhan ditutup lagi setelah
/// unduhan dimulai, supaya link unduhan host eksternal dari chat
/// (dialihkan `on_navigation` profil ke popup, v1.0) tidak
/// menyisakan tab popup kosong dan chat di belakang tetap utuh.
/// Syaratnya ketat: halaman popup belum pernah selesai dimuat DAN
/// (popup dibuka dari navigasi main-frame ATAU URL unduhan persis
/// URL awal popup). Popup yang halamannya sudah termuat (demo,
/// OAuth) tidak pernah ditutup dari sini. Penutupan di thread
/// terpisah, pola yang sama dengan `close_popup_for` pemanggil lain.
fn maybe_close_download_popup(app: &AppHandle, profile_id: &str, download_url: &tauri::Url) {
    let initial_url = {
        let popups_state = app.state::<Popups>();
        let popups = popups_state.0.lock().expect("kunci popup");
        match popups.get(profile_id) {
            Some(state)
                if !state.loaded
                    && (state.from_main || state.initial_url == download_url.as_str()) =>
            {
                state.initial_url.clone()
            }
            _ => return,
        }
    };
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        // Popup bisa sudah diganti isi oleh open_popup baru di antara
        // keputusan dan thread ini jalan; hanya tutup bila masih
        // popup yang sama (URL awal sama).
        let still_same = {
            let popups_state = app.state::<Popups>();
            let popups = popups_state.0.lock().expect("kunci popup");
            matches!(
                popups.get(&profile_id),
                Some(state) if state.initial_url == initial_url
            )
        };
        if still_same {
            close_popup_for(&app, &profile_id);
        }
    });
}

/// Permintaan unduhan dari webview profil/popup. Hanya skema
/// http/https/blob/data yang diterima; selain itu ditolak (return
/// false) tanpa toast. Tujuan selalu folder Downloads pengguna
/// (`download_dir`, fallback folder dari path saran engine), dibuat
/// bila belum ada; nama dari saran server yang disanitasi dan dibuat
/// unik terhadap file di disk maupun unduhan yang sedang berjalan.
/// File tidak pernah dieksekusi otomatis. Return true = engine
/// melanjutkan unduhan ke `destination` yang sudah diganti di sini.
fn handle_download_requested(
    app: &AppHandle,
    popup_profile: Option<&str>,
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
            .map(|path| path.to_string_lossy().to_lowercase())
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
            .push(path.clone());
        path
    };
    let file = final_path
        .file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_else(|| name.clone());
    *destination = final_path;
    emit_download_toast(app, "started", &file);
    if let Some(profile_id) = popup_profile {
        maybe_close_download_popup(app, profile_id, url);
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
            .and_then(|queue| (!queue.is_empty()).then(|| queue.remove(0)));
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

/// Pasang handler unduhan v1.0 ke builder webview profil
/// (`popup_profile: None`) atau popup (`Some(id profil)`, supaya
/// popup perantara unduhan bisa ditutup lagi). Sesi/cookie unduhan
/// mengikuti webview-nya, jadi unduhan dari halaman Muse atau popup
/// OAuth memakai akun profil yang benar.
fn with_download_handler<R: tauri::Runtime>(
    builder: WebviewBuilder<R>,
    app: AppHandle,
    popup_profile: Option<String>,
) -> WebviewBuilder<R> {
    builder.on_download(move |_webview, event| match event {
        DownloadEvent::Requested { url, destination } => {
            handle_download_requested(&app, popup_profile.as_deref(), &url, destination)
        }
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

struct ProfileStore {
    profiles: Mutex<Vec<Profile>>,
    file: PathBuf,
    app_data: PathBuf,
}

impl ProfileStore {
    fn load(app_data: PathBuf) -> Self {
        let file = app_data.join("profiles.json");
        let profiles = fs::read_to_string(&file)
            .ok()
            .and_then(|text| serde_json::from_str::<Vec<Profile>>(&text).ok())
            .unwrap_or_default();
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
        self.profiles.lock().expect("kunci profil").clone()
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

fn webview_label(profile_id: &str) -> String {
    format!("profile-{profile_id}")
}

fn profile_view(app: &AppHandle, profile: &Profile, active_id: Option<&str>) -> ProfileView {
    ProfileView {
        id: profile.id.clone(),
        name: profile.name.clone(),
        initials: rustiverse_core::initials(&profile.name),
        color: rustiverse_core::avatar_color(&profile.id).to_string(),
        active: active_id == Some(profile.id.as_str()),
        loaded: app.get_webview(&webview_label(&profile.id)).is_some(),
        has_proxy: !profile.proxy_url.trim().is_empty(),
        proxy_display: proxy_display(&profile.proxy_url),
        proxy_label: profile.proxy_label.clone(),
        proxy_country: profile.proxy_country.clone(),
        zoom: sanitize_zoom(profile.zoom),
    }
}

fn active_id(app: &AppHandle) -> Option<String> {
    app.state::<ActiveProfile>()
        .0
        .lock()
        .expect("kunci profil aktif")
        .clone()
}

/// Rect area konten (kanan sidebar, bawah toolbar) dalam px logis.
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
        LogicalPosition::new(SIDEBAR_WIDTH, TOOLBAR_HEIGHT),
        LogicalSize::new(
            (width - SIDEBAR_WIDTH).max(200.0),
            (height - TOOLBAR_HEIGHT).max(200.0),
        ),
    )
}

/// Samakan posisi/ukuran semua webview profil dengan area konten saat ini.
/// Dipanggil saat jendela di-resize supaya webview aktif (dan yang
/// tersembunyi, agar siap tampil) mengikuti ukuran jendela.
/// Rect webview popup: area konten di bawah bar tab popup.
fn popup_rect(app: &AppHandle) -> (LogicalPosition<f64>, LogicalSize<f64>) {
    let (position, size) = content_rect(app);
    (
        LogicalPosition::new(position.x, position.y + POPUP_BAR_HEIGHT),
        LogicalSize::new(size.width, (size.height - POPUP_BAR_HEIGHT).max(160.0)),
    )
}

fn reposition_profile_webviews(app: &AppHandle) {
    let (position, size) = content_rect(app);
    let (popup_position, popup_size) = popup_rect(app);
    let store = app.state::<ProfileStore>();
    for profile in store.snapshot() {
        if let Some(webview) = app.get_webview(&webview_label(&profile.id)) {
            let _ = webview.set_position(position);
            let _ = webview.set_size(size);
        }
        if let Some(webview) = app.get_webview(&popup_label(&profile.id)) {
            let _ = webview.set_position(popup_position);
            let _ = webview.set_size(popup_size);
        }
    }
}

/// Tangani navigasi host penanda dari popup_open.js. Mengembalikan
/// true bila URL adalah penanda (navigasi aslinya harus dibatalkan
/// pemanggil). State tab direservasi sinkron di sini supaya
/// penerusan location berikutnya dari jendela palsu yang sama tidak
/// kalah balapan dengan thread pembuat webview; pembuatan webview
/// sendiri tetap di thread terpisah (deadlock Windows).
/// `preserve_from_main`: true dari dalam popup (bersarang), false
/// dari halaman profil (window.open connect, bukan link main-frame).
fn handle_popup_marker(
    app: &AppHandle,
    profile: &Profile,
    url: &tauri::Url,
    preserve_from_main: bool,
) -> bool {
    let Some(marker) = parse_popup_marker(url) else {
        return false;
    };
    match marker {
        PopupMarker::Close { token } => {
            let allowed = {
                let popups_state = app.state::<Popups>();
                let popups = popups_state.0.lock().expect("kunci popup");
                match (&token, popups.get(&profile.id)) {
                    // window.close() halaman popup sendiri: tanpa token.
                    (None, _) => true,
                    (Some(token), Some(state)) => state.open_token.as_ref() == Some(token),
                    (Some(_), None) => false,
                }
            };
            if allowed {
                let app = app.clone();
                let profile_id = profile.id.clone();
                std::thread::spawn(move || close_popup_for(&app, &profile_id));
            }
        }
        PopupMarker::Open {
            url: target,
            token,
            first,
        } => {
            let (allowed, from_main, replaced_token) = {
                let popups_state = app.state::<Popups>();
                let mut popups = popups_state.0.lock().expect("kunci popup");
                let previous = popups.get(&profile.id);
                let owner = previous
                    .is_some_and(|state| state.open_token.as_deref() == Some(token.as_str()));
                if !first && !owner {
                    // Jendela palsu lama / tab sudah ditutup manual:
                    // location berikutnya tidak membuka tab baru.
                    (false, false, None)
                } else {
                    let from_main = preserve_from_main
                        && previous.map(|state| state.from_main).unwrap_or(false);
                    let armed = !is_muse_host(&target)
                        || previous.is_some_and(|state| state.armed && owner);
                    let replaced = previous
                        .and_then(|state| state.open_token.clone())
                        .filter(|old| old != &token);
                    popups.insert(
                        profile.id.clone(),
                        PopupState {
                            url: target.to_string(),
                            armed,
                            from_main,
                            initial_url: target.to_string(),
                            loaded: false,
                            open_token: Some(token.clone()),
                        },
                    );
                    (true, from_main, replaced)
                }
            };
            if allowed {
                if let Some(old_token) = replaced_token {
                    sync_fake_popup(app, &profile.id, "closed", &old_token, "");
                }
                let app = app.clone();
                let profile = profile.clone();
                std::thread::spawn(move || {
                    let store = app.state::<ProfileStore>();
                    open_popup_token(&app, &store, &profile, target, from_main, Some(token));
                });
            }
        }
    }
    true
}

/// Buka (atau arahkan ulang) tab popup profil ini ke `url`. Webview popup
/// memakai profile_identifier/data_directory yang sama persis dengan
/// webview profilnya, jadi cookie/sesi OAuth menempel ke akun yang benar.
/// Popup bersarang mengganti isi tab yang sama. Dipanggil dari thread
/// terpisah (membuat webview dari handler bisa deadlock di Windows).
fn open_popup(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
    url: tauri::Url,
    from_main: bool,
) {
    open_popup_token(app, store, profile, url, from_main, None);
}

fn open_popup_token(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
    url: tauri::Url,
    from_main: bool,
    open_token: Option<String>,
) {
    if !matches!(url.scheme(), "http" | "https") {
        return;
    }
    let label = popup_label(&profile.id);
    let replaced_token = {
        let popups_state = app.state::<Popups>();
        let mut popups = popups_state.0.lock().expect("kunci popup");
        // Armed dipertahankan bila token sama (jendela palsu yang
        // sama mengarahkan tab-nya balik ke muse.ai adalah callback,
        // tab harus tetap bisa tutup otomatis setelah termuat).
        let previous = popups.get(&profile.id);
        let armed = !is_muse_host(&url)
            || previous.is_some_and(|state| {
                state.armed && state.open_token.is_some() && state.open_token == open_token
            });
        let replaced = previous
            .and_then(|state| state.open_token.clone())
            .filter(|old| Some(old) != open_token.as_ref());
        // State selalu diganti utuh: popup bersarang yang mengganti
        // isi tab juga mereset initial_url/loaded, jadi keputusan
        // tutup-otomatis unduhan menilai popup yang sekarang.
        popups.insert(
            profile.id.clone(),
            PopupState {
                url: url.to_string(),
                armed,
                from_main,
                initial_url: url.to_string(),
                loaded: false,
                open_token,
            },
        );
        replaced
    };
    if let Some(old_token) = replaced_token {
        sync_fake_popup(app, &profile.id, "closed", &old_token, "");
    }
    if let Some(webview) = app.get_webview(&label) {
        let _ = webview.navigate(url);
    } else {
        let Some(window) = app.get_window(MAIN_LABEL) else {
            return;
        };
        let mut builder = WebviewBuilder::new(&label, WebviewUrl::External(url));
        #[cfg(any(windows, target_os = "macos"))]
        {
            builder = builder.profile_identifier(profile_identifier(&profile.id));
        }
        builder = match with_profile_data_dir(builder, store, profile) {
            Ok(builder) => builder,
            Err(_) => {
                app.state::<Popups>()
                    .0
                    .lock()
                    .expect("kunci popup")
                    .remove(&profile.id);
                emit_popup_state(app);
                return;
            }
        };
        // Popup memakai proxy yang sama dengan webview profilnya
        //, jadi callback OAuth / tes IP keluar
        // lewat jalur akun ini juga. Proxy tersimpan yang tidak valid
        // membatalkan popup (fail-closed), bukan membuka popup
        // koneksi langsung diam-diam.
        builder = match with_profile_proxy(builder, profile) {
            Ok(builder) => builder,
            Err(_) => {
                app.state::<Popups>()
                    .0
                    .lock()
                    .expect("kunci popup")
                    .remove(&profile.id);
                emit_popup_state(app);
                return;
            }
        };
        // window.open bersarang di halaman popup juga lewat objek
        // jendela palsu (popup_open.js); window.close() dari halaman
        // (umum di akhir alur OAuth) tidak menutup webview anak Tauri
        // secara bawaan, jadi diarahkan ke host penanda yang dicegat
        // on_navigation untuk menutup tab ini.
        builder = builder.initialization_script(format!(
            "{POPUP_OPEN_SCRIPT}\nwindow.close = function() {{ location.assign('https://{POPUP_CLOSE_HOST}/'); }};"
        ));
        let app_nav = app.clone();
        let profile_nav = profile.clone();
        builder = builder.on_navigation(move |url| {
            // Penanda window.open/close dari script: popup bersarang
            // mengganti isi tab yang sama, from_main dipertahankan.
            if handle_popup_marker(&app_nav, &profile_nav, url, true) {
                return false;
            }
            // Popup dari navigasi main-frame (link eksternal/redirect
            // login): balik ke muse.ai diteruskan ke webview profil
            // utama apa adanya (query code/state utuh, sesi profil
            // sama), popup ditutup, halaman utama yang menerima
            // callback-nya. Popup window.open (connect connector)
            // tetap memuat callback di popup lalu tertutup sendiri.
            if is_muse_host(url) {
                let divert = {
                    let popups_state = app_nav.state::<Popups>();
                    let popups = popups_state.0.lock().expect("kunci popup");
                    popups
                        .get(&profile_nav.id)
                        .map(|state| state.from_main && state.armed)
                        .unwrap_or(false)
                };
                if divert {
                    let app = app_nav.clone();
                    let profile_id = profile_nav.id.clone();
                    let target = url.clone();
                    std::thread::spawn(move || {
                        if let Some(webview) = app.get_webview(&webview_label(&profile_id)) {
                            let _ = webview.navigate(target);
                        }
                        close_popup_for(&app, &profile_id);
                    });
                    return false;
                }
            }
            // Popup bebas navigasi antar-host http(s) (OAuth berantai);
            // skema lain ditolak aman.
            matches!(url.scheme(), "http" | "https") || url.as_str() == "about:blank"
        });
        // Popup bersarang: ganti isi tab yang sama.
        let app_nested = app.clone();
        let profile_nested = profile.clone();
        builder = builder.on_new_window(move |url, _features| {
            // Anchor target=_blank / window.open yang lolos script:
            // penanda ditangani sebagai penanda, URL http(s) lain
            // mengganti isi tab yang sama.
            if handle_popup_marker(&app_nested, &profile_nested, &url, true) {
                return tauri::webview::NewWindowResponse::Deny;
            }
            if matches!(url.scheme(), "http" | "https") {
                let app = app_nested.clone();
                let profile = profile_nested.clone();
                std::thread::spawn(move || {
                    let store = app.state::<ProfileStore>();
                    let from_main = {
                        let popups_state = app.state::<Popups>();
                        let popups = popups_state.0.lock().expect("kunci popup");
                        popups
                            .get(&profile.id)
                            .map(|s| s.from_main)
                            .unwrap_or(false)
                    };
                    open_popup(&app, &store, &profile, url, from_main);
                });
            }
            tauri::webview::NewWindowResponse::Deny
        });
        // Lacak URL untuk bar tab + tutup otomatis setelah callback
        // muse.ai selesai dimuat (query code/state utuh, tidak diubah).
        let app_load = app.clone();
        let profile_load = profile.id.clone();
        builder = builder.on_page_load(move |_webview, payload| {
            if payload.event() != PageLoadEvent::Finished {
                return;
            }
            let url = payload.url().clone();
            let (close, reload_main, open_token) = {
                let popups_state = app_load.state::<Popups>();
                let mut popups = popups_state.0.lock().expect("kunci popup");
                match popups.get_mut(&profile_load) {
                    Some(state) => {
                        state.url = url.to_string();
                        state.loaded = true;
                        let token = state.open_token.clone();
                        if !is_muse_host(&url) {
                            state.armed = true;
                            (false, false, token)
                        } else if state.armed && state.from_main {
                            // Callback terlanjur termuat di popup
                            // (redirect yang lolos on_navigation):
                            // tutup popup dan muat ulang halaman
                            // utama supaya sesi hasil login terbaca.
                            (true, true, token)
                        } else {
                            (state.armed, false, token)
                        }
                    }
                    None => (false, false, None),
                }
            };
            if let Some(token) = &open_token {
                sync_fake_popup(&app_load, &profile_load, "navigated", token, url.as_str());
            }
            if close {
                let app = app_load.clone();
                let profile_id = profile_load.clone();
                std::thread::spawn(move || {
                    if reload_main {
                        if let Some(webview) = app.get_webview(&webview_label(&profile_id)) {
                            let _ = webview.navigate(HOME_URL.parse().expect("URL muse.ai valid"));
                        }
                    }
                    close_popup_for(&app, &profile_id);
                });
            } else {
                emit_popup_state(&app_load);
            }
        });
        // Unduhan dari popup (termasuk link unduhan eksternal yang
        // dialihkan ke sini) disimpan handler yang sama; popup
        // perantara unduhan ditutup lagi oleh handler itu.
        builder = with_download_handler(builder, app.clone(), Some(profile.id.clone()));
        let (position, size) = popup_rect(app);
        if let Err(e) = window.add_child(builder, position, size) {
            // Popup gagal dibuat (mis. environment proxy): jangan
            // diam — frontend menampilkan error + jalan keluar rute,
            // dan tidak ada webview setengah jadi yang tertinggal.
            if let Some(webview) = app.get_webview(&label) {
                let _ = webview.close();
            }
            emit_profile_open_failed(app, &profile.id, &err_code_detail("open_profile_failed", e));
            let removed = app
                .state::<Popups>()
                .0
                .lock()
                .expect("kunci popup")
                .remove(&profile.id);
            if let Some(token) = removed.and_then(|state| state.open_token) {
                sync_fake_popup(app, &profile.id, "closed", &token, "");
            }
            emit_popup_state(app);
            return;
        }
    }
    // Tampilkan hanya bila profil ini aktif dan tidak tertutup mode lain.
    if let Some(webview) = app.get_webview(&label) {
        let (position, size) = popup_rect(app);
        let _ = webview.set_position(position);
        let _ = webview.set_size(size);
        // Popup mengikuti zoom pemiliknya (nilai tersimpan terbaru,
        // bukan salinan profil saat popup dibuka).
        let zoom = store
            .snapshot()
            .iter()
            .find(|p| p.id == profile.id)
            .map(|p| sanitize_zoom(p.zoom))
            .unwrap_or_else(|| sanitize_zoom(profile.zoom));
        let _ = webview.set_zoom(zoom);
        if active_id(app).as_deref() == Some(profile.id.as_str())
            && !skill_mode(app)
            && !overlay_mode(app)
        {
            let _ = webview.show();
            let _ = webview.set_focus();
        } else {
            let _ = webview.hide();
        }
    }
    emit_popup_state(app);
}

/// Buat webview anak satu profil bila belum ada (isolasi sesi persis
/// v1.0 — identifier/data directory sama, jadi sesi login lama
/// terbawa; proxy profil v1.0 dipasang di sini). Tidak mengubah
/// profil aktif / visibilitas: pemanggil yang mengatur tampil atau
/// sembunyi. Dipakai `activate_profile` dan recreate webview saat
/// proxy berubah. Harus dipanggil dari thread terpisah atau command
/// async: membuat webview dari command sinkron bisa deadlock di
/// Windows (WebView2).
fn ensure_profile_webview(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
) -> Result<(), String> {
    let window = app
        .get_window(MAIN_LABEL)
        .ok_or_else(|| err_code("main_window_missing"))?;
    let label = webview_label(&profile.id);
    let (position, size) = content_rect(app);

    if app.get_webview(&label).is_none() {
        let url: tauri::Url = HOME_URL.parse().expect("URL muse.ai valid");
        let mut builder = WebviewBuilder::new(&label, WebviewUrl::External(url));

        #[cfg(any(windows, target_os = "macos"))]
        {
            builder = builder.profile_identifier(profile_identifier(&profile.id));
        }
        builder = with_profile_data_dir(builder, store, profile)?;

        // window.open (mis. connect connector/MCP) dicegat script
        // popup_open.js: halaman menerima objek jendela palsu yang
        // tidak null, URL tujuannya diteruskan lewat host penanda
        // ke tab popup profil ini. Tanpa script itu jawaban Deny di
        // bawah membuat window.open mengembalikan null dan muse.ai
        // menampilkan "Please allow pop-ups and try again".
        builder = builder.initialization_script(POPUP_OPEN_SCRIPT);

        // target=_blank / window.open yang lolos script membuka tab
        // popup di dalam profil ini: lapisan webview di atas halaman
        // Muse dengan sesi yang sama, tanpa jendela OS baru dan
        // tanpa menimpa halaman Muse di belakangnya.
        let app_for_popup = app.clone();
        let profile_for_popup = profile.clone();
        builder = builder.on_new_window(move |url, _features| {
            if handle_popup_marker(&app_for_popup, &profile_for_popup, &url, false) {
                return tauri::webview::NewWindowResponse::Deny;
            }
            if matches!(url.scheme(), "http" | "https") {
                let app = app_for_popup.clone();
                let profile = profile_for_popup.clone();
                std::thread::spawn(move || {
                    let store = app.state::<ProfileStore>();
                    open_popup(&app, &store, &profile, url, false);
                });
            }
            tauri::webview::NewWindowResponse::Deny
        });

        // Navigasi main-frame ke host selain muse.ai/subdomainnya
        // (link demo dari chat tanpa target=_blank, redirect login)
        // tidak menimpa halaman Muse: dialihkan ke tab popup profil
        // yang sama, navigasi di webview utama ditolak, chat di
        // belakang utuh. Balik ke muse.ai diteruskan ke webview
        // utama (lihat on_navigation popup). Skema non-http(s)
        // ditolak aman; about:blank dibiarkan untuk internal halaman.
        let app_for_nav = app.clone();
        let profile_for_nav = profile.clone();
        builder = builder.on_navigation(move |url| {
            // Penanda window.open/close dari popup_open.js: buka/tutup
            // tab popup profil ini, navigasi penandanya dibatalkan
            // supaya halaman Muse tidak berpindah.
            if handle_popup_marker(&app_for_nav, &profile_for_nav, url, false) {
                return false;
            }
            if url.as_str() == "about:blank" {
                return true;
            }
            if !matches!(url.scheme(), "http" | "https") {
                return false;
            }
            if is_muse_host(url) {
                return true;
            }
            let app = app_for_nav.clone();
            let profile = profile_for_nav.clone();
            let target = url.clone();
            std::thread::spawn(move || {
                let store = app.state::<ProfileStore>();
                open_popup(&app, &store, &profile, target, true);
            });
            false
        });

        // Unduhan dari halaman Muse sendiri (host muse.ai, blob,
        // data) disimpan ke Downloads tanpa menimpa chat.
        builder = with_download_handler(builder, app.clone(), None);

        // Proxy per profil: proxy tersimpan yang tidak valid
        // menggagalkan pembuatan webview (fail-closed), tidak pernah
        // diam-diam membuka muse.ai lewat koneksi langsung.
        builder = with_profile_proxy(builder, profile)?;

        if let Err(e) = window.add_child(builder, position, size) {
            // Webview setengah jadi tidak boleh tertinggal menutupi
            // area konten dan menelan klik: tutup labelnya bila ada.
            if let Some(webview) = app.get_webview(&label) {
                let _ = webview.close();
            }
            let code = if profile.proxy_url.trim().is_empty() {
                "open_profile_failed"
            } else {
                "proxy_webview_failed"
            };
            return Err(err_code_detail(code, e));
        }
        // Zoom tersimpan profil ini diterapkan ke webview barunya;
        // sesi/identifier tidak berubah, hanya skala tampil.
        if let Some(webview) = app.get_webview(&label) {
            let _ = webview.set_zoom(sanitize_zoom(profile.zoom));
        }
    }
    Ok(())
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

/// Pulihkan UI setelah profil gagal dibuka: profil aktif sebelumnya
/// ditampilkan lagi + fokus, overlay tidak ditinggal menyala, popup
/// state disegarkan. Kegagalan satu profil tidak boleh mengunci
/// klik profil lain / area browser.
fn recover_after_open_failure(app: &AppHandle, store: &ProfileStore, failed_id: &str) {
    if let Some(webview) = app.get_webview(&webview_label(failed_id)) {
        let _ = webview.hide();
    }
    if let Some(webview) = app.get_webview(&popup_label(failed_id)) {
        let _ = webview.hide();
    }
    if !skill_mode(app) && !overlay_mode(app) {
        if let Some(active) = active_id(app).filter(|id| id != failed_id) {
            if let Some(webview) = app.get_webview(&webview_label(&active)) {
                let (position, size) = content_rect(app);
                place_webview(app, &webview, position, size);
                let _ = webview.show();
                let _ = webview.set_focus();
            }
            if let Some(webview) = app.get_webview(&popup_label(&active)) {
                let _ = webview.show();
            }
        }
    }
    let _ = store;
    emit_popup_state(app);
    notify_profiles_changed(app);
}

/// Aktifkan satu profil di area konten jendela utama: buat webview
/// anaknya bila belum ada, sembunyikan webview profil lain tanpa
/// menghancurkannya (keep-alive, tidak reload).
fn activate_profile(
    app: &AppHandle,
    store: &ProfileStore,
    profile: &Profile,
) -> Result<(), String> {
    let window = app
        .get_window(MAIN_LABEL)
        .ok_or_else(|| err_code("main_window_missing"))?;
    let label = webview_label(&profile.id);
    let (position, size) = content_rect(app);
    if let Err(e) = ensure_profile_webview(app, store, profile) {
        recover_after_open_failure(app, store, &profile.id);
        return Err(e);
    }

    // Mengaktifkan profil selalu keluar dari halaman Katalog Skill
    // (klik profil, deep link, profil baru, fallback hapus, install).
    set_skill_mode_state(app, false);
    // Tampilkan target DULU, baru sembunyikan yang lain: urutan lama
    // (hide semua -> show target) menyisakan frame kosong/kedip.
    // Rect hanya diubah bila berubah (place_webview), fokus hanya
    // sekali ke webview target.
    if let Some(webview) = app.get_webview(&label) {
        place_webview(app, &webview, position, size);
        if overlay_mode(app) {
            // Modal frontend sedang terbuka: jangan tampil di atasnya.
            let _ = webview.hide();
        } else {
            let _ = webview.show();
            let _ = webview.set_focus();
        }
    }
    // Popup profil ini (bila ada) tampil lagi di atas halamannya.
    if let Some(webview) = app.get_webview(&popup_label(&profile.id)) {
        let (popup_position, popup_size) = popup_rect(app);
        place_webview(app, &webview, popup_position, popup_size);
        if overlay_mode(app) {
            let _ = webview.hide();
        } else {
            let _ = webview.show();
            let _ = webview.set_focus();
        }
    }
    for other in store.snapshot() {
        if other.id != profile.id {
            if let Some(webview) = app.get_webview(&webview_label(&other.id)) {
                let _ = webview.hide();
            }
            // Popup profil lain ikut disembunyikan, tidak bocor tampil.
            if let Some(webview) = app.get_webview(&popup_label(&other.id)) {
                let _ = webview.hide();
            }
        }
    }

    *app.state::<ActiveProfile>()
        .0
        .lock()
        .expect("kunci profil aktif") = Some(profile.id.clone());
    emit_popup_state(app);
    let _ = window.set_title(&format!("{} — Rustiverse", profile.name));
    // Fokus jendela hanya bila belum fokus (deep link dari luar);
    // switch biasa tidak perlu fokus ganda setelah fokus webview.
    if !window.is_focused().unwrap_or(false) {
        focus_main(app);
    }
    notify_profiles_changed(app);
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
    let profile = Profile {
        id: rustiverse_core::make_profile_id(now_ms(), random_u64()),
        name,
        created_at_ms: now_ms(),
        proxy_url: String::new(),
        proxy_label: String::new(),
        proxy_country: String::new(),
        zoom: default_zoom(),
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
#[tauri::command]
fn rename_profile(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    id: String,
    name: String,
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

/// Buat ulang webview satu profil setelah proxynya berubah:
/// webview lama sudah ditutup pemanggil, di sini dibuat lagi dengan
/// profile_identifier/data_directory yang sama persis (sesi cookie
/// tetap) dan proxy baru. Di thread terpisah dengan jeda singkat
/// supaya teardown native webview lama (WebView2/WKWebView/
/// WebKitGTK) selesai sebelum label yang sama dipakai lagi. Profil
/// lain tidak disentuh; visibilitas mengikuti keadaan saat thread
/// jalan (profil aktif + bukan mode skill/overlay = tampil, selain
/// itu sembunyi), jadi pindah profil di tengah jeda tetap aman.
/// Profil yang keburu dihapus tidak dibuatkan webview lagi.
fn recreate_profile_webview(app: &AppHandle, profile_id: &str) {
    let app = app.clone();
    let profile_id = profile_id.to_string();
    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_millis(200));
        let store = app.state::<ProfileStore>();
        let Some(profile) = store.snapshot().into_iter().find(|p| p.id == profile_id) else {
            return;
        };
        match ensure_profile_webview(&app, &store, &profile) {
            Ok(()) => {
                if let Some(webview) = app.get_webview(&webview_label(&profile.id)) {
                    let (position, size) = content_rect(&app);
                    let _ = webview.set_position(position);
                    let _ = webview.set_size(size);
                    if active_id(&app).as_deref() == Some(profile.id.as_str())
                        && !skill_mode(&app)
                        && !overlay_mode(&app)
                    {
                        let _ = webview.show();
                        let _ = webview.set_focus();
                    } else {
                        let _ = webview.hide();
                    }
                }
            }
            Err(e) => {
                recover_after_open_failure(&app, &store, &profile.id);
                emit_profile_open_failed(&app, &profile.id, &e);
            }
        }
        emit_popup_state(&app);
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
/// titik-titik. Bila proxy berubah dan webview profil ini hidup,
/// popup-nya ditutup dan webview-nya dibuat ulang dengan sesi yang
/// sama; profil lain tidak disentuh.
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
        // Popup lama masih memakai proxy lama: tutup. Popup berikutnya
        // (connect/tes IP) dibuat dengan proxy baru.
        close_popup_for(&app, &updated.id);
        if let Some(webview) = app.get_webview(&webview_label(&updated.id)) {
            let _ = webview.close();
            recreate_profile_webview(&app, &updated.id);
        }
    }
    notify_profiles_changed(&app);
    Ok(profile_view(&app, &updated, active_id(&app).as_deref()))
}

/// URL yang boleh dibuka sebagai tab popup profil dari modal rute:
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

/// Buka URL allowlist (tes IP) sebagai tab popup profil
/// ini: profilnya diaktifkan dulu supaya popup terlihat, popup memakai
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
    open_popup(&app, &store, &profile, url, false);
    Ok(())
}

/// Navigasi webview profil aktif dari toolbar konten: kembali, maju,
/// muat ulang, atau pulang ke muse.ai (mis. setelah tautan eksternal
/// menavigasikan webview profil ini keluar dari Muse).
#[tauri::command]
fn webview_nav(app: AppHandle, action: String) -> Result<(), String> {
    // Di halaman Katalog Skill toolbar navigasi tidak berlaku; jangan
    // menggerakkan webview profil yang sedang disembunyikan.
    if skill_mode(&app) {
        return Ok(());
    }
    let Some(id) = active_id(&app) else {
        return Ok(());
    };
    // Saat tab popup terbuka, toolbar bekerja pada popup; beranda
    // menutup popup dan kembali ke halaman Muse di belakangnya.
    if app.get_webview(&popup_label(&id)).is_some() {
        if action == "home" {
            close_popup_for(&app, &id);
            if let Some(webview) = app.get_webview(&webview_label(&id)) {
                let _ = webview.set_focus();
            }
            return Ok(());
        }
        let webview = app.get_webview(&popup_label(&id)).expect("popup ada");
        return match action.as_str() {
            "back" => webview.eval("history.back()"),
            "forward" => webview.eval("history.forward()"),
            "reload" => webview.eval("location.reload()"),
            _ => return Err(err_code("nav_unknown")),
        }
        .map_err(|e| err_code_detail("nav_failed", e));
    }
    let Some(webview) = app.get_webview(&webview_label(&id)) else {
        return Ok(());
    };
    match action.as_str() {
        "back" => webview.eval("history.back()"),
        "forward" => webview.eval("history.forward()"),
        "reload" => webview.eval("location.reload()"),
        "home" => webview.navigate(HOME_URL.parse().expect("URL muse.ai valid")),
        _ => return Err(err_code("nav_unknown")),
    }
    .map_err(|e| err_code_detail("nav_failed", e))
}

/// Tutup tab popup profil aktif dari tombol ✕ bar tab frontend.
#[tauri::command]
fn close_popup(app: AppHandle) {
    if let Some(id) = active_id(&app) {
        close_popup_for(&app, &id);
        if let Some(webview) = app.get_webview(&webview_label(&id)) {
            let _ = webview.set_focus();
        }
    }
}

/// Tampilkan/sembunyikan halaman Katalog Skill frontend lokal di area
/// konten. Masuk mode skill menyembunyikan semua webview profil tanpa
/// menghancurkannya (keep-alive, sesi dan halaman Muse utuh); keluar
/// mode skill menampilkan lagi webview profil aktif persis seperti
/// ditinggalkan. Profil aktif tidak pernah berubah di sini.
#[tauri::command]
fn set_skill_mode(app: AppHandle, store: State<'_, ProfileStore>, visible: bool) {
    if visible {
        for profile in store.snapshot() {
            if let Some(webview) = app.get_webview(&webview_label(&profile.id)) {
                let _ = webview.hide();
            }
            if let Some(webview) = app.get_webview(&popup_label(&profile.id)) {
                let _ = webview.hide();
            }
        }
        set_skill_mode_state(&app, true);
        emit_popup_state(&app);
        if let Some(window) = app.get_window(MAIN_LABEL) {
            let _ = window.set_title(skill_window_title(&app));
        }
    } else {
        set_skill_mode_state(&app, false);
        if let Some(id) = active_id(&app) {
            let (position, size) = content_rect(&app);
            if let Some(webview) = app.get_webview(&webview_label(&id)) {
                let _ = webview.set_position(position);
                let _ = webview.set_size(size);
                if overlay_mode(&app) {
                    let _ = webview.hide();
                } else {
                    let _ = webview.show();
                    let _ = webview.set_focus();
                }
            }
            if let Some(webview) = app.get_webview(&popup_label(&id)) {
                let (position, size) = popup_rect(&app);
                let _ = webview.set_position(position);
                let _ = webview.set_size(size);
                if overlay_mode(&app) {
                    let _ = webview.hide();
                } else {
                    let _ = webview.show();
                }
            }
            emit_popup_state(&app);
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
/// sedangkan webview muse.ai profil aktif adalah webview anak yang
/// menutupi area konten — tanpa ini modal tertutup webview. Masuk
/// overlay menyembunyikan webview profil (tetap hidup, tanpa reload);
/// keluar overlay menampilkannya lagi persis seperti ditinggalkan,
/// kecuali sedang di halaman Katalog Skill. Profil aktif tidak berubah.
#[tauri::command]
fn set_overlay_mode(app: AppHandle, store: State<'_, ProfileStore>, visible: bool) {
    *app.state::<OverlayMode>()
        .0
        .lock()
        .expect("kunci mode overlay") = visible;
    if visible {
        for profile in store.snapshot() {
            if let Some(webview) = app.get_webview(&webview_label(&profile.id)) {
                let _ = webview.hide();
            }
            if let Some(webview) = app.get_webview(&popup_label(&profile.id)) {
                let _ = webview.hide();
            }
        }
        emit_popup_state(&app);
    } else if !skill_mode(&app) {
        if let Some(id) = active_id(&app) {
            let (position, size) = content_rect(&app);
            if let Some(webview) = app.get_webview(&webview_label(&id)) {
                let _ = webview.set_position(position);
                let _ = webview.set_size(size);
                let _ = webview.show();
            }
            if let Some(webview) = app.get_webview(&popup_label(&id)) {
                let (position, size) = popup_rect(&app);
                let _ = webview.set_position(position);
                let _ = webview.set_size(size);
                let _ = webview.show();
            }
            emit_popup_state(&app);
        }
    }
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

    // Tutup webview anak profil ini sebelum menghapus data sesi.
    let was_active = active_id(&app).as_deref() == Some(profile.id.as_str());
    close_popup_for(&app, &profile.id);
    if let Some(webview) = app.get_webview(&webview_label(&profile.id)) {
        let _ = webview.close();
    }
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

    // Hapus data sesi profil ini. Webview profil + popup sudah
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

/// Ekspor profil + pengaturan ke file JSON di folder Downloads:
/// `{app, schema_version, exported_at, settings:{theme, language},
/// profiles:[{name, label, country, proxy_url}]}`. Proxy diekspor
/// TANPA kredensial (`proxy_export`); sesi login, password, dan
/// kode/serial supporter tidak pernah ikut. Ditulis Rust (bukan
/// unduhan blob frontend) karena handler unduhan hanya terpasang di
/// webview profil/popup, bukan webview utama — file di Downloads
/// adalah jalur yang pasti tersimpan di semua OS. Nama file unik,
/// tidak menimpa ekspor lama.
#[tauri::command]
fn export_profiles(
    app: AppHandle,
    store: State<'_, ProfileStore>,
    theme: String,
    language: String,
    exported_at: String,
) -> Result<ExportResult, String> {
    // Pengaturan dari frontend divalidasi allowlist; nilai asing
    // jatuh ke default, bukan ikut tertulis apa adanya.
    let theme = if matches!(
        theme.as_str(),
        "pine" | "warm-paper" | "midnight-violet" | "mono-ink"
    ) {
        theme
    } else {
        "pine".to_string()
    };
    let language = if language == "id" { "id" } else { "en" }.to_string();
    let exported_at = exported_at.trim();
    if exported_at.is_empty()
        || exported_at.chars().count() > 64
        || exported_at.chars().any(|c| c.is_control())
    {
        return Err(err_code("export_invalid"));
    }
    let profiles = store.snapshot();
    let mut redacted_count = 0_usize;
    let exported: Vec<serde_json::Value> = profiles
        .iter()
        .map(|profile| {
            let (proxy_url, redacted) = proxy_export(&profile.proxy_url);
            if redacted {
                redacted_count += 1;
            }
            serde_json::json!({
                "name": profile.name,
                "label": profile.proxy_label,
                "country": profile.proxy_country,
                "proxy_url": proxy_url,
            })
        })
        .collect();
    let document = serde_json::json!({
        "app": "rustiverse",
        "schema_version": 1,
        "exported_at": exported_at,
        "settings": { "theme": theme, "language": language },
        "profiles": exported,
    });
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

/// Simpan zoom satu profil (persisten di profiles.json) dan terapkan
/// langsung ke webview profil + popup-nya bila hidup. Nilai di luar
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
    if let Some(webview) = app.get_webview(&webview_label(&id)) {
        let _ = webview.set_zoom(zoom);
    }
    if let Some(webview) = app.get_webview(&popup_label(&id)) {
        let _ = webview.set_zoom(zoom);
    }
    Ok(zoom)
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
            app.manage(ProfileStore::load(app_data));
            app.manage(ActiveProfile(Mutex::new(None)));
            app.manage(SkillMode(Mutex::new(false)));
            app.manage(OverlayMode(Mutex::new(false)));
            app.manage(Popups(Mutex::new(HashMap::new())));
            app.manage(Downloads(Mutex::new(HashMap::new())));
            app.manage(UiLang(Mutex::new("en".to_string())));

            // Webview profil mengikuti ukuran jendela: sidebar dan
            // toolbar tetap, area konten yang berubah.
            if let Some(window) = app.get_window(MAIN_LABEL) {
                let handle = app.handle().clone();
                window.on_window_event(move |event| {
                    if matches!(
                        event,
                        WindowEvent::Resized(_) | WindowEvent::ScaleFactorChanged { .. }
                    ) {
                        reposition_profile_webviews(&handle);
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
            open_profile,
            update_profile_route,
            open_profile_popup_url,
            delete_profile,
            webview_nav,
            close_popup,
            set_skill_mode,
            set_overlay_mode,
            open_external_url,
            export_profiles,
            set_profile_zoom,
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
        // Close tanpa token = window.close() halaman popup sendiri.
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
}
