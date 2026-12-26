# KilatFrame Video Editing

[English](#english) | [Bahasa Indonesia](#bahasa-indonesia)

## English

**Write HTML. Render vertical motion graphics to MP4.**

KilatFrame by Rustiverse is the HTML-to-video lane for vertical animated
video production: one HTML file with CSS and seekable GSAP animation,
previewed in the browser and rendered deterministically to MP4 — kinetic
typography, karaoke captions, escalating labels, charts, and overlays with
sharp native text and no build step.
Official repository: https://github.com/whyudontteachme/kilatframe
This package is its Muse skill: a purely technical render and editing
playbook, with no assumptions about content, characters, or visual style.

![KilatFrame example frames](examples/example-frames.jpg)

*Real KilatFrame output: key frames from the finished 18-second test
composition — kinetic type, escalating price label, chart, karaoke
captions, end card. More in [`examples/`](examples/), including the
same-timeline comparison against Kilat3D.*

### What KilatFrame gives you

- **HTML-native compositions**: scenes are timed elements
  (`class="clip"` + `data-start`/`data-duration`) animated by one paused,
  seekable GSAP timeline registered on `window.__timelines`. The same
  input renders the same frames, every time.
- **Sharp text by construction**: kinetic type and word-by-word karaoke
  captions are native HTML text — no compositing pass, no rasterized
  subtitles.
- **A check-and-snapshot loop**: `check` runs lint, runtime, layout,
  motion, and contrast in one command; `snapshot` renders PNG frames to
  review before committing to a full render.
- **A catalog of ready-made blocks**: transitions, overlays, titles,
  captions, charts, and more, installed as editable source.
- **Measured speed**: the 18-second, 540-frame, 1080×1920 reference
  composition rendered end-to-end in about 104 seconds on a 1.5-CPU VM
  without a GPU. The same timeline through Kilat3D took about 127 seconds
  (53 s of 3D rendering + 73 s of text compositing) — KilatFrame is the
  motion-graphics lane, Kilat3D the 3D-story lane.

### Contents

| File | Purpose |
|---|---|
| `SKILL.md` | Main skill instructions: contract, motion patterns, CLI workflow, verification |
| `skill.yaml` | Skill metadata for Muse |
| `references/composition-contract.md` | The HTML composition contract: timed elements, the paused timeline, determinism, proven scene patterns |
| `references/cli-and-troubleshooting.md` | Scaffold/check/snapshot/preview/render commands, measured render behavior, VM troubleshooting |
| `references/customization.md` | Free-to-change versus locked parameters, KilatFrame-versus-Kilat3D decision table, presets |
| `references/pipeline-checklist.md` | Checklist before writing, checking, rendering, and final verification |
| `examples/` | Real rendered example: key frames and the KilatFrame-versus-Kilat3D comparison |

### Installing the skill in Muse

Get the skill from the official KilatFrame repository
(https://github.com/whyudontteachme/kilatframe) or this package's ZIP,
then copy the `kilatframe_video_editing` folder into
`~/workspace/custom-skills/` (or extract the ZIP there). The skill
activates automatically because `include_in_prompt: true` is set in
`skill.yaml`.

### Installing the KilatFrame engine

In short; full details are in `references/cli-and-troubleshooting.md`.
Requirements: Node.js 22.19+ and FFmpeg.

```sh
git clone https://github.com/whyudontteachme/kilatframe.git
cd kilatframe
npx kilatframe init my-video
cd my-video
npx kilatframe check
npx kilatframe render
```

The repository already contains the full KilatFrame edition — no patch
step. Projects pin an exact CLI version in `package.json` so they
re-render identically over time.

### Usage

Ask Muse to render or edit a video with KilatFrame, for example:

English prompts:

- "Make a 15-second vertical KilatFrame video: kinetic title, a price
  label that escalates with a TING! each step, and karaoke captions."
- "Render this chart as a KilatFrame composition, bars growing one by
  one, 1080×1920."
- "Port this Kilat3D timeline to KilatFrame and compare the render times
  on the same frames."

### Attribution and license

KilatFrame is the Rustiverse edition based on
[HyperFrames](https://github.com/heygen-com/hyperframes) by HeyGen,
used under the Apache License 2.0. The KilatFrame name, skill, examples,
and benchmarks are Rustiverse's; the underlying engine remains
Apache-2.0, with upstream attribution preserved. Internal command and
API names may still carry their upstream spelling.

---

## Bahasa Indonesia

**Tulis HTML. Render motion graphics vertikal jadi MP4.**

KilatFrame by Rustiverse adalah jalur HTML-ke-video untuk produksi video
animasi vertikal: satu file HTML dengan CSS dan animasi GSAP yang bisa
di-seek, di-preview di browser dan dirender deterministik jadi MP4 —
kinetic typography, subtitle karaoke, label yang membesar, grafik, dan
overlay dengan teks native yang tajam, tanpa build step.
Repo resmi: https://github.com/whyudontteachme/kilatframe
Paket ini adalah skill Muse-nya: panduan teknis render dan editing
murni, tanpa asumsi soal konten, karakter, atau style visual.

![Frame contoh KilatFrame](examples/example-frames.jpg)

*Hasil nyata KilatFrame: frame kunci dari komposisi uji 18 detik —
kinetic type, label harga membesar, grafik, subtitle karaoke, kartu
penutup. Selengkapnya di [`examples/`](examples/), termasuk perbandingan
timeline yang sama lawan Kilat3D.*

### Yang KilatFrame berikan

- **Komposisi native HTML**: adegan adalah elemen berwaktu
  (`class="clip"` + `data-start`/`data-duration`) yang dianimasikan satu
  timeline GSAP paused yang terdaftar di `window.__timelines`. Input yang
  sama selalu menghasilkan frame yang sama.
- **Teks tajam dari konstruksinya**: kinetic type dan subtitle karaoke
  kata per kata adalah teks HTML native — tanpa compositing, tanpa
  subtitle hasil raster.
- **Loop check dan snapshot**: `check` menjalankan lint, runtime, layout,
  motion, dan kontras dalam satu perintah; `snapshot` merender frame PNG
  untuk direview sebelum render penuh.
- **Katalog blok siap pakai**: transisi, overlay, judul, caption, grafik,
  dan lainnya, terinstall sebagai source yang bisa diedit.
- **Kecepatan terukur**: komposisi referensi 18 detik, 540 frame,
  1080×1920 selesai render ujung-ke-ujung sekitar 104 detik di VM 1,5 CPU
  tanpa GPU. Timeline yang sama lewat Kilat3D sekitar 127 detik (53 detik
  render 3D + 73 detik compositing teks) — KilatFrame jalur motion
  graphics, Kilat3D jalur cerita 3D.

### Isi paket

| File | Kegunaan |
|---|---|
| `SKILL.md` | Instruksi utama skill: kontrak, pola motion, alur CLI, verifikasi |
| `skill.yaml` | Metadata skill untuk Muse |
| `references/composition-contract.md` | Kontrak komposisi HTML: elemen berwaktu, timeline paused, determinisme, pola adegan terbukti |
| `references/cli-and-troubleshooting.md` | Perintah scaffold/check/snapshot/preview/render, perilaku render terukur, troubleshooting VM |
| `references/customization.md` | Parameter bebas diubah vs dikunci, tabel keputusan KilatFrame vs Kilat3D, preset |
| `references/pipeline-checklist.md` | Checklist sebelum menulis, check, render, dan verifikasi akhir |
| `examples/` | Contoh hasil render nyata: frame kunci dan perbandingan KilatFrame vs Kilat3D |

### Cara install skill di Muse

Ambil skill dari repo resmi KilatFrame
(https://github.com/whyudontteachme/kilatframe) atau ZIP paket ini, lalu
salin folder `kilatframe_video_editing` ke `~/workspace/custom-skills/`
(atau ekstrak ZIP-nya di sana). Skill aktif otomatis karena
`include_in_prompt: true` di `skill.yaml`.

### Cara install engine KilatFrame

Singkatnya; detail lengkap di `references/cli-and-troubleshooting.md`.
Syarat: Node.js 22.19+ dan FFmpeg.

```sh
git clone https://github.com/whyudontteachme/kilatframe.git
cd kilatframe
npx kilatframe init my-video
cd my-video
npx kilatframe check
npx kilatframe render
```

Repo tersebut sudah berisi edisi KilatFrame lengkap — tanpa langkah
patch. Project mem-pin versi CLI persis di `package.json` agar hasil
render-nya identik dari waktu ke waktu.

### Cara pakai

Minta Muse merender atau mengedit video dengan KilatFrame, misalnya:

Contoh prompt Bahasa Indonesia:

- "Bikin video vertikal KilatFrame 15 detik: judul kinetic, label harga
  yang membesar dengan TING! tiap tahap, dan subtitle karaoke."
- "Render grafik ini sebagai komposisi KilatFrame, batangnya tumbuh satu
  per satu, 1080×1920."
- "Porting timeline Kilat3D ini ke KilatFrame dan bandingkan waktu
  render-nya pada frame yang sama."

### Atribusi dan lisensi

KilatFrame adalah edisi Rustiverse berbasis
[HyperFrames](https://github.com/heygen-com/hyperframes) by HeyGen,
dipakai di bawah Apache License 2.0. Nama KilatFrame, skill, contoh, dan
benchmark adalah milik Rustiverse; engine di bawahnya tetap Apache-2.0
dengan atribusi upstream dipertahankan. Nama perintah dan API internal
mungkin masih memakai ejaan upstream-nya.
