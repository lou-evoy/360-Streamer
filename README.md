# 360 Streamer

Streams Minecraft as a live 360° picture, as a **fisheye dome** or **equirectangular**, over **Spout** and **NDI**.

For Minecraft 26.4.1 with Fabric, on Windows.

![Equirectangular, ray traced with Radiante](docs/equirect-ray-traced.jpg)
*Ray traced with Radiante: one render for the whole picture.*

![Equirectangular, with Iris and the BSL shader pack](docs/equirect-iris.jpg)
*With Iris and the BSL shader pack.*

![Equirectangular, Minecraft's own look](docs/equirect.jpg)
*Minecraft's own look.*

![Equirectangular, Minecraft's look with shadows and clouds](docs/equirect-look.jpg)
*With* Shadows and clouds *switched on, in another place.*

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for Minecraft 26.4.1.
2. Put these into the `mods` folder of that installation:
   - [Fabric API](https://modrinth.com/mod/fabric-api) for 26.4.1
   - `360-streamer-2.7.0+26.4.1.jar`, built as described [below](#building)
3. For NDI, install the free [NDI Tools](https://ndi.video/tools/), which bring the NDI runtime. Spout needs nothing.
4. Start the game, open a world and press **F8**.

Mods for older Minecraft versions, version 1 of this mod included, must not be in the same `mods` folder.

### Choosing a look

| Look | Also install | How the picture is made |
| --- | --- | --- |
| Minecraft's own | nothing | Five or six views, joined without visible seams |
| Minecraft's own with **Shadows and clouds** | nothing; [Sodium](https://modrinth.com/mod/sodium) makes it faster | As above, with sun shadows, blocky volumetric clouds, reflecting water, mist, godrays and glowing light blocks made once for the finished picture |
| Ray traced | [Radiante](https://github.com/Gabrieli2806/Radiante-26.3-Fabric) | **One** render: every pixel's ray goes straight to its place in the 360° picture, so light is the same all around |
| Shader packs | [Sodium](https://modrinth.com/mod/sodium) and [Iris](https://modrinth.com/mod/iris) | Five or six views, with shadows drawn once for all of them, every second frame |

Radiante does not work together with Sodium or Iris, so use separate installations (or profiles) for them.

Sodium is worth installing for Minecraft's own look too: depending on the place, streaming is up to 1.3 times as fast.

Lithium, FerriteCore, ImmediatelyFast, EntityCulling and BadOptimizations were tested together with it and leave the
picture intact. They save work for the processor; with a shader pack the graphics card sets the speed, so they hardly
change the frame rate there. Leave out Dynamic FPS: it slows the game down while another window is in front.

With a shader pack, open its settings and switch off what imitates a flat camera or builds on earlier frames: vignette,
temporal anti-aliasing (TAA), motion blur, depth of field, lens flare and automatic exposure. Each view gets these by
itself, which can show where two views meet.

The first time you stream with Radiante, it prepares its 360° camera. That can take a minute or so, and until it is
done the stream shows Minecraft's own look. The mod selects a Radiante shader pack called *360 Streamer*, made from the
shaders of your own copy of Radiante. It looks like Radiante's standard pack when nothing is streaming.

## Use

Press **F8** for the settings. Switch on Spout, NDI or both. The lamp under each switch shows what is really happening:

- **green**: frames are being delivered, with their size and rate
- **yellow**: waiting, for a world or for the first frame
- **red**: something failed, and what. It is tried again every two seconds by itself

In TouchDesigner, use a *Syphon Spout In* TOP or an *NDI In* TOP and pick `Minecraft 360`.

| Setting | What it does |
| --- | --- |
| Size | The size of the streamed picture. What is rendered is chosen to match it |
| Render scale | 100% (the default) matches the streamed picture. 200% renders four times the pixels and averages them for smoother edges: **4096 at 200% gives what 8192 scaled down would**, with a quarter of the data to send. Below 100% the picture is sharpened as it is scaled up; 75% is hard to tell from 100% and much faster with shaders. It is the setting that changes the speed the most |
| Shadows and clouds | Sun and moon shadows, leaves the sun shines through, soft blocky volumetric clouds, water with waves and reflections, light mist, sunset colours, godrays and light blocks that glow, over Minecraft's own look. Much lighter than a shader pack, and left out while an Iris shader pack is on, so switch the pack off in Iris to see it |
| Ray tracer | With Radiante: *Full* is its path tracer, *Fast* its lighter tracer Flux, which looks close to it and is about twice as fast |
| Ray scale | What render scale is for Radiante, where 50% is the default. Higher is sharper and much slower |
| Field of view | How much the dome shows; 180° ends at the horizon |
| Dome tilt | Leans the dome's centre from straight up towards the front |
| Turn with player | Off keeps north at the front |
| Window | Whether the game's window shows the normal game or the streamed picture |

In the fisheye picture the sky is in the centre and the front is at the bottom.

While streaming, the game keeps running at full speed when it is left alone, minimised or in the background.

### Speed

Measured on a laptop with a GeForce RTX 5060, streaming a 4096 fisheye of 210° over Spout from a world with 16
chunks of render distance, with the game's own frame limit out of the way:

| Render scale | Streamed frames per second |
| --- | --- |
| 100% | about 195 |
| 200% | about 125 |

The game's limit (Video Settings, Max Framerate) also limits the stream. If it is too slow, lower the render scale first.

*Shadows and clouds* with Sodium, on the same laptop at 100% render scale and 16 chunks, in different places (open water is
the slowest):

| Picture | Off | On |
| --- | --- | --- |
| Fisheye 4096, 210° | 195 to 220 | 100 to 110 |
| Equirectangular 4096 × 2048 | 230 to 255 | 115 to 145 |

With Sodium, Iris and the BSL v10 shader pack, on the same laptop at 100% render scale and 12 chunks of render distance:

| Picture | Window | BSL as it comes | BSL with shadows, TAA and light shafts off |
| --- | --- | --- | --- |
| 4096 fisheye, 210° | normal game | 26 | 50 |
| 4096 fisheye, 210° | streamed picture | 27 | 51 |
| 4096 x 2048 equirectangular | streamed picture | 51 | 95 |

A shader pack works on every pixel several times, so render scale is what counts. The 4096 fisheye with BSL's shadows on,
light shafts and TAA off, 16 chunks of render distance and the normal game in the window:

| Render scale | Frames per second |
| --- | --- |
| 200% | 15 |
| 100% | 47 |
| 75% | 68 |

With Radiante, in the same world and on the same laptop, a 4096 fisheye of 210° with DLSS on *Performance*:

| Ray tracer | Ray scale | Window | Frames per second |
| --- | --- | --- | --- |
| Full, Ray Reconstruction | 50% | normal game | 26 |
| Full, Ray Reconstruction | 25% | normal game | 60 |
| Fast | 50% | normal game | 59 |
| Fast | 50% | streamed picture | 78 |
| Fast | 25% | normal game | 120 |

NDI sends at most the rate chosen for it, 60 by default. Ray tracing in one render makes the light the same all around;
it is not faster than Minecraft's own look.

## Known limits

- Iris was tested with version 1.12.5, Sodium 0.9.4 and BSL v10. Other packs should work, but effects on the finished
  image treat each view by itself and can leave visible edges, see [Choosing a look](#choosing-a-look).
- While streaming with a shader pack, shadows of moving things follow one frame late every second frame. Packs that also
  collect data about blocks while drawing shadows, for coloured light for example, get them drawn every frame.
- While streaming with a shader pack, the hand in the game's window has Minecraft's own look.
- With Radiante, the normal game view in the window is traced in the same render as the 360° picture, at a lower
  resolution, so it is less sharp than usual.
- Radiante's frame generation is paused while streaming: its extra frames only exist in the window and cannot be
  streamed. It comes back when the outputs are off.
- Changing sizes or switching outputs on and off makes Radiante rebuild, which holds the game up for a few seconds.
- Ray tracing needs a lot of graphics memory. When the chosen size does not fit, the mod traces a smaller picture and
  scales it up to the streamed size; F8 says so. On an 8 GB card that happens with an 8192 fisheye.
- NDI compresses on the processor. By default it is limited to 4096 pixels of width and 60 frames per second.

## Building

Needs a Java 25 JDK. The jar ends up in `build/libs`.

```
gradlew build
```

The part that talks to Spout and NDI is C++ (`native`), and its built DLL is in the repository. To rebuild it, with
Visual Studio's C++ tools and CMake:

```
cmake -S native -B native/build -A x64
cmake --build native/build --config Release
```

Then copy `native/build/Release/s360.dll` to `src/main/resources/natives`. `s360_test.exe`, next to it, tests it alone.

`gradlew runClientGameTest` tests everything in the real game: it hangs coloured blocks around the player and checks
where they are in the picture, also in what Spout and NDI receivers get. Add `-Pbackend=opengl` or `-Pbackend=vulkan`
to choose the graphics system. With `-Pcase=look-all -Pworld=folder -PextraMods=folder` it tests *Shadows and clouds*:
whether anything flickers, scenes by day, night and in rain, switching while streaming, and speed. `-Pcase=iris -Pworld=folder -PextraMods=folder` measures
the speed with Sodium and Iris in a copy of a world. With `-Pcase=radiante-stream -Pworld=folder -PextraMods=folder` it streams a copy of a
world through Radiante while switching outputs and rebuilding shaders.

## Licence

[CC0](LICENSE). It contains Spout, see [THIRD-PARTY.md](THIRD-PARTY.md).

NDI® is a registered trademark of Vizrt NDI AB.
