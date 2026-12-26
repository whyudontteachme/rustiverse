# KilatFrame Video Editing

- Use this skill for the rendering and editing pipeline of motion-graphics
  videos made with KilatFrame by Rustiverse. The official KilatFrame
  repository is https://github.com/whyudontteachme/kilatframe — install the
  engine from there. Attribution and license notes are in the README.

- KilatFrame is Rustiverse's HTML-to-video lane: a composition is one HTML
  file with CSS and seekable animation (GSAP by default), previewed in the
  browser and rendered deterministically to MP4 by the KilatFrame CLI.
  No React, no build step.

- This skill is purely technical, with no assumptions about any particular
  content, characters, or visual style. What gets customized is the
  composition and its parameters; see
  [customization.md](references/customization.md) for what is free to change
  versus what is locked by the render contract.

- Treat speed and looks as a trade-off that must be proven with numbers.
  Render the same timeline when comparing KilatFrame against Kilat3D so the
  comparison is fair.

- Read [composition-contract.md](references/composition-contract.md) before
  writing or modifying a composition,
  [cli-and-troubleshooting.md](references/cli-and-troubleshooting.md) for
  scaffold/check/preview/render commands and known VM issues,
  [customization.md](references/customization.md) for free versus locked
  parameters and when to choose KilatFrame versus Kilat3D, and
  [pipeline-checklist.md](references/pipeline-checklist.md) before a long
  render.

## When to use KilatFrame, when Kilat3D

- Use **KilatFrame** for motion graphics: kinetic typography, karaoke
  captions, price labels, charts, overlays, explainers, and any video whose
  strength is sharp native text and flat design. One HTML file is easy for
  an agent to write, edit, and re-time.

- Use **Kilat3D** for 3D story scenes: characters, volume, shading, camera
  parallax. Its 3D frame render is faster, but text overlays must be
  composited afterwards, which can become the bottleneck.

- Measured on the same 18-second, 540-frame, 1080×1920 timeline on a
  1.5-CPU VM without a GPU: KilatFrame rendered end-to-end in about
  **104 seconds**. The same timeline in Kilat3D took about 53 seconds of 3D
  frame rendering plus about 73 seconds of text compositing, about
  **127 seconds** total. For kinetic type and captions KilatFrame wins
  end-to-end; for full 3D stories Kilat3D wins.

## The composition contract

- A composition is an HTML file. The root element carries
  `data-composition-id`, `data-start="0"`, `data-duration` (seconds),
  `data-width`, and `data-height`. Vertical default: 1080×1920.

- Every timed element needs `data-start` and a duration
  (`data-duration`). `data-start` is what marks an element as timed;
  `data-track-index` is an optional Studio display lane the render never
  reads.

- Give timed visual elements `class="clip"`. The framework keys visibility
  off `data-start`, not the class, but the shared `.clip` CSS gives a scene
  its full-frame box, and lint warns without it.

- Register exactly one paused root timeline per composition on
  `window.__timelines`, keyed by the composition id:

  ```js
  const tl = gsap.timeline({ paused: true });
  // ... tweens positioned at absolute seconds ...
  window.__timelines = window.__timelines || {};
  window.__timelines["main"] = tl;
  tl.seek(0);
  ```

- Scene timelines manually added to the root must not be paused; a paused
  child does not advance when the root is seeked.

- Only deterministic logic: no `Date.now()`, no `Math.random()`, no network
  fetches at render time. The same input must produce the same frames.

- Sub-compositions live in `compositions/` and are referenced with
  `data-composition-src="compositions/file.html"`.

Full contract details and a worked scene pattern are in
[composition-contract.md](references/composition-contract.md).

## Motion patterns that are proven here

- **Kinetic typography**: split the headline into word spans and stagger
  them in with `back.out` / `elastic.out` eases at absolute timeline
  positions; a slow `scale` drift on the scene keeps the frame alive.

- **Escalating label**: one element whose text is swapped by `tl.call(...)`
  at exact seconds (e.g. a price tag Rp500 → Rp500 JUTA), each swap paired
  with a `fromTo` scale/rotation pop and an onomatopoeia flash ("TING!").
  The trigger, the label, and the sound land on the same frame.

- **Charts**: bars as divs animated with `scaleY` from
  `transformOrigin: "bottom"`, labels staggered in after the bars.

- **Karaoke captions**: one span per word; `tl.call` adds the highlight
  class and a small scale pop at each word's second. Captions are native
  HTML text, so they stay sharp at any resolution.

- **SVG props**: inline SVG animated with GSAP (rise, sway with
  `yoyo`/`repeat`, flame flicker) — seekable, so it renders frame-exact.

- **Audio**: a separate `<audio>` element with `data-start`,
  `data-duration`, `data-track-index`, and `data-volume` for music or
  voiceover. Sound that belongs to footage stays on the `<video>`
  (`data-has-audio="true"`, no `muted`); silent footage and b-roll use
  `muted`.

- **Catalog blocks**: before hand-building a named visual (transition,
  overlay, title, chart, caption style), check the KilatFrame catalog of
  ready-made blocks and install it as editable source with the CLI `add`
  command. Hand-build only what the catalog does not cover.

## CLI workflow

```sh
npx kilatframe init my-video        # scaffold (portrait is one flag away)
cd my-video
npx kilatframe check                # lint + runtime + layout + motion + contrast
npx kilatframe snapshot --at 1,3,5  # PNG frames to look at before rendering
npx kilatframe preview              # live preview in the browser
npx kilatframe render               # render to MP4
```

- Always run `check` after creating or editing a composition, and fix all
  errors before rendering. It catches empty first frames, text shown too
  briefly, and contrast problems.
- Snapshot the moments you edited and actually look at the frames; a
  passing check does not show how it looks.
- Requirements: Node.js 22.19+ and FFmpeg. The CLI version is pinned in the
  project's `package.json` scripts so the project re-renders identically
  over time; upgrade the pin deliberately, not silently.

Command details, preview handling for agents, and troubleshooting
(including the headless-Chrome cache issue on small VMs) are in
[cli-and-troubleshooting.md](references/cli-and-troubleshooting.md).

## Parameter customization

- Freely change: resolution and fps, scene timing, easing, colors,
  typography, caption style, label/chart design, catalog blocks, audio
  mix, and the whole visual identity of the composition.

- Keep locked what the render contract protects: timed elements carry
  `data-start` + duration and `class="clip"`, one paused root timeline
  registered on `window.__timelines`, deterministic logic only, and
  `check` + snapshot review before a full render. Guidance and the
  KilatFrame-versus-Kilat3D decision table are in
  [customization.md](references/customization.md).

## Verify and deliver

- Check the final file with ffprobe for resolution, fps, duration, codec,
  and the presence of audio. Extract key frames from the final MP4, not
  only from snapshots.

- Look at the opening frame, each scene change, the biggest label moment,
  the caption passage, and the ending. Text must be readable on a phone
  screen; there must be no empty frames.

- Report render time with frame count and resolution, and separate it from
  authoring time. When comparing against Kilat3D, render the same timeline
  on both and write both numbers down.

- Do not overwrite a previous video version when trying a new route. Name
  files so the route is distinguishable and the user can compare.

- Save the composition source and re-render instructions in the project
  folder. The HTML file plus assets is the whole project; keep it that way.

- State limitations honestly: flat HTML design has no true 3D volume,
  headless-Chrome capture can dominate render time on small VMs, and
  easing curves differ from other engines, so a ported timeline moves
  similarly but not identically frame-for-frame.

- Name the stage currently running and the stages still queued when
  starting long work. Answer status questions with the current stage, not
  an unmeasured promise of a finish time.

- Schedule, upload, push, or open a pull request only when the user
  explicitly asks for it.

## Available connectors

- Use `muse.connector_search` to find other connectors and
  `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server
  and set it up with
  [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md),
  or build a custom connector.

## Websites

- [KilatFrame](https://github.com/whyudontteachme/kilatframe) — the
  official KilatFrame repository: engine source, releases, and
  documentation.

## Alternatives for better results

- Render the same short beat in KilatFrame and Kilat3D before committing to
  a full video when the visual choice is unclear. The numbers above came
  from exactly that test.

- Use Kilat3D when the scene needs real 3D characters, volume, and camera
  parallax; bring its frames into KilatFrame as media when only the
  captions and overlays need the HTML lane.

- Lower capture cost before lowering resolution: fewer full-frame gradient
  repaints and simpler shadows usually save more than a smaller canvas.
