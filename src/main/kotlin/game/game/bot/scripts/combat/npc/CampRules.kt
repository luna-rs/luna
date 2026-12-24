package game.bot.scripts.combat.npc

import api.bot.action.BotLightSources
import api.bot.action.CombatLoadout
import api.bot.bank.Supplies
import api.bot.zone.SubZone
import api.predef.*
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.combat.npcHooks.wallBeast.WallBeasts
import game.content.dragonSlayer.DragonSlayer
import game.content.quests.QuestGates
import game.obj.entrances.BrimhavenDungeonAccess
import game.obj.entrances.EvilChickenLair
import game.obj.entrances.IceQueenRockSlide
import game.obj.entrances.SwampCaveEntrance
import game.obj.entrances.SwampCaveEntrance.swampCavesRoped
import game.obj.entrances.Zanaris
import game.player.item.consume.food.Food
import game.player.item.consume.potion.Potion
import game.skill.agility.TrollClimbingRocks
import game.skill.mining.Pickaxe
import game.skill.woodcutting.cutTree.Axe
import io.luna.Luna
import io.luna.game.model.area.SimpleBoxArea
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot

/**
 * What a bot needs to fight at each monster camp, whichever monster it's there for: the gear and supplies that keep it
 * alive, and the tools that get it in. Choosing a camp, packing for it and fighting there all ask here. What a Slayer
 * task needs on top is in [SlayerKit], and what a boss needs is in [api.bot.boss.BossFight].
 *
 * @author lare96
 */
internal object CampRules {

    private val KALPHITE_LAIR = setOf(SubZone.KALPHITE_WORKERS, SubZone.KALPHITE_SOLDIERS, SubZone.KALPHITE_GUARDIANS)

    /**
     * The level of the Kalphite Lair that its camps are on, at the bottom of the first rope.
     */
    private val KALPHITE_UPPER_LAIR = SimpleBoxArea.of(3456, 9472, 3519, 9535, 2)

    /**
     * Desert camps whose trips buy a Shantay pass on the way.
     */
    private val PASS_CAMPS = KALPHITE_LAIR + setOf(SubZone.SMOKE_DUNGEON_FIRE_GIANTS_WEST,
        SubZone.SMOKE_DUNGEON_FIRE_GIANTS_EAST, SubZone.UZER_JACKALS)

    private val POISONOUS = (KALPHITE_LAIR - SubZone.KALPHITE_WORKERS) + SubZone.TAVERLEY_POISON_SPIDERS

    /**
     * Camps in the Lumbridge Swamp Caves that a bot walks past wall beasts to reach.
     */
    private val WALL_BEASTS = setOf(SubZone.LUMBRIDGE_SWAMP_CAVE_GOBLINS, SubZone.LUMBRIDGE_SWAMP_CAVE_ROCKSLUGS)

    private val DARK = WALL_BEASTS + SubZone.LUMBRIDGE_SWAMP_CAVES

    private val DRAGONS = setOf(
        SubZone.GREEN_DRAGONS,
        SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS,
        SubZone.EVIL_CHICKEN_ADULT_DRAGONS,
        SubZone.BRIMHAVEN_RED,
        SubZone.BRIMHAVEN_METAL,
        SubZone.KBD_LAIR
    )

    /**
     * Dragon camps where a shield alone doesn't stop enough of the fire.
     */
    private val ANTIFIRE = setOf(SubZone.BRIMHAVEN_METAL, SubZone.EVIL_CHICKEN_ADULT_DRAGONS)

    private val STRONG_FOOD = setOf(SubZone.BRIMHAVEN_METAL, SubZone.ASGARNIAN_WYVERNS, SubZone.DARK_BEAST_CAVE,
        SubZone.KALPHITE_GUARDIANS, SubZone.EVIL_CHICKEN_ADULT_DRAGONS)

    /**
     * The Waterfall Dungeon's chambers, which share one rope crossing.
     */
    private val WATERFALL = setOf(SubZone.WATERFALL_FIRE_GIANTS_WEST, SubZone.WATERFALL_FIRE_GIANTS_EAST)

    private val BRIMHAVEN = setOf(SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS,
        SubZone.BRIMHAVEN_UPPER_FIRE_GIANTS, SubZone.BRIMHAVEN_RED,
        SubZone.BRIMHAVEN_GREATER_DEMONS_NORTH, SubZone.BRIMHAVEN_GREATER_DEMONS_SOUTH,
        SubZone.BRIMHAVEN_METAL, SubZone.BRIMHAVEN_MOSS_GIANTS_SOUTH, SubZone.BRIMHAVEN_MOSS_GIANTS_WEST,
        SubZone.BRIMHAVEN_MOSS_GIANTS_CENTRAL, SubZone.BRIMHAVEN_MOSS_GIANTS_PASSAGE,
        SubZone.BRIMHAVEN_MOSS_GIANTS_NORTH)

    /**
     * Whether something at [zone] poisons, so a bot that isn't immune carries a cure.
     */
    fun isPoisonous(zone: SubZone?): Boolean = zone in POISONOUS

    /**
     * Whether [zone] is too dark to fight at without a sealed light.
     */
    fun isDark(zone: SubZone?): Boolean = zone in DARK

    /**
     * Whether [zone] has dragons, which a bot only fights with a one-handed weapon and an anti-dragon shield.
     */
    fun hasDragons(zone: SubZone?): Boolean = zone in DRAGONS

    /**
     * Whether a bot can fight the dragons of [zone] in the style of [purpose]: with melee at every camp, and with magic
     * at the green dragons, where it can stand out of their reach.
     */
    fun canFightDragons(zone: SubZone, purpose: BotGearPurpose): Boolean =
        purpose == BotGearPurpose.MELEE || zone == SubZone.GREEN_DRAGONS && purpose == BotGearPurpose.MAGIC

    /**
     * Whether the bot owns an anti-dragon shield, and [loadout] has a weapon that leaves a hand free for it.
     */
    fun ownsDragonShield(bot: Bot, loadout: CombatLoadout): Boolean =
        bot.itemTracker.contains(DragonSlayer.ANTI_DRAGON_SHIELD) &&
            loadout.gear[Equipment.WEAPON]?.let { !equipDef(it).isTwoHanded } == true

    /**
     * Whether the dragons of [zone] need antifire on top of the shield.
     */
    fun needsAntifire(zone: SubZone?): Boolean = zone in ANTIFIRE

    /**
     * Whether the monsters of [zone] hit so hard that the bot takes its best food.
     */
    fun needsStrongFood(zone: SubZone?): Boolean = zone in STRONG_FOOD

    /**
     * Whether a bot on its way to [zone] buys a Shantay pass if it has none.
     */
    fun buysShantayPass(zone: SubZone): Boolean = zone in PASS_CAMPS

    /**
     * Whether the bot still has to climb down a rope into the Kalphite Lair to get to [zone].
     */
    fun needsLairRope(bot: Bot, zone: SubZone): Boolean = zone in KALPHITE_LAIR && bot.position !in KALPHITE_UPPER_LAIR

    /**
     * Whether [npc] belongs to [zone]. A target that wandered off still does, and one that wandered in doesn't.
     */
    fun isSpawn(zone: SubZone, npc: Npc): Boolean = npc.basePosition in zone.area

    /**
     * What the bot has to wear for [zones], by equipment slot.
     */
    fun gear(zones: Collection<SubZone>): Map<Int, Int> = buildMap {
        if (SubZone.TROLLHEIM_MOUNTAIN_TROLLS in zones) put(Equipment.BOOTS, TrollClimbingRocks.BOOTS)
        if (zones.any(::needsSpinyHelmet)) put(Equipment.HEAD, WallBeasts.HELMET)
    }

    private fun needsSpinyHelmet(zone: SubZone): Boolean =
        zone in WALL_BEASTS && Luna.settings().skills().slayerEquipmentNeeded()

    /**
     * Whether the bot owns what it can't fight at [zone] without, bank included, and has the levels for the way in. The
     * other tools for the way in are in [missingTravelTools], and what a boss takes is in [api.bot.boss.BossReadiness].
     */
    fun suppliesOwned(bot: Bot, zone: SubZone): Boolean {
        if (zone == SubZone.MORTTON_SURFACE) return MorttonSlayerSupplies.ownedReady(bot)
        if (zone == SubZone.ICE_QUEEN_LAIR && zone !in bot.subZones &&
            (bot.mining.level < IceQueenRockSlide.LEVEL ||
                Pickaxe.entries.none { bot.itemTracker.contains(it.id) })) return false
        if (zone == SubZone.BRIMHAVEN_UPPER_FIRE_GIANTS && zone !in bot.subZones &&
            (bot.woodcutting.level < BrimhavenDungeonAccess.Vine.FIRST.level ||
                Axe.entries.none { bot.woodcutting.level >= it.level && bot.itemTracker.contains(it.id) })) return false
        if (zone == SubZone.TROLLHEIM_MOUNTAIN_TROLLS &&
            !bot.itemTracker.contains(TrollClimbingRocks.BOOTS)) return false
        if (isDark(zone) && BotLightSources.owned(bot, sealed = true) == null) return false
        if (needsSpinyHelmet(zone) && (!bot.itemTracker.contains(WallBeasts.HELMET) ||
                !equipDef(WallBeasts.HELMET).meetsAllRequirements(bot))) return false
        if (needsAntifire(zone) && !bot.status.isAntiFire() &&
            Potion.ANTI_FIRE_POTION.doses.none { bot.itemTracker.contains(it) }) return false
        if (isPoisonous(zone) && !bot.status.isAntiPoison() &&
            Supplies.ANTIPOISONS.none { bot.itemTracker.contains(it) }) return false
        return !needsStrongFood(zone) || Food.ID_TO_FOOD.filterValues { it.heal >= 16 }
            .keys.sumOf { bot.itemTracker.count(it).toLong() } >= 20
    }

    /**
     * The tools that get the bot into [zones], leaving out the zones it's in already. A rope tied at the swamp caves
     * stays there, and the Waterfall rope is used again. An axe the bot wears or carries is good enough for Brimhaven.
     */
    fun travelTools(bot: Bot, zones: Collection<SubZone>): List<Item> {
        val entering = zones.filter { it !in bot.subZones }
        val tools = mutableListOf<Item>()
        if (entering.any { it in WATERFALL } && bot.subZones.none { it in WATERFALL } ||
            entering.any(::isDark) && !bot.swampCavesRoped) tools += Item(SwampCaveEntrance.ROPE)
        if (SubZone.EVIL_CHICKEN_ADULT_DRAGONS in entering) {
            tools += Item(EvilChickenLair.RAW_CHICKEN)
            if (QuestGates.enabled() && bot.position !in SubZone.ZANARIS_MAIN.area &&
                bot.equipment.weapon?.id != Zanaris.STAFF) tools += Item(Zanaris.STAFF)
        }
        if (SubZone.ICE_QUEEN_LAIR in entering) {
            // Carry a pickaxe even if the bot currently wields one. Its combat loadout may replace it.
            val pickaxe = Pickaxe.entries.lastOrNull { bot.itemTracker.contains(it.id) } ?: Pickaxe.BRONZE
            tools += Item(pickaxe.id)
        }
        if (entering.any { it in BRIMHAVEN } && Axe.computeAxeType(bot) == null) {
            val axe = Axe.entries.filter { bot.woodcutting.level >= it.level && bot.itemTracker.contains(it.id) }
                .maxByOrNull { it.level } ?: Axe.BRONZE
            tools += Item(axe.id)
        }
        return tools
    }

    /**
     * The travel tools of [zone] ([travelTools]) that the bot owns nowhere, bank included.
     *
     * @param want Whether the bot wants one of each, kept over logout, so that its errands get them. A want never
     * lowers one the bot already has.
     */
    fun missingTravelTools(bot: Bot, zone: SubZone, want: Boolean = false): List<Int> {
        val missing = travelTools(bot, listOf(zone)).map { it.id }.filterNot { bot.itemTracker.contains(it) }
        if (want) missing.forEach {
            val target = bot.preferences.getWantedItem(it)?.target ?: 1
            bot.preferences.raiseWantedItemTarget(it, maxOf(1, target))
        }
        return missing
    }
}
