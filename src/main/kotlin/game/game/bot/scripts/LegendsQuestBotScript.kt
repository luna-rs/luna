package game.bot.scripts

import api.bot.bank.BankFood
import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.predef.*
import com.google.gson.JsonObject
import game.content.legendsQuest.Gujuo
import game.content.legendsQuest.KharaziSurvey
import game.content.legendsQuest.LegendsCaves as Caves
import game.content.legendsQuest.LegendsEncounters as Encounter
import game.content.legendsQuest.LegendsGuild as Guild
import game.content.legendsQuest.LegendsQuest as Quest
import game.content.legendsQuest.LegendsWater as Water
import game.content.legendsQuest.ViyeldiCaves as Viyeldi
import game.content.legendsQuest.YommiTree as Yommi
import game.player.item.consume.food.Food
import game.skill.magic.chargeOrb.ChargeOrbType
import game.skill.smithing.Smithing
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.path.PathResultType
import io.luna.game.model.path.Pathfinders
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Legends' Quest through the same interactions and saved stages as a player.
 *
 * @author lare96
 */
class LegendsQuestBotScript(bot: Bot) : BotScript(bot) {
    companion object {
        private val guildOffice = Position(2724, 3368)
        private val guildHall = Position(2724, 3378)
        private val foresterStands = listOf(
            Position(2759, 2944), Position(2792, 2944), Position(2817, 2940),
            Position(2863, 2941), Position(2935, 2945))
        private val survey = listOf(Position(2780, 2921), Position(2831, 2921), Position(2894, 2921))
        private val westJungle = listOf(
            Climb(2892, Position(2795, 2941), Position(2795, 2942), Position(2795, 2940)),
            Climb(2893, Position(2795, 2939), Position(2795, 2940), Position(2795, 2938)),
            Climb(2889, Position(2794, 2937), Position(2794, 2938), Position(2794, 2936)))
        private val eastJungle = listOf(
            Climb(2893, Position(2938, 2942), Position(2938, 2943), Position(2938, 2941)),
            Climb(2889, Position(2939, 2941), Position(2938, 2941), Position(2940, 2941)),
            Climb(2892, Position(2940, 2940), Position(2940, 2941), Position(2940, 2939)),
            Climb(2892, Position(2940, 2938), Position(2940, 2939), Position(2940, 2937)))
        private val caveEntry = Position(2782, 2935)
        private val caveExit = Position(2773, 9342)
        private val outsideFire = Position(2790, 9333)
        private val northFire = Position(2792, 9334)
        private val insideFire = Position(2792, 9328)
        private val pool = Position(2837, 2915)
        private val reeds = Position(2836, 2916)
        private val markedOutside = Position(2779, 9305)
        private val markedInside = Position(2776, 9303)
        private val magicGate = Position(2762, 9313)
        private val returnGate = Position(2762, 9317)
        private val winch = Position(2759, 9329)
        private val ropeUp = Position(2377, 4711)
        private val springBoulder = Position(2373, 4692)
        private val springApproach = Position(2375, 4692)
        private val springBarrier = Position(2421, 4690)
        private val soil = Position(2778, 2916)
        private val totem = Position(2793, 2908)
        private val anvil = Position(2637, 3418)
        private const val JUNGLE_LOGS = 1511
        private val climbingTiles = listOf(
            Climb(2959, Position(2377, 4717), Position(2378, 4717), Position(2376, 4717)),
            Climb(2960, Position(2377, 4728), Position(2377, 4727), Position(2378, 4728)),
            Climb(2961, Position(2382, 4729), Position(2382, 4730), Position(2382, 4728)),
            Climb(2962, Position(2387, 4728), Position(2387, 4727), Position(2388, 4728)),
            Climb(2963, Position(2390, 4724), Position(2390, 4725), Position(2390, 4723)),
            Climb(2964, Position(2390, 4718), Position(2390, 4719), Position(2390, 4717)))
        private var Bot.legendsRetryAt by Attr.long().persist("legends_quest_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && bot.state == EntityState.ACTIVE && ActionSafety.NON_COMBAT.allows(bot) &&
                !bot.overlays.hasWindow() && System.currentTimeMillis() >= bot.legendsRetryAt &&
                (stage > 0 || (bot.position.isWithinDistance(guildOffice, 48) && Guild.missingQuests(bot).isEmpty() &&
                    Quest.skillRequirements.all { (skill, level) -> bot.skill(skill).staticLevel >= level } &&
                    Quest.owns(bot, Yommi.RUNE_AXE) && Quest.owns(bot, KharaziSurvey.PAPYRUS) &&
                    Quest.owns(bot, KharaziSurvey.CHARCOAL)))
        }
    }

    /**
     * Restores the script using the native quest stage, inventory and cave flags.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        override fun load(data: JsonObject) {}
        override fun save(data: JsonObject) {}
    }

    /**
     * A verified pair of approach and arrival tiles at a Viyeldi ledge.
     *
     * @author lare96
     */
    private data class Climb(val id: Int, val at: Position, val from: Position, val to: Position)

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override val ignoredLoot = setOf(Viyeldi.BLUE_HAT, Water.BOOK, JUNGLE_LOGS) + Caves.gems.values
    var failure: String? = null
        private set
    private var objective = "accept Radimus's assignment"

    override fun snapshot() = Data()

    override suspend fun run(): Boolean {
        val completed = withTimeoutOrNull(45 * 60_000L) {
            var attempts = 0
            var lastStage = -1
            while (live() && stage() < Quest.COMPLETE && attempts < 4) {
                val before = stage()
                if (before != lastStage) bot.log("Legends' Quest: stage $before.")
                lastStage = before
                if (step(before)) attempts = 0 else attempts++
                if (stage() == before) delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!completed && bot.state == EntityState.ACTIVE) {
            failure = "Could not $objective at ${bot.position}, stage ${stage()}."
            bot.log("Legends' Quest: $failure")
            bot.legendsRetryAt = System.currentTimeMillis() + 15 * 60_000
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean {
        objective = when (stage) {
            0 -> "accept the assignment"
            1 -> "map the Kharazi Jungle"
            2 -> "show the map to the Jungle Forester"
            3, 4, 7, 14, 40, 45 -> "speak to Gujuo"
            5, 6 -> "investigate Ungadulu's cave"
            8 -> "get sacred water in a blessed gold bowl"
            10, 11 -> "free Ungadulu and defeat Nezikchened"
            12, 13 -> "germinate the Yommi seeds and check the pool"
            15 -> "enter the Viyeldi caves"
            16, 17 -> "assemble and place the heart crystal"
            18, 19, 20, 22 -> "reach the source and defeat Nezikchened"
            25, 30, 32, 35 -> "grow and place a Yommi totem"
            else -> "return the gift and claim Radimus's training"
        }
        return when (stage) {
            Quest.NOT_STARTED -> radimus(guildOffice, listOf(Guild.ASK_ASSIGNMENT, Guild.ACCEPT_ASSIGNMENT)) { stage() > 0 }
            Quest.STARTED -> survey()
            Quest.MAPPED_JUNGLE -> tradeMap()
            Quest.RECEIVED_BULLROARER, Quest.SWUNG_BULLROARER ->
                talkGujuo(listOf(Gujuo.RESCUE)) { stage() == Quest.AGREED_TO_RESCUE }
            Quest.AGREED_TO_RESCUE, Quest.FOUND_CAVES -> investigate()
            Quest.SPOKE_TO_UNGADULU -> talkGujuo(listOf(Gujuo.SACRED_WATER)) { stage() == Quest.LEARNED_ABOUT_WATER }
            Quest.LEARNED_ABOUT_WATER -> obtainWater()
            Quest.FILLED_BOWL, Quest.SUMMONED_FIRST_DEMON -> firstEncounter()
            Quest.DEFEATED_FIRST_DEMON -> germinate()
            Quest.GERMINATED_SEEDS -> leaveCaves() && fillSurface { stage() == Quest.FOUND_DRY_POOL }
            Quest.FOUND_DRY_POOL -> talkGujuo(listOf(Gujuo.BRAVERY)) { stage() == Quest.LEARNED_ABOUT_SOURCE }
            Quest.LEARNED_ABOUT_SOURCE -> enterLower()
            Quest.ENTERED_LOWER_CAVE, Quest.ASSEMBLED_CRYSTAL -> crystal()
            Quest.PLACED_CRYSTAL, Quest.PUSHED_BOULDER, Quest.RECEIVED_DAGGER -> secondEncounter()
            Quest.DEFEATED_SECOND_DEMON -> collectSpring()
            Quest.COLLECTED_SACRED_WATER -> growTree()
            Quest.COLLECTED_TOTEM, Quest.SUMMONED_FINAL_DEMON, Quest.DEFEATED_FINAL_DEMON -> finalEncounter()
            Quest.REPLACED_TOTEM -> talkGujuo(emptyList()) { stage() == Quest.RECEIVED_GILDED_TOTEM }
            Quest.RECEIVED_GILDED_TOTEM -> {
                if (!has(Quest.GILDED_TOTEM)) talkGujuo(emptyList()) { has(Quest.GILDED_TOTEM) }
                else if (!has(Quest.COMPLETED_MAP)) recoverMap()
                else leaveCaves() && radimus(guildOffice, emptyList()) { stage() == Quest.RETURNED_TO_RADIMUS }
            }
            in Quest.RETURNED_TO_RADIMUS until Quest.COMPLETE -> {
                val choices = (70 - stage()) / 5
                radimus(guildHall, listOf(Guild.TRAIN) + List(choices) { "Attack" }) { stage() == Quest.COMPLETE }
            }
            else -> false
        }
    }

    private fun live(): Boolean = bot.state == EntityState.ACTIVE && bot.isAlive

    private fun stage() = Quest.stage(bot)

    private fun has(id: Int) = id in bot.inventory

    private fun count(id: Int) = bot.inventory.computeAmountForId(id)

    private fun hasBowl() = listOf(Water.BOWL, Water.BLESSED, Water.PURE).any(::has)

    private suspend fun survey(): Boolean {
        if (!has(Quest.NOTES)) return recoverMap()
        if (!hasBowl() && !forge()) return false
        val remaining = survey.indices.count { !KharaziSurvey.sectionMapped(bot, it) }
        if (!ensure(mapOf(Yommi.RUNE_AXE to 1, KharaziSurvey.PAPYRUS to remaining, KharaziSurvey.CHARCOAL to 1)) ||
            !machete()) return false
        return mapSections()
    }

    private suspend fun mapSections(): Boolean {
        val index = survey.indices.firstOrNull { !KharaziSurvey.sectionMapped(bot, it) } ?: return false
        if (!ensure(mapOf(KharaziSurvey.PAPYRUS to 1, KharaziSurvey.CHARCOAL to 1))) return false
        return surface(survey[index]) && handler.inventory.clickItem(2, Quest.NOTES) &&
            await(5_000) { has(Quest.COMPLETED_MAP) || KharaziSurvey.sectionMapped(bot, index) }
    }

    private suspend fun recoverMap(): Boolean {
        if (has(Quest.NOTES)) return mapSections()
        if (Quest.owns(bot, Quest.COMPLETED_MAP)) return ensure(mapOf(Quest.COMPLETED_MAP to 1))
        if (Quest.owns(bot, Quest.NOTES)) return ensure(mapOf(Quest.NOTES to 1))
        return ensure(mapOf(995 to 30)) && leaveCaves() &&
            radimus(guildOffice, listOf(Guild.LOST_NOTES, Guild.BUY_COPY)) { has(Quest.NOTES) }
    }

    private suspend fun machete(): Boolean {
        if (game.skill.woodcutting.jungle.KharaziJungle.hasMachete(bot)) return true
        if (Quest.owns(bot, 975)) return ensure(mapOf(975 to 1))
        if (!surface(Position(2724, 3369))) return false
        val tile = Position(2724, 3370)
        obj(2885, tile)?.let { cupboard ->
            if (!handler.interactions.interactLocally(1, cupboard, allowed = ::live) ||
                !await { obj(2886, tile) != null }) return false
        }
        return click(2886, tile, 2) { has(975) }
    }

    private suspend fun forge(): Boolean {
        if (hasBowl()) return true
        val stored = listOf(Water.BOWL, Water.BLESSED, Water.PURE).firstOrNull { it in bot.bank }
        if (stored != null) return ensure(mapOf(stored to 1))
        if (!leaveCaves() || !ensure(mapOf(Water.GOLD_BAR to 2, Smithing.HAMMER to 1)) ||
            !surface(Position(2636, 3418))) return false
        val objectAt = obj(2783, anvil) ?: return false
        return choose(Water.FORGE, { handler.inventory.useItem(Water.GOLD_BAR).onObject(objectAt, ::live) }) {
            has(Water.BOWL) || count(Water.GOLD_BAR) < 2
        } && has(Water.BOWL)
    }

    private suspend fun tradeMap(): Boolean {
        if (!has(Quest.COMPLETED_MAP)) return recoverMap()
        val stand = if (bot.x >= 2880) foresterStands.last() else
            foresterStands.minBy { bot.position.computeLongestDistance(it) }
        if (!surface(stand, radius = 4) || !handler.inventory.dropAll(JUNGLE_LOGS)) return false
        val target = KharaziSurvey.foresters.flatMap { id -> npcs(id, stand) }
            .minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
        return respond(target, listOf(KharaziSurvey.COPY_MAP), { has(Quest.BULLROARER) }) {
            handler.inventory.useItem(Quest.COMPLETED_MAP).onNpc(target, ::live)
        }
    }

    private suspend fun summonGujuo(): Npc? {
        if (!leaveCaves()) return null
        if (!has(Quest.BULLROARER)) {
            if (Quest.owns(bot, Quest.BULLROARER)) {
                if (!ensure(mapOf(Quest.BULLROARER to 1))) return null
            } else if (!tradeMap()) return null
        }
        if (!KharaziSurvey.inJungle(bot) && !surface(survey.minBy { bot.position.computeLongestDistance(it) })) return null
        if (stage() in Quest.REPLACED_TOTEM..Quest.RECEIVED_GILDED_TOTEM && !surface(survey[0])) return null
        val current = Gujuo.visitor(bot)
        if (current != null) return current
        if (!handler.inventory.clickItem(1, Quest.BULLROARER)) return null
        return if (await(6_000) { Gujuo.visitor(bot) != null }) Gujuo.visitor(bot) else null
    }

    private suspend fun talkGujuo(options: List<String>, done: () -> Boolean): Boolean {
        if (!await(18_000) { ActionSafety.NON_COMBAT.allows(bot) }) return false
        val target = summonGujuo() ?: return false
        return respond(target, options, done) { handler.interactions.interactLocally(1, target, allowed = ::live) }
    }

    private suspend fun investigate(): Boolean {
        if (!enterCaves()) return false
        val target = obj(Caves.FLAME_STRAIGHT, outsideFire) ?: return false
        val shaman = npc(Encounter.UNGADULU, insideFire) ?: return false
        return BotNpcDialogues.respond(bot, shaman, emptyList(), timeout = 30.seconds, allowed = ::live,
            completed = { stage() == Quest.SPOKE_TO_UNGADULU }, advanceSpeech = true, textPages = emptySet(),
            additionalSpeakers = setOf(Encounter.POSSESSED_UNGADULU)) {
            handler.interactions.interactLocally(2, target, allowed = ::live)
        }
    }

    private suspend fun obtainWater(): Boolean {
        if (!leaveCaves() || (!hasBowl() && !forge())) return false
        if (has(Water.PURE) && (!handler.inventory.clickItem(4, Water.PURE) || !await { has(Water.BLESSED) }))
            return false
        if (has(Water.BOWL)) {
            val target = summonGujuo() ?: return false
            if (!respond(target, listOf(Gujuo.BLESS), { has(Water.BLESSED) }) {
                    handler.inventory.useItem(Water.BOWL).onNpc(target, ::live)
                }) return false
        }
        return fillSurface { stage() == Quest.FILLED_BOWL }
    }

    private suspend fun fillSurface(done: () -> Boolean): Boolean {
        if (!surface(Position(2836, 2915)) || !handler.inventory.dropAll(JUNGLE_LOGS)) return false
        if (!has(Water.REED) && !use(975, Water.REEDS, reeds) { has(Water.REED) }) return false
        return use(Water.REED, Water.POOL, pool, done)
    }

    private suspend fun firstEncounter(): Boolean {
        if (fight()) return stage() == Quest.DEFEATED_FIRST_DEMON
        if (!has(Water.BOOK)) {
            val supplies = Caves.runes.groupingBy { it }.eachCount() + Caves.gems.values.associateWith { 1 }
            if (!inUpper() && !ensure(supplies + mapOf(1269 to 1))) return false
            if (!enterCaves() || !obtainBook()) return false
        }
        if (!enterCaves() || !returnToShaman()) return false
        if (!Encounter.inFlames(bot) &&
            !use(Water.PURE, Caves.FLAME_STRAIGHT, outsideFire) { Encounter.inFlames(bot) }) return false
        val shaman = npc(Encounter.UNGADULU, insideFire) ?: return false
        return handler.inventory.useItem(Water.BOOK).onNpc(shaman, ::live) &&
            await { Encounter.fight(bot) != null } && fight() && stage() == Quest.DEFEATED_FIRST_DEMON
    }

    private suspend fun fetchSeeds(): Boolean {
        if (has(Yommi.SEEDS)) return true
        if (Quest.owns(bot, Yommi.SEEDS)) return ensure(mapOf(Yommi.SEEDS to 1))
        if (!enterCaves() || !returnToShaman()) return false
        if (!Encounter.inFlames(bot) && !click(Caves.FLAME_STRAIGHT, outsideFire) { Encounter.inFlames(bot) }) return false
        val shaman = npc(Encounter.UNGADULU, insideFire) ?: return false
        return respond(shaman, listOf(Encounter.SEEDS), { has(Yommi.SEEDS) }) {
            handler.interactions.interactLocally(1, shaman, allowed = ::live)
        }
    }

    private suspend fun germinate(): Boolean {
        if (!fetchSeeds()) return false
        if (!has(Water.PURE) && (!leaveCaves() || !fillSurface { has(Water.PURE) })) return false
        return combine(Yommi.SEEDS, Water.PURE) { stage() == Quest.GERMINATED_SEEDS }
    }

    private suspend fun enterLower(): Boolean {
        if (inLower()) return true
        if (!Viyeldi.brave(bot)) {
            if (!has(Viyeldi.BRAVERY_POTION)) {
                if (!ensure(mapOf(Viyeldi.SNAKE_WEED to 1, Viyeldi.ARDRIGAL to 1, Water.WATER_VIAL to 1)) ||
                    !combine(Viyeldi.SNAKE_WEED, Water.WATER_VIAL) { has(Viyeldi.SNAKEWEED_MIXTURE) } ||
                    !combine(Viyeldi.ARDRIGAL, Viyeldi.SNAKEWEED_MIXTURE) { has(Viyeldi.BRAVERY_POTION) }) return false
            }
            if (!choose(Viyeldi.DRINK, { handler.inventory.clickItem(1, Viyeldi.BRAVERY_POTION) }) {
                    Viyeldi.brave(bot)
                }) return false
        }
        if (!inUpper() && !ensure(mapOf(567 to 1, 555 to 30, 564 to 3, Viyeldi.ROPE to 1, 1269 to 1), food = 8)) return false
        if (!enterCaves() || !reachWinch()) return false
        var target = obj(Viyeldi.WINCH_ROPE, winch)
        if (!Viyeldi.hasRope(bot)) {
            val beam = target ?: obj(Viyeldi.WINCH, winch) ?: return false
            if (!handler.inventory.useItem(Viyeldi.ROPE).onObject(beam, ::live) || !await { Viyeldi.hasRope(bot) }) return false
        }
        if (target == null) {
            if (obj(Viyeldi.WINCH_ROPE, winch) == null &&
                !click(Viyeldi.WINCH, winch) { obj(Viyeldi.WINCH_ROPE, winch) != null }) return false
            target = obj(Viyeldi.WINCH_ROPE, winch) ?: return false
        }
        return choose(Viyeldi.DESCEND, { handler.interactions.interactLocally(1, target, allowed = ::live) }) { inLower() }
    }

    private suspend fun crystal(): Boolean {
        if (!enterLower() || !reachLowerFloor()) return false
        if (!has(Viyeldi.HEART) && !has(Viyeldi.GLOWING_HEART)) {
            for ((id, piece) in Viyeldi.pieces) {
                if (Viyeldi.piecePlaced(bot, piece)) continue
                if (!has(piece)) {
                    val at = when (id) {
                        936 -> Position(2395, 4721)
                        937 -> Position(2405, 4712)
                        else -> Position(2417, 4699)
                    }
                    if (!walk(at)) return false
                    val enemy = npcs(id, at).filter { canWalk(it.position) }
                        .minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
                    if (!attack(enemy) { has(piece) }) return false
                }
                if (!use(piece, Viyeldi.FURNACE, Position(2426, 4726)) {
                        has(Viyeldi.HEART) || Viyeldi.piecePlaced(bot, piece)
                    }) return false
            }
        }
        if (!has(Viyeldi.GLOWING_HEART) &&
            !use(Viyeldi.HEART, Viyeldi.MOSSY_ROCK, Position(2410, 4715)) { has(Viyeldi.GLOWING_HEART) }) return false
        return use(Viyeldi.GLOWING_HEART, Viyeldi.RECESS, Position(2422, 4691)) { Viyeldi.crystalPlaced(bot) }
    }

    private suspend fun secondEncounter(): Boolean {
        if (fight()) return stage() == Quest.DEFEATED_SECOND_DEMON
        if (has(Encounter.DARK_DAGGER)) {
            if (!enterLower()) return false
            if (!leaveSpring()) return false
            if (!canWalk(Position(2377, 4712)) && !climbLedges(false)) return false
            if (!walk(Position(2377, 4712))) return false
            val spirit = Encounter.guest(bot, Encounter.VIYELDI) ?: run {
                val hat = bot.world.locator.findItemsOnTile(Encounter.hatTile) {
                    it.id == Viyeldi.BLUE_HAT && it.isVisibleTo(bot)
                }.firstOrNull() ?: return false
                if (!handler.interactions.interactLocally(1, hat, allowed = ::live) ||
                    !await { Encounter.guest(bot, Encounter.VIYELDI) != null }) return false
                Encounter.guest(bot, Encounter.VIYELDI) ?: return false
            }
            return handler.inventory.useItem(Encounter.DARK_DAGGER).onNpc(spirit, ::live) &&
                await { has(Encounter.GLOWING_DAGGER) }
        }
        if (!enterLower() || !reachSpring()) return false
        val boulder = npc(Viyeldi.BOULDER, springBoulder) ?: return false
        val retry = stage() == Quest.RECEIVED_DAGGER && !has(Encounter.DARK_DAGGER) && !has(Encounter.GLOWING_DAGGER)
        if (!has(Encounter.DARK_DAGGER) && !has(Encounter.GLOWING_DAGGER) && !has(Encounter.HOLY_FORCE)) {
            if (!choose(Encounter.TAKE_DAGGER, { handler.interactions.interactLocally(1, boulder, allowed = ::live) }) {
                    has(Encounter.DARK_DAGGER) || Encounter.fight(bot) != null
                }) return false
            if (retry && Encounter.fight(bot) != null) return fight()
            return has(Encounter.DARK_DAGGER)
        }
        val spirit = Encounter.guest(bot, Encounter.ECHNED) ?: run {
            if (!handler.interactions.interactLocally(1, boulder, allowed = ::live) ||
                !await { Encounter.guest(bot, Encounter.ECHNED) != null }) return false
            Encounter.guest(bot, Encounter.ECHNED) ?: return false
        }
        val item = if (has(Encounter.HOLY_FORCE)) Encounter.HOLY_FORCE else Encounter.GLOWING_DAGGER
        if (!handler.inventory.useItem(item).onNpc(spirit, ::live) || !await { Encounter.fight(bot) != null }) return false
        return fight() && stage() == Quest.DEFEATED_SECOND_DEMON
    }

    private suspend fun collectSpring(): Boolean {
        if (!enterLower() || !reachSpring()) return false
        val boulder = npc(Viyeldi.BOULDER, springBoulder) ?: return false
        if (!handler.interactions.interactLocally(1, boulder, allowed = ::live) ||
            !await { obj(Water.SPRING, boulder.position) != null }) return false
        return use(Water.BLESSED, Water.SPRING, boulder.position) { stage() == Quest.COLLECTED_SACRED_WATER }
    }

    private suspend fun growTree(): Boolean {
        if (!leaveCaves() || !surface(soil, radius = 2)) return false
        val tree = Yommi.active(bot)
        if (tree == null) {
            if (!has(Yommi.GERMINATED)) {
                if (!has(Yommi.SEEDS)) return fetchSeeds()
                if (!has(Water.PURE) && !fillSurface { has(Water.PURE) }) return false
                return combine(Yommi.SEEDS, Water.PURE) { has(Yommi.GERMINATED) }
            }
            if (!has(Water.PURE) && (!fillSurface { has(Water.PURE) } || !surface(soil, radius = 2))) return false
            return use(Yommi.GERMINATED, Yommi.SOIL, soil) { Yommi.active(bot) != null }
        }
        return when (tree.id) {
            Yommi.BABY -> await { Yommi.active(bot)?.id == Yommi.SAPLING }
            Yommi.SAPLING -> use(Water.PURE, tree.id, tree.position) { Yommi.active(bot)?.id == Yommi.ADULT }
            Yommi.ADULT, Yommi.FELLED, Yommi.TRIMMED ->
                use(Yommi.RUNE_AXE, tree.id, tree.position) { Yommi.active(bot)?.id != tree.id }
            Yommi.CARVED -> click(tree.id, tree.position) { has(Yommi.TOTEM) }
            else -> false
        }
    }

    private suspend fun finalEncounter(): Boolean {
        if (Encounter.fight(bot) != null) return fight()
        if (!has(Yommi.TOTEM)) return growTree()
        if (stage() == Quest.COLLECTED_TOTEM && !ensure(emptyMap(), food = 8)) return false
        if (!surface(Position(2792, 2908))) return false
        return use(Yommi.TOTEM, Yommi.CORRUPTED_TOTEM, totem) {
            Encounter.fight(bot) != null || stage() == Quest.REPLACED_TOTEM
        }
    }

    private suspend fun fight(): Boolean {
        val enemy = Encounter.fight(bot) ?: return false
        return attack(enemy) { !enemy.isAlive || Encounter.fight(bot) !== enemy }
    }

    private suspend fun attack(enemy: Npc, done: () -> Boolean): Boolean = withTimeoutOrNull(180_000) {
        repeat(4) {
            if (done()) return@withTimeoutOrNull true
            if (!enemy.isAlive) return@withTimeoutOrNull await(4_000, done)
            if (!handler.interactions.interactLocally(3, enemy, allowed = ::live)) {
                delay(300)
                return@repeat
            }
            if (!await(60_000) { done() || !enemy.isAlive || bot.combat.target !== enemy })
                return@withTimeoutOrNull false
        }
        done()
    } == true

    private suspend fun obtainBook(): Boolean {
        if (!reachMarkedOutside()) return false
        val wall = obj(Caves.MARKED_WALL, markedOutside) ?: return false
        while (Caves.runeCount(bot) < Caves.runes.size) {
            val index = Caves.runeCount(bot)
            if (!handler.inventory.useItem(Caves.runes[index]).onObject(wall, ::live) ||
                !await { Caves.runeCount(bot) > index }) return false
        }
        if (!reachGemRoom()) return false
        for ((index, entry) in Caves.gems.entries.withIndex()) {
            if (!Caves.gemPlaced(bot, index) &&
                !use(entry.value, Caves.GEM_ROCK, entry.key) { Caves.gemPlaced(bot, index) }) return false
        }
        if (!walk(Caves.bookTile)) return false
        val drop = bot.world.locator.findItemsOnTile(Caves.bookTile) {
            it.id == Water.BOOK && it.isVisibleTo(bot)
        }.firstOrNull()
        val found = drop ?: run {
            val rock = Caves.gems.keys.first()
            if (!click(Caves.GEM_ROCK, rock, 2) { bot.world.locator.findNearestItem(bot, Water.BOOK) != null }) return false
            bot.world.locator.findNearestItem(bot, Water.BOOK) ?: return false
        }
        return bot.output.sendGroundItemInteraction(1, found) && await { has(Water.BOOK) }
    }

    private suspend fun reachMarkedOutside(): Boolean {
        if (canWalk(Position(2780, 9306))) return true
        if (canWalk(Position(2774, 9301)))
            return click(Caves.MARKED_WALL, markedInside) { canWalk(Position(2780, 9306)) }
        if (!passUpperTrials(outbound = true)) return false
        return click(Caves.WALL, Position(2789, 9295), 2) { canWalk(Position(2780, 9306)) }
    }

    private suspend fun reachGemRoom(): Boolean = canWalk(Caves.bookTile) ||
        click(Caves.MARKED_WALL, markedOutside) { canWalk(Caves.bookTile) }

    private suspend fun passUpperTrials(outbound: Boolean): Boolean {
        val north = Position(2810, 9333)
        if (outbound && !canWalk(north) && !canWalk(Position(2809, 9313)) &&
            listOf(9331, 9325, 9321, 9317).none { canWalk(Position(2809, it)) }) {
            if (!choose("Yes please!", {
                    val bookcase = obj(2911, Position(2795, 9339)) ?: return@choose false
                    handler.interactions.interactLocally(2, bookcase, allowed = ::live)
                }) { canWalk(north) }) return false
        }
        val barriers = listOf(
            Pair(2912, Position(2810, 9332)), Pair(2919, Position(2809, 9327)),
            Pair(2920, Position(2809, 9323)), Pair(2921, Position(2809, 9319)),
            Pair(2922, Position(2810, 9314)))
        val destinations = listOf(Position(2809, 9331), Position(2809, 9326), Position(2809, 9322),
            Position(2809, 9318), Position(2809, 9313))
        val starts = listOf(north, Position(2809, 9329), Position(2809, 9325), Position(2809, 9321), Position(2810, 9315))
        val order = if (outbound) barriers.indices else barriers.indices.reversed()
        for (i in order) {
            val goal = if (outbound) destinations[i] else starts[i]
            if (canWalk(goal)) continue
            val from = if (outbound) starts[i] else destinations[i]
            if (!canWalk(from)) continue
            val (id, target) = barriers[i]
            if (!walk(from) || !click(id, target) { canWalk(goal) }) return false
        }
        return canWalk(if (outbound) Position(2809, 9313) else north)
    }

    private suspend fun reachWinch(): Boolean {
        if (canWalk(Position(2760, 9328))) return true
        if (!canWalk(Caves.bookTile) && (!reachMarkedOutside() || !reachGemRoom())) return false
        if (!walk(Position(2762, 9312))) return false
        val gate = obj(Caves.ORB_GATE, magicGate) ?: return false
        return bot.output.useSpellOnObject(ChargeOrbType.WATER.spellId, gate) && await {
            canWalk(Position(2760, 9328))
        }
    }

    private suspend fun reachLowerFloor(): Boolean {
        if (canWalk(Position(2410, 4714))) return true
        return climbLedges(true)
    }

    private suspend fun climbLedges(forward: Boolean): Boolean {
        val steps = if (forward) climbingTiles else climbingTiles.asReversed()
        for (climb in steps) {
            val from = if (forward) climb.from else climb.to
            val to = if (forward) climb.to else climb.from
            if (canWalk(to) || !canWalk(from)) continue
            if (!walk(from)) return false
            val target = obj(climb.id, climb.at) ?: return false
            if (!choose(if (climb.id >= 2962) Viyeldi.CLIMB_ROCKS else Viyeldi.LEDGE, {
                    handler.interactions.interactLocally(1, target, allowed = ::live)
                }) { canWalk(to) }) return false
        }
        return canWalk(if (forward) Position(2410, 4714) else Position(2377, 4712))
    }

    private suspend fun reachSpring(): Boolean {
        if (!canWalk(springApproach) && (!reachLowerFloor() ||
                !click(Viyeldi.BARRIER, springBarrier) { canWalk(springApproach) })) return false
        return walk(springApproach)
    }

    private suspend fun leaveSpring(): Boolean = !canWalk(springApproach) ||
        (walk(springBarrier) && click(Viyeldi.BARRIER, springBarrier) { canWalk(Position(2410, 4714)) })

    private suspend fun returnToShaman(): Boolean {
        if (inLower()) {
            if (!leaveSpring()) return false
            if (!canWalk(Position(2377, 4712)) && !climbLedges(false)) return false
            if (!click(Viyeldi.ROPE_UP, ropeUp) { inUpper() }) return false
        }
        if (canWalk(Position(2773, 9341)) || Encounter.inFlames(bot)) return true
        if (canWalk(Position(2760, 9328)) &&
            !click(Caves.ORB_GATE, returnGate) { canWalk(Caves.bookTile) }) return false
        if (canWalk(Caves.bookTile) &&
            !click(Caves.MARKED_WALL, markedInside) { canWalk(Position(2780, 9306)) }) return false
        if (canWalk(Position(2780, 9306)) &&
            !click(Caves.WALL, Position(2790, 9296), 2) { canWalk(Position(2809, 9313)) }) return false
        if (!passUpperTrials(outbound = false)) return false
        val crevice = obj(2918, Position(2799, 9341)) ?: return false
        return choose("Yes please!", { handler.interactions.interactLocally(2, crevice, allowed = ::live) }) {
            canWalk(Position(2773, 9341))
        }
    }

    private suspend fun enterCaves(): Boolean {
        if (inUpper()) return true
        if (inLower()) return returnToShaman()
        if (!surface(Position(2782, 2934))) return false
        val rocks = obj(2902, caveEntry) ?: return false
        return choose("Yes, I'll crawl through, I'm very athletic.", {
            handler.interactions.interactLocally(1, rocks, allowed = ::live)
        }) { inUpper() }
    }

    private suspend fun leaveCaves(): Boolean {
        if (!inUpper() && !inLower()) return true
        if (!returnToShaman()) return false
        if (Encounter.inFlames(bot) && !click(Caves.FLAME_DIAGONAL, northFire) { !Encounter.inFlames(bot) }) return false
        return click(2903, caveExit) { !inUpper() && !inLower() }
    }

    private fun inUpper() = bot.position in Caves.upperCave

    private fun inLower() = bot.position in Viyeldi.lowerCave

    private suspend fun surface(at: Position, radius: Int = 0): Boolean {
        val nearbyGuild = bot.x in 2719..2736 && bot.y in 3345..3388 && bot.z == 0
        val guildDestination = at.x in 2719..2736 && at.y in 3350..3388 && at.z == 0
        val officeDestination = at.x in 2723..2725 && at.y in 3366..3370 && at.z == 0
        val office = Position(2726, 3368)
        if (nearbyGuild && !officeDestination && canWalk(office) && !canWalk(Position(2728, 3368))) {
            if (!walk(office) || !click(1533, office) { canWalk(Position(2728, 3368)) }) return false
        }
        if (nearbyGuild && guildDestination && bot.y < 3350 &&
            !click(2391, Position(2728, 3349)) { bot.y >= 3350 }) return false
        if (nearbyGuild && officeDestination && !canWalk(at)) {
            if (!walk(Position(2727, 3368)) || !click(1533, office) { canWalk(at) }) return false
        }
        if (nearbyGuild && guildDestination && at.y >= 3374 && bot.y < 3374 &&
            (!walk(Position(2728, 3372)) || !click(2896, Position(2728, 3373)) { bot.y >= 3374 })) return false
        if (nearbyGuild && (!guildDestination || at.y < 3374) && bot.y >= 3374 &&
            (!walk(Position(2728, 3374)) || !click(2896, Position(2728, 3373)) { bot.y < 3374 })) return false
        if (nearbyGuild && !guildDestination && bot.y >= 3350 &&
            (!walk(Position(2728, 3350)) || !click(2391, Position(2728, 3349)) { bot.y < 3350 })) return false
        if (nearbyGuild && !guildDestination && bot.y == 3349 && !walk(Position(2728, 3347))) return false
        if (bot.position.isWithinDistance(at, radius)) return true
        if (radius == 0 && walk(at)) return true
        if (nearbyGuild && guildDestination && walk(at)) return true
        if (radius == 0 && bot.z == at.z && bot.position.computeLongestDistance(at) <= 128 &&
            navigate(at)) return true
        if (crossJungle(at) && (bot.position.isWithinDistance(at, radius) ||
                (bot.position.computeLongestDistance(at) <= 128 && navigate(at)))) return true
        if (handler.webWalkTo(at, radius = radius, attempts = 2, fallback = false)) return true
        return crossJungle(at) && (bot.position.isWithinDistance(at, radius) ||
            (bot.position.computeLongestDistance(at) <= 128 && navigate(at)) ||
            handler.webWalkTo(at, radius = radius, attempts = 2, fallback = false))
    }

    private suspend fun crossJungle(destination: Position): Boolean {
        if (bot.z != 0 || destination.z != 0 || bot.x !in 2757..2974 || bot.y !in 2882..2975)
            return false
        val entering = destination.x in 2757..2974 && destination.y in 2882..2935
        if (!entering && bot.y > 2942) return false
        if (entering && KharaziSurvey.inJungle(bot)) return false
        val routes = listOf(westJungle, eastJungle).map { route ->
            if (entering) route else route.asReversed().map { it.copy(from = it.to, to = it.from) }
        }
        val route = routes.minBy { bot.position.computeLongestDistance(it.first().from) }
        val first = route.indexOfLast { canWalk(it.from) }
        if (first == -1) return false
        for ((id, at, from, to) in route.drop(first)) {
            if (!walk(from)) return false
            if (obj(id, at) == null && walk(to)) continue
            if (!await(8_000) { obj(id, at) != null } ||
                !click(id, at) { bot.position == to }) return false
        }
        return true
    }

    private suspend fun ensure(items: Map<Int, Int>, food: Int = 0): Boolean {
        val missing = items.mapValues { (id, amount) -> (amount - count(id)).coerceAtLeast(0) }
            .filterValues { it > 0 }
        val missingFood = food - bot.inventory.count { it != null && (Food.ID_TO_FOOD[it.id]?.heal ?: 0) >= 5 }
        val needsFood = missingFood > 0 && bot.bank.any { it != null && (Food.ID_TO_FOOD[it.id]?.heal ?: 0) >= 5 }
        if (missing.isEmpty() && !needsFood) return true
        if (missing.any { (id, amount) -> bot.bank.computeAmountForId(id) < amount } || !leaveCaves()) return false
        val jungleExit = eastJungle.first().from
        val amongEasternTrees = bot.x in 2890..2940 && bot.y in 2936..2942 &&
            !canWalk(jungleExit) && canWalk(survey.last())
        if ((KharaziSurvey.inJungle(bot) || amongEasternTrees) &&
            (!surface(survey.last()) || !walk(eastJungle.last().to) || !crossJungle(jungleExit))) return false
        val bank = handler.webWalkToNearestBank(attempts = 2, fallback = false) ?: return false
        if (!handler.banking.open(bank, allowed = ::live)) return false
        return try {
            val excess = listOf(1480, Water.SKETCH, Smithing.HAMMER, Water.GOLD_BAR)
            val deposit = if (stage() >= Quest.LEARNED_ABOUT_SOURCE) excess + Caves.gems.values else excess
            for (id in deposit) {
                if (id !in items && has(id)) handler.banking.depositAll(id)
            }
            if (!missing.all { (id, amount) -> handler.banking.withdrawUnnoted(Item(id, amount), ::live) }) return false
            val foodToWithdraw = minOf(missingFood, bot.inventory.computeRemainingSize() - 4)
            if (!needsFood || foodToWithdraw <= 0) return true
            handler.banking.clickBankingMode(false)
            BankFood.take(bot, foodToWithdraw, minimumHeal = 5, orAny = false) > 0
        } finally {
            handler.widgets.clickCloseInterface()
        }
    }

    private fun obj(id: Int, at: Position): GameObject? = bot.world.locator.findObjectsOnTile(at) {
        it.id == id && it.state == EntityState.ACTIVE && (it.isGlobal || it.isVisibleTo(bot))
    }.firstOrNull()

    private fun npcs(id: Int, at: Position): Set<Npc> = bot.world.locator.findNpcs(at, 10) {
        it.id == id && it.state == EntityState.ACTIVE && it.isAlive && it.position.z == at.z
    }

    private fun npc(id: Int, at: Position): Npc? = npcs(id, at).minByOrNull { it.position.computeLongestDistance(at) }

    private suspend fun radimus(at: Position, options: List<String>, done: () -> Boolean): Boolean {
        if (!surface(at, radius = 4)) return false
        val target = npcs(Quest.RADIMUS, at).firstOrNull { Guild.isHall(it) == (at == guildHall) } ?: return false
        return respond(target, options, done) { handler.interactions.interactLocally(1, target, allowed = ::live) }
    }

    private suspend fun respond(target: Npc, options: List<String>, done: () -> Boolean,
                                start: suspend () -> Boolean): Boolean {
        if (done()) return true
        if (options.isEmpty()) return start() && await(25_000, done)
        return BotNpcDialogues.respond(bot, target, options, timeout = 45.seconds, allowed = ::live, completed = done,
            advanceSpeech = true, start = start)
    }

    private suspend fun choose(answer: String, start: suspend () -> Boolean, done: () -> Boolean): Boolean {
        if (!start()) return false
        if (!await { done() || bot.overlays.getOverlay(OptionDialogue::class.java)?.options?.contains(answer) == true })
            return false
        return done() || (handler.widgets.clickDialogueOption(answer) && await { done() && !bot.isLocked })
    }

    private suspend fun click(id: Int, at: Position, option: Int = 1, done: () -> Boolean): Boolean {
        val target = obj(id, at) ?: return false
        return handler.interactions.interactLocally(option, target, allowed = ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val target = obj(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(target, ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun combine(item: Int, target: Int, done: () -> Boolean): Boolean =
        handler.inventory.useItem(item).onItem(target) && await(done = done)

    private fun canWalk(at: Position): Boolean = at.z == bot.z && at.computeLongestDistance(bot.position) <= 56 &&
        (at == bot.position || Pathfinders.forPlayer(bot).find(bot.position, at).type == PathResultType.COMPLETE)

    private suspend fun walk(at: Position): Boolean = canWalk(at) && navigate(at)

    private suspend fun navigate(at: Position): Boolean = try {
        bot.position == at || bot.navigator.navigate(at, null, false).await() == NavigationResult.REACHED
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        false
    }

    private suspend fun await(timeout: Long = 13_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) {
            if (!bot.isLocked && bot.health * 3 < bot.totalHealth * 2 &&
                !bot.overlays.hasWindow() && bot.overlays.getOverlay(DialogueInterface::class.java) == null) {
                handler.inventory.eatAnyFood(5)
            }
            delay(120)
        }
        live() && done()
    } == true
}
