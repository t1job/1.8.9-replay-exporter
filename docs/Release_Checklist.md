# Release checklist

For version 1.1.0. A tick means it was done with the final build.

## Prepare

- [x] The version is the same in `gradle.properties`, `ReplayExportMod.VERSION`, `blender_manifest.toml`, `bl_info` and the mark in the scene. `make_release.py` checks this
- [x] SHA-256 of the original recordings written down
- [x] Only copies of recordings are used for testing

## Build

- [x] `gradlew build` works and all unit tests pass
- [x] Only one jar is in `build/libs`
- [x] The jar contains no ReplayMod, Minecraft or Forge classes. `make_release.py` checks this

## Minecraft

- [x] Dialog: wrong input, cancel, replace, low memory and blocked folder (`ui`, `ui_cancel`, `ui_replace`, `ui_memory`, `ui_blocked`)
- [x] Playback returns to the same moment, camera and speed
- [x] Broken recordings (`make_broken.py`) are refused or give a warning
- [x] Killing the game while it saves leaves the older file intact (`kill_while_saving.py`)
- [x] The three complete recordings export with 2 GB
- [x] Without the new features, exports have the same content as with 1.0.0, apart from the version number of the mod (`compare_exports.py`)
- [x] First-person view, arms, items and particles agree with the game (`check_first_person.py`, `check_hand.py`, `check_particles.py`)
- [x] Exporting twice gives the same content (`compare_exports.py`, `compare_between.py`)

## Blender

- [x] Both zips install in an empty profile (`test_helper.py`: `install`, `render:MINECRAFT`, `render:SUN`, `render:NONE`)
- [x] The packaged helper works in an empty profile, over the older release, and its scenes open without it (`test_release.py`)
- [x] Menu, undo and Run Script work in a window (`test_helper_window.py`)
- [x] Pictures match the game's screenshots (`check_all.sh`, `render_only.sh`)
- [x] Cycles and EEVEE agree in all shadow modes (`check_modes.py`)
- [x] Old and new files work with the old and the new helper (`test_versions.py`)
- [x] First person, arms, items and particles (`test_first_person*.py`, `test_hand*.py`, `test_particle*.py`), and all of it in one scene (`test_all_together.py`)
- [x] The scene can be edited, saved and opened again (`check_editable.py`)
- [x] Camera, entities, equipment and motion agree with the recording (`check_camera.py`, `check_entities.py`, `check_equipment.py`, `check_drift.py`, `check_motion_in_blender.py`)
- [x] **Someone has looked at the pictures.** Numbers alone once missed a scene with no Minecraft light at all

## Finish

- [x] The installed official add-on is identical to its download
- [x] The original recordings have the same SHA-256
- [x] `python tools/make_release.py` runs without a complaint
- [x] The jar in the package is the one that was tested, and the packaged source code builds the same jar
- [x] The package contains no recordings, no exports, no ReplayMod and no World Export add-on
- [x] Limitations and untested features are up to date
