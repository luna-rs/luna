package game.bot.scripts

import api.bot.zone.SubZone
import api.predef.ext.totalItemAmount
import engine.controllers.Controllers.inWilderness
import game.content.dragonSlayer.DragonSlayer.ANTI_DRAGON_SHIELD
import game.player.item.consume.food.Food
import org.apache.logging.log4j.LogManager

/**
 * Traces a dedicated green dragon profit outing, including time spent waiting behind another script.
 * The coverage review samples movement while banking and walking suspend the script.
 *
 * @author lare96
 */
internal class GreenDragonTripLog(private val trip: NpcDropGatheringScript) {
    private companion object {
        val logger = LogManager.getLogger(GreenDragonTripLog::class.java)
        const val REPORT_INTERVAL = 60_000L
    }

    private val bot = trip.bot
    private val id = System.identityHashCode(trip).toString(16)
    private var stage = "queued"
    private var since = System.currentTimeMillis()
    private var lastReport = since
    private var entered = false
    private var arrived = false

    fun walkingEnded(reached: Boolean) {
        checkArrival(System.currentTimeMillis())
        stage(if (reached) "searching" else "walk_failed")
    }

    fun stage(next: String) {
        if (stage == next) return
        val now = System.currentTimeMillis()
        report(next, now)
        stage = next
        since = now
        if (next == "walking" || next == "preparing" || next == "resuming") {
            entered = false
            arrived = false
            checkArrival(now)
        }
    }

    fun observe(now: Long) {
        if (stage == "engaged") return
        if (stage == "walking" || stage == "searching") checkArrival(now)
        if (now - lastReport >= REPORT_INTERVAL) report("waiting", now)
    }

    private fun checkArrival(now: Long) {
        if (bot.scriptStack.current() !== trip || !bot.inWilderness()) return
        if (!entered) {
            entered = true
            report("entered_wilderness", now)
        }
        if (!arrived && bot.position in SubZone.GREEN_DRAGONS.area) {
            arrived = true
            report("arrived", now)
        }
    }

    fun report(event: String, now: Long = System.currentTimeMillis()) {
        lastReport = now
        val position = bot.position
        val food = bot.inventory.count { it != null && (Food.ID_TO_FOOD[it.id]?.heal ?: 0) > 0 }
        logger.info("Green dragon trip bot={} trip={} event={} stage={} stageSeconds={} position={},{},{} " +
            "current={} shield={} food={} bones={} target={}",
            bot.username, id, event, stage, (now - since) / 1000, position.x, position.y, position.z,
            bot.scriptStack.current()?.javaClass?.simpleName, ANTI_DRAGON_SHIELD in bot.equipment,
            food, bot.totalItemAmount(trip.itemId), trip.stockTarget)
    }
}
