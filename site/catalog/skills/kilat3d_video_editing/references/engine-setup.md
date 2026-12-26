# Kilat3D Engine Setup

Kilat3D by Rustiverse is an engine for fast vertical animation rendering:
a choreographable perspective camera and optional Three.js-style lighting
in the Node/WASM API, running on an ordinary CPU. The official repository
is https://github.com/whyudontteachme/kilat3d

## Install

```sh
git clone https://github.com/whyudontteachme/kilat3d.git
cd kilat3d
rustup target add wasm32-unknown-unknown
npm run build:wasm
```

- The repository already contains the full Kilat3D customization. No patch
  step is needed; `patches/kilat3d-fork.patch` in the skill package is kept
  only as change history.
- The first WASM build takes several minutes; after that, frames render
  from Node via `exportCameraPngBytes`.
- Repeat the build whenever the engine's Rust code changes.
- Do not push or open a pull request without the user's explicit instruction.

## Build notes

- Requires Rust via rustup and the `wasm32-unknown-unknown` target.
- The first build compiles the release and wasm-release profiles from scratch.

## Camera API

```js
import { loadSculta } from './lib/index.mjs';

const eng = await loadSculta();
const s = eng.createSession();
s.eval(code, { strict: false });

const png = s.exportCameraPngBytes({
  scene: true,
  transparent: true,
  camera: {
    eye: [0, -10, 3.95],
    target: [0, 0, 3.55],
    up: [0, 0, 1],
    width: 1080,
    height: 1920,
    fov_y_degrees: 40,
  },
});
```

- Kilat3D scene coordinates are Z-up. (`loadSculta` above is the engine's current internal API name.) In the example above the camera sits on the negative Y axis and looks toward positive Y, with Z as height.
- `width` and `height` are each limited to 1 through 2048. A vertical 1080x1920 render fits directly without upscaling.
- Use `ortho_height` instead of `fov_y_degrees` when orthographic projection is really wanted.
- An explicit camera disables bounding-box auto-frame. Framing is determined entirely by eye, target, and FOV.
- `transparent: true` gives a transparent background for compositing. Without it, the default studio background is used.
- The wrapper throws a clear error if an old WASM build lacks the camera export. That error means the WASM build has not been updated, not that the scene is broken.

## The camera.lighting schema

All colors are sRGB in the range 0 to 1. The whole block is optional and additive:

```js
camera.lighting = {
  hemisphere: {
    sky: [1, 0.949, 0.867],
    ground: [0.541, 0.416, 0.29],
    intensity: 0.85,
  },
  key:  { direction: [-4, -7, 9], color: [1, 0.851, 0.627], intensity: 2.4 },
  fill: { direction: [5, -8, 4], color: [1, 0.91, 0.8], intensity: 0.55 },
  point: {
    position: [-4.7, 1.6, 7.1],
    color: [1, 0.788, 0.475],
    intensity: 2.2,
    range: 12,
  },
  shadow: { map_size: 1024, strength: 0.42, bias: 0.2, radius: 1 },
  exposure: 1.12,
  antialias: false,
};
```

- `direction` is the direction from the scene toward the light, in Z-up coordinates.
- `point.range` is the falloff distance in scene units. A value of 0 means infinite.
- `shadow` requires `key`. `map_size` is the depth map resolution, `strength` is the darkening of fully shadowed pixels, `bias` fights shadow acne, and `radius` is the PCF radius in shadow texels.
- `exposure` controls ACES tone mapping before sRGB conversion.
- `antialias` turns on FXAA. It is off by default because it is measurably expensive.

## Backward compatibility

- Without `camera`, `exportViewPngBytes` behaves as the default fixed-view renderer. Views remain front, back, right, left, top, iso, and quad with auto-frame.
- Without `camera.lighting`, camera rendering uses the default studio rig.
- Verify both of those old paths after every engine change. Old projects must not be broken by new options.
- Run the relevant Rust checks and make sure they are clean before a full render.

## Attribution and license

Kilat3D is based on [Sculta](https://github.com/wrong-nebula/sculta) by its
original author, customized by Rustiverse. Kilat3D and its patch remain open
under the same license as the base engine, GPL-3.0.
