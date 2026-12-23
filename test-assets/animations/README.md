# Test files for an animation viewer

Each file is here for a feature or an edge case. What to look for is what a complete player shows;
"kpui" says where kpui's own viewer (`feat/animation-viewer`, seen on 2026-12-23) differs.

`DamagedHelmet.glb` is not in the repository, since its licence forbids commercial use. Fetch it
from here with

```bash
curl -fL -o gltf/DamagedHelmet.glb https://raw.githubusercontent.com/KhronosGroup/glTF-Sample-Assets/6927e3f720516e33929f0361d564a2c075f4b3d2/Models/DamagedHelmet/glTF-Binary/DamagedHelmet.glb
```

## glTF (`gltf/`)

| File | Tests | Look for |
| --- | --- | --- |
| `Fox.glb` | **Skinning**: 24 joints; three animations in one file (Survey 3.4 s, Walk 0.7 s, Run 1.2 s); a mesh without indices; a base colour texture | Legs and tail bend without tearing; switching between the animations; Walk and Run loop without a jump |
| `AnimatedMorphCube.glb` | **Morph targets**: 2 targets, moved by their weights only (4.2 s); no skeleton, no texture | The cube changes its shape, its place stays; the light follows the new faces |
| `DamagedHelmet.glb` | **PBR material**: base colour, metal/roughness, normal, occlusion and emissive textures; 15,452 triangles, 3.7 MB; **no animation** | Scratches and dents, metal against glass, glowing parts; the player says that there is nothing to play. kpui: base colour only, taken once per corner, so fine detail is soft |
| `InterpolationTest.glb` | **Keyframe interpolation**: `STEP`, `LINEAR` and `CUBICSPLINE`, each for scale, rotation and translation; 9 animations of 2 s that belong together | Playing all nine: one column jumps, one moves evenly, one eases |
| `AnimatedCube/AnimatedCube.gltf` | **Separate files**: `.gltf` with its `.bin` and `.png` beside it; one rotation (2 s) | It opens from its folder; opened without the other two, a clear message. The sides show cracked stone. kpui: plain sides, since a cube has only its corners to take colours at |

## Lottie (`lottie/`)

| File | Tests | Look for |
| --- | --- | --- |
| `bm_ronda.json` | **Track mattes** (11, alpha), **trim paths** (33), subtracting masks (7), stretched layers, merged paths, rounded corners; 29.97 frames a second, 12.4 s, 1.8 MB | Lines that draw themselves; shapes cut by others; the end time with a frame rate that is no whole number |
| `navidad.json` | **Mask modes** (add, subtract, intersect, none), alpha and **inverted mattes**, **time remapping**, 23 precompositions; the old format 3.1.6; 1.7 MB | Nothing outside the 1920 × 1080 stage; fluent playing with 156 layers. kpui: shapes reach past the stage |
| `bodymovin.json` | Adding masks, trim paths, merged paths, 33 precompositions, 298 shape layers; format 5.9.6; a wide stage (1820 × 275) | Letters that build up one after another; the wide stage fits the window |
| `bodymovin.lottie` | **dotLottie** (version 2): the same animation as `bodymovin.json` in a ZIP with a `manifest.json`, 112 KB in place of 1.1 MB | The same picture as `bodymovin.json` at the same moment |

## GIF and WebP (`gif/`, `webp/`)

Each GIF has a WebP twin made from it, without loss: the same pixels, delays and number of plays.
Every frame shows its number and how long it stays. Open both side by side.

| Files | Tests | Look for |
| --- | --- | --- |
| `alpha-delays.gif`, `.webp` | **Transparency** (the corners and the middle of the ring), **frame timing**: 14 frames of 1000, 3 × 100, 4 × 50, 4 × 20, 250 and 500 ms, 2.33 s in all; plays for ever | The background shows through; the red dot leaves no trail; the frames of 20 ms are not slowed to 100 ms; the long first and last frame are kept |
| `loop-3-times.gif`, `.webp` | **Number of plays**: 6 frames (5 × 200, then 600 ms), 1.6 s, played three times | It stops after 4.8 s on frame 6. The GIF says "repeat 2 times", the WebP "play 3 times", which mean the same |

`./make_gif_webp.sh` makes the four files again. The conversion is in essence

```bash
ffmpeg -i gif/alpha-delays.gif -fps_mode passthrough -c:v libwebp_anim -lossless 1 -loop 0 webp/alpha-delays.webp
```

On its own that command gets the **last frame's delay wrong** (140 ms in place of 500): ffmpeg does
not hand it on. The script writes the right one into the file afterwards. A GIF knows only "there"
or "not there" for a pixel, so half-transparent pixels are not tested here.

## Where they come from

- glTF: [KhronosGroup/glTF-Sample-Assets](https://github.com/KhronosGroup/glTF-Sample-Assets) at `6927e3f7`, unchanged.
  - Fox: model by PixelMannen (CC0), rigging and animation by tomkranis (CC BY 4.0), conversion by AsoboStudio and scurest (CC BY 4.0).
  - Damaged Helmet: by theblueturtle_ (**CC BY-NC 4.0, no commercial use**), rebuilt and converted by ctxwing (CC BY 4.0).
  - Animated Morph Cube (Microsoft), Interpolation Test (Khronos), Animated Cube (Norbert Nopper, UX3D): CC0.
- Lottie: [airbnb/lottie-web](https://github.com/airbnb/lottie-web), `test/animations/` at `bede03d2`, unchanged; MIT, Copyright (c) 2015 Bodymovin. The `.lottie` file was packed here.
- GIF and WebP: made here by the script.
