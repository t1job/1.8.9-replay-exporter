# Export a recording

**Work on a copy of your recording.** The exporter does not change it, but ReplayMod itself saves camera paths and markers into the file you open. Copy the `.mcpr` in `.minecraft/replay_recordings` first.

## 1. Make a camera path

1. Main menu > Replay Viewer > open the copy.
2. Go to the moment where the scene should start and place the camera.
3. Add a position and a time keyframe. By default **I** adds a position keyframe, **O** a time keyframe and **Z** both.
4. Go to the end of the scene and add both again. Add more position keyframes in between if you like.

To see the scene through a player's eyes, click the player first and add the position keyframes while you are spectating.

You need at least two of each. The path must end before the recording does, and must stay in one world. For a server that moves you to another world, make one path and one export per world.

## 2. Export

Press **G**.

![The export window](images/export_window.jpg)

| Option | Meaning |
|---|---|
| File name | Characters that Windows does not allow are replaced. If the file exists, you are asked before it is replaced |
| World area | How many chunks around the camera to include. 4 is fine for close scenes, 8 for wide views. Only chunks the recording contains can be exported |
| Particles | *off*, *16 blocks* as the game shows them, or *64 blocks* for wide shots. See below |
| Shading | *as in Minecraft*: brightness, coloured light and corner shadows of the game. *none*: plain textures, for your own lamps |
| Motion | *60 poses per second*: how the game really moved between two ticks. *20 poses per second*: one pose per tick, smaller file |
| First person | *off*, or a player whose view you want as a second camera. See below |
| Arms, Items, World | Only with a first-person player: also export their arms, what they hold, and the world around them |

The dialog also shows the folder it saves to: `.minecraft/replay_exports`, unless you set `folder=` in `config/replayexport189.properties`. Your choices are remembered.

### 20 or 60 poses?

Minecraft calculates 20 ticks per second. With **20**, Blender draws straight lines between those poses. Quick arm swings and head turns look a little flat.

With **60**, the poses in between are taken from the game too. The official add-on alone cannot read them, so **60 only works together with the Blender helper**. Without the helper the same file still imports, but shows 20.

### First-person view

Click **First person: off** and pick a player. The one who made the recording is at the top. The export then holds two cameras: your camera path, and what that player saw during the same time. You still need the camera path, because it sets the start and end.

- One player per export. For another one, export again.
- **Arms:** the recording does not contain the skin of the person who recorded it. You get Minecraft's default Alex skin and can choose your own skin file in Blender. In 1.8.9 the arm is only visible with an empty hand or a map.
- **World:** uses the same number of chunks, but around the player. It also adds closed rooms the player is in. Leave it on if the player goes away from your camera.
- The Blender helper is needed for all of this.

### Particles

- **16 blocks:** most particles only appear within 16 blocks of a camera, as in the game. With a first-person player, those around that player are exported too.
- **64 blocks:** also those further away, which the game would not show. The file gets larger.
- The game invents the exact flight of particles anew each time it plays a recording. The export has the right kind, place, time and number, but not the exact flight you saw when recording. Two exports of the same path have the same particles.
- Minecraft's video setting *Particles* counts. Set it to *All*.
- The Blender helper is needed.

## 3. While it runs

You see three steps with a progress bar and, after a few seconds, the time left. The game does not react to anything else meanwhile. Press **Esc** twice to cancel. Nothing is saved then, and you return to the dialog.

Afterwards the replay is back at the same moment, camera and speed as before.

As a guide, whole recordings of 3:38 to 6:40 with 8 chunks took 47 to 84 seconds on the test PC (Ryzen 7 9850X3D). The first-person view and particles within 16 blocks added about a second.

## 4. What you get

- `name.replay`: the only file Blender needs. You can move or rename it.
- `name.replay.log.txt`: what was exported. Read it if something seems to be missing.
  - **PLEASE CHECK**: something went wrong or may be wrong.
  - **LEFT OUT**: things in this recording that cannot be exported.
  - **NEVER EXPORTED**: what this version does not support at all.
  - **DETAILS**: numbers for bug reports.

Next: [import it in Blender](Blender.md).

## If the export fails

An export either finishes completely or leaves no `.replay`. An older file with the same name stays as it was. If the game was closed in the middle, a `name.replay.part` can remain. It is not usable. The next export removes it once it is an hour old, or you can delete it.

| Message | What to do |
|---|---|
| The camera path needs 2 time and 2 position keyframes | Add the missing ones |
| The camera path runs to …, but the recording ends at … | Move the last time keyframe to an earlier moment |
| The recording is damaged and can only be read up to … | Export only the part before that moment |
| The recording does not match its own checksum | The export works, but compare it with the replay |
| The recording changes to another world | One path and export per world |
| Minecraft ran out of memory | Allow more memory (see [Installation](Installation.md)), or use a smaller world area or shorter path |
| Particles were not exported (in the log) | Another mod has replaced the game's particle code, or the mod was not loaded completely. Restart the game without other mods |
| Cannot create the folder / not enough space | Check the folder in the dialog. An export needs at least 100 MB free |

For anything else, look in `logs/latest.log` in the game folder.
