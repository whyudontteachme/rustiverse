# KilatFrame CLI and troubleshooting

Requirements: Node.js 22.19+ and FFmpeg. The CLI runs through `npx`, so
there is nothing to install globally; scaffolded projects pin an exact
CLI version in `package.json` scripts (`dev`, `check`, `render`, `share`)
so they re-render identically over time.

## Commands

```sh
npx kilatframe init my-video         # scaffold a project (portrait available)
cd my-video
npx kilatframe check                 # lint + runtime + layout + motion + contrast
npx kilatframe snapshot --at 1,3,5   # PNG frames at those seconds
npx kilatframe preview               # live preview in the browser
npx kilatframe render                # render to MP4
npx kilatframe add <block>           # install a catalog block as editable source
npx kilatframe docs <topic>          # reference docs in the terminal, no network
```

- `check` is one command for lint, runtime, layout, motion, and contrast.
  Run it after every composition edit and fix all errors before
  rendering; review warnings before a long render. In the Rustiverse test
  it caught an empty first frame, text shown too briefly, and contrast
  problems before any render time was spent.
- `snapshot --at <seconds>` (or `--range START,END`, `--composition <id>`)
  writes PNG frames to look at. A passing check does not show how it
  looks — snapshot the moments you edited and read the frames.
- `preview` is the human-operated foreground Studio. For agent handoff use
  the background form and verify it is listening before giving the link:

  ```sh
  npx kilatframe preview --background
  npx kilatframe preview --status
  npx kilatframe preview --stop
  ```

- `docs <topic>` topics include `data-attributes`, `gsap`, `compositions`,
  `rendering`, `examples`, `troubleshooting`. Prefer it over guessing API
  details; it matches the pinned CLI version.
- Catalog: check for a ready-made block (transitions, overlays, titles,
  kinetic type, captions, charts, maps, 3D, camera moves) before
  hand-building a named visual. Blocks install as editable source under
  `compositions/`.

## Measured render behavior

Reference test: 18 seconds, 30 fps, 1080×1920, 540 frames, five scenes
(kinetic type, escalating label, chart, SVG prop + karaoke captions, end
card), music mixed from an `<audio>` element.

- Total render: about **104 seconds** on a 1.5-CPU VM without a GPU.
- Capture dominates: about 99 of the 104 seconds is headless-Chrome frame
  capture; encode and audio mix are the remainder.
- The same timeline rendered through Kilat3D took about 53 seconds of 3D
  frame rendering plus about 73 seconds of text compositing (about 127
  seconds total). KilatFrame's advantage is end-to-end efficiency for
  text-heavy motion graphics, not raw frame throughput.

## Troubleshooting

### Headless Chrome cache on small VMs

Symptom: render fails or stalls while preparing the browser, or complains
about cache space. The capture browser needs a private cache directory
whose parent is also private, with more than 512 MB free. On VMs where
`/tmp` is small (512 MB) or group-writable, point the caches at a roomier
private directory before rendering:

```sh
export HOME=/var/tmp/kilatframe-home
export TMPDIR=/var/tmp/kilatframe-tmp
mkdir -p "$HOME" "$TMPDIR"
npx kilatframe render
```

(If the engine build exposes a cache-dir environment variable, set that
too.) This was required on the Rustiverse test VM; on a normal desktop it
is not needed.

### Screenshot capture fallback

On some headless shells the fast BeginFrame capture path is unavailable
and the renderer falls back to screenshot capture, which is slower per
frame. The output is identical; only the time changes. Report which path
ran when quoting benchmarks, and do not compare a screenshot-capture time
against another engine's best path without saying so.

### Skill install permission errors

Installing agent skills globally can be refused when the home directory is
group-writable. Workarounds, in order: install project-locally from the
video project directory, or read the skill files from the repository and
follow the contract manually — the composition contract in
[composition-contract.md](composition-contract.md) is the part that must
not be improvised.

### Empty first frame

If frame zero is blank, the timeline was not seeked to 0 after building,
or the first scene's tweens start after 0 with `from` states applied
late. End the script with `tl.seek(0)` and give the opening scene content
that is visible at t=0. `check` flags this; trust it.

### Text shown too briefly

`check` warns when a text element's visible window is too short to read.
Lengthen `data-duration` or move the exit tween later; do not silence the
warning for hero text.
