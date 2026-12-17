package com.willfp.ecopets.pets

import com.willfp.eco.util.StringUtils
import com.willfp.ecopets.plugin
import com.willfp.libreforge.toDispatcher
import com.willfp.libreforge.updateEffects
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import java.util.Locale
import java.util.UUID
import kotlin.math.floor

object SpawnEggHandler : Listener {
    /** A replacement the player has been warned about and can confirm with a second click. */
    private data class PendingReplace(val petId: String, val level: Int, val xp: Double, val expiresAt: Long)

    private val pending = mutableMapOf<UUID, PendingReplace>()

    // Deliberately not ignoreCancelled: PlayerInteractEvent.isCancelled() reports
    // useInteractedBlock(), which the constructor sets to DENY whenever there is no
    // clicked block. A right-click on air is therefore "cancelled" from birth, and
    // ignoreCancelled would silently skip every air click. Check useItemInHand()
    // instead, which is what protection plugins actually deny.
    @EventHandler
    fun handle(event: PlayerInteractEvent) {
        if (!event.action.isRightClick) {
            return
        }

        if (event.useItemInHand() == Event.Result.DENY) {
            return
        }

        val player = event.player

        val item = event.item ?: return
        val pet = item.petEgg ?: return

        event.isCancelled = true
        event.setUseItemInHand(Event.Result.DENY)

        val eggLevel = item.petEggLevel.coerceIn(1, pet.maxLevel)

        // Clamp stored XP so a hand-crafted or stale egg can't push the pet past
        // what its next level actually requires.
        val requiredXp = pet.getExpForLevel(eggLevel + 1)
        val eggXp = item.petEggXp.coerceAtLeast(0.0)
            .let { if (requiredXp.isFinite()) it.coerceAtMost(requiredXp) else it }

        val ownedLevel = player.getPetLevel(pet)
        val ownedXp = player.getPetXP(pet)
        val replacing = ownedLevel > 0

        if (replacing) {
            if (plugin.configYml.getString("pet-egg.redeem-conflict").lowercase() == "reject") {
                player.sendMessage(plugin.langYml.getMessage("cannot-spawn-pet"))
                return
            }

            // Level first, then XP within the level: whichever pair is ahead is kept.
            val eggIsHigher = eggLevel > ownedLevel || (eggLevel == ownedLevel && eggXp > ownedXp)
            if (!eggIsHigher) {
                pending.remove(player.uniqueId)
                player.sendMessage(
                    message("egg-not-higher", pet, ownedLevel, ownedXp, eggLevel, eggXp)
                )
                return
            }

            // The owned pet's progress is about to be overwritten: ask once, unless the
            // player already confirmed this same egg within the window.
            val confirmSeconds = plugin.configYml.getIntOrNull("pet-egg.replace-confirm-seconds") ?: 5
            if (confirmSeconds > 0) {
                val now = System.currentTimeMillis()
                val prior = pending[player.uniqueId]
                val confirmed = prior != null && prior.expiresAt >= now &&
                        prior.petId == pet.id && prior.level == eggLevel && prior.xp == eggXp
                if (!confirmed) {
                    pending[player.uniqueId] =
                        PendingReplace(pet.id, eggLevel, eggXp, now + confirmSeconds * 1000L)
                    player.sendMessage(
                        message("egg-replace-confirm", pet, ownedLevel, ownedXp, eggLevel, eggXp)
                            .replace("%seconds%", confirmSeconds.toString())
                    )
                    return
                }
            }
        }

        // Consume from the hand the event actually fired for. A null hand means we
        // can't tell which stack was used, so don't guess and take the wrong one.
        when (event.hand) {
            EquipmentSlot.HAND -> player.inventory.itemInMainHand.amount -= 1
            EquipmentSlot.OFF_HAND -> player.inventory.itemInOffHand.amount -= 1
            else -> return
        }
        pending.remove(player.uniqueId)

        player.setPetLevel(pet, eggLevel)
        player.setPetXP(pet, eggXp)

        // Level-gated perks (has_pet_level) re-check now rather than on the next refresh.
        player.toDispatcher().updateEffects()

        player.sendMessage(
            message(if (replacing) "egg-replaced" else "pet-spawned", pet, ownedLevel, ownedXp, eggLevel, eggXp)
        )
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        pending.remove(event.player.uniqueId)
    }

    private fun message(
        key: String,
        pet: Pet,
        ownedLevel: Int,
        ownedXp: Double,
        eggLevel: Int,
        eggXp: Double
    ): String = plugin.langYml.getMessage(key, StringUtils.FormatOption.WITHOUT_PLACEHOLDERS)
        .replace("%pet%", pet.name)
        .replace("%owned_level%", ownedLevel.toString())
        .replace("%owned_xp%", whole(ownedXp))
        .replace("%egg_level%", eggLevel.toString())
        .replace("%egg_xp%", whole(eggXp))
        // Older lang files used %level% in pet-spawned.
        .replace("%level%", eggLevel.toString())

    private fun whole(value: Double): String = String.format(Locale.US, "%,d", floor(value).toLong())
}
