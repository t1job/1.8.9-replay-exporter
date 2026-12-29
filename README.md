# Replay Export 1.8.9

Exports Minecraft **1.8.9** ReplayMod recordings to the `.replay` format, so they can be opened in Blender as real, editable 3D scenes: world, players, skins, animation and camera. Since 1.1.0 also a first-person view with arms and held items, and particles.

![The same scene in Blender with the three shadow modes, in Cycles (top) and EEVEE (bottom)](docs/images/p5_shadows.jpg)

![First-person camera, arms and particles in Blender](docs/images/blender_panel.jpg)

Download it from the [releases page](https://github.com/t1job/1.8.9-replay-exporter/releases). It has two parts, and it uses the official **World Export** Blender add-on by Igrium without changing it.

| Part | File |
|---|---|
| Minecraft mod | `replayexport-1.8.9-1.1.0.jar` |
| Blender helper | `replay189_helper-1.1.0.zip` |

1. [Install it](docs/Installation.md)
2. [Export a recording](docs/Exporting.md)
3. [Import it in Blender](docs/Blender.md)

Also: [what is new](docs/Changelog.md), [known limitations](docs/Known_Limitations.md), [dependencies and exact versions](docs/Dependencies.md), [file format](docs/File_Format.md), [release checklist](docs/Release_Checklist.md).

**Tested only with** Minecraft 1.8.9, Forge 11.15.1.2318, ReplayMod 1.8.9-2.6.28, Java 8, Blender 5.3.1 and World Export add-on 1.5.1 on Windows 11. Other versions, OptiFine and shaders have not been tested.

License: GPL-3.0, see `LICENSE`. This is an unofficial project, not made by Mojang, the ReplayMod team or Igrium. ReplayMod and the World Export add-on are separate downloads and are not included.
