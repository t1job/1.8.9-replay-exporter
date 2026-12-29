# Installation

You need the exact versions in [Dependencies](Dependencies.md). Two downloads are not included, because they belong to other projects: ReplayMod and the World Export add-on.

## Minecraft

1. Install **Forge 1.8.9-11.15.1.2318** and start it once, so that it creates the `mods` folder.
2. Put these two files in `.minecraft/mods` (on Windows, press Win+R and enter `%APPDATA%\.minecraft\mods`):
   - `replaymod-1.8.9-2.6.28.jar`
   - `replayexport-1.8.9-1.1.0.jar`
3. Remove older `replayexport-1.8.9-….jar` files. Only one may be there.
4. Start the game. *Replay Export 1.8.9* is listed under Mods.

The launcher's usual 2 GB of memory (`-Xmx2G`) was enough for complete recordings of up to 6:40. If an export says that Minecraft ran out of memory, open Installations > Forge 1.8.9 > Edit > More options > JVM arguments in the launcher and change it to `-Xmx3G`.

## Blender

1. Install **Blender 5.3.1**.
2. Open Edit > Preferences > Add-ons. Click the arrow at the top right and choose **Install from Disk**.
3. Pick `worldexport_blender-1.5.1.zip`, the official add-on.
4. Do the same with `replay189_helper-1.1.0.zip`.
5. Check that both are listed and ticked: *Igrium's Replay Importer* and *Replay Export 1.8.9 Helper*.

File > Import now has **Minecraft 1.8.9 Replay, ready to render (.replay)**.

If you do not want to install the helper, you can run it as a script. See [Blender](Blender.md#without-installing-the-helper).

## Update or remove

- **From 1.0.0 to 1.1.0:** replace the old `.jar` with the new one, and install the new helper `.zip` over the old one. Update both: the old helper ignores the new features. Your settings, old exports and old scenes keep working.
- Mod: replace or delete the `.jar` in `mods`. Settings are in `config/replayexport189.properties`, exports in `replay_exports`.
- Helper: Preferences > Add-ons > Replay Export 1.8.9 Helper. Scenes you already set up keep working without it.

## If something does not work

| What you see | What to do |
|---|---|
| Forge says a mod is missing | ReplayMod is not in `mods`, or it is another version |
| G does nothing | Open a replay first. If you changed the key, look under Options > Controls |
| Blender: "The World Export add-on … is not installed or not enabled" | Install it, or tick its box in Preferences > Add-ons |
