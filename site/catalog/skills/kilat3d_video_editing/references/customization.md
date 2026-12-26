# Kilat3D Parameter Customization

Kilat3D is Rustiverse's engine for vertical animation. This skill is purely render and editing technique,
so what gets customized is its parameters, not characters or story content.
The principle: look parameters are free to change, while the speed and
compatibility principles are locked. Changing the free ones is expected;
changing the locked ones means leaving Kilat3D's identity and must be
re-proven with benchmarks.

## Free to change

| Parameter | Proven default | Notes |
|---|---|---|
| Vertical FOV | 40° | Raise briefly for a reaction punch-in, restore afterward |
| Camera choreography | push-in, pan, small orbit, smoothstep easing | Orbit/dolly amplitude may rise after framing is safe |
| Hemisphere/key/fill color, intensity, direction | warm recipe in camera-and-lighting.md | Adjust light direction to the scene geometry |
| Point light position, color, intensity, range | at the scene's light source | Reduce the number of point lights if rendering is slow |
| Shadow map_size | 1024 | 512 is faster, shadows softer/rougher |
| Shadow bias, radius, strength | 0.2 / 1 / 0.42 | Bias fights shadow acne; radius 2 is softer, more expensive |
| ACES exposure | 1.12 | Raise if dark, lower if highlights blow out |
| Resolution and fps | 1080×1920, 24 fps | Maximum 2048 per side from the camera API |
| Subtitle style | bold capitals, colored keywords | Color, size, and position are free as long as readable on a phone |
| FXAA (`antialias`) | off | Adds a measured ±90–140 ms/frame; turn on only with trade-off approval |
| Vignette and grading | thin, warm | Keep faces as the focus |

## Locked for speed and identity

- **The C+A route as the standard**: Kilat3D's native perspective camera
  with beat choreography. Pure Route A is only a fallback without Kilat3D's camera API;
  Route B (GLB to Three.js) is only for special cinematic needs or a real GPU.
- **Direct rendering at final resolution**. Silent upscaling is forbidden; if
  the internal render is smaller, say so openly.
- **Additive, backward-compatible camera and lighting options**. Without
  `camera`, default behavior stays the same; without `camera.lighting`, the
  default studio rig is still used. Old projects must not break.
- **FXAA off by default**. Speed is Kilat3D's identity.
- **Benchmark before claiming**. Every parameter change that affects speed is
  measured on the same timeline and frame count, and render time is reported
  separately from compositing.

## Presets

Three starting points. Times come from the measured 557-frame benchmark on a
1.5-CPU VM without a GPU, four workers; other machines will differ, and the
relative order is what matters.

### Fast

- No `camera.lighting` (default studio rig), or lighting without shadow.
- FXAA off, shadow map 512 if shadow is used.
- Measured: plain perspective camera ±86 seconds per 557 frames, on par with
  the orthographic fallback route at ±83 seconds.
- Good for: drafts, story iteration, high-volume routine renders.

### Balanced (default)

- Full lighting: hemisphere, key, fill, point, shadow map 1024,
  bias 0.2, radius 1, exposure 1.12, FXAA off.
- Measured: ±172 seconds per 557 frames, roughly 2× the plain render, still
  far below the GLB-to-Three.js pipeline at ±462 seconds total.
- Good for: final output of standard vertical videos.

### Cinematic

- Full lighting, shadow map 1024, radius 2, FXAA on, bolder orbit and
  dolly, FOV punch-in on reactions.
- FXAA alone costs a measured ±90–140 ms/frame extra, before the more
  expensive shadow radius. Measure on one short beat first and get trade-off
  approval before a full render.
- Good for: special episodes, thumbnails, opening shots.

## Savings order when too slow

1. Turn off FXAA.
2. Lower the shadow map from 1024 to 512.
3. Reduce or turn off point lights.
4. Turn off shadow, then lighting, if plain visuals are enough.
5. Lower resolution only as a last resort, and say so openly.
