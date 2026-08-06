# JJK pets

These ten pets are **not** shipped inside the EcoPets jar. They live here so a
single build can serve every server: the jar carries only the stock pets, and
servers that want the JJK set opt in by copying these files.

They depend on EcoSkills. Each pet grants stat modifiers through EcoPets'
`*_buff` effects (`cursed_energy_buff`, `limitless_damage_buff`, and so on),
which `EffectStatBuff` only registers when EcoSkills is enabled. On a server
without EcoSkills these pets still load, but every buff is an unregistered
effect id — libreforge logs a violation for each and the perk does nothing.

## Installation

On a server that has EcoSkills:

1. Install the custom stats first — copy every `.yml` in
   [`../ecoskills-stats`](../ecoskills-stats) into `plugins/EcoSkills/stats/`.
   Several of these pets reference stats that EcoSkills does not ship
   (`cursed_energy`, `shrine_damage`, `black_flash_damage`,
   `limitless_damage`, `idle_transfiguration_damage`, `shikigami_damage`,
   `boogie_woogie_cooldown_reduction`).
2. Copy every `.yml` in this folder into `plugins/EcoPets/pets/`.
3. Restart, or run `/ecoskills reload` followed by `/ecopets reload`.

Order matters: the stats must exist before the pets are loaded, otherwise
`EffectStatBuff` logs `references EcoSkills stat '<id>', which is not
configured` and skips the modifier.

## Head textures

`gojo.yml` still carries a placeholder head texture — swap it for the real
skin before using it in production.
