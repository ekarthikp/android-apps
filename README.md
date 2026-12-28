# The Glass Clause

A stealth sniper game for Android, built in Godot 4. You are an insurance adjuster with a rifle: every death has to pass as an uncontested accident, and a bullet in the insured voids the claim.

This branch holds Act I, Villa Aurelia, as a real-time 3D game. Everything on screen is generated in code: there are no model, texture or audio files. The level is boxes and a generated terrain mesh, the people are jointed figures made of capsules, and the sounds are synthesised at start-up. It is a graybox, meant to prove the rifle, the rules and the build before any art goes in.

## What is in the game

- Scope with true magnification (1x, 2.5x, 5x, 8x); aim sensitivity scales with it.
- Touch aiming with a velocity curve and One Euro smoothing, plus optional gyroscope fine aim.
- Breathing sway, Hold Breath with stamina, recoil, bolt cycle.
- Rounds flown step by step with drop, drag and wind, and ray-cast against the world each step.
- Six people on routines. Guards tell an accident from a shooting: accidents get investigated, gunfire raises the alarm and the insured runs for the road.
- Four set-ups: the glass rail over the pool, the fuse box and the wet patio, the hoist over the drive, the car alarm.
- Physics ragdolls (Jolt), a slow-motion camera on accidents, and a payout sheet with riders.

## Layout

| Path | Contents |
| --- | --- |
| `scripts/aim.gd`, `scripts/weapon.gd` | Optics, touch and gyro aiming, sway, recoil, ballistics |
| `scripts/sim.gd` | The rules: routines, suspicion, accidents, alarm, payout |
| `scripts/villa.gd`, `scripts/level.gd` | The level, built in code, and the data it hands the rules |
| `scripts/figure.gd` | People: posing, hit boxes, ragdolls |
| `scripts/game.gd`, `scripts/hud.gd`, `scripts/main.gd` | The contract, the scope overlay and controls, the menus |
| `scripts/mats.gd`, `scripts/fx.gd`, `scripts/sfx.gd` | Generated materials, particles and sounds |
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
