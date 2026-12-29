# Dependencies

## To use it

| What | Exact version | Where | Included |
|---|---|---|---|
| Minecraft Java Edition | 1.8.9 | Minecraft Launcher | no |
| Minecraft Forge | 1.8.9-11.15.1.2318 | files.minecraftforge.net | no |
| ReplayMod | 1.8.9-2.6.28 | replaymod.com | no |
| Java | 8, 64-bit (tested with 8u514-b01) | the launcher brings its own Java 8 | no |
| Blender | 5.3.1 | blender.org or Steam | no |
| World Export Blender add-on | 1.5.1, format 2.2 | github.com/Igrium/mc-world-export | no |
| Replay Export 1.8.9 (mod) | 1.1.0 | this package | yes |
| Replay Export 1.8.9 Helper (Blender) | 1.1.0 | this package | yes |

These are the versions it was tested with. The mod asks Forge for ReplayMod but does not check its version. The helper asks for Blender 5.3 or newer, and gives a warning in anything other than 5.3.

SHA-256 of the two files from other projects that were used for testing:

    664f8c42538af77a9f08ddd2cf7ceabc82a5fa45303c1c0d8d4c35ccaa682358  replaymod-1.8.9-2.6.28.jar
    25444a9dc08fddcac17daf0fbaba1af5904a901f91e7233662e0edf1ac3a7cb4  worldexport_blender-1.5.1.zip

## To build it

| What | Version |
|---|---|
| Gradle (downloaded by the wrapper) | 9.4.1 |
| gg.essential.loom | 1.15.48 |
| dev.architectury:architectury-pack200 | 0.1.3 |
| MCP mappings | mcp_stable 22-1.8.9 |
| JDK for compiling and unit tests | Java 8 (tested with 8u514-b01) |
| JDK that runs Gradle | tested with 25.0.5 |
| JUnit | 4.13.2 |
| Python for the test tools | tested with 3.14.11 |

Put `replaymod-1.8.9-2.6.28.jar` in `libs/`, and set the path of your JDK 8 in `gradle.properties` (`org.gradle.java.installations.paths`). Then run:

    gradlew build

The mod is written to `build/libs/`. `python tools/make_release.py` builds the release package.
