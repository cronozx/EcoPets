package com.willfp.ecopets.pets

import com.willfp.eco.core.EcoPlugin
import com.willfp.eco.core.display.DisplayModule
import com.willfp.eco.core.display.DisplayPriority
import com.willfp.eco.core.display.DisplayProperties
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Renders every pet egg's name, lore and rarity frame client-side from the level and
 * XP stored on it, so eggs made before a lore or perk change show the current layout
 * without having to be re-issued.
 */
class PetEggDisplay(plugin: EcoPlugin) : DisplayModule(plugin, DisplayPriority.HIGH) {
    override fun display(
        itemStack: ItemStack,
        player: Player?,
        props: DisplayProperties,
        vararg args: Any
    ) {
        val pet = itemStack.petEgg ?: return
        val level = itemStack.petEggLevel.coerceIn(1, pet.maxLevel)
        pet.applyEggPresentation(itemStack, level, itemStack.petEggXp, displayOnly = true)
    }
}
