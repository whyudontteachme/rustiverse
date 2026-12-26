# KilatFrame customization: free versus locked

KilatFrame locks the render contract, not the design. Like a font: write
any words you want, the letterforms — here, the timing and determinism
rules — stay the same.

## Free to change

- **Canvas**: resolution, fps, aspect ratio (vertical 1080×1920 default).
- **Timing**: scene boundaries, tween positions, durations, easing curves.
- **Design**: colors, gradients, typography, layout, label and chart
  styling, SVG props, brand identity of the composition.
- **Captions**: karaoke word timing, highlight color, size, position,
  speaker labels.
- **Catalog blocks**: install, restyle, or replace ready-made transitions,
  overlays, titles, charts, and caption styles; they arrive as editable
  source.
- **Audio**: music, voiceover, sound effects, mix volumes, detached versus
  footage-attached sound.
- **Animation adapter**: GSAP by default; CSS, Lottie, Three.js, Anime.js,
  or WAAPI where a block or effect needs it, as long as it stays seekable.

## Locked by the contract

- Timed elements carry `data-start` + `data-duration`; timed visuals carry
  `class="clip"`.
- Exactly one paused root timeline per composition, registered on
  `window.__timelines` under the composition id; child scene timelines
  are not paused.
- Deterministic logic only: no `Date.now()`, no `Math.random()`, no
  network fetches during render.
- `check` passes and snapshot frames are reviewed before a full render.
- CLI and library versions are pinned per project; upgrades are deliberate
  and re-verified, never silent.
- Benchmarks are quoted with frame count, resolution, machine, and capture
  path; comparisons render the same timeline on both engines.

Changing design and timing is expected. Breaking the contract means the
render is no longer frame-exact — that is leaving KilatFrame, not
customizing it.

## KilatFrame or Kilat3D?

| Need | Choose | Why |
|---|---|---|
| Kinetic type, titles, end cards | KilatFrame | Native HTML text, sharp at any size, one file to edit |
| Karaoke captions, subtitles | KilatFrame | Word spans + timeline calls; no compositing pass |
| Stat callouts, charts, infographics | KilatFrame | Divs and SVG animated seekably; catalog blocks exist |
| Explainers, overlays, product motion | KilatFrame | Flat design is the native medium |
| 3D characters and story scenes | Kilat3D | Volume, shading, camera parallax; faster 3D frames |
| Camera moves through a 3D room | Kilat3D | Native perspective camera with choreography |
| 3D scene + heavy captions | Both | Render 3D in Kilat3D, bring frames in as media, caption in KilatFrame |

Measured reference (same 18 s / 540-frame / 1080×1920 timeline, 1.5-CPU
VM, no GPU): KilatFrame about **104 s** end-to-end; Kilat3D about 53 s of
3D rendering + about 73 s of text compositing = about **127 s**. Kilat3D's
frame engine is faster; KilatFrame removes the compositing bottleneck for
text-heavy work.

## Presets

- **Fast**: 1080×1920, 30 fps, simple gradients, catalog blocks, minimal
  full-frame shadows. The reference test composition is this preset.
- **Balanced**: richer gradients and shadows, more scenes, SVG props with
  continuous sway/flicker. Watch capture time; it dominates.
- **Cinematic**: shader transitions and 3D catalog blocks, longer holds.
  Measure a 3-second beat before committing; capture cost per frame is
  the number that decides.
