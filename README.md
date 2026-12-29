# Frizzzle's Skiing

**English** | [简体中文](README_zh.md)

A Minecraft 1.21.1 skiing and snowboarding mod (for **Fabric** and **NeoForge**), featuring downhill carving physics, mid-air grabs and flip tricks, crash physics, a 2D/3D ski map with downhill route recommendations, and an in-game board painting workshop.

---

## Requirements

- **Minecraft**: `1.21.1`
- **Java**: `21+`
- **Fabric**: Fabric Loader `>= 0.16.0` + [Fabric API](https://modrinth.com/mod/fabric-api) ([Mod Menu](https://modrinth.com/mod/modmenu) is recommended for opening the settings screen)
- **NeoForge**: NeoForge `>= 21.1` (settings screen opens directly from the Mods menu)

## Crafting & Core Gameplay

- **Skis**: Crafted from planks + leather. Equip in the boots slot to ride, and hold a stick as a ski pole to push off and gain speed.
- **Snowboard**: Crafted from planks + leather. Supports regular/goofy stance switching, toe/heel-edge carving, and multiple mid-air grab tricks.
- **Board Workshop**: Place it, right-click to mount a pair of skis or a snowboard, then right-click empty-handed to open the layered painting studio — featuring brushes, spray cans, gradients, stencils, lettering, symmetry, masking tape, a live 3D preview, and reusable board blueprints.
- **Board Rack**: Displays customized skis or snowboards and lets you paint them directly in-world using a spray can or board paintbrush.
- **Mixed Pigment**: Crafted from any dyes to save finished workshop designs or refill handheld spray cans and paintbrushes.

> Both the Board Workshop and Board Rack are wooden blocks and can be broken quickly with an axe (`minecraft:mineable/axe`).

## Default Controls (Rebindable in Game Settings)

| Action | Default Key |
| --- | --- |
| Step Out of Skis or Board / Back In | `G` |
| Lean Forward / Front Flip | `A` |
| Lean Back / Back Flip | `D` |
| Lean Left / Left Side Flip | `Z` |
| Lean Right / Right Side Flip | `V` |
| Air Grab (combine with movement keys to choose grab) | `B` |
| Show / Hide Downhill Route Guide | `R` |
| Open Ski Map | `M` (`V` for 2D/3D, `H` for Elevation/Surface, `R` to recommend downhill runs) |

> By default, `A`/`D` overlap with vanilla strafe keys, and selecting forward/back grabs (`B` + `A`/`D`) will also trigger front/back flips. To avoid overlap, rebind them under **Controls → Key Binds → Frizzzle's Skiing** (for example, to Mouse 4 / Mouse 5).

## Settings & Experimental Features

Open **Frizzzle's Skiing Settings** via **Mod Menu (Fabric)** or the **Mods list (NeoForge)**:

- **Routes & Minimap**: Configure route search reach, preferred slope steepness, and the in-ride minimap.
- **Camera & Motion**: Configure snow particles, body lean scale, drop-view dip, flip camera, and maximum aerial rotation rate.
- **Radio or Joystick**: Disabled by default; enable to bind RC transmitter or gamepad channels, calibrate stick endpoints, and assign a jump switch.
- **Experimental Features**: All off by default; opt in on the separate screen:
  - **Wall Riding (`wall_ride`)**: Smoothly transition onto curved walls and launch out of 90° halfpipes; test with `allow-flight=true` before enabling on multiplayer servers.

## Optional Companion Mods

None of these mods are required; installing them automatically unlocks enhanced integration:

- **Frizzzle's Dream**: Real-time long-range alpine terrain and route prediction through a public read-only query API.
- **Octant**: Supports quarter-block subdivided snow surfaces and deep powder snow tracks.
- **Voxy / Distant Horizons / Tellus**: Automatically uses LOD and distant terrain data to extend the map horizon.
- **Nano XeSS**: Automatically outputs per-part motion vectors for custom ski/snowboard and binding meshes, falling back safely if any incompatibility occurs.

## Building & Verification (Developers)

Requires JDK 21:

```powershell
# Run core and Fabric unit tests (including Mixin audit)
.\gradlew.bat :core:test :1.21.1-fabric:test --console=plain

# Run NeoForge Mixin audit
.\gradlew.bat :1.21.1-neoforge:runData --console=plain

# Build, verify, and stage Fabric + NeoForge release JARs and SHA256SUMS.txt into build/release/
.\gradlew.bat stageRelease --console=plain
```

## License

Licensed under the [GNU Affero General Public License v3.0](LICENSE) (`AGPL-3.0-only`).
