# Combat Macro

![Combat Macro logo](src/main/resources/assets/combatmacro/icon.png)

Hypixel End island Enderman combat macro for **Minecraft 26.2** on **Fabric**.

Author: **TgrBebu**

## What it does

- Targets **Endermen only**, nearest first, inside `kSearchRadius` (48 blocks).
- Runs an **A\* pathfinder** on the End island terrain. It handles flat ground, stairs, full blocks, slabs, soul sand and other step surfaces (0.5 to 1.0 block tops). It never routes over the void, never drops more than 1 block, and never jumps more than 1 block up.
- The path costs **more next to walls and edges** (`kWallPenalty`), so the route stays in the middle of open ground instead of sliding along walls.
- The view **turns toward the path ahead** every tick: it aims `kLookAhead` (2.5) blocks further along the path and eases into the angle (`kPathAimEase`), so it does not jump from cell to cell. It does not keep the last Enderman aim or the old aim direction.
- The macro runs on the **start of the client tick**, before the player tick, so the walk direction uses the new view angle in the same tick (no one-tick aim lag).
- When the Enderman is inside reach (3 blocks), the macro stops walking, **aims at the Enderman**, and **left-clicks** at full attack cooldown.
- Near Endermen: if A\* returns an empty path (the best goal cell is the player's own cell) or finds no path at all while the Enderman is within `kCloseApproachRange` (5 blocks) and on about the same level, the macro walks straight at it instead of giving up.
- Replans when the Enderman moves more than 1.5 blocks, every 12 ticks, or when it is stuck. An Enderman with no path is skipped for 3 seconds.
- The terrain snapshot (`kGridRadius` 54 blocks around the player) is cached and rebuilt only after the player moves 2 blocks, so replans stay cheap.
- The action bar shows status, distance, waypoints left, and pathfinder stats (nodes expanded and microseconds).

Everything is a constant in [`MacroConfig.java`](src/main/java/com/tgrbebu/combatmacro/MacroConfig.java).

## Keys

| Key | Action |
| --- | --- |
| `R` (toggle, change in Options > Controls) | Turn the macro ON / OFF |

The macro starts **OFF**. It pauses while a screen is open, and stops moving if the player is dead, a spectator, or in a vehicle.

## Build

Needs **Java 25** and Gradle wrapper (9.9.4, included).

```
./gradlew build
```

The jar lands in `build/libs/combat-macro-1.0.1.jar`. A prebuilt copy is at the repo root: `combat-macro-1.0.1.jar`. Put it in `mods/` with Fabric Loader 0.20.1+ and Fabric API 0.161.1+26.2.

## Files

- `gradle.properties` — Minecraft 26.2, loader, Loom, Fabric API
- `src/main/java/com/tgrbebu/combatmacro/CombatMacroClient.java` — entrypoint
- `src/main/java/com/tgrbebu/combatmacro/MacroController.java` — target selection, movement, aim, attack
- `src/main/java/com/tgrbebu/combatmacro/PathFinder.java` — grid A\* with wall penalty
- `src/main/java/com/tgrbebu/combatmacro/MacroConfig.java` — all tunables
- `src/main/resources/assets/combatmacro/icon.png` — mod logo
