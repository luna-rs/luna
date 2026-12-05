package game.bot.scripts

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.predef.crafting
import api.predef.hitpoints
import api.predef.mining
import api.predef.smithing
import com.google.gson.JsonObject
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.content.elementalWorkshop.ElementalWorkshop as Quest
import game.content.elementalWorkshop.WorkshopMachinery as Workshop
import game.player.book.BookInterface
import game.skill.mining.Pickaxe
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.EntityType
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.movement.NavigationResult
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Reads the battered book and restores the workshop through the same interactions available to players.
 *
 * @author lare96
 */
class ElementalWorkshopBotScript(bot: Bot, private val data: WorkshopData = WorkshopData()) : BotScript(bot) {

    companion object {
        private const val ATTEMPT_MS = 15 * 60_000L
        private const val RETRY_MS = 30 * 60_000L
        private const val ROCK_ELEMENTAL = 1023
        private val rock = Position(2708, 9905)
        private var Bot.workshopRetryAt by Attr.long().persist("elemental_workshop_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return stage < Quest.COMPLETE && ready(bot) &&
                (stage > 0 || bot.position.isWithinDistance(Quest.bookcase, 48))
        }

        fun forShield(bot: Bot): ElementalWorkshopBotScript? =
            if (!bot.itemTracker.contains(Workshop.SHIELD) && ready(bot)) {
                ElementalWorkshopBotScript(bot, WorkshopData().apply { shieldOnly = true })
            } else null

        private fun ready(bot: Bot): Boolean =
            live(bot) && ActionSafety.NON_COMBAT.allows(bot) &&
                bot.controllers.primary.javaClass == PlayerController::class.java && !bot.overlays.hasWindow() &&
                System.currentTimeMillis() >= bot.workshopRetryAt &&
                bot.mining.staticLevel >= Quest.LEVEL && bot.crafting.staticLevel >= Quest.LEVEL &&
                bot.smithing.staticLevel >= Quest.LEVEL && bot.hitpoints.staticLevel >= 25 &&
                bot.equipment[Equipment.WEAPON] != null

        private fun live(bot: Bot) = bot.state == EntityState.ACTIVE && bot.isAlive
    }

    /**
     * The expiry follows an active attempt across logout.
     *
     * @author lare96
     */
    class WorkshopData : BotScriptData() {
        var deadline = System.currentTimeMillis() + ATTEMPT_MS
        var shieldOnly = false

        override fun load(data: JsonObject) {
            deadline = data.get("deadline").asLong
            shieldOnly = data.get("shieldOnly")?.asBoolean ?: false
        }

        override fun save(data: JsonObject) {
            data.addProperty("deadline", deadline)
            data.addProperty("shieldOnly", shieldOnly)
        }
    }

    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse get() = !inWorkshop()
    override val ignoredLoot = setOf(Quest.BOOK, Quest.KEY, Workshop.BOWL, Workshop.LAVA, Workshop.ORE, Workshop.BAR)

    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        var objective = "read the battered book"
        suspend fun step(description: String, action: suspend () -> Boolean): Boolean {
            objective = description
            bot.log("Elemental Workshop: $description.")
            repeat(3) {
                if (!live(bot)) return false
                if (action()) return true
                delay(1_200)
            }
            return false
        }

        val finished = withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            if (goalReached()) return@withTimeoutOrNull true
            if (!data.shieldOnly) {
                if (!has(Quest.BOOK) && !step("find the battered book", ::findBook)) return@withTimeoutOrNull false
                if (stage() == 0 && !step("read the battered book", ::readBook)) return@withTimeoutOrNull false
                if (bot.overlays.has(BookInterface::class.java)) handler.widgets.clickCloseInterface()
                if (stage() in Quest.READ..Quest.CUT && !has(Quest.KEY) &&
                    !step("cut the spine of the book", ::recoverKey)) return@withTimeoutOrNull false
                if (stage() == Quest.CUT && !step("use the battered key on the odd wall", ::unlockWall)) {
                    return@withTimeoutOrNull false
                }
            }
            if (!step("prepare workshop tools and supplies", ::supplies)) return@withTimeoutOrNull false
            if (!step("enter the workshop", ::enterWorkshop)) return@withTimeoutOrNull false
            if (!has(Workshop.BAR)) {
                if (!step("start the waterwheel", ::startWheel) ||
                    !step("repair and start the bellows", ::startBellows) ||
                    !step("light the furnace", ::lightFurnace) ||
                    !step("defeat a rock elemental and collect the ore", ::getOre) ||
                    !step("smelt the elemental ore", ::smelt)) return@withTimeoutOrNull false
            }
            step("make the elemental shield") {
                use(Workshop.BAR, Workshop.BENCH, Workshop.workbench, ::goalReached)
            }
        } == true

        if (!finished && !goalReached()) {
            failure = "Could not $objective at " + bot.position + " (stage " + stage() + ")."
            bot.log("Elemental Workshop: $failure")
            bot.workshopRetryAt = System.currentTimeMillis() + RETRY_MS
        }
        return true
    }

    private suspend fun findBook(): Boolean = has(Quest.BOOK) || leaveWorkshop() &&
        click(Quest.BOOKCASE, Quest.bookcase) { has(Quest.BOOK) }

    private suspend fun readBook(): Boolean = stage() >= Quest.READ ||
        handler.inventory.clickItem(1, Quest.BOOK) && await { stage() >= Quest.READ }

    private suspend fun recoverKey(): Boolean = has(Quest.KEY) ||
        obtain(Quest.KNIFE) && handler.inventory.useItem(Quest.KNIFE).onItem(Quest.BOOK) && await { has(Quest.KEY) }

    private suspend fun unlockWall(): Boolean = stage() >= Quest.UNLOCKED ||
        leaveWorkshop() && use(Quest.KEY, 3390, Quest.wall) { stage() >= Quest.UNLOCKED }

    private suspend fun supplies(): Boolean {
        if (!obtain(Workshop.HAMMER)) return false
        if (has(Workshop.BAR)) return true
        if (!flag(Workshop.BELLOWS_FIXED) && !obtain(Workshop.THREAD)) return false
        if (!obtain(Workshop.COAL, 4)) return false
        if (has(Workshop.ORE) || Pickaxe.computePickType(bot) != null) return true
        val owned = Pickaxe.entries.lastOrNull { bot.mining.level >= it.level && bot.bank.contains(it.id) }
        return obtain((owned ?: Pickaxe.BRONZE).id)
    }

    private suspend fun enterWorkshop(): Boolean {
        if (inWorkshop() && (data.shieldOnly || stage() >= Quest.ENTERED)) return true
        if (!leaveWorkshop()) return false
        val stairs = objectAt(Quest.DOWNSTAIRS, Quest.stairs) ?: return false
        if (!handler.interactions.approach(stairs, timeout = 60.seconds, canContinue = { live(bot) })) {
            if (!click(3390, Quest.wall) { bot.y == Quest.wall.y + 1 }) return false
        }
        return click(Quest.DOWNSTAIRS, Quest.stairs) { inWorkshop() && (data.shieldOnly || stage() >= Quest.ENTERED) }
    }

    private suspend fun leaveWorkshop(): Boolean =
        !inWorkshop() || click(Quest.UPSTAIRS, Quest.exit) { !inWorkshop() }

    private suspend fun startWheel(): Boolean {
        if (flag(Workshop.WATER_FLOWING)) return true
        if (flag(Workshop.LEFT_OPEN) && !flag(Workshop.RIGHT_OPEN) &&
            !click(Workshop.LEFT_VALVE, Workshop.leftValve) { !flag(Workshop.LEFT_OPEN) }) return false
        if (!flag(Workshop.RIGHT_OPEN) &&
            !click(Workshop.RIGHT_VALVE, Workshop.rightValve) { flag(Workshop.RIGHT_OPEN) }) return false
        if (!flag(Workshop.LEFT_OPEN) &&
            !click(Workshop.LEFT_VALVE, Workshop.leftValve) { flag(Workshop.LEFT_OPEN) }) return false
        return click(Workshop.WATER_LEVER, Workshop.waterLever) { flag(Workshop.WATER_FLOWING) }
    }

    private suspend fun startBellows(): Boolean {
        if (!flag(Workshop.BELLOWS_FIXED)) {
            val needle = has(Workshop.NEEDLE) || click(Workshop.NEEDLE_CRATE, Workshop.needleCrate) { has(Workshop.NEEDLE) }
            val leather = has(Workshop.LEATHER) || click(Workshop.LEATHER_CRATE, Workshop.leatherCrate) { has(Workshop.LEATHER) }
            if ((!needle && !obtain(Workshop.NEEDLE)) || (!leather && !obtain(Workshop.LEATHER)) ||
                !enterWorkshop() || !click(Workshop.BELLOWS, Workshop.bellows) { flag(Workshop.BELLOWS_FIXED) }) {
                return false
            }
        }
        return flag(Workshop.AIR_FLOWING) || click(Workshop.AIR_LEVER, Workshop.airLever) { flag(Workshop.AIR_FLOWING) }
    }

    private suspend fun lightFurnace(): Boolean {
        if (flag(Workshop.FURNACE_LIT)) return true
        if (!has(Workshop.LAVA)) {
            if (!has(Workshop.BOWL) && !click(Workshop.BOWL_CRATE, Workshop.bowlCrate) { has(Workshop.BOWL) }) return false
            if (!use(Workshop.BOWL, Workshop.TROUGH, Workshop.trough) { has(Workshop.LAVA) }) return false
        }
        return use(Workshop.LAVA, Workshop.FURNACE, Workshop.furnace) { flag(Workshop.FURNACE_LIT) }
    }

    private suspend fun getOre(): Boolean {
        if (has(Workshop.ORE) || takeOre()) return true
        var npc = elemental()
        if (npc == null) {
            if (!click(Workshop.ROCK, rock) { elemental() != null }) return false
            npc = elemental() ?: return false
        }
        if (npc.position == bot.position && !stepOffElemental()) return false
        if (!bot.output.sendNpcInteraction(3, npc)) return false
        val killed = withTimeoutOrNull(90.seconds) {
            while (live(bot) && npc.isAlive && npc.state == EntityState.ACTIVE) {
                if (bot.healthPercent < 45 && !handler.inventory.eatAnyFood()) return@withTimeoutOrNull false
                delay(240)
            }
            live(bot) && !npc.isAlive
        } == true
        return killed && await(12_000) { oreDrop() != null || has(Workshop.ORE) } && (has(Workshop.ORE) || takeOre())
    }

    private suspend fun stepOffElemental(): Boolean {
        val from = bot.position
        val direction = Direction.NESW.firstOrNull {
            bot.world.collisionManager.traversable(from, EntityType.PLAYER, it)
        } ?: return false
        return withTimeoutOrNull(8_000) {
            bot.navigator.navigate(from.translate(1, direction), false).await() == NavigationResult.REACHED
        } == true
    }

    private fun elemental(): Npc? = bot.world.locator.findNpcs(bot.position, 8) {
        it.id == ROCK_ELEMENTAL && it.isAlive && it.state == EntityState.ACTIVE && it.combat.target === bot
    }.firstOrNull()

    private fun oreDrop() = bot.world.locator.findItems(bot.position, 10) {
        it.id == Workshop.ORE && it.state == EntityState.ACTIVE && (it.isGlobal || it.view.isViewableFor(bot))
    }.firstOrNull()

    private suspend fun takeOre(): Boolean {
        val ore = oreDrop() ?: return false
        return handler.interactions.interactLocally(1, ore, timeout = 15.seconds, allowed = { live(bot) }) &&
            await { has(Workshop.ORE) }
    }

    private suspend fun smelt(): Boolean = has(Workshop.BAR) ||
        use(Workshop.ORE, Workshop.FURNACE, Workshop.furnace) { has(Workshop.BAR) }

    private suspend fun obtain(item: Int, count: Int = 1): Boolean =
        bot.inventory.computeAmountForId(item) >= count || leaveWorkshop() && handler.shop.obtainWantedItem(item, count)

    private fun objectAt(id: Int, position: Position): GameObject? =
        bot.world.locator.findObjectsOnTile(position) { it.id == id && it.state == EntityState.ACTIVE }.firstOrNull()

    private suspend fun click(id: Int, position: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        val reached = if (inWorkshop()) handler.interactions.approachLocally(obj, InteractionPolicy.STANDARD_SIZE)
                      else handler.interactions.approach(obj, timeout = 70.seconds, canContinue = { live(bot) })
        return reached && live(bot) && bot.output.sendObjectInteraction(1, obj) && await(done = done)
    }

    private suspend fun use(item: Int, id: Int, position: Position, done: () -> Boolean): Boolean {
        val obj = objectAt(id, position) ?: return false
        return handler.inventory.useItem(item).onObject(obj) { live(bot) } && await(done = done)
    }

    private suspend fun await(timeout: Long = 9_000, done: () -> Boolean): Boolean = withTimeoutOrNull(timeout) {
        while (live(bot) && !done()) delay(120)
        live(bot) && done()
    } == true

    private fun flag(mask: Int) = Workshop.flag(bot, mask)
    private fun has(item: Int) = bot.inventory.contains(item)
    private fun stage() = Quest.stage(bot)
    private fun goalReached() = if (data.shieldOnly) has(Workshop.SHIELD) else stage() == Quest.COMPLETE
    private fun inWorkshop() = bot.z == 0 && bot.x in 2688..2751 && bot.y in 9856..9919
}
