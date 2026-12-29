# Changelog

## 1.1.0

**New**

- **First-person camera:** export what one player saw, as a second camera next to your ReplayMod camera path. Switch or cut between the two in Blender.
- **First-person arms and held items,** as separate animated objects. You can put your own skin on the arms.
- **Particles:** 39 of the 42 particle types of Minecraft 1.8.9 and the flash of fireworks, as objects you can edit. Within 16 blocks as in the game, or within 64 blocks.
- **World around the first-person player,** as an option.
- A sidebar tab *Replay* in Blender's 3D view, for cameras, arms and particles.

**Compatibility**

- All of it is optional. With everything new switched off, exports have the same content as with 1.0.0. Only the version number of the mod inside the file differs.
- The file format is still 2.2. The new data is in [additional files](File_Format.md) that the official add-on and the 1.0.0 helper ignore.
- Files exported with 1.0.0 can still be imported.
- The mod now contains a small Forge core plugin. It makes particles repeatable during an export and does nothing at other times.

**Not included:** a rebuilt walking bob. See [Known limitations](Known_Limitations.md).

## 1.0.0

First release: world, players, mobs, items, animation, light and camera.
