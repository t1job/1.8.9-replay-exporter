# Import in Blender

Install the World Export add-on and the helper first, see [Installation](Installation.md).

## In one step

1. Start with an empty scene (select everything and delete it).
2. File > Import > **Minecraft 1.8.9 Replay, ready to render (.replay)**.
3. Pick the file. The options are on the right side of the file window. The defaults are a good start.
4. Press Space to play, or F12 to render.

The view looks through the recorded camera and shows the materials. Large files freeze Blender for a while. The biggest test file (6:40) took about 20 seconds and 2 GB of memory.

| Option | Meaning |
|---|---|
| Frame rate | **60** shows every pose. **30** every second one. *Keep the scene's* leaves it alone |
| Smooth motion | Adds the poses between ticks. Only for files exported with 60 poses |
| Minecraft look | Shows the game's light. Turn it off to light the scene yourself |
| Shadows: Minecraft | Round shadows under characters, as in the game |
| Shadows: Sun | Characters cast real shadows from a lamp called *Minecraft Sun*. You can turn it |
| Shadows: None | No shadows under characters |

Choose the frame rate **here, not later**. Blender does not stretch the animation when you change it afterwards.

## In two steps

Use this if you want the official add-on's own options.

1. Set Output > Frame Rate to **60**.
2. File > Import > **Minecraft Replay** (the official add-on).
3. File > Import > **Set Up Imported Minecraft 1.8.9 Replay**, and pick the same file.

### Without installing the helper

After step 2, open `setup_replay_camera.py` in Blender's Text Editor, press **Run Script** and pick the same file.

## What is in the scene

- *Minecraft Camera*, attached to the animated empty *Camera*. It has the recorded field of view. To film from elsewhere, add your own camera.
- One armature per player, mob or item, with ordinary keyframes and bones such as `head` and `left_arm`.
- `section_x_y_z`: the world in pieces of 16 blocks. Pieces ending in `_light_…` replace each other when light or blocks change.
- Everything is ordinary Blender data that you can edit. The textures are stored in the `.blend`, so you can delete the `.replay` afterwards.

A player you spectated is hidden while the camera looks through their eyes. To see them from outside, delete the visibility keyframes of their parts.

## Rendering

- Both Cycles and EEVEE work and look nearly the same. With *Minecraft* or *None* shadows, 8 to 16 Cycles samples are enough.
- The helper sets View Transform to *Standard*, so colours match the game. Other settings such as AgX change them.

## Several replays in one scene

Import them one after another. Choose *Keep the scene's* frame rate for the second. Sky colour and scene length then follow the last one.

## Messages

| Message | What to do |
|---|---|
| The World Export add-on … is not installed or not enabled | Install it or tick its box |
| File not found / Pick a .replay file | Check the path |
| This is a ReplayMod recording | You picked the `.mcpr`. Export it in Minecraft first |
| The file is damaged or incomplete | Copy it again or export it again |
| This file was not made by Replay Export 1.8.9 | Use the official add-on alone |
| This is not the .replay file that was imported | Pick the file you imported in step 2 |
| The replay in this scene is already set up | To change options, undo or import it again |
| The scene runs at …, but the replay was imported for … | Undo, set the frame rate, import again |

None of these change your scene, except the last one, which is only a warning.
