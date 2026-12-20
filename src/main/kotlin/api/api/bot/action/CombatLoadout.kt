package api.bot.action

import api.predef.*
import api.predef.ext.canUseWantedItem
import api.predef.ext.totalItemAmount

import engine.bot.gear.BotCombatGearScore
import engine.bot.gear.BotEquipmentPreferences
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.skill.magic.RuneRequirement
import game.skill.magic.EquipmentRequirement
import game.skill.magic.Staff
import game.content.mageArena.MageArena
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.Weapon

/**
 * An owned combat outfit and its consumables, shared by NPC preparation and carried PK switches.
 * Elemental and ancient damage spells retain their native rune and staff requirements. Explicit Magic Dart uses
 * its native Slayer staff. Owned Iban and unlocked god staves retain personal charges and Arena cast progression;
 * target-specific Crumble Undead is chosen only by the live combat policy after encountering an eligible target.
 *
 * @property gear Equipment slots to pass to the existing gear locator.
 * @property spell The supplied damage spell; native button metadata distinguishes manual casts from autocasts.
 * @author lare96
 */
internal data class CombatLoadout(val gear: Array<Int?>, val spell: CombatSpellDefinition? = null) {
    /**
     * Rune cost per cast after applying the selected staff's unlimited runes.
     */
    val runes: Map<Int, Int> get() = runeCosts(spell, gear[Equipment.WEAPON])

    /** The carried stack for a bow, crossbow or stackable ranged weapon. Charged bows use native charges. */
    val rangedAmmunition: Int?
        get() = gear[Equipment.AMMUNITION] ?: gear[Equipment.WEAPON]?.takeIf {
            it in AmmoDefinition.NO_AMMO_WEAPONS && ItemDefinition.ALL.get(it).orElse(null)?.isStackable == true
        }

    companion object {
        /**
         * Weapon types that consume their equipped stack instead of separate ammunition.
         */
        val thrown = setOf(Weapon.KNIFE, Weapon.DART, Weapon.JAVELIN, Weapon.THROWN_AXE)
        private val bows = setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW)

        /**
         * Returns base-rune costs for supported spells, omitting runes represented by the actual staff.
         */
        fun runeCosts(spell: CombatSpellDefinition?, weapon: Int?): Map<Int, Int> {
            val represented = Staff.ID_TO_STAFF[weapon]?.represents.orEmpty()
            return spell?.required.orEmpty().filterIsInstance<RuneRequirement>()
                .filter { it.rune !in represented }.groupBy { it.rune.id }
                .mapValues { (_, requirements) -> requirements.sumOf { it.amount } }
        }

        /**
         * Finds the strongest compatible, owned and equippable ammunition for a weapon.
         */
        fun ammunition(bot: Bot, weapon: Int, carriedOnly: Boolean = false, required: Int? = null): Int? {
            fun stock(id: Int) = if (carriedOnly) carried(bot, id) else bot.itemTracker.count(id)
            return compatibleAmmo(weapon).flatMap { definition ->
                definition.ammo.filter { id ->
                    (required == null || id == required) && stock(id) > 0 && equipDef(id).meetsAllRequirements(bot)
                }.map { id -> id to definition.strength }
            }.maxWithOrNull(compareBy<Pair<Int, Int>> { (id, strength) ->
                if (carriedOnly || required != null) strength.toLong()
                else strength.toLong() * stock(id).coerceAtMost(100)
            }.thenBy { stock(it.first) }.thenBy { BotWeaponPoison.severity(it.first) })?.first
        }

        private fun compatibleAmmo(weapon: Int) = AmmoDefinition.ALL.values.filter { weapon in it.weapons }

        /** Finds a working supply to request for an owned, equippable ranged weapon. */
        fun missingAmmunition(bot: Bot, trainingSkill: Int? = null,
                              acceptable: (Int) -> Boolean = { true }): Int? {
            val candidates = HashMap<Int, Int>()
            val selected = BotGearSelector.find(bot, setOf(BotGearPurpose.RANGED)) reject@{ item ->
                if (item.index != Equipment.WEAPON) return@reject true
                val weapon = WeaponDefinition.ALL.get(item.id).orElse(null) ?: return@reject true
                if (weapon.type !in bows || item.id in AmmoDefinition.NO_AMMO_WEAPONS ||
                    !hasAllowedStyle(bot, weapon, trainingSkill)) return@reject true
                val ammo = compatibleAmmo(item.id).sortedBy { it.strength }.flatMap { it.ammo.sorted() }
                    .firstOrNull { id ->
                        ItemDefinition.ALL.get(id).orElse(null)?.isTradeable == true &&
                            EquipmentDefinition.ALL.get(id).orElse(null)?.meetsAllRequirements(bot) == true &&
                            bot.canUseWantedItem(id) && acceptable(id)
                    } ?: return@reject true
                candidates[item.id] = ammo
                false
            }
            return candidates[selected.equipment[Equipment.WEAPON]]
        }

        /**
         * Counts physical equipment and inventory stock, excluding all banked supplies.
         */
        fun carried(bot: Bot, id: Int): Int = bot.inventory.computeAmountForId(id) + bot.equipment.computeAmountForId(id)

        /**
         * Checks the weapon's native experience styles against the account's remaining build.
         */
        fun hasAllowedStyle(bot: Bot, weapon: WeaponDefinition, trainingSkill: Int? = null): Boolean =
            weapon.typeDef.styles.any { style ->
                style.exp.isNotEmpty() && (trainingSkill == null || trainingSkill in style.exp) &&
                    style.exp.all { BotCombatActionHandler.mayGainExperience(bot, it) }
            }

        /**
         * Checks whether owned staff and runes can cast a damaging spell without recording gear demand.
         */
        fun hasOwnedSpell(bot: Bot, spellbook: Spellbook): Boolean {
            if (!BotCombatActionHandler.canUseSpellbook(bot, spellbook)) return false
            return bot.itemTracker.entrySet().any { item ->
                val id = item.element
                WeaponDefinition.ALL.get(id).orElse(null)?.type == Weapon.STAFF &&
                    EquipmentDefinition.ALL.get(id).orElse(null)?.meetsAllRequirements(bot) == true &&
                    bestSpell(bot, id, spellbook, null, Int.MAX_VALUE, 1, { bot.itemTracker.count(it) }) != null
            }
        }

        private fun bestSpell(bot: Bot, weapon: Int, spellbook: Spellbook, requested: CombatSpell?,
                              maximumHit: Int, minimumCasts: Int, available: ((Int) -> Int)?,
                              minimumHit: Int = 0,
                              score: ((CombatSpellDefinition, Int) -> Double)? = null): CombatSpellDefinition? =
            CombatSpellDefinition.getSpells().values.filter { definition ->
                definition.spellbook == spellbook && definition.level <= bot.magic.level && definition.maxHit in minimumHit..maximumHit &&
                    ((definition.spell.name.substringAfterLast('_') in setOf("STRIKE", "BOLT", "BLAST", "WAVE") &&
                        definition.spell.name.substringBefore('_') in setOf("WIND", "WATER", "EARTH", "FIRE")) ||
                        (definition.spellbook == Spellbook.ANCIENT && definition.maxHit > 0 &&
                            weapon in Staff.AUTOCAST_ANCIENTS) ||
                        (requested == CombatSpell.MAGIC_DART && definition.spell == requested) ||
                        definition.spell in setOf(CombatSpell.IBAN_BLAST, CombatSpell.SARADOMIN_STRIKE,
                            CombatSpell.CLAWS_OF_GUTHIX, CombatSpell.FLAMES_OF_ZAMORAK) &&
                            BotCombatMagic.supportedDamage(bot, definition.spell)) &&
                    (requested == null || definition.spell == requested) &&
                    definition.required.all { it is RuneRequirement ||
                        (it is EquipmentRequirement && it.id == weapon &&
                            equipDef(it.id).meetsAllRequirements(bot)) } &&
                    (available == null || runeCosts(definition, weapon).all { (id, amount) ->
                        available(id).toLong() >= amount.toLong() * minimumCasts
                    })
            }.maxWithOrNull(compareBy<CombatSpellDefinition> { score?.invoke(it, weapon) ?: it.maxHit.toDouble() }
                .thenBy { it.maxHit })

        /**
         * Selects usable owned gear without creating supplies or silently changing combat purpose.
         * Carried selection bypasses the locator's bank-oriented fill and free-ammunition fallback.
         * PK planning may exclude expensive preferred weapons or lower the damage-spell tier when a kit exceeds risk.
         * Task constraints restrict selection before scoring, so required shields never replace a two-handed weapon
         * after it was chosen. Magic Dart is considered only when explicitly requested and with its native staff.
         * An explicit spellbook projects the available gear without changing the bot's live spellbook.
         * Disabling requireRunes is for shortage planning only; normal admission always checks real rune ownership.
         */
        fun find(bot: Bot, purpose: BotGearPurpose, requested: CombatSpell? = null,
                 carriedOnly: Boolean = false, excludingWeapons: Set<Int> = emptySet(),
                 maximumSpellHit: Int = Int.MAX_VALUE, requiredEquipment: Map<Int, Int> = emptyMap(),
                 requiredAmmo: Int? = null, allowedWeapons: Set<Int> = emptySet(),
                 spellbook: Spellbook = bot.spellbook, minimumCasts: Int = 1,
                 requireRunes: Boolean = true, trainingSkill: Int? = null, minimumSpellHit: Int = 0,
                 magicScore: ((CombatSpellDefinition, Int) -> Double)? = null,
                 allowUnarmed: Boolean = false): CombatLoadout? {
            if (minimumCasts < 1) return null
            if (purpose !in setOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)) return null
            if (bot.preferences.isSkiller) return null
            if (purpose == BotGearPurpose.MAGIC && !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC)) return null
            if (purpose == BotGearPurpose.MAGIC && !BotCombatActionHandler.canUseSpellbook(bot, spellbook)) return null
            if (requiredEquipment.any { (slot, id) ->
                    (if (carriedOnly) carried(bot, id) == 0 else !bot.itemTracker.contains(id)) ||
                        equipDef(id).index != slot || !equipDef(id).meetsAllRequirements(bot)
                }) return null
            val spellChoices = HashMap<Int, CombatSpellDefinition?>()
            val availableRunes: ((Int) -> Int)? = if (!requireRunes) null else { id ->
                if (carriedOnly) bot.inventory.computeAmountForId(id) else bot.itemTracker.count(id)
            }
            fun spellFor(weapon: Int): CombatSpellDefinition? = spellChoices.getOrPut(weapon) {
                bestSpell(bot, weapon, spellbook, requested, maximumSpellHit, minimumCasts, availableRunes,
                    minimumSpellHit, magicScore)
            }
            val preferredStaff = if (purpose == BotGearPurpose.MAGIC) {
                val stock = bot.inventory.filterNotNull() + bot.equipment.filterNotNull() +
                    if (carriedOnly) emptyList() else bot.bank.filterNotNull()
                stock.map { it.id }.distinct().filter { id ->
                    id !in excludingWeapons && (allowedWeapons.isEmpty() || id in allowedWeapons) &&
                        requiredEquipment[Equipment.WEAPON]?.let { it == id } != false &&
                        WeaponDefinition.ALL.get(id).orElse(null)?.type == Weapon.STAFF &&
                        EquipmentDefinition.ALL.get(id).orElse(null)?.let { definition ->
                            definition.meetsAllRequirements(bot) &&
                                (Equipment.SHIELD !in requiredEquipment || !definition.isTwoHanded)
                        } == true && spellFor(id) != null
                }.maxWithOrNull(compareBy<Int> { magicScore?.invoke(spellFor(it)!!, it) ?: spellFor(it)!!.maxHit.toDouble() }
                    .thenBy { spellFor(it)!!.maxHit }
                    .thenBy { equipDef(it).getBonus(EquipmentBonus.MAGIC_ATTACK.index) })
            } else null
            val selected = BotGearSelector.find(bot, setOf(purpose), scoreOverride = { item ->
                if (item.index == Equipment.WEAPON && purpose != BotGearPurpose.MAGIC)
                    BotCombatGearScore.weapon(bot, item.id, purpose, trainingSkill,
                        if (purpose == BotGearPurpose.RANGED) ammunition(bot, item.id, carriedOnly, requiredAmmo) else null)
                else BotEquipmentPreferences.score(bot, item, purpose)
            }) reject@{ item ->
                if (carriedOnly && carried(bot, item.id) == 0) true
                else if (requiredEquipment[item.index]?.let { it != item.id } == true) true
                else if (item.index != Equipment.WEAPON) false else {
                    if (item.id in excludingWeapons) return@reject true
                    if (allowedWeapons.isNotEmpty() && item.id !in allowedWeapons) return@reject true
                    if (Equipment.SHIELD in requiredEquipment && equipDef(item.id).isTwoHanded) return@reject true
                    val definition = WeaponDefinition.ALL.get(item.id).orElse(null) ?: return@reject true
                    if (purpose != BotGearPurpose.MAGIC &&
                        !hasAllowedStyle(bot, definition, trainingSkill)) return@reject true
                    val type = definition.type
                    when (purpose) {
                        BotGearPurpose.RANGED -> when {
                            type !in bows && type !in thrown -> true
                            item.id in AmmoDefinition.NO_AMMO_WEAPONS -> requiredAmmo != null
                            else -> ammunition(bot, item.id, carriedOnly, requiredAmmo) == null
                        }
                        BotGearPurpose.MAGIC -> type != Weapon.STAFF || spellFor(item.id) == null ||
                            preferredStaff != null && item.id != preferredStaff
                        else -> type in bows || type in thrown || type in setOf(Weapon.UNARMED, Weapon.PICKAXE, Weapon.SICKLE)
                    }
                }
            }
            requiredEquipment.forEach { (slot, id) -> selected.equipment[slot] = id }
            val weapon = selected.equipment[Equipment.WEAPON]
            if ((allowedWeapons.isNotEmpty() || Equipment.SHIELD in requiredEquipment) && weapon == null) return null
            if (purpose != BotGearPurpose.MELEE && weapon == null) return null
            if (weapon == null) {
                // Only a named melee training aim may knowingly use an unarmed loadout.
                if (!allowUnarmed || trainingSkill == null ||
                    !hasAllowedStyle(bot, WeaponDefinition.getUnarmed(), trainingSkill)) return null
                selected.equipment[Equipment.SHIELD] = null
                selected.equipment[Equipment.AMMUNITION] = null
            }
            if (purpose == BotGearPurpose.RANGED && weapon != null &&
                weapon !in AmmoDefinition.NO_AMMO_WEAPONS) {
                selected.equipment[Equipment.AMMUNITION] = ammunition(bot, weapon, carriedOnly, requiredAmmo) ?: return null
            }
            val spell = if (purpose == BotGearPurpose.MAGIC) spellFor(weapon!!) ?: return null else null
            MageArena.God.entries.firstOrNull { it.spell == spell?.spell }?.let { god ->
                if ((if (carriedOnly) carried(bot, god.cape) > 0 else bot.itemTracker.contains(god.cape)) &&
                    equipDef(god.cape).meetsAllRequirements(bot)) selected.equipment[Equipment.CAPE] = god.cape
            }
            // Compatible ammo is already selected, so buildLocator cannot enter its legacy free-ammo fallback.
            if (carriedOnly && weapon != null && equipDef(weapon).isTwoHanded) selected.equipment[Equipment.SHIELD] = null
            return CombatLoadout(if (carriedOnly) selected.equipment else selected.buildLocator().equipment, spell)
        }
    }
}
