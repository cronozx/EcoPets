package com.willfp.ecopets.pets

import com.willfp.eco.core.cache.EcoCache
import com.willfp.eco.core.config.interfaces.Config
import com.willfp.eco.core.data.keys.PersistentDataKey
import com.willfp.eco.core.data.keys.PersistentDataKeyType
import com.willfp.eco.core.data.profile
import com.willfp.eco.core.fast.fast
import com.willfp.eco.core.items.CustomItem
import com.willfp.eco.core.items.Items
import com.willfp.eco.core.items.builder.ItemStackBuilder
import com.willfp.eco.core.price.ConfiguredPrice
import com.willfp.eco.core.price.Prices
import com.willfp.eco.core.placeholder.PlayerPlaceholder
import com.willfp.eco.core.placeholder.PlayerStaticPlaceholder
import com.willfp.eco.core.placeholder.PlayerlessPlaceholder
import com.willfp.eco.core.placeholder.context.placeholderContext
import com.willfp.eco.core.recipe.Recipes
import com.willfp.eco.core.recipe.parts.EmptyTestableItem
import com.willfp.eco.core.recipe.recipes.CraftingRecipe
import com.willfp.eco.core.registry.Registrable
import com.willfp.eco.util.NumberUtils
import com.willfp.eco.util.NumberUtils.evaluateExpression
import com.willfp.eco.util.formatEco
import com.willfp.eco.util.toNiceString
import com.willfp.eco.util.toNumeral
import com.willfp.ecopets.api.event.PlayerPetActivateEvent
import com.willfp.ecopets.api.event.PlayerPetDeactivateEvent
import com.willfp.ecopets.api.event.PlayerPetExpGainEvent
import com.willfp.ecopets.api.event.PlayerPetLevelUpEvent
import com.willfp.ecopets.pets.entity.PetEntity
import com.willfp.ecopets.plugin
import com.willfp.ecopets.price.PriceFactoryPetLevel
import com.willfp.ecopets.util.LevelInjectable
import com.willfp.libreforge.SimpleProvidedHolder
import com.willfp.libreforge.ViolationContext
import com.willfp.libreforge.conditions.ConditionList
import com.willfp.libreforge.conditions.Conditions
import com.willfp.libreforge.counters.Counters
import com.willfp.libreforge.effects.EffectList
import com.willfp.libreforge.effects.Effects
import com.willfp.libreforge.effects.executors.impl.NormalExecutorFactory
import com.willfp.libreforge.toDispatcher
import com.willfp.eco.core.display.Display
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.TooltipDisplay
import org.bukkit.inventory.ItemFlag
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.NamespacedKey
import org.bukkit.OfflinePlayer
import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.*
import kotlin.math.abs
import kotlin.math.floor

class Pet(
    val id: String,
    val config: Config
) : Registrable {

    val name = config.getFormattedString("name")

    val description = config.getFormattedString("description")

    val levelKey: PersistentDataKey<Int> = PersistentDataKey(
        plugin.namespacedKeyFactory.create("${id}_level"),
        PersistentDataKeyType.INT,
        0
    )

    val xpKey: PersistentDataKey<Double> = PersistentDataKey(
        plugin.namespacedKeyFactory.create("${id}_xp"), PersistentDataKeyType.DOUBLE, 0.0
    )

    private val levelPlaceholders = config.getSubsections("level-placeholders")
        .map { sub ->
            LevelPlaceholder(
                sub.getString("id")
            ) {
                evaluateExpression(
                    sub.getString("value")
                        .replace("%level%", it.toString())
                )
            }
        }

    // Resolved and cloned at init time (before custom item registration) so that
    // subsequent makeSpawnEgg calls always start from the clean raw item and never
    // accidentally pick up the registered custom item's already-baked lore.
    private val eggBaseItem: ItemStack? = run {
        if (!config.getBool("spawn-egg.enabled")) return@run null
        val lookup = Items.lookup(config.getString("spawn-egg.item"))
        if (lookup is EmptyTestableItem) null else lookup.item.clone()
    }

    /** The rarity id from `rarity:` (lowercase), styled through `pet-egg.rarities` in config.yml. */
    val rarity: String = (config.getStringOrNull("rarity") ?: "common").lowercase()

    /** The pet's name with every colour code removed, for places that recolour it. */
    val plainName: String = ChatColor.stripColor(name) ?: name

    // The perks the egg lists, from `egg-perks:` (text + the level it unlocks at).
    private val eggPerks: List<EggPerk> = config.getSubsections("egg-perks").map {
        EggPerk(it.getIntOrNull("level") ?: 1, it.getString("text"))
    }

    private fun formatEggText(text: String, level: Int): String {
        var result = text
            .replace("%pet%", this.name)
            .replace("%pet_plain%", this.plainName)
            .replace("%description%", this.description)
            .replace("%level%", level.toString())
            .replace("%level_numeral%", level.toNumeral())
            .replace("%max_level%", maxLevel.toString())
        result = EGG_LEVEL_REGEX.replace(result) { match ->
            val offset = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val isNumeral = match.groupValues[2].isNotEmpty()
            val newLevel = level + offset
            if (isNumeral) newLevel.toNumeral() else newLevel.toString()
        }
        return levelPlaceholders.format(result, level)
    }

    /** One line per perk: unlocked ones in their colour, locked ones dimmed with their unlock level. */
    private fun eggPerkLines(level: Int): List<String> {
        val cfg = plugin.configYml
        if (eggPerks.isEmpty()) {
            // No egg-perks configured: fall back to what the GUI shows at this level.
            return getEffectsDescription(level).map { it.formatEco() }
        }
        return eggPerks.map { perk ->
            // A locked perk shows its value at the level it unlocks, not at the egg's level.
            val text = formatEggText(perk.text, maxOf(level, perk.level)).formatEco()
            val unlocked = level >= perk.level
            val template = if (unlocked) cfg.getString("pet-egg.perk-unlocked")
            else cfg.getString("pet-egg.perk-locked")
            template
                .replace("%perk%", text)
                .replace("%perk_plain%", ChatColor.stripColor(text) ?: text)
                .replace("%perk_level%", perk.level.toString())
        }
    }

    private fun eggProgressLines(level: Int, xp: Double): Pair<String, String> {
        val cfg = plugin.configYml
        val required = getExpForLevel(level + 1)
        if (level >= maxLevel || !required.isFinite() || required <= 0.0) {
            val bar = progressBar("pet-egg.progress", 1.0, "&#55DDFF")
            return bar to (cfg.getStringOrNull("pet-egg.progress.max-text") ?: "&#FFD700MAX LEVEL")
        }

        val ratio = (xp / required).coerceIn(0.0, 1.0)
        val bar = progressBar("pet-egg.progress", ratio, "&#55DDFF")
        val text = (cfg.getStringOrNull("pet-egg.progress.text")
            ?: "&f%xp% &8/ &7%xp_required% XP &8(%percent%%)")
            .replace("%xp%", groupedNumber(xp))
            .replace("%xp_required%", groupedNumber(required))
            .replace("%percent%", floor(ratio * 100).toInt().toString())
        return bar to text
    }

    /**
     * A bar of `length` segments, [ratio] of them filled, styled from the config section at
     * [path] (length, filled, empty, filled-color, empty-color), falling back to the egg's.
     */
    private fun progressBar(path: String, ratio: Double, defaultFilledColor: String): String {
        val cfg = plugin.configYml
        fun str(key: String) = cfg.getStringOrNull("$path.$key") ?: cfg.getStringOrNull("pet-egg.progress.$key")
        val length = (cfg.getIntOrNull("$path.length") ?: cfg.getIntOrNull("pet-egg.progress.length") ?: 10)
            .coerceIn(1, 40)
        val filledChar = str("filled") ?: "▰"
        val emptyChar = str("empty") ?: "▱"
        val filledColor = cfg.getStringOrNull("$path.filled-color") ?: defaultFilledColor
        val emptyColor = str("empty-color") ?: "&8"
        val filled = floor(ratio.coerceIn(0.0, 1.0) * length).toInt().coerceIn(0, length)
        return filledColor + filledChar.repeat(filled) + emptyColor + emptyChar.repeat(length - filled)
    }

    /** The rarity's settings from `pet-egg.rarities.<rarity>`, or null if it isn't configured. */
    private fun raritySection(): Config? =
        plugin.configYml.getSubsectionOrNull("pet-egg.rarities.$rarity")

    private fun rarityColor(): String {
        val hex = raritySection()?.getStringOrNull("color") ?: "#FFFFFF"
        return if (hex.startsWith("#")) "&$hex" else hex
    }

    /** The full egg lore at [level] / [xp], already colour-formatted. */
    fun renderEggLore(level: Int, xp: Double): List<String> {
        val cfg = plugin.configYml
        val (bar, progressText) = eggProgressLines(level, xp)
        val badge = raritySection()?.getStringOrNull("badge") ?: ""
        val rarityName = raritySection()?.getStringOrNull("name") ?: rarity.replaceFirstChar { it.uppercase() }

        val lines = mutableListOf<String>()
        for (raw in cfg.getStrings("pet-egg.lore")) {
            if (raw.contains("%perks%")) {
                lines.addAll(eggPerkLines(level))
                continue
            }
            if (raw.contains("%rarity_badge%") && badge.isEmpty()) {
                continue
            }
            lines.add(
                formatEggText(raw, level)
                    .replace("%progress_bar%", bar)
                    .replace("%progress_text%", progressText)
                    .replace("%rarity_badge%", "&f&l$badge")
                    .replace("%rarity_color%", rarityColor())
                    .replace("%rarity%", rarityName)
                    .formatEco()
            )
        }
        return lines
    }

    /** The egg's display name, already colour-formatted. */
    fun renderEggName(level: Int): String =
        formatEggText(cfg("pet-egg.name") ?: "%rarity_color%%pet_plain%", level)
            .replace("%rarity_color%", rarityColor())
            .formatEco()

    private fun cfg(path: String): String? = plugin.configYml.getStringOrNull(path)

    /** The `minecraft:<rarity>` style (or whatever the rarity names) for the egg's tooltip frame. */
    fun eggTooltipStyle(): NamespacedKey? {
        val raw = raritySection()?.getStringOrNull("tooltip-style") ?: return null
        if (raw.isBlank()) return null
        return NamespacedKey.fromString(raw.lowercase())
    }

    /**
     * Writes the egg's name, lore and tooltip frame onto [item] for [level] / [xp].
     * With [displayOnly] the lore lines carry eco's display prefix, so a creative-mode
     * round trip strips them again instead of baking them into the item.
     */
    fun applyEggPresentation(item: ItemStack, level: Int, xp: Double, displayOnly: Boolean) {
        val style = eggTooltipStyle()
        if (style != null) {
            val meta = item.itemMeta
            if (meta != null && meta.tooltipStyle != style) {
                meta.tooltipStyle = style
                item.itemMeta = meta
            }
        }

        item.hideAttributeTooltip()

        val fast = item.fast()
        val lore = renderEggLore(level, xp)
        fast.lore = if (displayOnly) lore.map { Display.PREFIX + it } else lore
        fast.setDisplayName(renderEggName(level))
    }

    fun makeSpawnEgg(level: Int = 1, xp: Double = 0.0): ItemStack? {
        val item = eggBaseItem?.clone() ?: return null
        item.petEgg = this
        item.petEggLevel = level
        item.petEggXp = xp
        applyEggPresentation(item, level, xp, displayOnly = false)
        return item
    }

    val spawnEgg: ItemStack?
        get() = makeSpawnEgg(1, 0.0)

    val entityTexture = config.getString("entity-texture")

    private val xpFormula = config.getStringOrNull("xp-formula")

    private val levelXpRequirements = listOf(0) + config.getInts("level-xp-requirements")

    val maxLevel = config.getIntOrNull("max-level") ?: levelXpRequirements.size

    // A pet with no spawn egg has nothing to withdraw into, so it can never be
    // withdrawable — this keeps withdrawPet from charging for an egg it can't make.
    val withdrawable = config.getBool("spawn-egg.withdrawable") && eggBaseItem != null

    val withdrawPrice: ConfiguredPrice by lazy {
        ConfiguredPrice.create(config.getSubsection("spawn-egg.withdraw-price"))
            ?: ConfiguredPrice.FREE
    }

    val levelGUI = PetLevelGUI(this)

    private val baseItem: ItemStack = Items.lookup(config.getString("icon")).item

    private val effects: EffectList

    private val conditions: ConditionList

    private val activateConditions: ConditionList

    private val levels = EcoCache.builder<Int, PetLevel>().build()

    private val effectsDescription = EcoCache.builder<Int, List<String>>().build()

    private val rewardsDescription = EcoCache.builder<Int, List<String>>().build()

    private val levelUpMessages = EcoCache.builder<Int, List<String>>().build()

    internal val priceFactory = PriceFactoryPetLevel(this)

    private val petXpGains = config.getSubsections("xp-gain-methods").mapNotNull {
        Counters.compile(it, ViolationContext(plugin, "Pet $id"))
    }

    init {
        if (xpFormula == null && levelXpRequirements == null) {
            throw InvalidConfigurationException("Pet $id has no requirements or xp formula")
        }

        config.injectPlaceholders(
            PlayerStaticPlaceholder("percentage_progress") {
                (it.getPetProgress(this) * 100).toNiceString()
            },
            PlayerStaticPlaceholder("current_xp") {
                it.getPetXP(this).toNiceString()
            },
            PlayerStaticPlaceholder("required_xp") {
                this.getFormattedExpForLevel(it.getPetLevel(this) + 1)
            },
            PlayerStaticPlaceholder("description") {
                this.description
            },
            PlayerStaticPlaceholder("pet") {
                this.name
            },
            PlayerStaticPlaceholder("level") {
                it.getPetLevel(this).toString()
            },
            PlayerStaticPlaceholder("level_numeral") {
                it.getPetLevel(this).toNumeral()
            },
            PlayerStaticPlaceholder("withdraw_price") {
                this.withdrawPrice.getDisplay(it)
            }
        )

        effects = Effects.compile(
            config.getSubsections("effects"),
            ViolationContext(plugin, "Pet $id")
        )

        conditions = Conditions.compile(
            config.getSubsections("conditions"),
            ViolationContext(plugin, "Pet $id")
        )

        activateConditions = Conditions.compile(
            config.getSubsections("activate-conditions"),
            ViolationContext(plugin, "Pet $id activate-conditions")
        )

        PlayerPlaceholder(
            plugin,
            "active_pet_level"
        ) {
            it.activePet?.let { pet -> it.getPetLevel(pet).toString() } ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "active_pet_level_numeral"
        ) {
            it.activePet?.let { pet -> it.getPetLevel(pet).toNumeral() } ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "active_pet_current_xp"
        ) {
            it.activePet?.let { pet -> it.getPetXP(pet).toNiceString() } ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "active_pet_required_xp"
        ) {
            it.activePet?.let { pet -> pet.getFormattedExpForLevel(it.getPetLevel(pet) + 1) } ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "active_pet_percentage_progress"
        ) {
            it.activePet?.let { pet -> (it.getPetProgress(pet) * 100).toNiceString() } ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "active_pet_description"
        ) {
            it.activePet?.description ?: ""
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_percentage_progress"
        ) {
            (it.getPetProgress(this) * 100).toNiceString()
        }.register()

        PlayerPlaceholder(
            plugin,
            id
        ) {
            it.getPetLevel(this).toString()
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_current_xp"
        ) {
            NumberUtils.format(it.getPetXP(this))
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_required_xp"
        ) {
            it.getPetXPRequired(this).toString()
        }.register()

        PlayerlessPlaceholder(
            plugin,
            "${id}_name"
        ) {
            this.name
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_level"
        ) {
            it.getPetLevel(this).toString()
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_can_activate"
        ) {
            canActivate(it).toString()
        }.register()

        PlayerPlaceholder(
            plugin,
            "${id}_withdraw_price"
        ) {
            this.withdrawPrice.getDisplay(it)
        }.register()

        makeSpawnEgg(1, 0.0)?.let { representative ->
            val key = plugin.namespacedKeyFactory.create("${this.id}_spawn_egg")
            Items.registerCustomItem(
                key,
                CustomItem(key, { it.petEgg == this }, representative)
            )
        }
    }

    // Declared after init so the egg it builds sees every property it reads
    // (max level, XP table, effect descriptions) already initialised.
    val recipe: CraftingRecipe? = spawnEgg
        ?.takeIf { config.getBool("spawn-egg.craftable") }
        ?.let { egg ->
            val recipeStrings = config.getStrings("spawn-egg.recipe")
            if (recipeStrings.isEmpty()) return@let null

            Recipes.createAndRegisterRecipe(
                plugin,
                "${id}_spawn_egg",
                egg,
                recipeStrings,
                config.getStringOrNull("spawn-egg.recipe-permission"),
                config.getBool("spawn-egg.shapeless")
            )
        }

    val levelUpEffects = Effects.compileChain(
        config.getSubsections("level-up-effects"),
        NormalExecutorFactory.create(),
        ViolationContext(plugin, "Job $id level-up-effects")
    )

    fun makePetEntity(): PetEntity {
        return PetEntity.create(this)
    }

    fun getLevel(level: Int): PetLevel = levels.get(level) {
        PetLevel(this, it, effects, conditions)
    }

    fun canActivate(player: Player): Boolean {
        if (activateConditions.isEmpty()) return true
        val petLevel = getLevel(player.getPetLevel(this))
        return activateConditions.areMet(player.toDispatcher(), SimpleProvidedHolder(petLevel))
    }

    private fun getLevelUpMessages(level: Int, whitespace: Int = 0): List<String> = levelUpMessages.get(level) {
        var highestConfiguredLevel = 1
        for (messagesLevel in this.config.getSubsection("level-up-messages").getKeys(false).map { it.toInt() }) {
            if (messagesLevel > level) {
                continue
            }

            if (messagesLevel > highestConfiguredLevel) {
                highestConfiguredLevel = messagesLevel
            }
        }

        this.config.getStrings("level-up-messages.$highestConfiguredLevel")
            .map {
                levelPlaceholders.format(it, level)
            }
            .map {
                " ".repeat(whitespace) + it
            }
    }

    private fun getEffectsDescription(level: Int, whitespace: Int = 0): List<String> = effectsDescription.get(level) {
        var highestConfiguredLevel = 1
        for (messagesLevel in this.config.getSubsection("effects-description").getKeys(false).map { it.toInt() }) {
            if (messagesLevel > level) {
                continue
            }

            if (messagesLevel > highestConfiguredLevel) {
                highestConfiguredLevel = messagesLevel
            }
        }

        this.config.getStrings("effects-description.$highestConfiguredLevel")
            .map {
                levelPlaceholders.format(it, level)
            }
            .map {
                " ".repeat(whitespace) + it
            }
    }

    private fun getRewardsDescription(level: Int, whitespace: Int = 0): List<String> = rewardsDescription.get(level) {
        var highestConfiguredLevel = 1
        for (messagesLevel in this.config.getSubsection("rewards-description").getKeys(false).map { it.toInt() }) {
            if (messagesLevel > level) {
                continue
            }

            if (messagesLevel > highestConfiguredLevel) {
                highestConfiguredLevel = messagesLevel
            }
        }

        this.config.getStrings("rewards-description.$highestConfiguredLevel")
            .map {
                levelPlaceholders.format(it, level)
            }
            .map {
                " ".repeat(whitespace) + it
            }
    }

    fun injectPlaceholdersInto(lore: List<String>, player: Player, forceLevel: Int? = null): List<String> {
        val level = forceLevel ?: player.getPetLevel(this)
        val regex = Regex("%level_(-?\\d+)(_numeral)?%")

        // Progress always describes the level the player is working towards now, even
        // when the lore is drawn for another level (forceLevel, as in the level GUI).
        val ownedLevel = player.getPetLevel(this)
        val ownedXp = player.getPetXP(this)
        val requiredXp = getExpForLevel(ownedLevel + 1)
        val atMax = ownedLevel >= maxLevel || !requiredXp.isFinite() || requiredXp <= 0.0
        val ratio = if (atMax) 1.0 else (ownedXp / requiredXp).coerceIn(0.0, 1.0)
        val progressBar = progressBar("gui.progress-bar", ratio, "&#d977c2")
        val progressPercent = floor(ratio * 100).toInt().toString()
        val nextLevel = if (atMax) maxLevel.toString() else (ownedLevel + 1).toString()

        val withPlaceholders = lore.map { line ->
            var result = line
                .replace("%progress_bar%", progressBar)
                .replace("%progress_percent%", progressPercent)
                .replace("%current_xp_formatted%", groupedNumber(ownedXp))
                .replace("%required_xp_formatted%", if (atMax) plugin.langYml.getFormattedString("infinity") else groupedNumber(requiredXp))
                .replace("%next_level%", nextLevel)
                .replace("%percentage_progress%", (player.getPetProgress(this) * 100).toNiceString())
                .replace("%current_xp%", ownedXp.toNiceString())
                .replace("%required_xp%", this.getFormattedExpForLevel(ownedLevel + 1))
                .replace("%description%", this.description)
                .replace("%pet%", this.name)
                .replace("%level%", level.toString())
                .replace("%level_numeral%", level.toNumeral())

            // Handle dynamic %level_X% and %level_X_numeral%
            result = regex.replace(result) { match ->
                val offset = match.groupValues[1].toIntOrNull() ?: return@replace match.value
                val isNumeral = match.groupValues[2].isNotEmpty()
                val newLevel = level + offset

                if (isNumeral) newLevel.toNumeral() else newLevel.toString()
            }

            result
        }.toMutableList()

        val processed = mutableListOf<List<String>>()

        for (s in withPlaceholders) {
            val whitespace = s.length - s.replace(" ", "").length

            processed.add(
                when {
                    s.contains("%effects%") -> getEffectsDescription(level, whitespace)
                    s.contains("%rewards%") -> getRewardsDescription(level, whitespace)
                    s.contains("%level_up_messages%") -> getLevelUpMessages(level, whitespace)
                    else -> listOf(s)
                }
            )
        }

        return processed.flatten().formatEco(player)
    }


    override fun onRegister() {
        petXpGains.forEach { it.bind(PetXPAccumulator(this)) }
        Prices.registerPriceFactory(priceFactory)
    }

    override fun onRemove() {
        petXpGains.forEach { it.unbind() }
        Prices.unregisterPriceFactory(priceFactory)
    }

    fun getIcon(player: Player): ItemStack {
        val base = baseItem.clone()

        val level = player.getPetLevel(this)
        val isActive = player.activePet == this

        val baseLoreLocation = if (level == this.maxLevel) "max-level-lore" else "lore"

        return ItemStackBuilder(base)
            .setDisplayName(
                plugin.configYml.getFormattedString("gui.pet-icon.name")
                    .replace("%level%", level.toString())
                    .replace("%pet%", this.name)
            )
            .addLoreLines {
                injectPlaceholdersInto(plugin.configYml.getStrings("gui.pet-icon.$baseLoreLocation"), player) +
                        if (isActive) plugin.configYml.getStrings("gui.pet-icon.active-lore") else
                            plugin.configYml.getStrings("gui.pet-icon.not-active-lore")
            }
            .build()
            .apply { hideAttributeTooltip() }
    }

    fun getPetInfoIcon(player: Player): ItemStack {
        val base = baseItem.clone()

        val prefix = if (player.getPetLevel(this) == this.maxLevel) "max-level-" else ""

        return ItemStackBuilder(base)
            .setDisplayName(
                plugin.configYml.getFormattedString("gui.pet-info.active.name")
                    .replace("%level%", player.getPetLevel(this).toString())
                    .replace("%pet%", this.name)
            )
            .addLoreLines {
                injectPlaceholdersInto(plugin.configYml.getStrings("gui.pet-info.active.${prefix}lore"), player)
            }
            .build()
            .apply { hideAttributeTooltip() }
    }

    /**
     * Get the XP required to reach the next level, if currently at [level].
     */
    fun getExpForLevel(level: Int): Double {
        if (level !in 1..maxLevel) {
            return Double.POSITIVE_INFINITY
        }

        if (xpFormula != null) {
            return evaluateExpression(
                xpFormula,
                placeholderContext(
                    injectable = LevelInjectable(level - 1)
                )
            )
        }

        return levelXpRequirements[level - 1].toDouble()
    }

    fun getFormattedExpForLevel(level: Int): String {
        val required = getExpForLevel(level)
        return if (required.isInfinite()) {
            plugin.langYml.getFormattedString("infinity")
        } else {
            required.toNiceString()
        }
    }


    override fun getID(): String {
        return this.id
    }

    override fun equals(other: Any?): Boolean {
        if (other !is Pet) {
            return false
        }

        return this.id == other.id
    }

    override fun hashCode(): Int {
        return Objects.hash(this.id)
    }
}

private class LevelPlaceholder(
    val id: String,
    private val function: (Int) -> Double
) {
    operator fun invoke(level: Int) = function(level)
}

private fun Collection<LevelPlaceholder>.format(string: String, level: Int): String {
    var process = string
    for (placeholder in this) {
        process = process.replace("%${placeholder.id}%", placeholder(level).toNiceString())
    }
    return process
}

/**
 * Hides the vanilla "When equipped: +7 Armor" block. Pet icons and eggs are built on
 * GOLDEN_HORSE_ARMOR, whose default attribute modifiers show even without any set,
 * so this hides the attribute_modifiers component through tooltip_display.
 */
@Suppress("UnstableApiUsage")
fun ItemStack.hideAttributeTooltip() {
    try {
        val existing = getData(DataComponentTypes.TOOLTIP_DISPLAY)
        if (existing != null && DataComponentTypes.ATTRIBUTE_MODIFIERS in existing.hiddenComponents()) return
        val builder = TooltipDisplay.tooltipDisplay()
        if (existing != null) {
            builder.hideTooltip(existing.hideTooltip())
            builder.hiddenComponents(existing.hiddenComponents())
        }
        builder.addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS)
        setData(DataComponentTypes.TOOLTIP_DISPLAY, builder.build())
    } catch (e: LinkageError) {
        // Data component API missing: fall back to the item flag.
        val meta = itemMeta ?: return
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES)
        itemMeta = meta
    }
}

private data class EggPerk(val level: Int, val text: String)

/** 1240.7 -> "1,240": egg XP is shown whole, with thousands separators. */
private fun groupedNumber(value: Double): String =
    String.format(Locale.US, "%,d", floor(value).toLong())

private val EGG_LEVEL_REGEX = Regex("%level_([+-]?\\d+)(_numeral)?%")

private val activePetKey: PersistentDataKey<String> = PersistentDataKey(
    plugin.namespacedKeyFactory.create("active_pet"),
    PersistentDataKeyType.STRING,
    ""
)

private val shouldHidePetKey: PersistentDataKey<Boolean> = PersistentDataKey(
    plugin.namespacedKeyFactory.create("hide_pet"),
    PersistentDataKeyType.BOOLEAN,
    false
)

internal val petEggKey = plugin.namespacedKeyFactory.create("pet_egg")
internal val petEggLevelKey = plugin.namespacedKeyFactory.create("pet_egg_level")
internal val petEggXpKey = plugin.namespacedKeyFactory.create("pet_egg_xp")

var ItemStack.petEgg: Pet?
    get() = Pets.getByID(this.fast().persistentDataContainer.get(petEggKey, PersistentDataType.STRING) ?: "")
    set(value) {
        value ?: return
        this.fast().persistentDataContainer.set(petEggKey, PersistentDataType.STRING, value.id)
    }

var ItemStack.petEggLevel: Int
    get() = this.fast().persistentDataContainer.get(petEggLevelKey, PersistentDataType.INTEGER) ?: 1
    set(value) {
        this.fast().persistentDataContainer.set(petEggLevelKey, PersistentDataType.INTEGER, value)
    }

var ItemStack.petEggXp: Double
    get() = this.fast().persistentDataContainer.get(petEggXpKey, PersistentDataType.DOUBLE) ?: 0.0
    set(value) {
        this.fast().persistentDataContainer.set(petEggXpKey, PersistentDataType.DOUBLE, value)
    }

var OfflinePlayer.activePet: Pet?
    get() = Pets.getByID(this.profile.read(activePetKey))
    set(value) {
        if (value == null) {
            val deactivateEvent = PlayerPetDeactivateEvent(this)
            Bukkit.getPluginManager().callEvent(deactivateEvent)
            if (deactivateEvent.isCancelled) return
        } else {
            val activateEvent = PlayerPetActivateEvent(this, value)
            Bukkit.getPluginManager().callEvent(activateEvent)
            if (activateEvent.isCancelled) return
        }
        this.profile.write(activePetKey, value?.id ?: "")
    }

val OfflinePlayer.activePetLevel: PetLevel?
    get() {
        val active = this.activePet ?: return null
        return this.getPetLevelObject(active)
    }

var OfflinePlayer.shouldHidePet: Boolean
    get() = this.profile.read(shouldHidePetKey)
    set(value) = this.profile.write(shouldHidePetKey, value)

fun OfflinePlayer.getPetLevel(pet: Pet): Int =
    this.profile.read(pet.levelKey)

fun OfflinePlayer.setPetLevel(pet: Pet, level: Int) =
    this.profile.write(pet.levelKey, level)

fun OfflinePlayer.getPetProgress(pet: Pet): Double {
    val currentXP = this.getPetXP(pet)
    val requiredXP = pet.getExpForLevel(this.getPetLevel(pet) + 1)
    return currentXP / requiredXP
}

fun OfflinePlayer.getPetLevelObject(pet: Pet): PetLevel =
    pet.getLevel(this.getPetLevel(pet))

fun OfflinePlayer.hasPet(pet: Pet): Boolean =
    this.getPetLevel(pet) > 0

fun OfflinePlayer.getPetXP(pet: Pet): Double =
    this.profile.read(pet.xpKey)

fun OfflinePlayer.setPetXP(pet: Pet, xp: Double) =
    this.profile.write(pet.xpKey, xp)

fun OfflinePlayer.getPetXPRequired(pet: Pet) =
    this.profile.read(pet.xpKey)

fun Player.givePetExperience(pet: Pet, experience: Double, noMultiply: Boolean = false) {
    val exp = abs(if (noMultiply) experience else experience * this.petExperienceMultiplier)

    val gainEvent = PlayerPetExpGainEvent(this, pet, exp, !noMultiply)
    Bukkit.getPluginManager().callEvent(gainEvent)

    if (gainEvent.isCancelled) {
        return
    }

    this.giveExactPetExperience(pet, gainEvent.amount)
}

fun Player.giveExactPetExperience(pet: Pet, experience: Double) {
    val level = this.getPetLevel(pet)

    val progress = this.getPetXP(pet) + experience

    if (progress >= pet.getExpForLevel(level + 1) && level + 1 <= pet.maxLevel) {
        val overshoot = progress - pet.getExpForLevel(level + 1)
        this.setPetXP(pet, 0.0)
        this.setPetLevel(pet, level + 1)
        val levelUpEvent = PlayerPetLevelUpEvent(this, pet, level + 1)
        Bukkit.getPluginManager().callEvent(levelUpEvent)
        this.giveExactPetExperience(pet, overshoot)
    } else {
        this.setPetXP(pet, progress)
    }
}
