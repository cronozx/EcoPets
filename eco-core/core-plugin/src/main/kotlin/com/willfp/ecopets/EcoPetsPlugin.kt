package com.willfp.ecopets

import com.willfp.eco.core.command.impl.PluginCommand
import com.willfp.eco.core.integrations.IntegrationLoader
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.ecopets.commands.CommandEcoPets
import com.willfp.ecopets.commands.CommandPets
import com.willfp.ecopets.libreforge.ConditionHasActivePet
import com.willfp.ecopets.libreforge.ConditionHasPet
import com.willfp.ecopets.libreforge.ConditionHasPetLevel
import com.willfp.ecopets.libreforge.EffectStatBuff
import com.willfp.ecopets.libreforge.EffectGivePetXp
import com.willfp.ecopets.libreforge.EffectPetXpMultiplier
import com.willfp.ecopets.libreforge.FilterPet
import com.willfp.ecopets.libreforge.TriggerGainPetXp
import com.willfp.ecopets.libreforge.TriggerLevelUpPet
import com.willfp.ecopets.pets.*
import com.willfp.ecopets.pets.entity.ModelEnginePetEntity
import com.willfp.ecopets.pets.entity.PetEntity
import com.willfp.libreforge.SimpleProvidedHolder
import com.willfp.libreforge.conditions.Conditions
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.filters.Filters
import com.willfp.libreforge.loader.LibreforgePlugin
import com.willfp.libreforge.loader.configs.ConfigCategory
import com.willfp.libreforge.registerSpecificHolderProvider
import com.willfp.libreforge.triggers.Triggers
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.Listener

class EcoPetsPlugin : LibreforgePlugin() {
    val petDisplay = PetDisplay(this)

    init {
        instance = this

        // Pin eco's bundled Kotlin stdlib onto our classloader while we're still being
        // constructed. Paper exposes a plugin's Maven libraries to other plugins during
        // classloader group lookups, and Nexo ships kotlin-stdlib as a plugin library, so
        // a first resolution of kotlin.io.* that happens later (during the config lifecycle
        // task) comes back from Nexo's library loader while kotlin.sequences.* is already
        // eco's - and LibreforgePlugin.doFetchConfigs dies casting FileTreeWalk to Sequence.
        // Resolving FilesKt, FileTreeWalk, Sequence and SequencesKt together here means they
        // all come from the same stdlib.
        try {
            dataFolder.walk().firstOrNull()
        } catch (e: ClassCastException) {
            logger.warning("Conflicting Kotlin stdlib on the classpath: ${e.message}")
        }
    }

    override fun loadConfigCategories(): List<ConfigCategory> {
        return listOf(
            Pets
        )
    }

    override fun handleEnable() {
        Conditions.register(ConditionHasPetLevel)
        Conditions.register(ConditionHasActivePet)
        Conditions.register(ConditionHasPet)
        Effects.register(EffectPetXpMultiplier)
        Effects.register(EffectGivePetXp)

        // Only register EcoSkills-dependent effects when EcoSkills is present.
        if (Bukkit.getPluginManager().isPluginEnabled("EcoSkills")) {
            Effects.register(EffectStatBuff("cursed_energy_buff", "cursed_energy"))
            Effects.register(EffectStatBuff("health_buff", "health"))
            Effects.register(EffectStatBuff("damage_buff", "strength"))
            Effects.register(EffectStatBuff("defense_buff", "defense"))
            Effects.register(EffectStatBuff("crit_damage_buff", "crit_damage"))
            Effects.register(EffectStatBuff("damage_reduction_buff", "damage_reduction"))
            Effects.register(EffectStatBuff("movement_speed_buff", "speed"))
            Effects.register(EffectStatBuff("cooldown_reduction_buff", "cooldown_reduction"))
            Effects.register(EffectStatBuff("boogie_woogie_cooldown_reduction_buff", "boogie_woogie_cooldown_reduction"))
            Effects.register(EffectStatBuff("shrine_damage_buff", "shrine_damage"))
            Effects.register(EffectStatBuff("limitless_damage_buff", "limitless_damage"))
            Effects.register(EffectStatBuff("idle_transfiguration_damage_buff", "idle_transfiguration_damage"))
            Effects.register(EffectStatBuff("shikigami_damage_buff", "shikigami_damage"))
            Effects.register(EffectStatBuff("black_flash_damage_buff", "black_flash_damage"))
        }
        Triggers.register(TriggerGainPetXp)
        Triggers.register(TriggerLevelUpPet)
        Filters.register(FilterPet)

        registerSpecificHolderProvider<Player> {
            it.activePetLevel?.let { p ->
                listOf(SimpleProvidedHolder(p))
            } ?: emptyList()
        }

        PlayerPlaceholder(
            this,
            "pet"
        ) { it.activePet?.name ?: "" }.register()

        PlayerPlaceholder(
            this,
            "pet_id"
        ) { it.activePet?.id ?: "" }.register()

        PlayerPlaceholder(
            this,
            "total_pets"
        ) {
            var pets = 0
            for (pet in Pets.values()) {
                if (it.hasPet(pet))
                    pets++
            }
            pets.toString()
        }.register()
    }

    override fun handleReload() {
        PetsGUI.update(this)

        if (!this.configYml.getBool("pet-entity.enabled")) {
            return
        }

        this.scheduler.runTimer(1, 1) {
            petDisplay.tickAll()
        }
    }

    override fun handleDisable() {
        petDisplay.shutdown()
    }

    override fun loadIntegrationLoaders(): List<IntegrationLoader> {
        return listOf(
            IntegrationLoader("ModelEngine") {
                PetEntity.registerPetEntity("modelengine") { pet, id ->
                    ModelEnginePetEntity(pet, id, this)
                }
            }
        )
    }

    override fun loadPluginCommands(): List<PluginCommand> {
        return listOf(
            CommandEcoPets(this),
            CommandPets(this)
        )
    }

    override fun loadListeners(): List<Listener> {
        return listOf(
            PetLevelListener(this),
            SpawnEggHandler(this),
            petDisplay,
            DiscoverRecipeListener(this),
        )
    }

    companion object {
        @JvmStatic
        lateinit var instance: EcoPetsPlugin
    }
}

val plugin: EcoPetsPlugin
    get() = EcoPetsPlugin.instance

