package game.bot.scripts.skills

import api.bot.webwalk.plan.BankAccess
import api.predef.crafting
import game.content.mortton.FlamtaerTemple as Temple
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.`object`.GameObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Native temple interactions used for both quest work and ordinary production.
 *
 * @author lare96
 */
internal class MorttonTempleActions(private val bot: Bot) {
    private val handler = bot.actionHandler
    private val altar = Temple.ALTAR_POSITION
    private val approach = Position(3506, 3313)

    suspend fun prepareFlame(sanctity: Int, allowed: () -> Boolean): GameObject? {
        if (!altar.isWithinDistance(bot.position, 8) &&
            !handler.webWalkTo(approach, 1, attempts = 2, bank = BankAccess.NONE, fallback = false)) return null
        while (allowed() && (Temple.repairPercent(bot.world) < 100 || Temple.sanctity(bot) < sanctity)) {
            if (!Temple.canWork(bot)) return null
            val wall = bot.world.locator.findObjects(altar, 4) { it.id in Temple.walls }
                .minWithOrNull(compareBy<GameObject> { Temple.wallLevel(it.id) }
                    .thenBy { it.position.computeLongestDistance(bot.position) }) ?: return null
            val done = {
                Temple.repairPercent(bot.world) == 100 && Temple.sanctity(bot) >= sanctity
            }
            val experience = bot.crafting.experience
            if (!handler.interactions.interact(1, wall, allowed)) {
                if (done()) break
                if (wall.state != EntityState.ACTIVE) continue
                if (!handler.interactions.interactLocally(1, wall, allowed = allowed)) return null
            }
            if (!await(65_000, allowed) {
                    done() || !Temple.canWork(bot) || Temple.wallLevel(wall.id) < 10 &&
                        bot.world.locator.findObjectsOnTile(wall.position) { Temple.wallLevel(it.id) == 10 }.isNotEmpty()
                } && bot.crafting.experience == experience) return null
        }
        flame()?.let { return it }
        val unlit = bot.world.locator.findObjectsOnTile(altar) { it.id == Temple.UNLIT_ALTAR }.firstOrNull()
            ?: return null
        if (!handler.interactions.interact(1, unlit, allowed) ||
            !await(16_000, allowed) { flame() != null }) return null
        return flame()
    }

    fun flame(): GameObject? = bot.world.locator.findObjectsOnTile(altar) {
        it.id == Temple.FLAME && it.state == EntityState.ACTIVE
    }.firstOrNull()

    private suspend fun await(millis: Long, allowed: () -> Boolean, done: () -> Boolean): Boolean =
        withTimeoutOrNull(millis) {
            while (allowed() && !done()) delay(200)
            allowed() && done()
        } == true
}
