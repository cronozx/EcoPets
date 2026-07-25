# EcoSkills custom stat definitions for the JJK pets

The JJK pets grant EcoSkills stat modifiers through EcoPets' `*_buff` effects
(`cooldown_reduction_buff`, `shrine_damage_buff`, etc.). Those effects only do
anything if the referenced stat actually exists in EcoSkills. EcoSkills 3.67.0
ships `strength`, `defense`, `crit_damage`, `health`, `speed`, etc. out of the
box, but the stats below are **custom** and must be defined on the server.

## Installation

Copy every `.yml` file in this folder into:

```
plugins/EcoSkills/stats/
```

then run `/ecoskills reload` (or restart the server).

The stat id is the file name, e.g. `shrine_damage.yml` defines the stat
`shrine_damage`, matching the `EffectStatBuff(..., "shrine_damage")`
registration in `EcoPetsPlugin.kt`.

## Stats included

| File | Stat id | Used by pet(s) |
| ---- | ------- | -------------- |
| `damage_reduction.yml` | `damage_reduction` | Mahito |
| `cooldown_reduction.yml` | `cooldown_reduction` | Yuta |
| `boogie_woogie_cooldown_reduction.yml` | `boogie_woogie_cooldown_reduction` | Todo |
| `shrine_damage.yml` | `shrine_damage` | Sukuna |
| `limitless_damage.yml` | `limitless_damage` | Gojo |
| `idle_transfiguration_damage.yml` | `idle_transfiguration_damage` | Mahito |
| `shikigami_damage.yml` | `shikigami_damage` | Megumi |
| `black_flash_damage.yml` | `black_flash_damage` | Rage Yuji |

> `cursed_energy` is intentionally **not** included here — it is expected to
> already be defined on the server (SailoraCore / MythicMobs read it). Only the
> stats new to these pets are provided.

## Important: these are pure "data" stats

Every stat here has an empty `effects: [ ]` block on purpose. They do **not**
apply any vanilla attribute (no bonus health, no movement speed, etc.). They are
plain numeric values that external systems read:

- SailoraCore / MythicMobs skills read them via the placeholder
  `%ecoskills_<stat>%`.

In particular, the ability-damage stats (`shrine_damage`, `limitless_damage`,
`idle_transfiguration_damage`, `shikigami_damage`, `black_flash_damage`) have
**no effect on their own**. They only matter once your MythicMobs damage
formulas multiply the ability's damage by them, e.g.:

```
damage{amount=<baseDamage> * (1 + <caster.stat.ecoskills_shrine_damage> / 100) }
```

or, using the PlaceholderAPI form inside a MythicMobs formula:

```
(1 + %ecoskills_shrine_damage% / 100)
```

Until the corresponding MythicMobs formula references the stat, buffing it does
nothing visible in-game.
