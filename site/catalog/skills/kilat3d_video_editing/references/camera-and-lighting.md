# Camera and Lighting Recipes

## Camera choreography

- Define the camera per beat, not per frame by hand. Each beat has a focus point, distance, orbit angle, and height, then interpolate between beats with smoothstep easing.
- Use a 40-degree vertical FOV as the default. Full framing for vertical 9:16 without excessive face distortion.
- Start each shot with a slow push-in toward the main subject. A real dolly, the eye position moving forward, not an FOV zoom.
- Shift the target to follow the speaker or action. A target around 0.8 times the focus position seats the subject in a third of the frame and keeps looking room generous.
- Orbit slightly on the biggest reaction, for example a total yaw swing of 10 to 20 degrees. The subject's side and the room's depth must visibly change.
- Use a fast punch-in plus decaying shake only at moments of shock. Restore FOV and position afterward.
- Close with a slow pull-back and a hold. Viewers need time to read the punchline or the ending.
- Map framing scale to camera distance with a simple formula such as distance equals a constant divided by scale. Choose the constant from a one-frame framing test before a full render.
- Test three framings before a full render. A closer position, a larger FOV, and ortho must produce clearly different and correct images.

## Proven warm lighting

A starting point that produces warm cream colors on par with a Three.js render of a room scene:

```js
lighting: {
  hemisphere: { sky: [1, 0.949, 0.867], ground: [0.541, 0.416, 0.29], intensity: 0.85 },
  key:  { direction: [-4, -7, 9], color: [1, 0.851, 0.627], intensity: 2.4 },
  fill: { direction: [5, -8, 4], color: [1, 0.91, 0.8], intensity: 0.55 },
  point: { position: [-4.7, 1.6, 7.1], color: [1, 0.788, 0.475], intensity: 2.2, range: 12 },
  shadow: { map_size: 1024, strength: 0.42, bias: 0.2, radius: 1 },
  exposure: 1.12,
  antialias: false,
}
```

- The hemisphere gives colored ambient light. A bright cream sky and brown ground keep shadows warm instead of gray.
- The yellowish key light from the front, above, and to the side is the main shadow source. Its direction points from the scene toward the light.
- A weaker fill from the opposite side lifts the dark side without removing volume.
- Place the point light at the light source position inside the scene, for example a hanging lamp. Adjust its position to each scene's geometry.
- Exposure 1.12 with ACES keeps colors from looking washed out or neon. Raise it slowly if the result feels dark; lower it if highlights blow out.

## Shadows

- Orthographic shadow mapping from the key light with PCF. Evaluating on a half-resolution grid and then bilinear-upsampling is the biggest proven saving.
- `map_size` 1024 is the starting point for 1080x1920. Lower it to 512 if speed matters more and shadows still read softly.
- A `bias` around 0.2 removes shadow acne at the example room-scene scale. Too little bias creates striped patterns on floors and walls; too much bias makes shadows detach from the subject's feet.
- `radius` 1 means 3x3 PCF and is soft enough. Radius 2 is softer but more expensive.
- `strength` 0.42 darkens shadowed areas without making them pitch black. Adjust it against hemisphere brightness.

## Antialiasing and speed

- FXAA is available via `antialias: true` but measurably adds about 90 to 140 milliseconds per frame on a small VM. Leave it off by default.
- Rendering directly at final resolution gives cleaner edges than rendering small and upscaling, without the FXAA cost.
- Measured benchmark on a 557-frame timeline, 1.5-CPU VM, four workers. The orthographic fallback route takes about 83 seconds, the plain perspective camera about 86 seconds, camera plus lighting about 172 seconds, and the GLB-to-Three.js pipeline about 462 seconds in total.
- Lighting roughly doubles the plain render time. That is the price of Three.js-level visuals, and it is still far below the GLB pipeline.
- Savings order when too slow: turn off FXAA, lower the shadow map, reduce point lights, then consider a smaller resolution.
- Report render time and compositing time separately. Both grow with duration and must not be merged into one vague number.
