package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.action.BotNpcDialogues
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import game.content.undergroundPass.PassBridge
import game.content.undergroundPass.PassDoll
import game.content.undergroundPass.PassObstacles
import game.content.undergroundPass.PassQuestScenes
import game.content.undergroundPass.PassScenery
import game.content.undergroundPass.PassServices
import game.content.undergroundPass.PassTraps
import game.content.undergroundPass.UndergroundPass as Obstacles
import game.content.undergroundPass.UndergroundPassQuest as Quest
import io.luna.game.model.Direction
import io.luna.game.model.Entity
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.OptionDialogue
import io.luna.game.model.mob.dialogue.TextDialogue
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.path.PathResultType
import io.luna.game.model.path.Pathfinders
import io.luna.game.model.path.astar.LongRangePathfinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Completes Underground Pass through native interactions and resumes from saved quest stages.
 *
 * @author lare96
 */
class UndergroundPassBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private const val ATTEMPT_MS = 48 * 60_000L
        private const val RETRY_MS = 35 * 60_000L
        private val king = Position(2578, 3293, 1)
        private val guide = Position(2436, 3315)
        private val entrance = Position(2433, 3313)
        private val firstInterior = Position(2494, 9716)
        private val firstExit = Position(2496, 9713)
        private val shot = Position(2452, 9723)
        private val fire = Position(2451, 9715)
        private val shootRope = Position(2443, 9718)
        private val bridgeKoftik = Position(2449, 9716)
        private val rock = Position(2460, 9699)
        private val swingFrom = Position(2462, 9699)
        private val swingTo = Position(2466, 9699)
        private val gridEdge = Position(2477, 9677)
        private val lever = Position(2466, 9672)
        private val leverStart = Position(2466, 9673)
        private val leverEnd = Position(2464, 9677)
        private val logTrap = Position(2382, 9668)
        private val furnace = Position(2454, 9682)
        private val well = Position(2416, 9674)
        private val wellBottom = Position(2423, 9660)
        private val pipe = Position(2417, 9605)
        private val pipeFrom = Position(2419, 9605)
        private val unicornSide = Position(2412, 9605)
        private val unicornCage = Position(2397, 9605)
        private val boulder = Position(2396, 9595)
        private val smashedCage = Position(2371, 9603)
        private val tunnel = Position(2376, 9611)
        private val paladins = mapOf(988 to Position(2424, 9721), 989 to Position(2422, 9718),
            990 to Position(2426, 9718))
        private val skullDoor = Position(2368, 9717)
        private val bloodWell = Position(2373, 9718)
        private val dwarfStairs = Position(2150, 4545, 1)
        private val dwarfStairsUp = Position(2336, 9793)
        private val farStairs = Position(2112, 4729, 1)
        private val farStairsUp = Position(2304, 9915)
        private val niloof = Position(2315, 9806)
        private val klank = Position(2323, 9804)
        private val cat = Position(2131, 4602, 1)
        private val witchDoor = Position(2158, 4566, 1)
        private val witchInside = Position(2157, 4566, 1)
        private val witchChest = Position(2157, 4564, 1)
        private val kalrag = Position(2356, 9911)
        private val brewBarrel = Position(2327, 9799)
        private val tomb = Position(2356, 9800)
        private val doveCage = Position(2134, 4702, 1)
        private val shadowChest = Position(2136, 4578, 1)
        private val demons = mapOf(998 to Position(2122, 4562, 1), 999 to Position(2134, 4565, 1),
            1000 to Position(2132, 4554, 1))
        private val templeDoor = Position(2143, 4648, 1)
        private val templeOutside = Position(2145, 4648, 1)
        private val altar = Position(2136, 4647, 1)
        private val smashedSide = Position(2371, 9595)
        private val endGuide = Position(2443, 9607)
        private val orbs = mapOf(1482 to Position(2386, 9677), 1483 to Position(2385, 9685), 1484 to Position(2416, 9698))
        private val bows = setOf(839, 841, 843, 845, 847, 849, 851, 853, 855, 857, 859, 861)
        private val firstSlides = listOf(
            PassBotRoute.Crossing(3309, Position(2478, 9721), Position(2479, 9721), Position(2477, 9721)),
            PassBotRoute.Crossing(3309, Position(2467, 9723), Position(2468, 9723), Position(2466, 9723)),
            PassBotRoute.Crossing(3309, Position(2460, 9720), Position(2460, 9721), Position(2460, 9719)))
        private val afterSwing = listOf(
            PassBotRoute.Crossing(3309, Position(2491, 9691), Position(2491, 9692), Position(2491, 9690)),
            PassBotRoute.Crossing(3309, Position(2482, 9679), Position(2483, 9679), Position(2481, 9679)))

        private var Bot.retryAt by Attr.long().persist("underground_pass_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            if (stage >= Quest.COMPLETE || !ActionSafety.NON_COMBAT.allows(bot) || !Quest.prerequisites(bot) ||
                System.currentTimeMillis() < bot.retryAt || bot.overlays.hasWindow() || bot.state != EntityState.ACTIVE) return false
            return stage > 0 || Quest.has(bot, Quest.COMMISSIONED) ||
                (kotlin.math.abs(bot.x - king.x) <= 40 && kotlin.math.abs(bot.y - king.y) <= 40 &&
                    bows.any { bot.inventory.contains(it) || bot.bank.contains(it) || bot.equipment.contains(it) })
        }
    }

    /**
     * Retains the attempt deadline and observations made at the trapdoor grid.
     *
     * @author lare96
     */
    class Data : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS
        var melee = -1
        val rows = IntArray(3) { -1 }
        val rejected = IntArray(3)
        val gridWalk = mutableListOf<Position>()
        var pendingPart = -1
        var pendingRow = -1

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
            melee = data.get("melee")?.asInt ?: -1
            pendingPart = data.get("pendingPart")?.asInt ?: -1
            pendingRow = data.get("pendingRow")?.asInt ?: -1
            for (i in rows.indices) {
                rows[i] = data.getAsJsonArray("rows")?.get(i)?.asInt ?: -1
                rejected[i] = data.getAsJsonArray("rejected")?.get(i)?.asInt ?: 0
            }
            gridWalk.clear()
            data.getAsJsonArray("gridWalk")?.forEach {
                val point = it.asJsonArray
                gridWalk += Position(point[0].asInt, point[1].asInt)
            }
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
            data.addProperty("melee", melee)
            data.addProperty("pendingPart", pendingPart)
            data.addProperty("pendingRow", pendingRow)
            data.add("rows", JsonArray().also { values -> rows.forEach { values.add(it) } })
            data.add("rejected", JsonArray().also { values -> rejected.forEach { values.add(it) } })
            data.add("gridWalk", JsonArray().also { values ->
                gridWalk.forEach { point -> values.add(JsonArray().also { it.add(point.x); it.add(point.y) }) }
            })
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    override val ignoredLoot = setOf(Quest.DOLL, PassDoll.CAT, 1487, 1488, 1489, 1490, 1497, 1498, 1499,
        PassDoll.DOVE, PassDoll.SHADOW, PassDoll.ASHES, PassQuestScenes.ROBE_TOP, PassQuestScenes.ROBE_BOTTOM) +
        PassObstacles.ORBS

    var failure: String? = null
        private set
    private var objective = "speak to King Lathas"

    private val paladinHallPathfinder = object : LongRangePathfinder(bot.world.collisionManager, 0) {
        override fun isTraversable(position: Position, adjacent: Position, direction: Direction) =
            adjacent.x in 2366..2430 && adjacent.y in 9666..9728 && super.isTraversable(position, adjacent, direction)
    }

    private val orbPathfinder = orbPathfinder(avoidRocks = true)
    private val orbFloorPathfinder = orbPathfinder(avoidRocks = false)

    private fun orbPathfinder(avoidRocks: Boolean) = object : LongRangePathfinder(bot.world.collisionManager, 0) {
        override fun isTraversable(position: Position, adjacent: Position, direction: Direction) =
            adjacent.x in 2380..2464 && adjacent.y in 9666..9713 && (!avoidRocks || adjacent !in PassTraps.FLAT_ROCKS) &&
                super.isTraversable(position, adjacent, direction)
    }

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        rememberMelee()
        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            var stalls = 0
            while (live() && stage() < Quest.COMPLETE) {
                val before = stage()
                bot.log("Underground Pass: saved stage $before.")
                if (bot.overlays.hasWindow()) bot.overlays.closeWindows()
                if (step(before)) stalls = 0 else if (++stalls >= 3) return@withTimeoutOrNull false
                if (stage() == before) delay(600)
            }
            stage() == Quest.COMPLETE
        } == true
        if (!finished && bot.state == EntityState.ACTIVE) {
            failure = "Could not $objective at ${bot.position}, stage ${stage()}."
            bot.log("Underground Pass: $failure")
            bot.retryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun step(stage: Int): Boolean = when (stage) {
        0 -> beginQuest()
        Quest.KOFTIK_MET -> {
            objective = "shoot the drawbridge rope"
            enterPass() && shootDrawbridge()
        }
        Quest.BRIDGE_CROSSED -> burnOrbs()
        Quest.WELL_DESCENDED -> crushUnicorn()
        Quest.UNICORN_CRUSHED -> makeOfferings()
        Quest.CAVERN_ENTERED -> {
            objective = "speak to Niloof"
            lowerCavern() && talk(Quest.NILOOF, niloof) { stage() > Quest.CAVERN_ENTERED }
        }
        Quest.NILOOF_MET -> takeDoll()
        Quest.DOLL_FOUND, Quest.IBAN_CONFRONTED -> assembleAndConfront()
        Quest.IBAN_DEFEATED -> report()
        else -> false
    }

    private suspend fun beginQuest(): Boolean {
        if (!Quest.prerequisites(bot)) return false
        if (!Quest.has(bot, Quest.COMMISSIONED)) {
            objective = "get King Lathas's instructions"
            if (!prepare()) return false
            return talk(Quest.LATHAS, king, surface = true) { Quest.has(bot, Quest.COMMISSIONED) }
        }
        objective = "meet Koftik outside the pass"
        return talk(Quest.KOFTIK_OUTSIDE, guide, listOf("I'll take my chances."), surface = true) { stage() > 0 }
    }

    private fun rememberMelee() {
        val weapon = bot.equipment[Equipment.WEAPON]
        if (data.melee < 0 && weapon != null && !bot.combat.weapon.isRanged) data.melee = weapon.id
        if (data.melee < 0) {
            data.melee = bot.inventory.filterNotNull().firstOrNull { it.itemDef.name.endsWith("scimitar", true) }?.id ?: -1
        }
    }

    private suspend fun prepare(): Boolean {
        if (data.melee < 0) return false
        val bow = bows.firstOrNull { has(it) || bot.equipment.contains(it) || bot.bank.contains(it) } ?: return false
        val arrows = PassBridge.ARROWS.keys.firstOrNull { has(it) || bot.equipment.contains(it) || bot.bank.contains(it) }
            ?: return false
        val need = mapOf(bow to 1, arrows to 1, Obstacles.ROPE to 1, PassDoll.TINDERBOX to 1, PassDoll.BUCKET to 1, Obstacles.SPADE to 1, Obstacles.PLANK to 1)
            .filterKeys { !has(it) && !bot.equipment.contains(it) }
        if (need.isEmpty()) return true
        val bank = if (need.all { bot.bank.contains(it.key) }) handler.webWalkToNearestBank(fallback = false) else null
        if (bank != null && handler.banking.open(bank)) {
            try {
                return need.all { handler.banking.withdrawUnnoted(Item(it.key, it.value), ::live) }
            } finally {
                bot.overlays.closeWindows()
            }
        }
        return handler.shop.obtainWantedItems(need).containsAll(need.keys)
    }

    private suspend fun enterPass(): Boolean {
        if (bot.y >= 9548 && bot.z == 0) return true
        val obj = obj(3213, entrance) ?: return false
        return handler.interactions.interact(1, obj, ::live) && await { bot.position == firstInterior && !bot.isLocked }
    }

    private suspend fun shootDrawbridge(): Boolean {
        if (!series(firstSlides, shot)) return false
        val burn = PassBridge.LIT.values
        if (bot.equipment[Equipment.AMMUNITION]?.id !in burn) {
            val lit = burn.firstOrNull(::has) ?: makeFireArrow() ?: return false
            if (!handler.equipment.equip(lit)) return false
        }
        if (bot.equipment[Equipment.WEAPON]?.id !in bows) {
            val bow = bows.firstOrNull(::has) ?: return false
            if (!handler.equipment.equip(bow)) return false
        }
        val rope = obj(PassBridge.GUIDE_ROPE, shootRope) ?: return false
        if (!walk(shot) || !bot.output.sendObjectInteraction(1, rope)) return false
        return await(28_000) { bot.position == Position(2442, 9716) && !bot.isLocked }
    }

    private suspend fun makeFireArrow(): Int? {
        val wrapped = PassBridge.LIT.keys.firstOrNull(::has) ?: run {
            if (!has(Obstacles.DAMP_CLOTH) &&
                !talk(PassBridge.KOFTIK, bridgeKoftik) { has(Obstacles.DAMP_CLOTH) }) return null
            val equipped = bot.equipment[Equipment.AMMUNITION]?.id
            if (PassBridge.ARROWS.keys.none(::has) && (equipped !in PassBridge.ARROWS ||
                    !handler.equipment.unequip(Equipment.AMMUNITION))) return null
            val normal = PassBridge.ARROWS.keys.firstOrNull(::has) ?: return null
            val result = PassBridge.ARROWS.getValue(normal)
            if (!combine(Obstacles.DAMP_CLOTH, normal) { has(result) }) return null
            result
        }
        val result = PassBridge.LIT.getValue(wrapped)
        return result.takeIf { use(wrapped, PassBridge.FIRE, fire) { has(result) } }
    }

    private suspend fun burnOrbs(): Boolean {
        objective = "reach the grid and furnace"
        val furnaceStand = Position(2454, 9681)
        if (!canWalk(furnaceStand)) {
            if (!(bot.x == 2466 && bot.y in 9673..9682 && walk(leverStart))) {
                if (inGridPit()) {
                    if (!recoverGrid()) return false
                } else if (!(bot.x in 2467..2476 && bot.y in 9673..9682) && !walk(gridEdge)) {
                    if (!series(afterSwing, gridEdge)) {
                        if (bot.position == Obstacles.CREVASSE) {
                            val rocks = nearest(PassObstacles.PILE_OF_ROCKS, 14) ?: return false
                            if (!click(rocks) { bot.y > 9705 }) return false
                        }
                        if (!walk(swingFrom) && (!enterPass() || !shootDrawbridge() || !walk(swingFrom))) return false
                        if (!has(Obstacles.ROPE) || !useFrom(Obstacles.ROPE, PassBridge.ROPE_ROCK, rock, swingFrom) {
                                bot.position == swingTo
                            } || !series(afterSwing, gridEdge)) return false
                    }
                }
                val running = bot.isRunning
                bot.setRunning(false)
                try {
                    if (!solveGrid()) return false
                } finally {
                    bot.setRunning(running)
                }
            }
            if (!cross(PassBotRoute.Crossing(PassTraps.PORTCULLIS_LEVER, lever, leverStart, leverEnd))) return false
        }
        objective = "collect and burn four orbs of light"
        val remaining = PassObstacles.ORBS.filterNot { Quest.has(bot, Quest.orbFlag(it)) }
        for (orb in remaining.filterNot(::has)) {
            if (orb == PassObstacles.ORBS.first) {
                if (!disarmLog(orb)) return false
            } else {
                val at = orbs.getValue(orb)
                if (!walkOrbRoom(at) || !collect(orb, at, 0)) return false
            }
        }
        if (remaining.isNotEmpty() && !walkOrbRoom(furnaceStand)) return false
        for (orb in remaining) {
            if (!useFrom(orb, PassQuestScenes.FURNACE, furnace, furnaceStand) {
                    Quest.has(bot, Quest.orbFlag(orb))
                }) return false
        }
        objective = "descend the first well"
        return walkOrbRoom(well.translate(1, -1)) &&
            click(PassObstacles.WELL, well) { stage() == Quest.WELL_DESCENDED && bot.position == wellBottom }
    }

    private suspend fun walkOrbRoom(destination: Position): Boolean {
        repeat(PassBotRoute.orbRocks.size + 1) {
            if (walkBetweenRocks(destination)) return true
            val path = orbFloorPathfinder.find(bot.position, destination)
            if (path.type != PathResultType.COMPLETE) return false
            val rock = path.path.firstNotNullOfOrNull(PassBotRoute.orbRocks::get) ?: return false
            val crossing = when {
                walkBetweenRocks(rock.from) -> rock
                walkBetweenRocks(rock.to) -> rock.reverse()
                else -> return false
            }
            if (!useFrom(Obstacles.PLANK, crossing.id, crossing.at, crossing.from) {
                    bot.position == crossing.to
                }) return false
        }
        return false
    }

    private suspend fun walkBetweenRocks(destination: Position): Boolean {
        if (!live() || destination.z != bot.z) return false
        if (bot.position == destination) return true
        if (orbPathfinder.find(bot.position, destination).type != PathResultType.COMPLETE) return false
        return navigate(destination, orbPathfinder)
    }

    private suspend fun disarmLog(orb: Int): Boolean {
        val trap = obj(PassTraps.LOG_TRAP_ROCK, logTrap) ?: return false
        val response = "Yes, I'll give it a go."
        val automatic = bot.reflex.isDisableDialogueReflex
        bot.reflex.isDisableDialogueReflex = true
        try {
            repeat(6) {
                if (has(orb)) return true
                if (!walkOrbRoom(logTrap.translate(1, 0)) || !bot.output.sendObjectInteraction(1, trap) ||
                    !await { bot.overlays.has(TextDialogue::class.java) } ||
                    !bot.output.sendContinueDialogue()) return false
                if (!await { bot.overlays.getOverlay(OptionDialogue::class.java)?.options?.contains(response) == true } ||
                    !handler.widgets.clickDialogueOption(response)) return false
                if (await(7_000) { has(orb) && !bot.isLocked }) return true
            }
            return false
        } finally {
            bot.reflex.isDisableDialogueReflex = automatic
        }
    }

    private suspend fun solveGrid(): Boolean {
        if (bot.position == leverStart) return true
        if (bot.x in 2467..2476 && bot.y in 9673..9682 && !backtrackGrid()) return false
        repeat(11) {
            if (inGridPit() && !recoverGrid()) return false
            if (bot.health * 2 < bot.totalHealth) handler.inventory.eatAnyFood(5)
            var row = -1
            for (part in data.rows.indices) {
                val candidates = if (part == 0) listOf(2, 1, 3, 0, 4)
                    else listOf(row, row - 1, row + 1).filter { it in 0..4 }
                val chosen = data.rows[part].takeIf { it >= 0 }
                    ?: candidates.firstOrNull { (data.rejected[part] and (1 shl it)) == 0 }
                    ?: return false
                data.pendingPart = part
                data.pendingRow = chosen
                val endX = listOf(2474, 2470, 2467)[part]
                val completed = if (part == 0) {
                    data.gridWalk.clear()
                    walk(Position(2477, 9674 + chosen * 2)) && gridLine(endX, chosen)
                } else gridLine(endX, chosen)
                if (!completed) break
                data.pendingPart = -1
                row = chosen
                data.rows[part] = chosen
                if (part == 2) {
                    val exit = Position(2466, 9673 + chosen * 2)
                    return gridStep(exit.translate(1, 0)) && walk(exit) && walk(leverStart)
                }
            }
        }
        return false
    }

    private suspend fun gridLine(endX: Int, row: Int): Boolean {
        val endY = 9674 + row * 2
        while (bot.y != endY) {
            val step = if (bot.y < endY) 1 else -1
            if (!gridStep(bot.position.translate(0, step))) return false
        }
        while (bot.x > endX) if (!gridStep(bot.position.translate(-1, 0))) return false
        return true
    }

    private suspend fun gridStep(tile: Position): Boolean {
        walk(tile)
        delay(700)
        if (!await(5_000) { !bot.isLocked } || bot.position != tile) return false
        data.gridWalk += tile
        return true
    }

    private suspend fun backtrackGrid(): Boolean {
        val index = data.gridWalk.indexOfLast { it == bot.position }
        val known = if (index >= 0) data.gridWalk.take(index) else {
            val last = data.gridWalk.lastOrNull()
            if (last == null) return bot.x == 2476 && walk(Position(2477, bot.y))
            if (last.computeLongestDistance(bot.position) != 1) return false
            data.gridWalk
        }
        for (step in known.asReversed()) if (!walk(step)) return false
        return walk(Position(2477, bot.y))
    }

    private fun inGridPit() = bot.y in 9548..9570 && bot.x in 2387..2400

    private suspend fun recoverGrid(): Boolean {
        if (data.pendingPart in data.rows.indices && data.pendingRow in 0..4) {
            val part = data.pendingPart
            data.rejected[part] = data.rejected[part] or (1 shl data.pendingRow)
            data.pendingPart = -1
        }
        val grips = nearest(PassTraps.HAND_HOLDS, 6) ?: return false
        return await { !bot.isLocked } && bot.output.sendObjectInteraction(1, grips) &&
            await { bot.position == gridEdge && !bot.isLocked }
    }

    private suspend fun crushUnicorn(): Boolean {
        objective = "reach the unicorn's cage"
        if (!walk(unicornSide) && (!reachPipe() || !enterUnicornPipe())) return false
        if (!has(Obstacles.RAILING) && !click(PassScenery.UNICORN_CAGE, unicornCage, 2) { has(Obstacles.RAILING) }) {
            return false
        }
        objective = "use the railing on the boulder"
        val target = npc(PassScenery.BOULDER, boulder) ?: return false
        return handler.inventory.useItem(Obstacles.RAILING).onNpc(target, ::live) &&
            await { stage() == Quest.UNICORN_CRUSHED && bot.position == smashedSide }
    }

    private suspend fun makeOfferings(): Boolean {
        objective = "recover the unicorn's horn and the three paladin crests"
        if (!Quest.has(bot, Quest.HORN_OFFERING) && !has(PassQuestScenes.HORN)) {
            val remains = obj(PassScenery.SMASHED_CAGE, smashedCage) ?: return false
            if (!walk(Position(2370, 9606)) || !bot.output.sendObjectInteraction(1, remains) ||
                !await { has(PassQuestScenes.HORN) && !bot.isLocked }) return false
        }
        if (bot.y < 9664 &&
            !click(PassObstacles.TUNNEL_RIGHT, tunnel) { bot.position == Position(2371, 9666) }) return false
        for ((id, at) in paladins) {
            val badge = PassQuestScenes.paladinBadges.getValue(id)
            if (Quest.has(bot, PassQuestScenes.offerings.getValue(badge)) || has(badge)) continue
            if (!hunt(id, at, badge)) return false
        }
        objective = "make the offerings and open the skull doors"
        val stand = bloodWell.translate(-1, 0)
        if (bot.position != stand && !navigate(stand, paladinHallPathfinder)) return false
        for ((id, flag) in PassQuestScenes.offerings) {
            if (!Quest.has(bot, flag) && !use(id, PassScenery.WELL_OF_BLOOD, bloodWell) { Quest.has(bot, flag) }) return false
        }
        return click(3220, skullDoor) { stage() == Quest.CAVERN_ENTERED }
    }

    private suspend fun lowerCavern(): Boolean {
        if (bot.z == 0 && bot.y >= 9780) return true
        val near = if (bot.y >= 4660) farStairs else dwarfStairs
        val stand = near.translate(if (near == farStairs) 1 else 0, if (near == dwarfStairs) 1 else 0)
        return (walk(stand) || PassBotRoute.cavernRoutes(stand).any { series(it, stand) }) &&
            click(3222, near) { bot.z == 0 && bot.y >= 9780 }
    }

    private suspend fun upperCavern(): Boolean {
        if (bot.z == 1) return true
        val stairs = if (bot.y > 9860) farStairsUp else dwarfStairsUp
        return click(3223, stairs) { bot.z == 1 }
    }

    private suspend fun cavern(at: Position): Boolean =
        upperCavern() && (walk(at) || PassBotRoute.cavernRoutes(at).any { series(it, at) })

    private suspend fun takeDoll(): Boolean {
        objective = "return Kardia's cat"
        if (!Quest.has(bot, Quest.CAT_RETURNED)) {
            if (!has(PassDoll.CAT) && (!cavern(cat) || !talk(PassDoll.CAT_NPC, cat) { has(PassDoll.CAT) })) {
                return false
            }
            if (!cavern(witchDoor.translate(1, 0)) ||
                !use(PassDoll.CAT, PassDoll.WITCH_DOOR, witchDoor) { Quest.has(bot, Quest.CAT_RETURNED) }) return false
        }
        objective = "open Kardia's chest"
        if (!walk(witchInside)) {
            if (!cavern(witchDoor.translate(1, 0)) ||
                !click(PassDoll.WITCH_DOOR, witchDoor) { walkableDoor() } || !walk(witchInside)) return false
        }
        val chest = obj(PassDoll.WITCH_CHEST, witchChest) ?: obj(PassDoll.OPEN_WITCH_CHEST, witchChest) ?: return false
        return click(chest) { stage() >= Quest.DOLL_FOUND }
    }

    private fun walkableDoor() = obj(PassDoll.WITCH_DOOR, witchDoor) == null

    private suspend fun leaveWitch(): Boolean {
        if (bot.z != 1 || bot.x !in 2155..2157 || bot.y !in 4564..4567) return true
        if (walk(witchDoor.translate(1, 0))) return true
        return click(PassDoll.WITCH_DOOR, witchDoor) { walkableDoor() } && walk(witchDoor.translate(1, 0))
    }

    private suspend fun assembleAndConfront(): Boolean {
        objective = "recover the wooden doll"
        if (!leaveWitch()) return false
        if (!has(Quest.DOLL) && (!lowerCavern() || !talk(Quest.NILOOF, niloof) { has(Quest.DOLL) })) return false

        objective = "collect Kalrag's blood and burn Iban's tomb"
        if (!Quest.has(bot, Quest.BLOOD)) {
            if (!lowerCavern() || !hunt(PassDoll.KALRAG, kalrag, 0)) return false
        }
        if (!Quest.has(bot, Quest.ASHES)) {
            if (!lowerCavern()) return false
            if (stage() == Quest.DOLL_FOUND && !Quest.owned(bot, PassServices.GAUNTLETS) &&
                !Quest.has(bot, Quest.GAUNTLETS_GIVEN)) {
                if (!talk(PassServices.KLANK, klank) { has(PassServices.GAUNTLETS) }) return false
            }
            if (!has(PassDoll.ASHES)) {
                if (!Quest.has(bot, Quest.BREW_POURED)) {
                    if (!has(PassDoll.BREW) && !use(PassDoll.BUCKET, PassDoll.BREW_BARREL, brewBarrel) {
                            has(PassDoll.BREW)
                        }) return false
                    if (!use(PassDoll.BREW, PassScenery.TOMB_LEFT, tomb) {
                            Quest.has(bot, Quest.BREW_POURED)
                        }) return false
                }
                if (!use(PassDoll.TINDERBOX, PassScenery.TOMB_LEFT, tomb) { has(PassDoll.ASHES) }) return false
            }
            if (!add(PassDoll.ASHES, Quest.ASHES)) return false
        }

        objective = "defeat Iban's demons and collect his shadow"
        if (!Quest.has(bot, Quest.SHADOW)) {
            if (!has(PassDoll.SHADOW)) {
                for ((id, at) in demons) {
                    val amulet = PassDoll.demonAmulets.getValue(id)
                    if (!has(amulet) && (!cavern(at) || !hunt(id, at, amulet))) return false
                }
                if (!cavern(shadowChest.translate(-1, 0)) ||
                    !click(PassScenery.SEALED_CHEST, shadowChest) { has(PassDoll.SHADOW) }) return false
            }
            if (!add(PassDoll.SHADOW, Quest.SHADOW)) return false
        }

        objective = "collect the dove from the Soulless cage"
        if (!Quest.has(bot, Quest.DOVE)) {
            if (has(PassServices.GAUNTLETS) && !equip(PassServices.GAUNTLETS)) return false
            if (!has(PassDoll.DOVE) && (!cavern(doveCage.translate(0, -1)) ||
                    !click(PassScenery.SOULLESS_CAGE, doveCage) { has(PassDoll.DOVE) })) return false
            if (!add(PassDoll.DOVE, Quest.DOVE)) return false
        }

        if (!PassQuestScenes.inTemple(bot.position)) {
            objective = "enter Iban's temple in Zamorak robes"
            if (!cavern(templeOutside) || !disguise() ||
                !click(3333, templeDoor) { PassQuestScenes.inTemple(bot.position) }) return false
        }
        objective = "throw the completed doll into the Well of Voyage"
        return use(Quest.DOLL, PassQuestScenes.ALTAR, altar) { stage() >= Quest.IBAN_DEFEATED }
    }

    private suspend fun add(item: Int, flag: Int): Boolean =
        handler.inventory.useItem(item).onItem(Quest.DOLL) && await { Quest.has(bot, flag) }

    private suspend fun disguise(): Boolean {
        val robes = setOf(PassQuestScenes.ROBE_TOP, PassQuestScenes.ROBE_BOTTOM)
        for (robe in robes) {
            if (has(robe) || bot.equipment.contains(robe)) continue
            val disciple = bot.world.locator.findNpcs(templeOutside, 20) {
                it.id == PassServices.DISCIPLE && it.z == 1 && it.isAlive
            }.minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
            if (!hunt(disciple.id, disciple.position, robe)) return false
        }
        val occupied = bot.equipment.withIndex().filter { it.value != null && it.value!!.id !in robes }
        for ((slot, _) in occupied) if (!handler.equipment.unequip(slot)) return false
        return robes.all { equip(it) }
    }

    private suspend fun report(): Boolean {
        if (bot.z == 0 && bot.y in 9580..9640) {
            objective = "meet Koftik at the emergency exit"
            if (!talk(976, endGuide) { bot.y > 9700 }) return false
        }
        if (bot.z == 0 && bot.y > 9700) {
            objective = "leave the pass"
            if (!series(firstSlides.asReversed().map { it.reverse() }, firstExit.translate(-1, 0)) ||
                !click(3214, firstExit) { bot.y < 3500 }) return false
        }
        objective = "report back to King Lathas"
        return talk(Quest.LATHAS, king, surface = true) { stage() == Quest.COMPLETE }
    }

    private suspend fun hunt(id: Int, at: Position, loot: Int): Boolean {
        fun done() = if (loot == 0) Quest.has(bot, Quest.BLOOD) else has(loot)
        repeat(10) {
            if (done()) return true
            if (loot != 0 && collect(loot, at, 14)) return true
            if (data.melee < 0 || !equip(data.melee)) return false
            val target = npc(id, at)
            if (target == null) {
                delay(5_000)
            } else {
                if (bot.combat.target !== target && (!approachCavern(3, target) ||
                    !handler.interactions.interactLocally(3, target, allowed = ::live))) return false
                if (!await(75_000) { !target.isAlive || target.state != EntityState.ACTIVE || done() }) return false
                if (loot != 0 && collect(loot, target.position, 4)) return true
            }
        }
        return done()
    }

    private suspend fun collect(id: Int, at: Position, radius: Int = 2): Boolean {
        val items = bot.world.locator.findItems(at, radius) {
            it.id == id && it.position.z == bot.z && it.state == EntityState.ACTIVE &&
                (it.isGlobal || it.view.isViewableFor(bot))
        }.sortedBy { it.position.computeLongestDistance(bot.position) }
        return items.any {
            handler.interactions.interactLocally(1, it, allowed = ::live) && await(3_600) { has(id) }
        }
    }

    private suspend fun talk(id: Int, at: Position, options: List<String> = emptyList(),
                             surface: Boolean = false, done: () -> Boolean): Boolean {
        if (done()) return true
        val target = npc(id, at) ?: return false
        if (!surface && !approachCavern(1, target)) return false
        if (surface && !handler.interactions.approach(target, timeout = 420.seconds,
                allowOutOfView = true, canContinue = ::live)) return false
        val speech = when (id) {
            Quest.LATHAS -> setOf("Can I help?", "I defeated Iban and his undead minions.")
            Quest.KOFTIK_OUTSIDE -> setOf("Are you the King's scout?")
            PassBridge.KOFTIK -> setOf("Hi Koftik.")
            PassScenery.KOFTIK_AT_EXIT -> setOf("We were losing you to Iban's influence...", "Iban's dead, I destroyed him.",
                "At last! I've had enough of caves.")
            else -> emptySet()
        }
        return BotNpcDialogues.respond(bot, target, options, allowed = ::live, completed = done, playerSpeech = speech,
            advanceSpeech = true, speakerId = id, timeout = 35.seconds) {
            handler.interactions.interactLocally(1, target, allowed = ::live)
        } || await(4_000, done)
    }

    private suspend fun approachCavern(option: Int, target: Entity): Boolean {
        if (target.position.z == bot.z && target.position.computeLongestDistance(bot.position) <= 12) return true
        val policy = handler.interactions.interactionPolicy(option, target)
        val stands = handler.interactions.interactionStands(target, policy)
        return stands.sortedBy { it.computeLongestDistance(bot.position) }.any { walk(it) }
    }

    private fun npc(id: Int, at: Position): Npc? = bot.world.locator.findNpcs(at, 12) {
        it.id == id && it.position.z == at.z && it.isAlive && it.state == EntityState.ACTIVE
    }.minByOrNull { it.position.computeLongestDistance(at) }

    private fun obj(id: Int, at: Position): GameObject? {
        val locator = bot.world.locator
        val direct = locator.findObjectsOnTile(at) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()
        if (direct != null || at.z == 3) return direct
        return locator.findObjectsOnTile(at.translate(0, 0, 1)) {
            it.id == id && it.state == EntityState.ACTIVE && bot.world.collisionManager.isLoweredOnto(it, at.z)
        }.firstOrNull()
    }

    private fun nearest(id: Int, radius: Int): GameObject? = bot.world.locator.findObjects(bot.position, radius) {
        it.id == id && it.position.z == bot.z && it.state == EntityState.ACTIVE
    }.minByOrNull { it.position.computeLongestDistance(bot.position) }

    private suspend fun click(id: Int, at: Position, option: Int = 1, done: () -> Boolean): Boolean =
        obj(id, at)?.let { click(it, option, done) } == true

    private suspend fun click(obj: GameObject, option: Int = 1, done: () -> Boolean): Boolean =
        handler.interactions.interactLocally(option, obj, allowed = ::live) && await { done() && !bot.isLocked }

    private suspend fun use(item: Int, id: Int, at: Position, done: () -> Boolean): Boolean {
        val objectAt = obj(id, at) ?: return false
        return handler.inventory.useItem(item).onObject(objectAt, ::live) && await { done() && !bot.isLocked }
    }

    private suspend fun equip(id: Int) = bot.equipment.contains(id) || handler.equipment.equip(id)

    private fun canWalk(at: Position): Boolean = live() && at.z == bot.z &&
        (bot.position == at || Pathfinders.forPlayer(bot).find(bot.position, at).type == PathResultType.COMPLETE)

    private suspend fun walk(at: Position): Boolean = canWalk(at) &&
        (bot.position == at || navigate(at))

    private suspend fun navigate(at: Position, pathfinder: LongRangePathfinder? = null): Boolean = try {
        bot.navigator.navigate(at, pathfinder, false).await() == NavigationResult.REACHED
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        false
    }

    private suspend fun await(timeout: Long = 15_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live() && !done()) {
            if (!bot.isLocked && !bot.overlays.hasWindow() && bot.health * 2 < bot.totalHealth) handler.inventory.eatAnyFood(5)
            delay(120)
        }
        live() && done()
    } == true


    private suspend fun enterUnicornPipe(): Boolean {
        val tunnel = obj(PassObstacles.CAVE_PIPE, pipe) ?: return false
        val choice = PassObstacles.UNICORN_PIPE_CHOICE
        return bot.output.sendObjectInteraction(1, tunnel) &&
            await { bot.overlays.getOverlay(OptionDialogue::class.java)?.options?.contains(choice) == true } &&
            handler.widgets.clickDialogueOption(choice) && await { bot.position == unicornSide && !bot.isLocked }
    }

    private suspend fun reachPipe(): Boolean {
        if (series(PassBotRoute.maze, pipeFrom)) return true
        val lockedCell = Position(2393, 9655)
        val insideCell = Position(2393, 9654)
        val mud = Position(2393, 9650)
        if (!walk(insideCell) &&
            !click(PassScenery.CAGE_DOOR, lockedCell) { bot.position == insideCell }) return false
        return use(Obstacles.SPADE, PassObstacles.MUD, mud) { bot.position == Position(2392, 9646) } &&
            series(PassBotRoute.maze, pipeFrom)
    }

    private suspend fun series(crossings: List<PassBotRoute.Crossing>, destination: Position): Boolean {
        if (walk(destination)) return true
        val reachable = crossings.indices.reversed().firstOrNull { walk(crossings[it].from) } ?: return false
        for (crossing in crossings.drop(reachable)) if (!cross(crossing)) return false
        return walk(destination)
    }

    private suspend fun cross(crossing: PassBotRoute.Crossing): Boolean {
        val obstacle = obj(crossing.id, crossing.at) ?: return false
        if (!walk(crossing.from)) return false
        bot.log("Underground Pass: crossing ${crossing.id} at ${crossing.at}.")
        return bot.output.sendObjectInteraction(1, obstacle) &&
            await { bot.position == crossing.to && !bot.isLocked }
    }

    private suspend fun combine(source: Int, target: Int, done: () -> Boolean): Boolean =
        handler.inventory.useItem(source).onItem(target) && await(done = done)

    private suspend fun useFrom(item: Int, id: Int, at: Position, from: Position, done: () -> Boolean): Boolean {
        val target = obj(id, at) ?: return false
        val slot = bot.inventory.computeIndexForId(item)
        return slot >= 0 && walk(from) && bot.output.useItemOnObject(slot, item, target) &&
            await { done() && !bot.isLocked }
    }

    private fun stage() = Quest.stage(bot)
    private fun has(id: Int) = bot.inventory.contains(id)
    private fun live() = bot.isAlive && bot.state == EntityState.ACTIVE
}
