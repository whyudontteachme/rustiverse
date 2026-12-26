# KilatFrame examples

Real output rendered with KilatFrame by Rustiverse — not a mockup.

- `example-frames.jpg` — key frames from the finished 18-second test
  composition (1080×1920, 30 fps): kinetic type "HTML JADI VIDEO", an
  escalating red price label (Rp500 → Rp500 JUTA) with a TING! flash,
  an animated bar chart, an SVG rocket with word-by-word karaoke
  captions, and the end card. One HTML file, one paused GSAP timeline,
  music mixed from an `<audio>` element.
- `kilatframe-vs-kilat3d.jpg` — the same timeline rendered by KilatFrame
  (flat HTML) and by Kilat3D (3D scene + text compositing), frames at
  identical timestamps.

Benchmark on the test timeline (540 frames, 1080×1920, 1.5-CPU VM, no
GPU): KilatFrame about 104 s end-to-end, capture-dominated. Kilat3D
about 53 s of 3D frame rendering + about 73 s of text compositing, about
127 s total. KilatFrame wins for kinetic type and captions; Kilat3D wins
for 3D story scenes.

## Bahasa Indonesia

Hasil nyata yang dirender dengan KilatFrame by Rustiverse — bukan mockup.
`example-frames.jpg` berisi frame kunci komposisi uji 18 detik
(1080×1920, 30 fps): kinetic type "HTML JADI VIDEO", label harga merah
membesar (Rp500 → Rp500 JUTA) dengan kilatan TING!, grafik batang
animasi, roket SVG dengan subtitle karaoke kata per kata, dan kartu
penutup — satu file HTML, satu timeline GSAP paused, musik dari elemen
`<audio>`. `kilatframe-vs-kilat3d.jpg` membandingkan timeline yang sama
dirender KilatFrame (HTML flat) dan Kilat3D (scene 3D + compositing
teks) pada timestamp identik. Benchmark 540 frame di VM 1,5 CPU tanpa
GPU: KilatFrame sekitar 104 detik ujung-ke-ujung; Kilat3D sekitar 53
detik render 3D + 73 detik compositing teks, total sekitar 127 detik.
