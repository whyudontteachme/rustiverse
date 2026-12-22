# Design System Rustiverse v2 — "Orbit Bengkel"

Satu identitas untuk APK Android dan website. Arah visualnya teknis dan
hangat: tinta pinus gelap, kertas hangat, teal sebagai aksen utama, rust
sebagai aksen kedua, label monospace huruf besar, dan tanda orbit tiga
cincin tumpang tindih sebagai logo. Bukan gradien ungu, bukan blob,
bukan kartu di dalam kartu, bukan mockup palsu.

## Token warna

| Token | Nilai | Pakai |
| --- | --- | --- |
| ink | `#10201C` | teks utama light, header, ikon latar |
| paper | `#F4EFE6` | latar light |
| surface | `#FFFCF5` | permukaan light |
| muted | `#4E5D56` | teks sekunder light |
| border | `#D8CFBC` | garis light |
| teal | `#0E7C6B` | aksi utama |
| teal-dark | `#0A5F52` | label dan tautan light |
| mint | `#7ED3B2` | aksen di atas ink/dark |
| rust | `#C75B39` | aksen kedua, badge, titik orbit |
| night | `#0E1714` | latar dark |
| surface-dark | `#182420` | permukaan dark |
| text-dark | `#EEF3EC` | teks utama dark |
| muted-dark | `#A9B8AE` | teks sekunder dark |
| border-dark | `#2E4038` | garis dark |
| warn-bg | `#FDF0DC` | latar peringatan light |
| warn-border | `#D9A441` | garis peringatan |
| warn-text | `#6B3A08` | teks peringatan light |

Palet avatar profil (urutan sama dengan `AVATAR_PALETTE` di core Rust,
teks di atasnya selalu ink `#10201C`):
`#7ED3B2 #F2B880 #F4D35E #A8C3E8 #E8A2B8 #B8D98A #D9B8E6 #F0A868`

## Tipografi

- Font sistem saja, tanpa font eksternal: sans untuk isi, monospace untuk
  label huruf besar dengan letter-spacing lebar.
- Judul aplikasi 28sp bold, judul kartu 18sp bold, isi 15-16sp,
  sekunder 13sp, label mono 11-12sp.
- Website memakai skala clamp yang sama karakternya: hero besar rapat,
  label mono, isi 1rem ke atas.

## Bentuk dan jarak

- Radius permukaan 18dp, tombol 14-16dp, chip 999dp.
- Jarak dasar kelipatan 4: padding layar 20dp, kartu 14dp, antar kartu 12dp.
- Touch target minimal 48dp, tombol utama 56dp, kartu profil minimal 76dp.
- Bayangan hanya di website sebagai offset datar 6px warna ink;
  di APK permukaan dibedakan garis tepi 1dp, bukan elevasi berat.

## Logo

Tiga cincin tumpang tindih (mint, rust, paper) dengan titik rust di tengah:
banyak akun, satu orbit. Dipakai di ikon aplikasi, header APK, header
website, dan empty state. Ilustrasi antarmuka di website wajib diberi
keterangan "ilustrasi, bukan screenshot".

## Kejujuran permukaan

- Tidak ada form password sendiri, tidak ada screenshot karangan.
- Status yang belum teruji (login WebView di perangkat asli, isolasi sesi)
  ditulis apa adanya di aplikasi, website, dan README.
- Website menyatakan batasnya: login multi akun tidak bisa jalan di
  halaman web karena browser hanya punya satu tempat sesi per situs.
