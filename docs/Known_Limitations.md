# Known limitations

## Not exported

- Name tags and the health number under them
- The first-person arm and held item of a spectated player
- Particles, including torch flames and smoke; clouds, fog and the tint under water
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
- Leads and fishing lines are thin bars. The enchanting table's book does not move.
- Slime blocks look more solid than in the game. Distant sign text looks fainter.
- When a player suddenly turns or jumps to a new place, an in-between pose can be off for 1/60 second, by up to 0.86 blocks in the tests.
- Random looks, such as arm sway, are fixed per entity and may differ from what you saw while playing.
- In the first 0.15 seconds of a recording, players glide into place. ReplayMod shows the same.
- In one synthetic frame, a firework rocket is visible in Blender but not in the game. The cause is unknown.

## Use

- One export covers one world. A path that changes worlds is refused with a message.
- A path that starts late takes longer, because everything before it is played first.
- All exported chunks are visible from the start, even if the game loaded them later.
- The 60 poses per second need the Blender helper.
- The game does not respond during an export, except to Esc.

## Only tested with synthetic recordings

The test recordings are three TNT Tag games from one server. They contain no armour, capes, vehicles, projectiles or armour stands, few mobs, and no chests being opened, water, lava or banners. These work in **recordings made for testing**, compared picture by picture with the game, but **have not been seen in real gameplay**. If something looks wrong there, trust the replay and not the export.

## Not tested

- OptiFine, shaders, other mods and their blocks or entities
- Resource packs with their own block or item models (a pack with replaced textures works)
- The Nether, the End, the ender dragon and giants
- Recordings longer than 6:40, much larger maps, or many more entities
- Other versions of Minecraft, Forge, ReplayMod, Java, Blender or the World Export add-on
- macOS and Linux
