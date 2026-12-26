# KilatFrame pipeline checklist

## Before writing

- [ ] Duration, resolution, and fps locked (vertical default 1080×1920,
      30 fps). Frame count = duration × fps, known before rendering.
- [ ] Script/storyboard approved before a long render; scene boundaries
      and hero text decided.
- [ ] Catalog checked for ready-made blocks before hand-building a named
      visual.
- [ ] Assets local (music, images, fonts) — nothing fetched at render
      time.

## Composition

- [ ] Root carries `data-composition-id`, `data-start="0"`,
      `data-duration`, `data-width`, `data-height`.
- [ ] Every timed element has `data-start` + `data-duration`; timed
      visuals have `class="clip"`.
- [ ] One paused root timeline registered on `window.__timelines`;
      child timelines not paused; script ends with `tl.seek(0)`.
- [ ] Deterministic only: no `Date.now()`, `Math.random()`, or network
      fetches.
- [ ] Text swaps and caption highlights use `tl.call` at exact seconds,
      landing on the same frame as their sound.
- [ ] Audio elements carry `data-start`, `data-duration`, `data-volume`;
      footage sound stays on the `<video>`, silent footage is `muted`.
- [ ] Library and CLI versions pinned.

## Check and preview

- [ ] `npx kilatframe check` passes with no errors; warnings reviewed
      (empty first frame, brief text, contrast).
- [ ] `snapshot` frames at scene changes and hero moments actually
      looked at, not just generated.
- [ ] Opening frame composed and readable; ending hold long enough.

## Render

- [ ] Capture environment sane: browser cache directory private with
      >512 MB free (redirect `HOME`/`TMPDIR` on small VMs if needed).
- [ ] Render time measured with frame count and resolution; capture path
      (fast vs screenshot fallback) noted.
- [ ] Previous version not overwritten; file named by route/version.

## Verify and deliver

- [ ] ffprobe: resolution, fps, duration, codec, audio present.
- [ ] Key frames extracted from the final MP4 and inspected: opening,
      scene changes, biggest label, captions, ending.
- [ ] Captions readable at phone size; no empty frames; audio synced
      (caption word, stat pop, and beat on the same frame).
- [ ] Composition source + assets + re-render instructions saved in the
      project folder.
- [ ] Limitations stated honestly (flat design, capture cost, easing
      differences versus other engines).
- [ ] No schedule, upload, push, or PR without explicit user instruction.
