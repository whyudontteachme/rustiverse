# Kilat3D Video Editing

[English](#english) | [Bahasa Indonesia](#bahasa-indonesia)

## English

**Fast vertical animation rendering without a GPU.**

Kilat3D by Rustiverse is an engine for vertical animated video production:
a choreographable perspective camera, Three.js-style lighting, and a fast
compositing pipeline, all running on an ordinary CPU through Node/WASM.
Official repository: https://github.com/whyudontteachme/kilat3d
This package is its Muse skill: a purely technical render and editing
playbook, with no assumptions about content, characters, or visual style.

![Kilat3D lighting comparison](examples/lighting-comparison.jpg)

*Real Kilat3D output: the same frame plain (left) and with Kilat3D lighting (right). More in [`examples/`](examples/) — key frames and benchmarks.*

### What Kilat3D gives you

- **A perspective camera in the Node/WASM API** via `exportCameraPngBytes`:
  eye position, target, up, FOV, and resolution up to 2048 per side, so
  the camera can move (push-in, pan, orbit) per frame from JavaScript.
- **Optional Three.js-style lighting** via `camera.lighting`:
  colored hemisphere, key light, fill, point light with falloff,
  PCF shadow mapping, and ACES tone mapping with exposure.
- **Optional FXAA** via `antialias: true`, off by default because it is
  measurably expensive.
- **A vertical video pipeline**: direct 1080×1920 rendering, parallel
  workers, subtitle and audio compositing, and a verification checklist.

All options are additive and backward compatible: without `camera`, render
behavior stays the default; without `camera.lighting`, the default
studio rig is still used.

### Contents

| File | Purpose |
|---|---|
| `SKILL.md` | Main skill instructions: camera routes, choreography, lighting, editing, verification |
| `skill.yaml` | Skill metadata for Muse |
| `references/engine-setup.md` | Install Kilat3D from the official repository, build the WASM, camera and lighting API schemas |
| `references/camera-and-lighting.md` | Camera choreography recipe and proven warm lighting parameters |
| `references/customization.md` | Free-to-change versus locked parameters, plus fast/balanced/cinematic presets |
| `references/pipeline-checklist.md` | Checklist before rendering, compositing, and final verification |
| `patches/kilat3d-fork.patch` | Change history of the Kilat3D customization, GPL-3.0 (not an install step) |
| `examples/` | Real rendered example: frames, lighting comparison, playable MP4 |

### Installing the skill in Muse

Get the skill from the official Kilat3D repository
(https://github.com/whyudontteachme/kilat3d) or this package's ZIP, then
copy the `kilat3d_video_editing` folder into `~/workspace/custom-skills/`
(or extract the ZIP there). The skill activates automatically because
`include_in_prompt: true` is set in `skill.yaml`.

### Installing the Kilat3D engine

In short; full details are in `references/engine-setup.md`:

```sh
git clone https://github.com/whyudontteachme/kilat3d.git
cd kilat3d
rustup target add wasm32-unknown-unknown
npm run build:wasm
```

The repository already contains the full Kilat3D customization — no patch
step. The WASM build happens only once at the start and takes several
minutes. After that, frames are rendered from Node via
`exportCameraPngBytes`.

### Usage

Ask Muse to render or edit a video with Kilat3D, for example:

English prompts:

- "Render a 60-second vertical video with Kilat3D, slow push-in camera,
  warm lighting."
- "Edit this scene with Kilat3D using the fast preset first for a draft."
- "Compare a plain Kilat3D render against a lit one on the same timeline."

Indonesian prompts:

- "Render video vertikal 60 detik pakai Kilat3D, kamera push-in pelan,
  lighting hangat."
- "Edit scene ini pakai Kilat3D preset cepat dulu buat draft."
- "Bandingkan render Kilat3D polos lawan ber-lighting pada timeline yang
  sama."

The flow: lock duration and script, calculate the frame count, test one
frame for framing and lighting, render frames with parallel workers,
composite subtitles and audio, then verify the final file and its key
frames.

### Customization: free versus locked

| Free to change | Locked for speed and identity |
|---|---|
| FOV, camera choreography | The C+A route as the standard |
| Lighting color, intensity, direction | Direct rendering at final resolution, no silent upscaling |
| Shadow map, bias, radius, strength | Additive, backward-compatible options |
| Exposure, resolution, fps | FXAA off by default |
| Subtitle style, vignette, grading | Measured benchmarks before speed claims |
| FXAA on, at its measured cost | Render time reported separately from compositing |

Full guidance and presets are in `references/customization.md`.

### Benchmarks

Same timeline, 557 frames, 1.5-CPU VM without a GPU, four workers:

| Route | Render time |
|---|---|
| Orthographic fallback without Kilat3D camera API | ±83 seconds |
| Kilat3D plain perspective camera | ±86 seconds |
| Kilat3D camera + full lighting | ±172 seconds |
| Per-frame GLB pipeline into Three.js (total) | ±462 seconds |

Full lighting roughly doubles the plain render time and stays far below the
GLB pipeline. These numbers are a starting reference, not a promise;
re-measure on your own machine before claiming speed.

### Suggested repository structure

This skill folder at the repository root, for example:

```text
kilat3d-video-editing/
├── README.md
├── SKILL.md
├── skill.yaml
├── references/
│   ├── engine-setup.md
│   ├── camera-and-lighting.md
│   ├── customization.md
│   └── pipeline-checklist.md
└── patches/
    └── kilat3d-fork.patch
```

### License and attribution

Kilat3D is based on [Sculta](https://github.com/wrong-nebula/sculta) by its
original author, customized by Rustiverse. Kilat3D and its patch remain open
under the same license as the base engine, GPL-3.0; the source and patch in
this package may be used, modified, and distributed under its terms.

---

## Bahasa Indonesia

**Render animasi vertikal cepat tanpa GPU.**

Kilat3D by Rustiverse adalah engine untuk produksi video animasi vertikal:
kamera
perspektif yang bisa dikoreografikan (push-in, pan, orbit per frame dari
JavaScript lewat `exportCameraPngBytes`), pencahayaan opsional ala Three.js
lewat `camera.lighting` (hemisphere, key, fill, point light, shadow mapping
PCF, tone mapping ACES), FXAA opsional yang mati secara default, dan
pipeline compositing cepat, semuanya berjalan di CPU biasa lewat Node/WASM.
Paket ini adalah skill Muse-nya: playbook teknik render dan editing yang
murni, tanpa asumsi isi, tokoh, atau gaya visual tertentu, lengkap dengan
Repo resminya: https://github.com/whyudontteachme/kilat3d — engine di sana
sudah termasuk semua kustomisasi Kilat3D, tanpa langkah patch. Semua opsi
bersifat aditif dan kompatibel mundur: tanpa `camera`, perilaku render
tetap bawaan; tanpa `camera.lighting`, rig studio bawaan tetap dipakai.
Benchmark terukur pada timeline 557 frame, VM 1,5 CPU tanpa GPU, empat
worker: kamera perspektif polos ±86 detik, kamera + lighting lengkap
±172 detik, jauh di bawah pipeline GLB per frame ke Three.js ±462 detik
total.

### Cara install skill di Muse

Ambil skill-nya dari repo resmi Kilat3D
(https://github.com/whyudontteachme/kilat3d) atau ZIP paket ini, lalu salin
folder `kilat3d_video_editing` ke `~/workspace/custom-skills/` (atau ekstrak
ZIP-nya ke sana). Skill aktif otomatis karena `include_in_prompt: true` di
`skill.yaml`. Untuk engine-nya:

```sh
git clone https://github.com/whyudontteachme/kilat3d.git
cd kilat3d
rustup target add wasm32-unknown-unknown
npm run build:wasm
```

Detail lengkap ada di `references/engine-setup.md` (bahasa Inggris).

### Cara pakai

Minta Muse merender atau mengedit video dengan Kilat3D, misalnya:

- "Render video vertikal 60 detik pakai Kilat3D, kamera push-in pelan,
  lighting hangat."
- "Edit scene ini pakai Kilat3D preset cepat dulu buat draft."
- "Bandingkan render Kilat3D polos lawan ber-lighting pada timeline yang
  sama."

Alurnya: kunci durasi dan naskah, hitung jumlah frame, uji satu frame
framing dan lighting, render frame dengan worker paralel, composite
subtitle dan audio, lalu verifikasi file final dan frame kuncinya.

### Kustomisasi: yang bebas vs yang dikunci

| Bebas diubah | Dikunci demi kecepatan dan identitas |
|---|---|
| FOV, koreografi kamera | Jalur C+A sebagai standar |
| Warna, intensitas, arah lighting | Render langsung resolusi final, tanpa upscale diam-diam |
| Shadow map, bias, radius, strength | Opsi aditif dan kompatibel mundur |
| Exposure, resolusi, fps | FXAA mati secara default |
| Gaya subtitle, vignette, grading | Benchmark terukur sebelum klaim kecepatan |
| FXAA menyala, dengan biaya terukur | Waktu render dilaporkan terpisah dari compositing |

Panduan lengkap dan preset cepat/seimbang/sinematik ada di
`references/customization.md` (bahasa Inggris).

### Atribusi dan lisensi

Kilat3D berbasis [Sculta](https://github.com/wrong-nebula/sculta) karya
pembuat aslinya, dikustomisasi Rustiverse. Kilat3D dan patch-nya tetap
terbuka dengan lisensi yang sama seperti engine dasarnya, GPL-3.0; source
dan patch di paket ini boleh dipakai, diubah, dan didistribusikan mengikuti
ketentuannya.
