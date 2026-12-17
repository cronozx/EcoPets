package com.willfp.ecopets.commands

import com.willfp.eco.core.command.impl.Subcommand
import com.willfp.eco.util.StringUtils
import com.willfp.ecopets.pets.activePet
import com.willfp.ecopets.plugin
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

object CommandDeactivate : Subcommand(
    plugin,
    "deactivate",
    "ecopets.command.deactivate",
    true
) {
    override fun onExecute(player: CommandSender, args: List<String>) {
        player as Player

        val pet = player.activePet

        if (pet == null) {
            player.sendMessage(plugin.langYml.getMessage("no-pet-active"))
            return
        }

        player.activePet = null

        // The setter fires a cancellable event, so only report success if the pet
        // actually came off.
        if (player.activePet != null) {
            return
        }

        player.sendMessage(
            plugin.langYml.getMessage("deactivated-pet", StringUtils.FormatOption.WITHOUT_PLACEHOLDERS)
                .replace("%pet%", pet.name)
        )
    }
}
