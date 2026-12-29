# File format

Replay Export 1.8.9 writes the `.replay` format 2.2 of the World Export project. A `.replay` is a zip file. This page describes only what version 1.1.0 adds. You need it only if you write your own importer.

- **Everything here is optional.** Files without these entries are normal 1.0.0 files.
- **`extras.json` lists what is there,** each with its own version number, for example `{"firstPerson":1,"hand":1,"particles":1}`. A reader should skip sections it does not know, and versions other than 1.
- Numbers in the `.bin` files are big-endian.
- **Steps:** all sections have `poses` steps, from 0. There are `samplesPerSecond` × `betweenSteps` steps per second: 20 × 3 with 60 poses, 20 × 1 with 20 poses.
- **Coordinates** are Minecraft's, in blocks, relative to `origin` in `meta.json`. Rotations are quaternions in the order w x y z.

The mod checks these files after writing them, and the Blender helper checks them before it changes the scene.

## firstPerson, version 1

`first_person.bin`: eight doubles per step. Position x y z, rotation w x y z as for the entity `Camera`, vertical field of view in degrees. If all eight are NaN, the player is not there.

`first_person.json`:

| Field | Content |
|---|---|
| `player` | Name of the player |
| `samplesPerSecond`, `betweenSteps`, `poses` | See above |
| `hide` | Entities that are invisible from this camera: the player's own body and shadow |
| `shadows` | Optional. For each round shadow, rows of [sample, strength] as seen from this camera. The strength for the other camera is in `entity_info.json`. A sample is `betweenSteps` steps |
| `turning` | Optional. For each entity, the parts that the game turns to the viewer: 1 completely, 2 only around the vertical axis. The file holds them turned to the normal camera |
| `views` | Together with `turning`. Rows of [step, yaw and pitch of this camera, yaw and pitch of the normal camera], in the game's degrees |

## hand, version 1

Needs `firstPerson`. Arms and held items of that player.

`first_person_hand.bin`: first, five doubles per step: vertical field of view of the hand in degrees, light as red green blue, replay time in milliseconds. All NaN while there is no hand. After that, the rows of each piece in the order of the JSON file: the step as a 32-bit integer, then ten 32-bit floats: position x y z, rotation w x y z, scale x y z. They are relative to the eye: x right, y up, z backwards. A piece is visible only in steps that have a row.

`first_person_hand.json`:

| Field | Content |
|---|---|
| `samplesPerSecond`, `betweenSteps`, `poses` | See above |
| `model` | Arm width: `default` (4 pixels) or `slim` (3 pixels) |
| `textures` | Pictures in `first_person/`. `frames` pictures are stored below each other; `changes` has rows of [step, frame] |
| `glint` | Optional. Picture of the enchantment shine |
| `pieces` | `name`, `kind` (`arm`, `sleeve` or `item`), `side`, `flags` (as for entity materials), `cull`, `rows`, and the mesh |

The mesh has, for each quad, four corners in `xyz` and `uv`, a colour per corner in `rgb`, the number of its picture in `texture`, and optionally `normal` and `glintUv`. Arms and sleeves have both widths under `models`.

## particles, version 1

`particles.json`: `samplesPerSecond`, `betweenSteps`, `poses`; `distance`, which is 16 or 64 blocks; the numbers of `sprites`, `particles` and `rows`; `types` with Minecraft's `name`, `count`, and `flat` for footprints, which lie on the ground; `textures`, the picture files.

`particles.bin`: three tables of 32-bit values, one column after the other. A column is stored as all highest bytes, then all second bytes and so on, because that packs better.

| Table | Columns |
|---|---|
| Sprites | Number of the picture; left, top, right, bottom as fractions of it (float), top being 0 |
| Particles | Type; first step; number of rows; replay time of the game tick that made it, in milliseconds; planned lifetime in game ticks; reach; velocity x y z when it appeared, in blocks per tick (float) |
| Rows, one per particle and step | Centre x y z (float); half its width in blocks (float), 0 while it is invisible; colour as red green blue alpha bytes; light as 0 red green blue bytes; sprite |

- **Reach** is a sum: 1 if the game shows the particle to the normal camera, 2 if it is within reach of the first-person player.
- The game multiplies picture, colour and light.
