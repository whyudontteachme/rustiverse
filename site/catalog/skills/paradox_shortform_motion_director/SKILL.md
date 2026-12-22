# Short-Form Motion Director (Executable Agent Skill)

## Agent Execution Protocol (Follow Strictly in Order)

When the user activates this skill, **do not summarize this document**. Execute the pipeline below step-by-step:

1. **INTAKE**: Ask ONLY for missing inputs: (a) topic, game, product or subject name & its core point or mechanic, (b) raw footage or prompt brief, (c) VO audio. This SOP is not limited to games, the motion graphics treatment applies to any topic. For this user, VO is made by the user themself by default, so ask for the script first only when they request one.
2. **STAGE 1 (Script & Hook)**: Output 2 scored hook options + 1 copy-ready VO script (70–85 words, 0.0s instant hook, `[ON SCREEN]` beats). Wait for user approval/VO if they haven't recorded yet.
3. **STAGE 2 (Audio)**: Run `silencedetect` on VO, normalize VO to `-14 LUFS`, duck BGM `-28 dB`, place clean hook stinger (`0.45`) + balanced SFX (`0.40–0.55`).
4. **STAGE 3 (Video Prep)**: Crop/upscale to `1080x1920 @ 30fps`, run `delogo` on cursors, apply `cas=0.4` sharpening and speed-ramps.
5. **STAGE 4 (Motion Graphics & Captions)**: Assemble 9:16 motion graphics (kinetic text + SVG + camera shake, ZERO UI boxes/mascots) with **100% verbatim word-synced captions** at `bottom: 480px–520px`.
6. **STAGE 5 (Quality Gate & SEO)**: Verify specs (`1080x1920`, `30fps`, `25–35s`, `48kHz` stereo, no cursor, verbatim captions), then output Title, 3-Query SEO Description, Chapters, and 12–15 Tags.

Use this skill as the single end-to-end blueprint to script, prep, animate, mix, and package **25–35 second vertical videos (`1080x1920 @ 30fps`)** engineered for **>80% viewer retention**.

---

## Non-Negotiable Visual Rules (True Motion Graphics)

1. **Zero Dashboard / SaaS UI Boxes**: Never trap gameplay or text inside dark rounded cards (`border-radius: 24px`, `rgba(11,15,23,0.9)`) with emoji-spam badges.
2. **Zero Static Mascots**: Never place a static or bobbing character PNG at the bottom of the screen.
3. **True Motion Graphics First**:
   - **Kinetic Typography** directly over footage (bold sans-serif/display weight `900`, thick dark stroke/drop-shadow, scale slams, masked reveals, underline vector bars).
   - **Dynamic Camera & Layout**: 50/50 vertical or side-by-side split-screens, push-in zooms, whip-pan transitions, micro screen-shake (`10–18px` decay over `120–200ms`) on heavy impacts.
   - **Vector SVG Elements**: Animated cubes, tactical radar sweeps, stamps, and thin top progress bars (`6–8px`).
   - **Atmospheric Polish**: Subtle radial dark vignette scrim + light film grain (`opacity: 0.06–0.08`).
4. **Fast Visual Pacing**: Cut, whip-pan, or change camera angle/composition every **1.5–2.5 seconds**.
5. **Clean Footage**: Crop or `delogo` out mouse cursors, desktop borders, and recording overlays.

---

## Stage 1: Viral Angle & Script (25–35 Seconds)

1. **Instant Hook (`0.0s – 2.5s`)**:
   - Voice starts immediately at `0.0s` (zero dead air, no "Hey guys", no channel intro, no subscribe pitch).
   - Pick one proven hook formula:
     - **Contrast**: *"You can [safe action], so why do players risk [high stake]?"*
     - **Warning**: *"Stop doing [common action] before you see what [alternative] does."*
     - **Statistic / Consequence**: *"[Concrete number] players fail at [X] because of [hidden rule]."*
     - **Question**: *"Why are you still [slow way] when [fast mechanic] beats it in 3 seconds?"*
2. **Tight Body (`2.5s – 25s`)**:
   - **70–85 spoken words** (~150–160 WPM).
   - One idea per beat; every beat specifies `[ON SCREEN: ...]`.
   - Never use raw code editor screens or boring filler.
3. **Crisp Close (`< 4 seconds`)**:
   - One clear CTA (*"Link in bio, play now!"* or a 2-option comment bait).

---

## Stage 2: Audio Mastering (`-14 LUFS` Standard)

1. **Voiceover (VO)**:
   - Normalize to **`-14 LUFS`** integrated loudness (`loudnorm=I=-14:LRA=5:tp=-1.0`).
   - Run silence/onset detection (`silencedetect=noise=-35dB:d=0.20`) to map exact phrase pause timestamps.
2. **Background Music (BGM)**:
   - Duck strictly to **`-28 dB` below VO** (`volume=0.036–0.04`) with a 2s fade-out at the end.
3. **Sound Effects (SFX)**:
   - **Hook SFX (`0.0s`)**: Use a **clean, subtle stinger (`volume=0.45`)** — NEVER a loud `1.20` bass slam or toy pop that muddies the first spoken word.
   - **Transitions & Impacts**: Keep SFX balanced at **`0.40–0.55`** (`whoosh` only at exact phrase pauses/scene cuts; `explosion`/`chime`/`click` on matching visual beats).
   - Master at `48000 Hz` stereo using `amix=inputs=N:duration=longest:dropout_transition=0:normalize=0,alimiter=limit=0.95:attack=5:release=50`.

---

## Stage 3: Footage Pre-Processing (FFmpeg)

1. **Vertical 9:16 HD Crop & Sharpening**:
   - For landscape `16:9` / `1920x886` gameplay, center-crop to 9:16 and upscale cleanly with Lanczos + Contrast Adaptive Sharpening (`cas`):
     ```bash
     ffmpeg -y -ss START -t DUR -i raw.mp4 -vf "crop=540:886:690:0,scale=1080:1920:flags=lanczos,cas=0.4,eq=contrast=1.08:saturation=1.12,fps=30" -c:v libx264 -preset fast -crf 17 -an clip.mp4
     ```
2. **Cursor Removal**:
   - Locate static cursor bbox and strip with `-vf "delogo=x=X:y=Y:w=W:h=H"`.
3. **Speed-Ramping & Angles**:
   - Speed up travel/setup (`setpts=0.71*PTS` for `1.4x`), use `hflip` to create fresh camera angles from reused footage, and apply thematic color balance (`colorbalance`) for contrast splits.

---

## Stage 4: Motion Graphics, Captions & Muse AI Execution

### A. Word-by-Word Kinetic Captions
- **100% Verbatim**: Captions MUST match every single spoken word verbatim — never paraphrase or skip words.
- **Timing**: Sync each caption line strictly to the VO `silencedetect` / word-level timestamps (`whisper` or `silencedetect`).
- **Safe-Zone Placement**: Position at **`bottom: 480px–520px`** (`top: 1300px` on `1080x1920`) and `left/right: 110px` so text never collides with TikTok/Reels/Shorts UI buttons.
- **Styling**: Bold uppercase stroked text (`-webkit-text-stroke: 3px #000`, `paint-order: stroke fill`), active word pops to `scale(1.14)` in accent color (`#fde047` gold / `#fca5a5` crimson / `#7dd3fc` cyan) — no bulky dark box.

### B. Engine Execution (Choose ONE: HyperFrames, Remotion, or Muse AI)
- **Option 1 — HTML5 + GSAP (HyperFrames)**:
  - Keep `<video>` and `<audio>` clips as direct children of `#root` (`1080x1920`), overlays in `<section class="clip">` on higher `data-track-index`, and drive all motion via one paused `gsap.timeline({ paused: true })`.
  - Run automated lint, contrast (`>= 3:1`), and safe-zone checks (`npx hyperframes check --json`) before rendering at `30fps`.
- **Option 2 — Remotion (React + TypeScript + `@remotion/cli`)**:
  - Use `<Composition width={1080} height={1920} fps={30} />` with `<Sequence>`, `<Audio>`, and `<Video>` (`staticFile()`).
  - Animate with `spring({ frame, fps, config: { damping: 12, stiffness: 200 } })`, `interpolate()`, or GSAP — strictly obeying the **Zero UI Boxes / Zero Static Mascots** rule.
  - Never duplicate `<Video>` elements in blurred backgrounds when splitting screens (causes `delayRender` timeouts); use CSS radial gradients behind crisp foreground footage.
  - Render via `npx remotion render src/index.ts <CompId> out.mp4 --concurrency=2 --timeout=60000`. For audio-only tweaks, re-mux in 2s with `ffmpeg -y -i video.mp4 -i new_audio.wav -c:v copy -c:a aac -b:a 320k -map 0:v:0 -map 1:a:0 final.mp4`.
- **Option 3 — Meta Muse AI / Muse Video**:
  - Pass the `[ON SCREEN]` beat sheet and exact `0.0s–30s` timing structure into Muse AI.
  - Specify in Muse Video prompts: `vertical 9:16, 1080x1920, fast 2-second cuts, dynamic camera push-in, clean gameplay without UI boxes or cursors, high-contrast lighting`.
  - Use Muse AI for B-roll/asset generation or rough assembly, then apply Stage 2 (`-14 LUFS` FFmpeg audio mix) and Stage 4A (verbatim word-synced kinetic captions) so retention quality stays locked.

---

## Stage 5: Upload Packaging & Retention Loop

1. **The 3-Query Search Test**:
   - Pick 3 exact search queries real viewers type (e.g., `[game name] roblox`, `cara menang [game name]`, `game [genre] roblox indonesia`).
   - Put those exact keywords in the **Title** and the **first 2 lines of the Description** (above "...more"), followed immediately by the game link, `0:00` chapters, and 12–15 relevant tags.
2. **Post-Upload Retention Audit**:
   - Drop at **0–3s** → tighten opening hook conflict/stinger.
   - Drop **mid-video** → speed up footage (`1.3x–1.5x`) and cut every `1.5–2s`.
