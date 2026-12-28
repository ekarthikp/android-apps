# The Glass Clause

A stealth sniper game for Android, built in Godot 4. You are an insurance adjuster with a rifle: every death has to pass as an uncontested accident, and a bullet in the insured voids the claim.

This branch holds Act I, Villa Aurelia, as a real-time 3D game. Everything on screen is generated in code: there are no model, texture or audio files. The level is boxes and a generated terrain mesh, the trees and rocks are noise-deformed meshes, the people are jointed figures made of capsules, and the sounds are synthesised at start-up. It plays like the finished thing and does not look like it: the look is the ceiling of generated shapes, and getting past it takes modelled art.

## What is in the game

- Scope with true magnification (1x, 2.5x, 5x, 8x); aim sensitivity scales with it. The picture is drawn through a lens: slight barrel distortion, colour fringing at the edge, a soft vignette, veiling glare when the rifle swings towards the low sun, and a blackout on recoil that opens again from the centre.
- Touch aiming with a velocity curve and One Euro smoothing, plus optional gyroscope fine aim.
- A rifle with mass: figure-of-eight breathing sway, Hold Breath with stamina, recoil, bolt cycle, and a wobble after a fast swing that takes a moment to settle.
- Focus: holding breath slows the world, more the higher the magnification, and a clean kill or a triggered accident holds for a beat.
- Rounds flown step by step with drop, drag and wind, ray-cast against the world each step, pushing whatever loose object they hit and leaving a brief wake in the air.
- Six people on routines who speed up, brake and turn with inertia.
- Senses built for 3D: a vision cone with real sight lines (walls block, glass does not), a per-person reaction time, a startle at loud noise, and a double-take before a body is understood.
- Accident rules: a death that looks like an accident brings those in earshot running, shaken, with no idea where the rifle is. A round that lands right beside someone, or a body shot in plain view, is what raises the alarm.
- An alarm that spreads by shout and radio over a few seconds. One guard escorts the insured to the road; the others take cover behind columns and walls.
- Four set-ups: the glass rail over the pool, the fuse box and the wet patio, the hoist over the drive (a pallet and slabs that fall, bounce and scatter under physics), the car alarm.
- Physics ragdolls (Jolt), with dust, sound and camera shake scaled to how hard things land and how far away the camera is. A failing rail throws glass slivers, broken concrete and bent bar as separate bodies under a spreading dust cloud.
- Golden-hour light: ACES tone mapping, sky-and-ground fill, exponential haze, glass with Fresnel reflection, and a pool with moving ripples and caustics on its floor.
- An evening that moves: the sun sinks over the six minutes, shadows lengthen and swing, lamps come up.
- Sound placed in the world: quieter and duller with distance, late by the speed of sound, never the same pitch twice, with footsteps, cicadas, gusts and the shot echoing back off the far shore.
- A slow-motion camera on accidents, and a payout sheet with riders.

## Layout

| Path | Contents |
| --- | --- |
| `scripts/aim.gd`, `scripts/weapon.gd` | Optics, touch and gyro aiming, sway, recoil, ballistics |
| `scripts/sim.gd` | The rules: routines, suspicion, accidents, alarm, payout |
| `scripts/villa.gd`, `scripts/level.gd` | The level, built in code, and the data it hands the rules |
| `scripts/figure.gd` | People: posing, hit boxes, ragdolls |
| `scripts/game.gd`, `scripts/hud.gd`, `scripts/main.gd` | The contract, the scope overlay and controls, the menus |
| `scripts/mats.gd`, `scripts/fx.gd`, `scripts/sfx.gd` | Generated materials and shaders, particles and debris, sounds |
| `scripts/flora.gd` | Trees, shrubs, rocks and rubble as generated meshes |
| `tests/` | Rule checks and a scripted playthrough, run headless |
| `rules-kotlin/` | The earlier Kotlin rules and their checks, kept as the reference |

## Building

Every push builds a signed APK on GitHub Actions and publishes it to the `apk-builds-app-glass-clause` branch as `app.apk`, with the build log and the result of the checks beside it. The workflow downloads Godot 4.6.3 and its Android export templates; nothing else is needed.

To run the checks locally with a Godot 4.6 binary:

```
godot --headless --path . -s res://tests/unit.gd
godot --headless --fixed-fps 60 --path . -s res://tests/play.gd
```

## Signing

`signing/app.jks` is a fixed, publicly known key (password `android`). It exists so that updates install over earlier builds on your own phone. A store release would need a private key.
