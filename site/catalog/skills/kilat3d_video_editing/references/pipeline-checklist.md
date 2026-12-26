# Kilat3D Video Pipeline Checklist

## Before rendering

- [ ] Target duration and script approved by the user
- [ ] Frame count calculated from duration and fps
- [ ] Camera route chosen: standard C+A, fallback A, or cinematic B
- [ ] Kilat3D built and camera API verified with one test frame
- [ ] Test framing readable: subject large, subtitle area safe, background not cutting the subject
- [ ] Test lighting readable: warm, soft shadows, no severe shadow acne
- [ ] Dialogue audio and music created, or their limitations already stated

## Frame rendering

- [ ] Persistent Node session, not spawning the CLI per frame
- [ ] Parallel workers writing frames in order
- [ ] Direct 1080x1920 render, or upscaling openly declared
- [ ] Camera moving slowly with easing in every shot
- [ ] Render time recorded separately from compositing
- [ ] Output file names distinguish the route and do not overwrite old versions

## Compositing and editing

- [ ] Hard cuts on speaker or action changes
- [ ] Hold before the punchline or ending long enough
- [ ] Bold capital outlined subtitles, colored keywords
- [ ] Small colored speaker name above the subtitle
- [ ] Subtitles synced with dialogue audio
- [ ] Important writing uses readable overlay text
- [ ] Vignette and grading do not drown out faces
- [ ] Music and sound effects do not cover the dialogue

## Final verification

- [ ] ffprobe checks resolution, fps, duration, codec, and audio
- [ ] Key frames extracted from the final MP4 and actually viewed
- [ ] Opening frame, speaker changes, biggest reaction, punchline, and ending readable
- [ ] No empty frames, black materials, or severe shadow artifacts
- [ ] Comparison previews use the same timestamp when comparing routes
- [ ] Render and compositing times reported with numbers
- [ ] Source and re-render instructions saved in the project folder
- [ ] Large raw frames cleaned up only after the final result is verified
- [ ] No scheduling, uploading, pushing, or pull requests without explicit instruction
