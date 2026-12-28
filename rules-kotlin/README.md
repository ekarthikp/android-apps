# The Glass Clause: rules in Kotlin

The game rules for The Glass Clause, a stealth sniper game in which every death has to pass as an accident. This folder is logic only: no rendering and no Android code. It is kept as the tested reference for the 3D game in this branch.

## What is here

| File | Contents |
| --- | --- |
| `core/Aim.kt` | Scope optics, touch aiming (acceleration curve, One Euro filter), gyro aiming, touch controls |
| `core/Weapon.kt` | Breathing, sway, hold breath, recoil, bolt cycle, stepped ballistics with drop, drag and wind |
| `core/Config.kt` | Rifles, settings, riders, weather, mission configuration |
| `core/Level.kt`, `core/Levels.kt` | Level model and the four acts as data |
| `core/Npc.kt` | Characters, poses, ragdoll, particles |
| `core/Engine.kt` | The simulation: guards and suspicion, accidents, kill-cam, endings, payout |
| `core/Story.kt` | Dossiers, clues and endings text |
| `core/Bot.kt` | A scripted marksman used by the checks |
| `Tests.kt` | 98 checks: optics, touch feel, ballistics against an independent solver, guard states, full playthroughs of every act |

The simulation here is a side-on 2D plane. The 3D game does not run this code; it reimplements the same rules in GDScript.

## Running the checks

```
./test.sh
```

Needs JDK 17 or newer and a local Gradle install; the script borrows the Kotlin compiler that ships inside Gradle. Set `GRADLE_HOME` if Gradle is not at `/opt/gradle`.
