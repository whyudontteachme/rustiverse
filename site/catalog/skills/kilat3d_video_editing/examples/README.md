# Kilat3D examples

Real output rendered with Kilat3D by Rustiverse — not a mockup.

- `lighting-comparison.jpg` — the same frame rendered plain (left) and with
  Kilat3D lighting (right): hemisphere + warm key/fill/point lights, PCF
  shadow mapping, ACES tone mapping.
- `example-frames.jpg` — hook, escalation, and punchline frames.

Benchmark on the original timeline (557 frames, 1080x1920, 4 workers, CPU
only): plain render about 86 s, full Kilat3D lighting about 172 s, versus
about 462 s for a GLB + Three.js pipeline on the same machine.

## Bahasa Indonesia

Hasil nyata yang dirender dengan Kilat3D by Rustiverse — bukan mockup. `lighting-comparison.jpg` membandingkan frame yang sama tanpa lighting dan dengan lighting Kilat3D, `example-frames.jpg` berisi frame hook, eskalasi, dan punchline. Benchmark 557 frame 1080x1920 CPU saja: render polos sekitar 86 detik, lighting penuh sekitar 172 detik, pipeline GLB + Three.js sekitar 462 detik.
