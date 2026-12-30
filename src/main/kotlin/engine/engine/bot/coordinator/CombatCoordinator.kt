package engine.bot.coordinator

import api.bot.boss.BossRecruitment
import api.bot.boss.BossTarget
import api.bot.boss.BossReadiness
import api.bot.boss.BossTripSupplies

import api.bot.script.byRememberedPlaces
import api.bot.script.findsDangerous
import api.bot.script.recentEscape
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.totalItemAmount
import com.google.common.collect.HashMultimap
import engine.bot.coordinator.skill.SkillingCoordinator
import engine.bot.coordinator.skill.SlayerScriptFactory
import engine.bot.gear.BotGearProgression
import engine.bot.gear.BotCombatGearScore
import engine.bot.gear.RangedEquipmentUpkeep
import engine.bot.gear.BotGearPurpose
import api.bot.action.CombatLoadout
import api.bot.action.BotCombatActionHandler
import api.bot.action.food.BotFood
import api.bot.script.BotScript
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.BuyCannonBotScript
import game.bot.scripts.CannonAmmoSupply
import game.bot.scripts.CannonBotSupport
import game.bot.scripts.NpcDropGatheringScript
import game.bot.scripts.HerbloreSecondaryGathering
import api.bot.boss.KalphiteQueenTrip
import game.bot.scripts.BarrowsBotScript
import game.bot.scripts.BlastFurnaceBotScript
import game.bot.scripts.FightCaveBotScript
import game.bot.scripts.PestControlBotScript
import game.content.pestControl.PestControl
import game.bot.scripts.DagannothKingsBotScript
import api.bot.boss.DagannothKingsTrip
import game.bot.scripts.SalarinBotScript
import game.bot.scripts.combat.RockCrabBotScript
import game.bot.scripts.combat.npc.CampRules
import game.bot.scripts.skills.HerbGatheringScript
import game.skill.prayer.Bone
import game.bot.scripts.skills.PrayerBoneStock
import game.skill.slayer.SlayerTaskType
import io.luna.game.model.mob.bot.Bot
import io.luna.util.RandomUtils
import io.luna.game.model.mob.Spellbook
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration

/**
 * Selects supply-ready combat disciplines and level-appropriate, explicitly named NPC camps.
 * Candidate camps share the existing zone travel fallback. KBD requires combat readiness of at least
 * 100, profit mode, a one-handed melee loadout and an owned anti-dragon shield. The combat script
 * equips protection and withdraws stronger food before travelling to the lair. Wilderness Zamorak monks
 * are profit-only camps, with readiness 35 for the lower temple and 55 for the stronger level-40 group.
 * Brimhaven Fire Giants join ordinary training and profit selection at readiness 65; native Slayer
 * assignments reuse the same camp and retain their exact NPC-ID restriction.
 * Taverly Blue Dragons are a profit and Slayer destination at readiness 75, using the same owned
 * one-handed melee and anti-dragon shield requirements as the existing dragon camps.
 * Giant Mole outings are isolated profit sessions. Qualified bots can buy missing travel tools before departing.
 *
 * @property training Whether to select training camps instead of camps with useful resource drops.
 * @author lare96
 */
class CombatCoordinator(private val training: Boolean) : BotCoordinator {
    companion object {
        private val skillerProfit = SkillingCoordinator(false)
        private const val FEATHERS = 314
        private const val BIG_BONES = 532
        private const val DRAGON_BONES = 536
        private const val HOBGOBLIN = "Hobgoblin"

        /**
         * A configured spawn group and the minimum combat readiness needed for deliberate attacks.
         * Optional assignment kinds prevent a broad native category from bypassing a specialist camp's preparation.
         *
         * @author lare96
         */
        internal data class Camp(val zone: SubZone, val minimum: Int, val names: Set<String>,
                                 val profit: Boolean = false, val tasks: Set<SlayerTaskType> = emptySet())

        internal const val HILL_GIANT = "Hill giant"

        /**
         * Shared Hill Giant destinations for training, Slayer, and drop gathering.
         */
        internal val hillGiantCamps = mapOf(
            SubZone.EDGEVILLE_DUNGEON_HILL_GIANTS to 35,
            SubZone.TAVERLY_HILL_GIANTS to 35,
            SubZone.GNOME_STRONGHOLD_HILL_GIANTS to 35,
            SubZone.SOUTHWEST_ARDOUGNE_HILL_GIANTS to 35,
            SubZone.EAST_WILDERNESS_HILL_GIANTS to 45,
            SubZone.LAVA_MAZE_HILL_GIANTS to 55,
            SubZone.DEEP_WILDERNESS_DUNGEON_HILL_GIANTS to 55
        )

        /**
         * Dedicated hobgoblin destinations for combat training, profit and Slayer.
         */
        internal val hobgoblinCamps = mapOf(
            SubZone.CRAFTING_GUILD_HOBGOBLINS to 35,
            SubZone.EDGEVILLE_DUNGEON_HOBGOBLINS to 45,
            SubZone.ASGARNIAN_DUNGEON_HOBGOBLINS to 45,
            SubZone.EAST_WILDERNESS_HOBGOBLINS to 45,
            SubZone.WILDERNESS_HOBGOBLIN_MINE to 55
        )

        /**
         * Existing subzones and exact names verified against the configured spawn list.
         * Varrock's imprisoned monk is excluded because its cage has no walking access for melee or loot.
         */
        internal val camps = listOf(
            Camp(SubZone.LUMBRIDGE_CHICKEN_COOP, 3, setOf("Chicken")),
            Camp(SubZone.LUMBRIDGE_COW_PEN, 3, setOf("Cow", "Cow calf")),
            Camp(SubZone.NORTH_LUMBRIDGE_COW_FIELD, 3, setOf("Cow", "Cow calf")),
            Camp(SubZone.NORTH_ARDOUGNE_COW_FIELD, 3, setOf("Cow")),
            Camp(SubZone.NORTH_YANILLE_COW_FIELD, 3, setOf("Cow")),
            Camp(SubZone.SOUTH_FALADOR_FARM_WEST_CHICKENS, 3, setOf("Chicken")),
            Camp(SubZone.SOUTH_FALADOR_FARM_EAST_CHICKENS, 3, setOf("Chicken")),
            Camp(SubZone.SOUTH_FALADOR_FARM_CATTLE, 3, setOf("Cow", "Cow calf")),
            Camp(SubZone.EAST_DRAYNOR_YEWS, 3, setOf("Goblin", "Giant spider", "Giant rat")),
            Camp(SubZone.GOBLIN_VILLAGE, 3, setOf("Goblin")),
            Camp(SubZone.LUMBRIDGE_SWAMP, 3, setOf("Giant rat")),
            Camp(SubZone.LUMBRIDGE_RIVER, 3, setOf("Goblin", "Giant spider")),
            Camp(SubZone.ICE_MOUNTAIN, 10, setOf("Icefiend", "Dwarf")),
            Camp(SubZone.EDGEVILLE_MONASTERY, 10, setOf("Monk")),
            Camp(SubZone.WIZARDS_TOWER, 10, setOf("Wizard")),
            Camp(SubZone.ROCK_CRABS, 10, setOf("Rock Crab")),
            Camp(SubZone.WATERBIRTH_SURFACE_CRABS, 35, setOf("Rock Crab")),
            Camp(SubZone.HAM_CULT, 15, setOf("H.A.M. Guard")),
            Camp(SubZone.AL_KHARID_PALACE, 15, setOf("Al-Kharid warrior")),
            Camp(SubZone.BARBARIAN_VILLAGE, 20, setOf("Barbarian")),
            Camp(SubZone.DRAYNOR_SEWERS, 25, setOf("Zombie", "Skeleton")),
            Camp(SubZone.VARROCK_DARK_WIZARDS, 25, setOf("Dark wizard")),
            Camp(SubZone.AL_KHARID_MINE, 25, setOf("Scorpion")),
            Camp(SubZone.DWARVEN_MINE, 35, setOf("Scorpion")),
            Camp(SubZone.CRAFTING_GUILD_COW_FIELD, 35, setOf(HOBGOBLIN)),
            Camp(SubZone.WHITE_KNIGHTS_CASTLE, 40, setOf("White Knight")),
            Camp(SubZone.VARROCK_SEWERS, 50, setOf("Moss giant"), true),
            Camp(SubZone.CHAOS_DRUID_TOWER_DUNGEON, 55, setOf("Ogre"), true),
            Camp(SubZone.KARAMJA_DUNGEON, 65, setOf("Lesser demon"), true),
            Camp(SubZone.TAVERLY_LESSER_DEMONS, 65, setOf("Lesser demon"), true),
            Camp(SubZone.DEEP_WILDERNESS_GREATER_DEMONS, 75, setOf("Greater demon"), true),
            // TAVERLY_GREATER is Entrana Dungeon: ordinary armed outfits cannot pass the island's native search.
            Camp(SubZone.TAVERLY_HELLHOUND, 85, setOf("Hellhound"), true),
            Camp(SubZone.TAVERLY_BLACK_DEMONS, 110, setOf("Black Demon"), true),
            Camp(SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS, 65, setOf("Fire giant"), true),
            Camp(SubZone.WATERFALL_FIRE_GIANTS_WEST, 65, setOf("Fire giant"), true),
            Camp(SubZone.WATERFALL_FIRE_GIANTS_EAST, 65, setOf("Fire giant"), true),
            Camp(SubZone.BRIMHAVEN_MOSS_GIANTS_SOUTH, 65, setOf("Moss giant"), true),
            Camp(SubZone.BRIMHAVEN_MOSS_GIANTS_WEST, 65, setOf("Moss giant"), true),
            Camp(SubZone.BRIMHAVEN_MOSS_GIANTS_CENTRAL, 65, setOf("Moss giant"), true),
            Camp(SubZone.BRIMHAVEN_MOSS_GIANTS_PASSAGE, 65, setOf("Moss giant"), true),
            Camp(SubZone.BRIMHAVEN_MOSS_GIANTS_NORTH, 65, setOf("Moss giant"), true),
            Camp(SubZone.IORWERTH_CAMP, 75, setOf("Elf warrior"), true),
            Camp(SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS, 75, setOf("Blue dragon"), true),
            Camp(SubZone.GREEN_DRAGONS, 75, setOf("Green dragon"), true),
            Camp(SubZone.KBD_LAIR, 85, setOf("King black dragon"), true),
            Camp(SubZone.GIANT_MOLE_LAIR, 75, setOf("Giant Mole"), true),
            Camp(SubZone.CHAOS_ELEMENTAL_WILDERNESS, 95, setOf("Chaos Elemental"), true),
            Camp(SubZone.KALPHITE_QUEEN, 110, setOf("Kalphite Queen"), true)
        ) + hillGiantCamps.map { (zone, minimum) -> Camp(zone, minimum, setOf(HILL_GIANT), true) } +
            hobgoblinCamps.map { (zone, minimum) -> Camp(zone, minimum, setOf(HOBGOBLIN), true) }

        /**
         * Checks ordinary training access for the selected style before planning supplies.
         */
        internal fun hasAimCamp(bot: Bot, purpose: BotGearPurpose): Boolean =
            eligibleCamps(combatReadiness(bot, purpose), true, purpose, false).any {
                it.zone.entryBlocker(bot) == null && bot.recentEscape?.avoids(it.zone) != true &&
                    !bot.findsDangerous(it.zone) && CampRules.suppliesOwned(bot, it.zone)
            }

        /**
         * A verified drop and bounded owned-stock goal for an ordinary profit combat outing.
         *
         * @author lare96
         */
        private data class DropGoal(val itemId: Int, val stockCap: Int, val batch: Int,
                                    val zones: Set<SubZone>)

        /**
         * Additional destinations for big-bone gathering with the usual melee readiness checks.
         */
        private val additionalBigBoneCamps = listOf(
            Camp(SubZone.BRIMHAVEN_UPPER_FIRE_GIANTS, 65, setOf("Fire giant")),
            Camp(SubZone.SMOKE_DUNGEON_FIRE_GIANTS_WEST, 65, setOf("Fire giant")),
            Camp(SubZone.SMOKE_DUNGEON_FIRE_GIANTS_EAST, 65, setOf("Fire giant")),
            Camp(SubZone.DEEP_WILDERNESS_DUNGEON_FIRE_GIANTS, 75, setOf("Fire giant")),
            Camp(SubZone.NORTHWEST_ARDOUGNE_MOSS_GIANTS, 50, setOf("Moss giant")),
            Camp(SubZone.MOSS_GIANT_ISLAND, 50, setOf("Moss giant")),
            Camp(SubZone.WILDERNESS_MOSS_GIANTS, 65, setOf("Moss giant"))
        )
        internal val additionalBigBoneZones = additionalBigBoneCamps.map { it.zone }.toSet()
        private val dropCamps = camps + additionalBigBoneCamps

        private val dropGoals = listOf(
            DropGoal(FEATHERS, 1_000, 200, setOf(SubZone.LUMBRIDGE_CHICKEN_COOP,
                SubZone.SOUTH_FALADOR_FARM_WEST_CHICKENS, SubZone.SOUTH_FALADOR_FARM_EAST_CHICKENS)),
            DropGoal(BIG_BONES, 112, 28, hillGiantCamps.keys + additionalBigBoneZones + setOf(SubZone.VARROCK_SEWERS,
                SubZone.BRIMHAVEN_DUNGEON_FIRE_GIANTS, SubZone.WATERFALL_FIRE_GIANTS_WEST,
                SubZone.WATERFALL_FIRE_GIANTS_EAST, SubZone.BRIMHAVEN_MOSS_GIANTS_SOUTH,
                SubZone.BRIMHAVEN_MOSS_GIANTS_WEST, SubZone.BRIMHAVEN_MOSS_GIANTS_CENTRAL,
                SubZone.BRIMHAVEN_MOSS_GIANTS_PASSAGE, SubZone.BRIMHAVEN_MOSS_GIANTS_NORTH)),
            DropGoal(DRAGON_BONES, 84, 28, setOf(SubZone.GREEN_DRAGONS,
                SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS))
        )

        /** Caps camp difficulty by the current offensive levels used by this session, including melee pures. */
        internal fun combatReadiness(bot: Bot, purpose: BotGearPurpose): Int {
            val offensive = when (purpose) {
                BotGearPurpose.RANGED -> bot.ranged.level
                BotGearPurpose.MAGIC -> bot.magic.level
                else -> minOf(bot.attack.level, bot.strength.level)
            }
            return minOf(bot.combatLevel, offensive * 2 + 3)
        }

        /**
         * Shares specialist camp requirements with assignment-based combat without applying activity or tier bias.
         * Dragon camps require a shield-compatible combat discipline and an owned anti-dragon shield.
         * The Queen requires a complete owned melee trip. Callers calculate readiness from their actual
         * selected loadout before dispatch.
         */
        internal fun canUseCamp(zone: SubZone, purpose: BotGearPurpose,
                                hasDragonShield: Boolean, queenReady: Boolean = false,
                                moleReady: Boolean = false): Boolean = when {
            zone == SubZone.VARROCK_ZAMORAK_TEMPLE -> false
            zone == SubZone.KALPHITE_QUEEN -> purpose == BotGearPurpose.MELEE && queenReady
            zone == SubZone.GIANT_MOLE_LAIR -> moleReady
            CampRules.hasDragons(zone) ->
                CampRules.canFightDragons(zone, purpose) && hasDragonShield
            else -> true
        }

        /**
         * Restricts camps by offensive readiness, profit intent and boss equipment and supply requirements.
         */
        internal fun eligibleCamps(level: Int, training: Boolean, purpose: BotGearPurpose,
                                   hasDragonShield: Boolean, queenReady: Boolean = false,
                                   moleReady: Boolean = false): List<Camp> {
            val eligible = camps.filter { it.minimum <= level &&
                (!training || it.zone !in setOf(SubZone.LVL_12_WILDERNESS_CHAOS_TEMPLE,
                    SubZone.LVL_40_WILDERNESS_CHAOS_TEMPLE,
                    SubZone.DEEP_WILDERNESS_GREATER_DEMONS,
                    SubZone.CHAOS_ELEMENTAL_WILDERNESS)) &&
                (!training || (it.zone !in setOf(SubZone.KALPHITE_QUEEN, SubZone.GIANT_MOLE_LAIR) &&
                    (!CampRules.hasDragons(it.zone) ||
                        it.zone == SubZone.GREEN_DRAGONS && purpose == BotGearPurpose.MAGIC))) &&
                canUseCamp(it.zone, purpose, hasDragonShield, queenReady, moleReady) }
            val preferred = if (training) eligible else eligible.filter { it.profit }.ifEmpty { eligible }
            if (training && purpose == BotGearPurpose.RANGED) return preferred
            // Keep several adjacent tiers available so sessions distribute across camps instead of one top-level zone.
            // Optional boss outings and advanced camps retain the ordinary mid-game alternatives.
            val ordinary = preferred.filter { it.zone !in BossTarget.ZONES }.ifEmpty { preferred }
            // Advanced alternatives supplement the established mid-game camps rather than displacing them.
            val tierThreshold = minOf(75, ordinary.maxOfOrNull { it.minimum } ?: 3) - 25
            // Hill giants and other mid-level camps remain training alternatives as readiness increases.
            val threshold = if (training) minOf(35, tierThreshold) else tierThreshold
            return preferred.filter { it.zone in BossTarget.ZONES || it.minimum >= threshold ||
                (training && it.zone in RockCrabBotScript.CAMPS) }
        }

        /**
         * Selects owned Ancient supplies for an expensive Magic session, with at least fifty casts available.
         * Planning projects the spellbook without changing game state; the combat script visits the altar.
         */
        internal fun ancientMagicLoadout(bot: Bot): CombatLoadout? {
            if (!BotCombatActionHandler.canUseAncients(bot) ||
                !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC)) return null
            return CombatLoadout.find(bot, BotGearPurpose.MAGIC, spellbook = Spellbook.ANCIENT, minimumCasts = 50)
        }

        /**
         * Shares camp admission, protection requirements and session construction with Magic skill selection.
         */
        internal fun ancientMagicScript(bot: Bot, training: Boolean, duration: Duration): BotScript? =
            ancientMagicLoadout(bot)?.let { createScript(bot, training, BotGearPurpose.MAGIC, it, duration) }

        /**
         * Selects Magic training without permitting another combat discipline. Missing starter supplies are
         * acquired during preparation; spell selection, equipment and refills share the ordinary combat path.
         */
        internal fun magicTrainingScript(bot: Bot, training: Boolean, duration: Duration): BotScript? {
            if (bot.preferences.isSkiller || !BotCombatActionHandler.mayGainExperience(bot, SKILL_MAGIC) ||
                training && !BotCombatActionHandler.wantsToTrain(bot, SKILL_MAGIC)) return null
            if (training && BotAimCombat.readiness(bot, SKILL_MAGIC) <= 0.0) return null
            val loadout = listOf(Spellbook.REGULAR, Spellbook.ANCIENT).mapNotNull {
                CombatLoadout.find(bot, BotGearPurpose.MAGIC, spellbook = it, minimumCasts = 1)
            }.randomOrNull() ?: CombatLoadout(arrayOfNulls(14), CombatSpell.WIND_STRIKE.def)
            return createScript(bot, training, BotGearPurpose.MAGIC, loadout, duration, magicOnly = true)
        }

        /**
         * Builds a training visit for one named skill using the same owned gear and eligible camps as ordinary combat.
         */
        internal fun aimTrainingScript(bot: Bot, skill: Int, purpose: BotGearPurpose,
                                       loadout: CombatLoadout, duration: Duration): BotScript? =
            SlayerScriptFactory.combatOuting(bot, duration, training = true, goal = skill)
                ?: createScript(bot, true, purpose, loadout, duration, magicOnly = purpose == BotGearPurpose.MAGIC,
                aimSkill = skill)

        /**
         * Samples the ordinary combat session duration for every combat discipline.
         */
        internal fun sessionDuration(bot: Bot): Duration =
            if (bot.preferences.likesActivity(BotActivity.TRAINING_COMBAT) ||
                bot.preferences.likesActivity(BotActivity.PROFIT_COMBAT)) rand(100, 350).minutes else rand(45, 120).minutes

        /**
         * Keeps Salarin's Strike-only loadout separate from general combat camps and tactical spell upgrades.
         */
        internal fun salarinScript(bot: Bot, duration: Duration): SalarinBotScript? =
            if (SalarinBotScript.ready(bot)) SalarinBotScript.selectStrike(bot)?.let {
                SalarinBotScript(bot, duration, it)
            } else null

        /**
         * Uses the native melee loadout and camp gates to gather verified feathers, big bones or dragon bones.
         * Dragon outings require an owned anti-dragon shield and a usable one-handed melee weapon.
         * Feather trips are reserved for early-game bots.
         */
        internal fun profitDropGatheringScript(bot: Bot, duration: Duration, zone: SubZone? = null): NpcDropGatheringScript? {
            val loadout = CombatLoadout.find(bot, BotGearPurpose.MELEE) ?: return null
            val readiness = combatReadiness(bot, BotGearPurpose.MELEE)
            val shieldReady = CampRules.ownsDragonShield(bot, loadout)
            for (goal in dropGoals.shuffled()) {
                if (goal.itemId == FEATHERS && !bot.isEarlyGame()) continue
                val current = bot.totalItemAmount(goal.itemId)
                if (current >= goal.stockCap || world.economy.getPrice(goal.itemId) <= 0) continue
                val available = dropCamps.filter { it.zone in goal.zones && it.minimum <= readiness &&
                    (zone == null || zone == it.zone && bot.recentEscape?.avoids(zone) != true) &&
                    !bot.findsDangerous(it.zone) &&
                    canUseCamp(it.zone, BotGearPurpose.MELEE, shieldReady) &&
                    it.zone.entryBlocker(bot) == null && CampRules.suppliesOwned(bot, it.zone) }
                val options = campGroups(available).shuffled().take(3).flatten()
                if (options.isEmpty()) continue
                val names = HashMultimap.create<SubZone, String>()
                options.forEach { names.putAll(it.zone, it.names) }
                val target = minOf(goal.stockCap.toLong(), current.toLong() + goal.batch).toInt()
                return NpcDropGatheringScript(bot, goal.itemId, target, minOf(duration, 90.minutes),
                    options.map { it.zone }.toMutableList(), names, sellOnCompletion = true)
            }
            return null
        }

        /**
         * Applies the combat cutoff even when weak melee stats or missing supplies rule out every giant camp.
         */
        internal fun canHuntPrayerBone(combatLevel: Int, itemId: Int): Boolean = when (itemId) {
            Bone.DRAGON_BONES.id, Bone.BABYDRAGON_BONES.id, Bone.BIG_BONES.id -> true
            Bone.BONES.id -> combatLevel < 30
            else -> false
        }

        internal fun prayerHunt(bot: Bot): Pair<Bone, List<Camp>>? {
            if (bot.preferences.isSkiller) return null
            val loadout = CombatLoadout.find(bot, BotGearPurpose.MELEE) ?: return null
            val readiness = combatReadiness(bot, BotGearPurpose.MELEE)
            val shieldReady = CampRules.ownsDragonShield(bot, loadout)

            fun available(candidates: List<Camp>) = candidates.filter {
                it.minimum <= readiness && it.zone.entryBlocker(bot) == null &&
                    bot.recentEscape?.avoids(it.zone) != true && !bot.findsDangerous(it.zone) &&
                    canUseCamp(it.zone, BotGearPurpose.MELEE, shieldReady) && CampRules.suppliesOwned(bot, it.zone)
            }.sortedBy { bot.position.computeLongestDistance(it.zone.inside) }.take(3)

            val dragonCamps = camps.filter { it.zone == SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS || it.zone == SubZone.GREEN_DRAGONS }
            val babyCamps = listOf(Camp(SubZone.TAVERLY_DUNGEON_BLUE_DRAGONS, 55, setOf("Baby blue dragon")))
            val giantCamps = dropCamps.filter { camp -> dropGoals.any { goal ->
                goal.itemId == BIG_BONES && camp.zone in goal.zones
            } }
            val starterCamps = camps.filter { it.zone in setOf(SubZone.LUMBRIDGE_CHICKEN_COOP,
                SubZone.NORTH_LUMBRIDGE_COW_FIELD, SubZone.SOUTH_FALADOR_FARM_WEST_CHICKENS,
                SubZone.SOUTH_FALADOR_FARM_EAST_CHICKENS) }
            val choices = listOf(Bone.DRAGON_BONES to dragonCamps, Bone.BABYDRAGON_BONES to babyCamps,
                Bone.BIG_BONES to giantCamps, Bone.BONES to starterCamps)
            return choices.firstNotNullOfOrNull { (bone, candidates) ->
                if (!canHuntPrayerBone(bot.combatLevel, bone.id)) null
                else available(candidates).takeIf { it.isNotEmpty() }?.let { bone to it }
            }
        }

        /**
         * Gathers worthwhile native bones in repeated bank loads. Adult and baby dragons share their real
         * camp's shield, access and safety requirements; regular bones remain a low-combat fallback.
         */
        internal fun prayerBoneGatheringScript(bot: Bot, duration: Duration,
                                               gatheringBudget: Duration? = null): NpcDropGatheringScript? {
            val (bone, options) = prayerHunt(bot) ?: return null
            val time = (gatheringBudget ?: maxOf(duration, 90.minutes)).coerceAtMost(240.minutes)
            val amount = prayerBoneTarget(bone, time)
            val current = bot.totalItemAmount(bone.id)
            val owned = PrayerBoneStock.owned(bot, bone.id)
            val missing = prayerShortfall(amount, owned, 0L)
            if (missing == 0) return null
            val target = minOf(Int.MAX_VALUE.toLong(), current.toLong() + missing).toInt()

            val names = HashMultimap.create<SubZone, String>()
            options.forEach { names.putAll(it.zone, it.names) }
            return NpcDropGatheringScript(bot, bone.id, target, time,
                options.map { it.zone }.toMutableList(), names, sellOnCompletion = false)
                .also { it.resumePrayer(duration, current) }
        }

        internal fun prayerShortfall(target: Int, owned: Int, pending: Long): Int =
            (target.toLong() - owned - pending.coerceIn(0L, target.toLong())).coerceAtLeast(0L).toInt()

        internal fun prayerBoneTarget(bone: Bone, duration: Duration): Int {
            val perMinute = when (bone) {
                Bone.DRAGON_BONES -> 2L
                Bone.BABYDRAGON_BONES -> 4L
                Bone.BIG_BONES -> 5L
                else -> 6L
            }
            return (duration.inWholeMinutes * perMinute).coerceIn(100L, 500L).toInt()
        }

        /**
         * Keeps herb camps out of general combat and offers their focused gathering lifecycle only for profit.
         */
        internal fun herbGatheringScript(bot: Bot, training: Boolean, duration: Duration): HerbGatheringScript? =
            if (training) null else HerbGatheringScript.profitCandidate(bot, duration)

        /**
         * Treats Hill Giants as one roll, then keeps every eligible Hill Giant camp available for that outing.
         */
        private fun campGroups(candidates: List<Camp>): Collection<List<Camp>> =
            candidates.groupBy {
                if (it.zone in hillGiantCamps) SubZone.EDGEVILLE_DUNGEON_HILL_GIANTS else it.zone
            }.values

        /**
         * Gives ready combat trainees optional native minigame outings before ordinary camp selection.
         * Eligible Pest Control volunteers join an existing group first; every route retains its own admission rules.
         */
        internal fun trainingMinigameScript(bot: Bot, roll: (Double) -> Boolean = { rand(it) }): BotScript? {
            val pestReady = PestControlBotScript.eligible(bot)
            if (pestReady && (PestControl.atOutpost(bot.position) || PestControl.round.waiting().isNotEmpty())) {
                return PestControlBotScript(bot)
            }
            if (FightCaveBotScript.canStart(bot) && roll(0.20)) return FightCaveBotScript(bot)
            if (pestReady && roll(0.25)) return PestControlBotScript(bot)
            return null
        }

        /**
         * Builds the appropriate combat session from an already supplied discipline and its eligible camps.
         */
        private fun createScript(bot: Bot, training: Boolean, purpose: BotGearPurpose,
                                 loadout: CombatLoadout, duration: Duration, magicOnly: Boolean = false,
                                 aimSkill: Int? = null): BotScript? {
            // A failed food errand postpones combat without changing camp eligibility.
            if (BotFood.count(bot) < BotFood.MONSTER_TRIP) return null
            val mole = BossTarget.MOLE
            val moleReady = !training && (BossReadiness.ready(bot, mole, false, purpose) ||
                BossReadiness.readyForMoleCombat(bot, false, purpose) && BossTripSupplies.canBuyMoleTools(bot))
            val allowedCamps = eligibleCamps(combatReadiness(bot, purpose), training, purpose,
                CampRules.ownsDragonShield(bot, loadout),
                queenReady = purpose == BotGearPurpose.MELEE && KalphiteQueenTrip.ready(bot, loadout),
                moleReady = moleReady)
            val candidates = allowedCamps
                .filter { camp ->
                    val boss = BossTarget.entries.firstOrNull { it.zone == camp.zone }
                    camp.zone.entryBlocker(bot) == null && !bot.findsDangerous(camp.zone) &&
                        (aimSkill == null || bot.recentEscape?.avoids(camp.zone) != true) &&
                        when (boss) {
                            null -> CampRules.suppliesOwned(bot, camp.zone)
                            mole -> moleReady
                            else -> BossReadiness.ready(bot, boss, false, purpose)
                        }
                }
            val rangedTraining = training && purpose == BotGearPurpose.RANGED
            val rates = if (rangedTraining) candidates.associateWith {
                BotCombatGearScore.rangedCamp(bot, loadout, it.names)
            } else emptyMap()
            val knownRates = rates.values.filter { it > 0.0 }
            val fallbackRate = knownRates.minOrNull() ?: 1.0
            val remembered = bot.byRememberedPlaces(campGroups(candidates), quality = { group ->
                group.maxOf { rates[it]?.takeIf { rate -> rate > 0.0 } ?: fallbackRate }
            }) { it.first().zone }
            val cannonFirst = training && purpose == BotGearPurpose.RANGED &&
                (aimSkill == null || aimSkill == SKILL_RANGED) &&
                BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED) &&
                candidates.any { it.zone in CannonBotSupport.camps } &&
                BuyCannonBotScript.trainingHardwareCost(bot)?.let { CannonAmmoSupply.canSupplyTraining(bot, it) } == true
            val groups = if (cannonFirst) remembered.sortedBy { group ->
                group.none { it.zone in CannonBotSupport.camps }
            } else remembered
            val first = groups.firstOrNull()?.first()?.zone
            val (crabGroups, otherGroups) = groups.partition { it.first().zone in RockCrabBotScript.CAMPS }
            val prefersCrabs = training && (bot.personality.isDextrous || bot.personality.isIntelligent)
            val trainingGoal = aimSkill ?: if (magicOnly) SKILL_MAGIC else -1
            if (crabGroups.isNotEmpty() && (first in RockCrabBotScript.CAMPS ||
                    !rangedTraining && !cannonFirst && prefersCrabs && rand(1.0 / 3.0))) {
                return RockCrabBotScript(bot, duration, purpose, loadout.spell?.spell,
                    zones = crabGroups.flatten().map { it.zone }.toMutableList(),
                    magicOnly = magicOnly).also { if (training) it.trainingGoal = trainingGoal }
            }
            val selected = if (first in BossTarget.ZONES) groups.first()
                else otherGroups.filter { it.first().zone !in BossTarget.ZONES }.take(4).flatten()
            if (selected.isEmpty()) return null
            val names = HashMultimap.create<SubZone, String>()
            selected.forEach { names.putAll(it.zone, it.names) }
            return NpcCombatScript(bot, duration, selected.map { it.zone }.toMutableList(),
                names, purpose, loadout.spell?.spell, magicOnly = magicOnly)
                .also { if (training) it.trainingGoal = trainingGoal }
        }
    }

    override fun accept(bot: Bot) {
        if (bot.personality.type == PersonalityTemplateType.SKILLER) {
            if (training) BotActivity.TRAINING_SKILLS.coordinator.accept(bot)
            else skillerProfit.getScript(bot, allowRunecrafting = false)?.let { bot.scriptStack.push(it) }
            return
        }
        if (training && BotCombatActionHandler.wantedCombatSkills(bot).isEmpty()) return
        BotGearProgression.activityErrand(bot)?.let {
            bot.scriptStack.push(it)
            return
        }
        if (training && BotCombatActionHandler.wantsToTrain(bot, SKILL_STRENGTH)) {
            BlastFurnaceBotScript.select(bot, SKILL_STRENGTH, 45.minutes.inWholeMilliseconds)?.let {
                it.trainingGoal = SKILL_STRENGTH
                bot.scriptStack.push(it)
                return
            }
        }
        val duration = sessionDuration(bot)
        SlayerScriptFactory.combatOuting(bot, duration, training)?.let {
            bot.scriptStack.push(it)
            return
        }
        if (rand(0.25)) EquipmentDropJobs.ancientStaffCandidate(bot)?.let {
            bot.scriptStack.push(it)
            return
        }
        EquipmentDropJobs.candidate(bot, personalOnly = training)?.let {
            bot.scriptStack.push(it)
            return
        }
        if (training) trainingMinigameScript(bot)?.let {
            bot.scriptStack.push(it)
            return
        }
        if (!training && rand(0.25)) {
            BossRecruitment.candidate(bot, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        if (training && rand(0.25)) {
            magicTrainingScript(bot, true, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        if ((!training || BotCombatActionHandler.trainingPurposeEligible(bot, BotGearPurpose.MAGIC)) && rand(0.15)) {
            salarinScript(bot, duration)?.let {
                if (training) it.trainingGoal = -1
                bot.scriptStack.push(it)
                return
            }
        }
        if (!training && rand(0.25)) {
            herbGatheringScript(bot, training, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        if (!training && rand(0.95)) {
            ancientMagicScript(bot, false, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        if (!training && FightCaveBotScript.canStart(bot) && rand(0.20)) {
            bot.scriptStack.push(FightCaveBotScript(bot))
            return
        }
        if (!training && BarrowsBotScript.eligible(bot) && rand(0.20)) {
            bot.scriptStack.push(BarrowsBotScript(bot))
            return
        }
        if (!training && DagannothKingsTrip.ready(bot) && rand(0.25)) {
            bot.scriptStack.push(DagannothKingsBotScript(bot))
            return
        }
        if (!training && rand(0.25)) {
            HerbloreSecondaryGathering.candidate(bot, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        if (!training && rand(0.35)) {
            profitDropGatheringScript(bot, duration)?.let {
                bot.scriptStack.push(it)
                return
            }
        }
        val plansRangedVisit = BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED)
        val rangedPlan = if (plansRangedVisit) RangedTrainingPlan.plan(bot, duration) else null
        val rangedLoadout = rangedPlan?.loadout(bot)
        val rangedErrand = rangedPlan?.takeIf { rangedLoadout == null }?.let { RangedTrainingPlan.acquisition(bot, it) }
        val ready = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)
            .filter { !training || BotCombatActionHandler.trainingPurposeEligible(bot, it) }
            .mapNotNull { purpose ->
                if (purpose == BotGearPurpose.RANGED && plansRangedVisit) {
                    return@mapNotNull if (rangedLoadout != null || rangedErrand != null)
                        purpose to (rangedLoadout ?: CombatLoadout(arrayOfNulls(14))) else null
                }
                val ancient = if (purpose == BotGearPurpose.MAGIC && rand(0.95)) ancientMagicLoadout(bot) else null
                val loadout = ancient ?: CombatLoadout.find(bot, purpose)
                    ?: if (purpose == BotGearPurpose.RANGED) BotAimCombat.rangedPreparation(bot, training) else null
                loadout?.let { purpose to it }
            }
        val selected = if (training) {
            val highest = maxOf(bot.attack.staticLevel, bot.strength.staticLevel, bot.ranged.staticLevel, bot.magic.staticLevel)
            val weights = ready.associateWith { (purpose, _) ->
                val level = when (purpose) {
                    BotGearPurpose.RANGED -> bot.ranged.staticLevel
                    BotGearPurpose.MAGIC -> bot.magic.staticLevel
                    else -> minOf(bot.attack.staticLevel, bot.strength.staticLevel)
                }
                1.0 + (highest - level).coerceIn(0, 30) / 20.0
            }
            RandomUtils.weightedRoll(weights)
        } else ready.randomOrNull()
        val (purpose, loadout) = selected ?: return
        if (purpose == BotGearPurpose.RANGED && rangedPlan != null) {
            RangedEquipmentUpkeep.select(bot, rangedPlan.duration)?.let {
                bot.scriptStack.push(it)
                return
            }
            if (rangedErrand != null) bot.scriptStack.push(rangedErrand)
            else createScript(bot, training, purpose, loadout, rangedPlan.duration)?.let { bot.scriptStack.push(it) }
        } else createScript(bot, training, purpose, loadout, duration)?.let { bot.scriptStack.push(it) }
    }
}
