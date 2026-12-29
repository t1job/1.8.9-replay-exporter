# Known limitations

## Not exported

- Name tags and the health number under them
- Clouds, fog and the tint under water
- Water, fire, a pumpkin or the inside of a block over the whole first-person view
- The ghost of the elder guardian that fills the screen
- Block-breaking cracks, beacon beams, the mob inside a spawner, the end portal surface
- The flash of a lightning strike on the world, the Wither's darkening, and changes in the time of day
- See-through bodies of invisible entities
- Barriers, which are invisible in the game too
- Sounds and chat

The export log repeats the important ones and lists anything else it had to leave out.

## Looks slightly different

- The sky is one colour, taken at the start.
- Water, lava and fire move at the right speed but may be in another phase than in the game.
- Glows, such as the charged creeper, differ slightly in brightness. The enchantment shimmer uses the add-on's pattern.
- Minecraft's round shadow does not bend over steps, and fades with distance from the recorded camera. For another camera, *Sun* shadows are the better choice.
- Light changes are checked once per second. Light and hurt colours change in 32 steps.
- The fishing bobber is too dark. Experience orbs may be too; that was not checked.
- If your camera flies through a closed room, its inside can look like sky, because rooms that nobody can see into are left out.
- Leads and fishing lines are thin bars. The enchanting table's book does not move.
- Slime blocks look more solid than in the game. Distant sign text looks fainter.
- When a player suddenly turns or jumps to a new place, an in-between pose can be off for 1/60 second, by up to 0.86 blocks in the tests.
- Random looks, such as arm sway, are fixed per entity and may differ from what you saw while playing.
- In the first 0.15 seconds of a recording, players glide into place. ReplayMod shows the same.
- In one synthetic frame, a firework rocket is visible in Blender but not in the game. The cause is unknown.

## First-person view

- **No walking bob.** ReplayMod does not record it and shows none, and the export follows the replay. This version has no option to rebuild it from the movement.
- It is what the replay shows, not exactly what the player saw live. ReplayMod stores positions in steps of 1/32 block and views in steps of 1.4 degrees.
- **Your own skin is not in the recording.** Choose it in Blender with *Arm skin...*.
- Switching between two identical items shows no animation, because the recording does not contain it.
- A cast fishing rod is shown as cast. ReplayMod forgets the cast when it starts to spectate and shows it not cast.
- Your own fishing line starts at the hand of the body, not at the rod you see. ReplayMod does the same.
- While the player is not there, the camera waits where it was.
- Where the recording itself has no blocks, first person has none either. The log says for how long.
- A map in the hand can change 128 times per export.
- Without the helper installed, shadows that only the first-person camera should show also appear for the other camera, and the 3D view can show the own body one frame too long at a cut.

## Particles

- **The exact flight differs from what you saw when recording,** because the game invents it anew on each playback. Kind, place, time and number are right.
- Block-hit particles are missing. The game only shows them to the person playing, never in a replay.
- EEVEE does not blur moving particles. Cycles does.
- In Cycles, sparks that are almost see-through can overlap in a different order than in the game.
- See-through colours are exact on two background brightnesses and slightly off elsewhere, by about 4 of 255 on average.
- If rain starts or stops during the export, particles and world are too bright or too dark, because the light level of the sky stays as at the start.
- The game allows 4,000 particles of one kind. The log says when that was reached.

## Use

- One export covers one world. A path that changes worlds is refused with a message.
- A path that starts late takes longer, because everything before it is played first.
- All exported chunks are visible from the start, even if the game loaded them later.
- The 60 poses per second, the first-person view and particles need the Blender helper.
- The game does not respond during an export, except to Esc.
- Repeated exports of the same path are normally identical. Rarely, a number differs in its last digit, for example the field of view by 0.0001 degrees in one frame.

## Only tested with synthetic recordings

The test recordings are three TNT Tag games from one server. They contain no armour, capes, vehicles, projectiles or armour stands, few mobs, and no chests being opened, water, lava or banners. These work in **recordings made for testing**, compared picture by picture with the game, but **have not been seen in real gameplay**. If something looks wrong there, trust the replay and not the export.

The same is true for these parts of the first-person view and particles:

- **Items in the first-person hand:** in the real recordings, the player held only TNT, a compass or nothing. Swords, blocking, eating, drinking, bows, maps, enchanted items and all other blocks were tested in synthetic recordings only.
- **Particle types:** the real recordings contain seven: block breaking, landing dust, critical hits, smoke, large smoke, flames and potion effects. The others are synthetic only.
- **Things that always face the viewer** in first person, such as snowballs, experience orbs, fireballs and flames on entities.

## Not tested

- Cycles on the graphics card (rendering was tested on the processor)
- OptiFine, shaders, other mods and their blocks or entities
- Resource packs with their own block or item models (a pack with replaced textures works)
- The Nether, the End, the ender dragon and giants
- Recordings longer than 6:40, much larger maps, or many more entities
- Other versions of Minecraft, Forge, ReplayMod, Java, Blender or the World Export add-on
- macOS and Linux
