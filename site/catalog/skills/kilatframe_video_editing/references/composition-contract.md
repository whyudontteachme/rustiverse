# KilatFrame composition contract

A KilatFrame composition is a single HTML file (plus local assets) that the
KilatFrame CLI previews in the browser and renders deterministically to
MP4. This contract is what makes the render frame-exact: the renderer
seeks the page to each frame time, so everything on screen must be a pure
function of time.

## Root element

```html
<div id="root" data-composition-id="main" data-start="0"
     data-duration="18" data-width="1080" data-height="1920">
  <!-- scenes, audio -->
</div>
```

- `data-composition-id` keys the registered timeline (below).
- `data-duration` is the composition length in seconds.
- `data-width` / `data-height` are the render canvas. Vertical default:
  1080×1920. Design at final pixel size; text sizes in the proven test
  composition run 40–170 px at this canvas.

## Timed elements

- Every timed element needs `data-start` (seconds) and `data-duration`
  (seconds). `data-start` is what marks an element as timed; visibility is
  keyed off it.
- Give timed visual elements `class="clip"`. The shared `.clip` CSS gives
  a scene its full-frame box (`position:absolute; inset:0;` plus flex
  centering); lint warns when a timed visual element lacks it.
- `data-track-index` is an optional Studio display lane. The render never
  reads it; keep scenes on lane 0 and audio on lane 1 for readability.

```html
<section id="s1" class="clip" data-start="0" data-duration="3.2" data-track-index="0">
  <div class="kicker">KILATFRAME</div>
  <div class="big"><span class="word" id="w1">HTML</span> ...</div>
</section>
<section id="s2" class="clip" data-start="3.2" data-duration="4.3" data-track-index="0">
  <div class="stat-label">TOTAL PENONTON</div>
  <div id="stat">1.250</div>
</section>
<audio id="music" data-start="0" data-duration="18" data-track-index="1"
       data-volume="0.7" src="assets/music.wav"></audio>
```

## The one paused timeline

Register exactly one paused root timeline per composition:

```js
const tl = gsap.timeline({ paused: true });
// tweens at absolute seconds:
tl.from("#w1", { y: 60, rotation: -4, duration: .45, ease: "back.out(1.8)" }, 0.25);
window.__timelines = window.__timelines || {};
window.__timelines["main"] = tl;
tl.seek(0);
```

Rules that break renders when ignored:

- The root timeline must be **paused**; the renderer seeks it frame by
  frame.
- Scene timelines manually added to the root must **not** be paused. A
  paused child does not advance when the root is seeked.
- Position every tween at an absolute second (the third argument), so the
  timeline reads as the storyboard.
- `tl.call(fn, null, t)` fires at an exact second when seeked through —
  use it for text swaps (count-up statistics) and caption word highlighting.
  Keep the callback idempotent and cheap; it runs during capture.
- End with `tl.seek(0)` so the first frame is the composed opening, never
  an empty stage.

## Determinism

- No `Date.now()`, no `Math.random()`, no network fetches, no wall-clock
  CSS animations that the seek cannot reproduce. If it cannot be seeked,
  it cannot be rendered.
- GSAP is the default animation adapter; CSS, Lottie, Three.js, Anime.js,
  and WAAPI adapters exist for seekable animation. Prefer GSAP unless a
  catalog block brings its own adapter.
- Pin library versions in the composition (e.g. a fixed GSAP CDN version)
  and the CLI version in `package.json`, so the project re-renders
  identically months later.

## Audio

- Music, voiceover, replacement audio, and detached audio: a separate
  `<audio>` element with `data-start`, `data-duration`, `data-volume`.
- Sound that belongs to footage stays on the `<video>`
  (`data-has-audio="true"`, no `muted`). Silent footage and b-roll:
  `muted`, `playsinline`.

## Sub-compositions

Reusable scenes live in `compositions/` and are referenced from the root:

```html
<div class="clip" data-start="5" data-duration="4"
     data-composition-src="compositions/chart.html"></div>
```

Each sub-composition registers its own paused timeline under its own
composition id. Catalog blocks install into `compositions/` as editable
source the same way.

## Proven scene patterns (from the Rustiverse test render)

The reference test is an 18-second, five-scene vertical composition:

1. **Kinetic type** — word spans staggered with `back.out`/`elastic.out`,
   then a slow scene `scale` drift.
2. **Count-up stat** — `tl.call` swaps the statistic text at 3.5 / 4.45 /
   5.4 / 6.35 s (e.g. 1.250 → 48.900), each swap with a `fromTo` scale pop.
3. **Chart** — bars grow via `scaleY` from `transformOrigin:"bottom"`,
   labels stagger in.
4. **SVG prop + karaoke captions** — rocket rises and sways
   (`yoyo`/`repeat`), caption words highlight one by one from 11.9 s.
5. **End card** — title pops in, slow drift to the final hold.

Copy the pattern, not the content: timing positions, ease choices, and the
call-based swaps are the reusable part.
