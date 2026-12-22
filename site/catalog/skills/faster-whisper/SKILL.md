---
name: faster-whisper
description: Panduan memakai faster-whisper (SYSTRAN) untuk transkripsi audio lokal yang cepat dengan CTranslate2.
---

# faster-whisper

> Entri katalog Rustiverse: panduan ringkas yang ditulis untuk katalog ini. Sumber resmi: https://github.com/SYSTRAN/faster-whisper — lisensi: MIT.

faster-whisper adalah implementasi Whisper dari SYSTRAN berbasis CTranslate2, lebih cepat dan hemat memori dari implementasi aslinya.

## Cara pakai untuk Muse
- Pasang dari PyPI resmi (`pip install faster-whisper`) di virtual environment user.
- Pilih ukuran model sesuai RAM/VRAM; model diunduh dari Hugging Face resmi SYSTRAN.
- Audio user diproses lokal; jangan unggah rekaman pribadi ke layanan luar tanpa izin eksplisit.
- Hasil transkripsi bisa salah pada nama/istilah; sarankan user memeriksa bagian penting.
