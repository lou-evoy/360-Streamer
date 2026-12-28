# 360 Streamer

Streams Minecraft as a live 360° picture, as a **fisheye dome** or **equirectangular**, over **Spout** and **NDI**.

For Minecraft 26.4.1 with Fabric, on Windows.

![Equirectangular, ray traced with Radiante](docs/equirect-ray-traced.jpg)
*Ray traced with Radiante: one render for the whole picture.*

![Equirectangular, Minecraft's own look](docs/equirect.jpg)
*Minecraft's own look.*

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for Minecraft 26.4.1.
2. Put these into the `mods` folder of that installation:
   - [Fabric API](https://modrinth.com/mod/fabric-api) for 26.4.1
   - `360-streamer-2.0.0+26.4.1.jar`, built as described [below](#building)
3. For NDI, install the free [NDI Tools](https://ndi.video/tools/), which bring the NDI runtime. Spout needs nothing.
4. Start the game, open a world and press **F8**.

Mods for older Minecraft versions, version 1 of this mod included, must not be in the same `mods` folder.

### Choosing a look

| Look | Also install | How the picture is made |
| --- | --- | --- |
| Minecraft's own | nothing | Five or six views, joined without visible seams |
| Ray traced | [Radiante](https://github.com/Gabrieli2806/Radiante-26.3-Fabric) | **One** render: every pixel's ray goes straight to its place in the 360° picture, so light is the same all around |
| Shader packs | [Sodium](https://modrinth.com/mod/sodium) and [Iris](https://modrinth.com/mod/iris) | Six views. Not tested yet, see below |

Radiante does not work together with Sodium or Iris, so use separate installations (or profiles) for them.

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
| Render scale | 200% (the default) renders four times the pixels and averages them, for smooth edges. **4096 at 200% gives what 8192 scaled down would**, with a quarter of the data to send. Lower it for speed |
| Ray scale | The same for Radiante, where 50% is the default. Higher is sharper and much slower |
| Field of view | How much the dome shows; 180° ends at the horizon |
| Dome tilt | Leans the dome's centre from straight up towards the front |
| Turn with player | Off keeps north at the front |
| Window | Whether the game's window shows the normal game or the streamed picture |

In the fisheye picture the sky is in the centre and the front is at the bottom.

While streaming, the game keeps running at full speed when it is left alone, minimised or in the background.

### Speed

Measured on a laptop with a GeForce RTX 5060, 12 chunks of render distance, in one spot of one world:

| Picture | Streamed frames per second |
| --- | --- |
| Fisheye 4096, render scale 100% | about 250 |
| Fisheye 4096, render scale 200% | about 190 |
| Fisheye 8192, render scale 100% | 60 to 100 |
| Fisheye 4096, Radiante, ray scale 50% | about 65 |
| Equirectangular 4096, Radiante, ray scale 50% | about 55 |
| Fisheye 4096, Radiante, ray scale 100% | about 10 |

## Known limits

- Iris has support in the code but has not been tested yet. Shader packs that work on the finished image (bloom,
  vignettes, temporal anti-aliasing) treat each view by itself and can leave visible edges between them.
- With Radiante, the normal game view in the window is cut out of the 360° picture and is less sharp than usual.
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
to choose the graphics system.

## Licence

[CC0](LICENSE). It contains Spout, see [THIRD-PARTY.md](THIRD-PARTY.md).

NDI® is a registered trademark of Vizrt NDI AB.
