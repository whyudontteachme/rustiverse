---
name: ffmpeg
description: Panduan memakai FFmpeg untuk konversi, potong, dan olah audio/video lewat command line dengan aman.
---

# FFmpeg

> Entri katalog Rustiverse: panduan ringkas yang ditulis untuk katalog ini. Sumber resmi: https://github.com/FFmpeg/FFmpeg — lisensi: LGPL-2.1+ / GPL.

FFmpeg adalah tool command line untuk merekam, mengonversi, dan mengolah audio/video.

## Cara pakai untuk Muse
- Susun perintah ffmpeg yang jelas: input, filter, codec, output. Jelaskan tiap flag yang tidak umum.
- Pakai build resmi dari ffmpeg.org atau package manager OS user; jangan unduh binary dari situs acak.
- Jangan menimpa file asli user tanpa konfirmasi; tulis output ke nama file baru.
- Lisensi: sebagian besar LGPL-2.1+, sebagian komponen GPL; perhatikan bila mendistribusikan ulang binary.
- Untuk pekerjaan berulang, sarankan script kecil yang bisa ditinjau user sebelum dijalankan.
