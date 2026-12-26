# Kilat3D Video Editing

- Use this skill for the rendering and editing pipeline of animated videos made with Kilat3D by Rustiverse. The official Kilat3D repository is https://github.com/whyudontteachme/kilat3d — install the engine from there. Attribution and license notes are in the README.

- This skill is purely technical, with no assumptions about any particular content, characters, or visual style. What gets customized is the render parameters; see [customization.md](references/customization.md) for what is free to change versus what is locked for speed.

- Treat speed and looks as a trade-off that must be proven with numbers. Render the same timeline when comparing routes so the comparison is fair.

- Read [engine-setup.md](references/engine-setup.md) to install Kilat3D and use its API, [camera-and-lighting.md](references/camera-and-lighting.md) for camera and lighting recipes, [customization.md](references/customization.md) for free versus locked parameters and presets, and [pipeline-checklist.md](references/pipeline-checklist.md) before a long render.

## Choose the camera route

- Inspect the installed Kilat3D engine and API before concluding the camera is fixed or building a new renderer. Kilat3D exposes a native perspective camera to Node/WASM.

- Use the standard C+A route when Kilat3D is available. This route uses Kilat3D's native perspective camera with beat choreography and easing planned per scene.

- Understand what the two letters mean. C is the explicit camera in the Node or WASM API via `exportCameraPngBytes`, and A is smooth camera-movement choreography that follows dialogue or action beats.

- Remember that an explicit camera disables auto-frame. A transparent anchor is not needed on this route and should be removed from the scene.

- Keep camera and lighting options additive. Without the new options, the old render behavior must stay the same so old projects do not break.

- Use the pure Route A as the fallback without Kilat3D's camera API. Move the whole scene against the desired camera movement for push-in, pan, and small orbits with real parallax.

- Make the transparent anchor far larger than the transformed scene in that fallback. An anchor that is too small makes auto-frame normalize the scale and cancels the dolly.

- Verify the anchor is truly invisible and the frame scale is stable before a full render. Limit the pan so the scene stays inside the anchor.

- State the limits of that fallback honestly. Orthographic projection gives no perspective distortion or FOV, and extreme pans are limited by the anchor.

- Save Route B, exporting a GLB per frame into Three.js, for special cinematic camera needs or machines with a real GPU. Count export, render, and compositing time as one pipeline.

- Use measured benchmarks as a starting reference, not a promise. On a 557-frame timeline on a 1.5-CPU VM without a GPU, Route A takes about 83 seconds, C+A about 86 seconds, C+A with Kilat3D lighting about 172 seconds, and Route B about 462 seconds in total.

## Install Kilat3D and render frames

- Install Kilat3D from the official repository following [engine-setup.md](references/engine-setup.md): `git clone https://github.com/whyudontteachme/kilat3d.git`, build the WASM once, then use its camera API from Node. The patch in `patches/` is change history, not an install step.

- Render frames through a persistent Node session, not by spawning the CLI per frame. Evaluate the static scene once and re-evaluate only the dynamic parts per frame when the scene structure allows it.

- Split frames across several parallel workers and write the results in order into the compositing stage. Four workers is a proven starting point on a small VM.

- Render directly at the final vertical resolution of 1080x1920 when the camera route supports it. Avoid silent upscaling, and say so if the internal render really is smaller.

- Use the vertical 9:16 format and 24 fps as the default. Change them only when the user or the target platform asks for it.

- Calculate the frame count from duration and fps before rendering. The render and compositing load must be clear from the start, especially on videos over 60 seconds.

## Camera choreography

- Use an eye-level angle and a medium close-up shot as the default. Faces and the main action must be large and readable on a small phone screen.

- Keep the camera moving slowly at all times. Push in on the speaker or main action, pan to follow shifts of focus, and orbit slightly on the biggest reaction.

- Use smoothstep easing on every shot. Start and stop slowly without jerks, except for a short deliberate shake at a moment of shock.

- Keep the FOV fixed, around 40 degrees vertical, throughout one video. Raise the FOV briefly only for a reaction punch-in, then restore it.

- Map camera distance from framing needs, not from arbitrary numbers. A real dolly changes the size relationship of the background to the subject, and that is the proof of perspective.

- Raise orbit and dolly amplitude only after the base framing is proven safe. Smooth choreography is the starting point, not a permanent limit.

## Lighting without sacrificing speed

- Enable `camera.lighting` when the user wants Three.js-level visuals. The proven combination is hemisphere, a warm key light, fill, a point light, shadow mapping, and ACES tone mapping with exposure.

- Use the parameter recipe in [camera-and-lighting.md](references/camera-and-lighting.md) as a starting point. Adjust light direction and position to the scene geometry instead of copying coordinates blindly.

- Evaluate the shadow map on a half-resolution grid and then upsample when the quality is still good enough. This is proven to be far cheaper than full evaluation.

- Raise the shadow bias in a measured way if shadow acne appears. Check the floor and walls on key frames before a full render.

- Leave FXAA off by default when speed is the target. Turn it on only after its per-frame cost has been measured and the user accepts the trade-off.

- Measure the plain render and the lit render on the same frame count. Report both times before claiming the visuals are equivalent or the render is still fast.

## Parameter customization

- Freely change look parameters: FOV, camera choreography, lighting color/intensity/direction, shadow map/bias/radius/strength, exposure, resolution/fps, subtitle style, and FXAA at its measured cost. Guidance and the fast/balanced/cinematic presets are in [customization.md](references/customization.md).

- Keep locked what protects speed and Kilat3D's identity: the C+A route as the standard, direct rendering at final resolution without silent upscaling, additive and backward-compatible camera/lighting options, FXAA off by default, and benchmarking on the same timeline before claiming speed.

## Editing, subtitles, and audio

- Lock the target duration and get script approval before a long render. Script revisions after rendering cost far more than before rendering.

- Use hard cuts on speaker or action changes. Keep each shot around 1 to 2 seconds for short-video rhythm, and give a longer hold before the punchline or the ending.

- Make subtitles bold white capitals with a dark outline. Color the keywords and write the speaker's name small and colored above the subtitle.

- Sync subtitles with the dialogue audio. Viewers without sound must still be able to follow the video.

- Use overlay text for titles and important writing that must be readable. 3D text inside the scene can render thin, so do not make it the only carrier of information.

- Add a thin vignette and warm grading during compositing when it suits the scene. Keep the center of the frame brightest and faces as the focus.

- Generate dialogue audio per line with a different voice per speaker when a TTS tool is available. Add light music and generated sound effects as needed, and report honestly if voiced dialogue is not available.

- Composite with Pillow and ffmpeg. Separate frame render time from compositing time in the report, because both can be large.

## Verify and deliver

- Check the final file with ffprobe for resolution, fps, duration, codec, and the presence of audio. Extract key frames from the final MP4, not only from raw frames.

- Look at the opening frame, speaker changes, the biggest reaction, the punchline, and the ending. Make sure faces and subtitles are readable, there are no empty frames, and the closing hold is long enough.

- Make comparison previews at the same timestamp when the user is choosing a camera route or lighting. Write each version's render time next to the comparison.

- Do not overwrite a previous video version when trying a new route. Name files so the route is distinguishable and the user can compare.

- Save the scene source, timeline, camera, audio, and re-render instructions in the project folder. Delete large raw frames and intermediate GLBs only after the final result is verified and the source can regenerate them.

- State limitations honestly. For example, dependence on a local Kilat3D build, lighting that makes rendering slower than the plain version, or upscaling edge artifacts.

- Name the stage currently running and the stages still queued when starting long work. Answer status questions with the current stage, not an unmeasured promise of a finish time.

- Schedule, upload, push, or open a pull request only when the user explicitly asks for it.

## Available connectors

- Use `muse.connector_search` to find other connectors and `muse.skill_search` to find related skills.

- If nothing here fits, look on the web for a maintained API or MCP server and set it up with [Custom Connectors and MCPs](/opt/muse/skills/custom-connector-setup/SKILL.md), or build a custom connector.

## Websites

- [Kilat3D](https://github.com/whyudontteachme/kilat3d) — the official Kilat3D repository: engine source, releases, and documentation.

## Alternatives for better results

- Render the same short beat on two routes before a full render when the visual choice is unclear. This proves parallax, lighting, and time cost far more cheaply.

- Use Blender when the user wants to render on their own computer or needs 3D features Kilat3D does not have. Explain the CPU and GPU load difference before the user runs a long render on their machine.

- Lower the shadow map and turn FXAA off before lowering resolution. Both usually give the largest savings for the smallest quality loss.
