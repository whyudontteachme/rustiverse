# YT Viral Clipper

Input: URL video YouTube. Output: 5-10 clip pendek 9:16 dari momen yang paling ramai berdasarkan sinyal audiens.

## Langkah
1. Cek `yt-dlp --version` dan `ffmpeg -version`. Kalau belum ada, pasang: `pip install -U yt-dlp` dan ffmpeg dari package manager (misalnya `apt-get install -y ffmpeg`).
2. Ambil metadata + komentar tanpa download video:
   `yt-dlp --skip-download --write-info-json --write-comments -o info "URL"`
3. Jalankan `python3 <folder skill ini>/scripts/rank_moments.py info.info.json 8` untuk daftar momen berperingkat.
4. Tampilkan daftar ke user (waktu mulai, skor, sinyal). Biarkan user setuju atau ubah.
5. Download video: `yt-dlp -f "bv*[height<=1080]+ba/b" -o src.mp4 "URL"`
6. Potong tiap momen (default 40 detik, mulai 4 detik sebelum puncak):
   `ffmpeg -ss START -i src.mp4 -t 40 -vf "crop=ih*9/16:ih,scale=1080:1920" -c:v libx264 -crf 20 -preset veryfast -c:a aac clip_N.mp4`

## Aturan
- Hanya clip footage yang diizinkan (milik user atau diizinkan campaign).
- Heatmap hanya ada kalau video punya cukup view. Kalau tidak ada, pakai komentar saja dan beri tahu user.
- Jangan janji pasti viral; ini peringkat sinyal audiens.
