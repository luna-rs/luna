package game.bot.scripts.combat.npc

import api.bot.Suspendable.waitFor
import api.bot.action.BotCombatActionHandler
import api.bot.action.BotLightSources
import api.bot.action.BotSupplySources
import api.bot.action.CombatLoadout
import api.bot.action.trading.BotTradeIntentions
import api.bot.bank.Supplies
import api.predef.*
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.combat.npcHooks.mogre.Mogres
import game.combat.npcHooks.wallBeast.WallBeasts
import game.combat.npcHooks.zygomite.Zygomites
import game.skill.firemaking.Firemaking
import game.skill.firemaking.lightSource.LightSource
import game.skill.magic.Magic
import game.skill.magic.SpellCost
import game.skill.slayer.Slayer.activeSlayerTask
import game.skill.slayer.SlayerTaskType
import io.luna.Luna
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.Weapon
import kotlin.time.Duration.Companion.seconds

/**
 * What a bot needs on it to hunt each Slayer monster: the gear that protects it, the items that finish the monster off,
 * and the weapons that can hurt it. Choosing a task, packing for it and fighting all ask here.
 *
 * @author lare96
 */
internal object SlayerKit {

    /**
     * Gear that a task's monster can't be fought without, by equipment slot. It replaces the bot's usual choice.
     */
    private val GEAR = mapOf(
        SlayerTaskType.BANSHEE to mapOf(Equipment.HEAD to 4166),
        SlayerTaskType.ABERRANT_SPECTRE to mapOf(Equipment.HEAD to 4168),
        SlayerTaskType.COCKATRICE to mapOf(Equipment.SHIELD to 4156),
        SlayerTaskType.BASILISK to mapOf(Equipment.SHIELD to 4156),
        SlayerTaskType.WALL_BEAST to mapOf(Equipment.HEAD to WallBeasts.HELMET),
        SlayerTaskType.FEVER_SPIDER to mapOf(Equipment.HANDS to 6720),
        SlayerTaskType.DUST_DEVIL to mapOf(Equipment.HEAD to 4164),
        SlayerTaskType.KILLERWATT to mapOf(Equipment.BOOTS to 7159),
        SlayerTaskType.SKELETAL_WYVERN to mapOf(Equipment.SHIELD to 2890),
        SlayerTaskType.HARPIE_BUG_SWARM to mapOf(Equipment.SHIELD to LightSource.BUG_LANTERN.lit)
    )

    /**
     * The least a bot carries of each item that finishes a task's monster off or brings it out.
     */
    private val ITEMS = mapOf(
        SlayerTaskType.GARGOYLE to mapOf(4162 to 1),
        SlayerTaskType.ROCKSLUG to mapOf(4161 to 1),
        SlayerTaskType.LIZARD to mapOf(6696 to 1),
        SlayerTaskType.DESERT_LIZARD to mapOf(6696 to 1),
        SlayerTaskType.MOGRE to mapOf(Mogres.EXPLOSIVE to 1)
    )

    /**
     * The items in [ITEMS] that each kill uses up, so bots stock many: salt, ice coolers and fishing explosives.
     */
    val USED_UP = setOf(4161, 6696, Mogres.EXPLOSIVE)

    private val POISONOUS = setOf(SlayerTaskType.CAVE_CRAWLER, SlayerTaskType.CAVE_SLIME)

    /**
     * Tasks in the Lumbridge Swamp Caves, which are too dark to fight in without a sealed light.
     */
    private val DARK = setOf(SlayerTaskType.CAVE_BUG, SlayerTaskType.CAVE_SLIME, SlayerTaskType.WALL_BEAST)

    /**
     * Tasks in the Fremennik Slayer Dungeon, whose loadout must hold a weapon that the bot owns and can use.
     */
    private val FREMENNIK = setOf(SlayerTaskType.CAVE_CRAWLER, SlayerTaskType.ROCKSLUG,
        SlayerTaskType.COCKATRICE, SlayerTaskType.PYREFIEND, SlayerTaskType.BASILISK,
        SlayerTaskType.JELLY, SlayerTaskType.TUROTH, SlayerTaskType.KURASK)

    /**
     * The gear that [task] needs, by equipment slot.
     *
     * @param nativeRules Whether the bot hunts the monster without a task for it. The server's Slayer gear setting then
     * decides, except that skeletal wyverns always need a shield.
     */
    fun gear(task: SlayerTaskType?, nativeRules: Boolean = false): Map<Int, Int> =
        if (nativeRules && task != SlayerTaskType.SKELETAL_WYVERN && !gearNeeded()) emptyMap()
        else task?.let { GEAR[it] }.orEmpty()

    /**
     * The items that [task] needs in the pack, with the least of each. See [gear] for [nativeRules].
     */
    fun items(task: SlayerTaskType?, nativeRules: Boolean = false): Map<Int, Int> =
        if (nativeRules && !gearNeeded()) emptyMap() else task?.let { ITEMS[it] }.orEmpty()

    /**
     * Whether [task]'s monster poisons, so a bot that isn't immune carries a cure.
     */
    fun isPoisonous(task: SlayerTaskType?): Boolean = task in POISONOUS

    /**
     * Whether [task] is in caves that need a sealed light.
     */
    fun isDark(task: SlayerTaskType?): Boolean = task in DARK

    /**
     * Whether only a leaf-bladed spear, broad arrows or Magic Dart can hurt [task]'s monster.
     */
    fun needsLeafWeapon(task: SlayerTaskType?): Boolean = task == SlayerTaskType.TUROTH || task == SlayerTaskType.KURASK

    private fun gearNeeded(): Boolean = Luna.settings().skills().slayerEquipmentNeeded()

    /**
     * What the bot still has to buy for [task], with how many of each.
     */
    fun missing(bot: Bot, task: SlayerTaskType): Map<Int, Int> {
        val remaining = bot.activeSlayerTask?.remaining ?: 1
        val targets = gear(task).values
            .filter { it != LightSource.BUG_LANTERN.lit && !bot.itemTracker.contains(it) }
            .associateWith { 1 }.toMutableMap()
        items(task).forEach { (id, minimum) ->
            if (bot.itemTracker.count(id) < minimum) {
                targets[id] = if (id in USED_UP) remaining.coerceIn(1, 50) else minimum
            }
        }
        if (needsLeafWeapon(task) && listOf(4158, 4160, 4170).none { bot.itemTracker.contains(it) }) targets[4158] = 1
        if (isPoisonous(task) && !bot.status.isAntiPoison() &&
            Supplies.ANTIPOISONS.none { bot.itemTracker.contains(it) }) {
            val cure = Supplies.ANTIPOISONS.firstOrNull { BotSupplySources.quote(bot, it, 1) != null }
            if (cure != null) targets[cure] = 1
        }
        return targets
    }

    /**
     * Shops for what [task] still needs and lights the bug lantern if the bot has to.
     *
     * @return Whether the bot has everything now.
     */
    suspend fun prepare(bot: Bot, task: SlayerTaskType): Boolean {
        val targets = missing(bot, task)
        if (targets.isNotEmpty()) {
            BotTradeIntentions.recordSupplies(bot, targets.map { (id, count) -> Item(id, count) })
            bot.actionHandler.shop.obtainWantedItems(targets)
            if (targets.any { (id, _) -> !bot.itemTracker.contains(id) }) return false
        }
        if (isDark(task) && BotLightSources.owned(bot, sealed = true) == null) {
            BotLightSources.want(bot)
            return false
        }
        if (task != SlayerTaskType.HARPIE_BUG_SWARM ||
            bot.itemTracker.contains(LightSource.BUG_LANTERN.lit)) return true
        val source = LightSource.BUG_LANTERN
        if (bot.firemaking.level < source.level || !bot.itemTracker.contains(source.unlit) ||
            !bot.itemTracker.contains(Firemaking.TINDERBOX)) {
            bot.preferences.addWantedItem(source.lit, 3)
            return false
        }
        val handler = bot.actionHandler
        if (!handler.banking.travelToBankDepositAll() ||
            !handler.banking.withdraw(Item(source.unlit)) ||
            !handler.banking.withdraw(Item(Firemaking.TINDERBOX)) ||
            !handler.widgets.clickCloseInterface() ||
            !handler.inventory.useItem(Firemaking.TINDERBOX).onItem(source.unlit)) return false
        return waitFor(3.seconds) { bot.inventory.contains(source.lit) }
    }

    /**
     * Whether the bot can hunt [task]'s monster in [loadout], with supplies that it owns. This never changes the
     * loadout, so a two-handed weapon fails where a shield is needed.
     */
    fun accepts(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                loadout: CombatLoadout, nativeRules: Boolean = false): Boolean {
        if (task == SlayerTaskType.ZYGOMITE && !ownsFungicide(bot)) return false
        if (gear(task, nativeRules).any { (slot, id) -> loadout.gear[slot] != id ||
                !bot.itemTracker.contains(id) || !equipDef(id).meetsAllRequirements(bot) }) return false
        if (items(task, nativeRules).any { (id, amount) -> bot.itemTracker.count(id) < amount }) return false
        if (isPoisonous(task) && !bot.status.isAntiPoison() &&
            Supplies.ANTIPOISONS.none { bot.itemTracker.contains(it) }) return false
        if (isDark(task) && BotLightSources.owned(bot, sealed = true) == null) return false
        val weapon = loadout.gear[Equipment.WEAPON]
        if (task in FREMENNIK && (weapon == null || !bot.itemTracker.contains(weapon) ||
                !equipDef(weapon).meetsAllRequirements(bot))) return false
        if (task in FREMENNIK) {
            val definition = WeaponDefinition.ALL.get(weapon!!).orElse(null) ?: return false
            when (purpose) {
                BotGearPurpose.MAGIC -> {
                    val cast = loadout.spell ?: return false
                    if (definition.type != Weapon.STAFF || bot.spellbook != cast.spellbook ||
                        !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC) ||
                        Magic.spellCost(bot.magic.level, bot.inventory + bot.bank + bot.equipment,
                            { it in loadout.gear }, weapon, cast.level, cast.required) !is SpellCost.Castable
                    ) return false
                }
                BotGearPurpose.RANGED -> {
                    val ammo = loadout.gear[Equipment.AMMUNITION] ?: weapon
                    if (!bot.itemTracker.contains(ammo) ||
                        (definition.type !in CombatLoadout.thrown &&
                            AmmoDefinition.ALL.values.none { ammo in it.ammo && weapon in it.weapons })) return false
                    if (BotCombatActionHandler.allowedStyles(bot, definition.typeDef.styles).isEmpty()) return false
                }
                BotGearPurpose.MELEE -> if (definition.type in CombatLoadout.thrown ||
                    definition.type in setOf(Weapon.SHORTBOW, Weapon.LONGBOW, Weapon.CROSSBOW) ||
                    BotCombatActionHandler.allowedStyles(bot, definition.typeDef.styles).isEmpty()) return false
                else -> return false
            }
        }
        if (Equipment.SHIELD in gear(task, nativeRules) &&
            (weapon == null || equipDef(weapon).isTwoHanded)) return false
        if (!needsLeafWeapon(task) || nativeRules && !gearNeeded()) return true
        return when (purpose) {
            BotGearPurpose.MELEE -> weapon == 4158
            BotGearPurpose.RANGED -> weapon != null && loadout.gear[Equipment.AMMUNITION] == 4160 &&
                bot.itemTracker.contains(4160) && equipDef(4160).meetsAllRequirements(bot) &&
                AmmoDefinition.ALL.values.any { 4160 in it.ammo && weapon in it.weapons }
            BotGearPurpose.MAGIC -> weapon == 4170 && loadout.spell?.spell == CombatSpell.MAGIC_DART &&
                loadout.runes.all { (id, amount) -> bot.itemTracker.count(id) >= amount }
            else -> false
        }
    }

    /**
     * The best gear the bot owns for hunting [task]'s monster, or `null` if it can't hunt it yet. It also wants what is
     * missing or running low, so its errands get it. Without a task (`nativeRules`) it only wants fungicide.
     */
    fun loadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                requested: CombatSpell? = null, nativeRules: Boolean = false,
                trainingSkill: Int? = null): CombatLoadout? {
        if (nativeRules && task != null && bot.slayer.level < task.level) return null
        gear(task, nativeRules).values.forEach { id ->
            if (nativeRules) return@forEach
            if (!bot.itemTracker.contains(id)) bot.preferences.addWantedItem(id, 3)
        }
        if (task == SlayerTaskType.ZYGOMITE) {
            if (!ownsFungicide(bot)) bot.preferences.addWantedItem(Zygomites.FULL_SPRAY, 3)
            if (bot.itemTracker.count(Zygomites.FUNGICIDE) < 10)
                bot.preferences.addWantedItem(Zygomites.FUNGICIDE, 100)
        }
        items(task, nativeRules).forEach { (id, _) ->
            if (nativeRules) return@forEach
            if (bot.itemTracker.count(id) < 50) bot.preferences.addWantedItem(id, if (id in USED_UP) 500 else 3)
        }
        return ownedLoadout(bot, purpose, task, requested, nativeRules, trainingSkill)
    }

    /**
     * The same as [loadout], without wanting anything.
     */
    fun ownedLoadout(bot: Bot, purpose: BotGearPurpose, task: SlayerTaskType?,
                     requested: CombatSpell? = null, nativeRules: Boolean = false,
                     trainingSkill: Int? = null): CombatLoadout? {
        val restricted = needsLeafWeapon(task) && (!nativeRules || gearNeeded())
        val dart = restricted && purpose == BotGearPurpose.MAGIC
        if (dart && requested != null && requested != CombatSpell.MAGIC_DART) return null
        val equipment = gear(task, nativeRules) + if (dart) mapOf(Equipment.WEAPON to 4170) else emptyMap()
        val loadout = CombatLoadout.find(bot, purpose, if (dart) CombatSpell.MAGIC_DART else requested,
            requiredEquipment = equipment,
            requiredAmmo = 4160.takeIf { restricted && purpose == BotGearPurpose.RANGED },
            allowedWeapons = if (restricted && purpose == BotGearPurpose.MELEE) setOf(4158) else emptySet(),
            trainingSkill = trainingSkill,
            allowUnarmed = task == null && trainingSkill != null && purpose == BotGearPurpose.MELEE)
            ?: return null
        return loadout.takeIf { accepts(bot, purpose, task, it, nativeRules) }
    }

    /**
     * Whether the bot owns a charged fungicide spray, or an empty one and a refill.
     */
    private fun ownsFungicide(bot: Bot): Boolean {
        val stock = bot.inventory + bot.bank
        return stock.any { it != null && Zygomites.charges(it.id) > 0 } ||
            stock.any { it?.id == Zygomites.EMPTY_SPRAY } && stock.any { it?.id == Zygomites.FUNGICIDE }
    }
}
