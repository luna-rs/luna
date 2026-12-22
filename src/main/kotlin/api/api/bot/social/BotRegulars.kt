package api.bot.social

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.isRealBot
import engine.controllers.Controllers.inWilderness
import io.luna.game.model.EntityType
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import kotlin.random.Random

/**
 * Bots getting to know those who are often at the same places, such as a mine, a bank or a training spot.
 *
 * Every few minutes a bot notices one of the players near it, a real one as well as a bot. That adds a little liking with
 * a low limit, and takes one look at the chunk the bot stands in and those beside it.
 *
 * @author cbartram
 */
internal object BotRegulars {

    /**
     * How many ticks pass between two looks, which is 4 to 6 minutes.
     */
    val LOOK_TICKS = 400L..600L

    /**
     * How close somebody has to be.
     */
    const val RADIUS = 10

    private const val MAX_PLAYERS_CHECKED = 48

    private val besideOffsets = (-1..1).flatMap { x -> (-1..1).map { y -> x to y } } - (0 to 0)

    /**
     * The world tick from which the bot looks around again, or 0 before the first time.
     */
    private var Bot.nextLookAround by Attr.long()

    /**
     * Notices somebody if it is time to.
     */
    fun tick(bot: Bot) {
        val now = bot.world.currentTick
        if (now < bot.nextLookAround) return
        val first = bot.nextLookAround == 0L
        bot.nextLookAround = now + if (first) (1L..LOOK_TICKS.last).random() else LOOK_TICKS.random()
        if (first || !bot.isRealBot() || bot.isEventBot || bot.isTemporary || !bot.isAlive || bot.inWilderness()) return
        findCompany(bot)?.let {
            bot.memory.people.sawAround(it.username)
            BotFriendships.review(bot, it)
        }
    }

    /**
     * Picks one of the players near a bot by chance, leaving out those it bears a grudge or ignores.
     * Its own chunk comes first, so that a crowd beside it does not use up the whole look.
     */
    internal fun findCompany(bot: Bot): Player? {
        val center = bot.position.chunk
        var checked = 0
        var matches = 0
        var chosen: Player? = null
        for ((x, y) in listOf(0 to 0) + besideOffsets.shuffled()) {
            for (player in bot.world.chunks.load(center.translate(x, y)).getAll<Player>(EntityType.PLAYER)) {
                if (++checked > MAX_PLAYERS_CHECKED) return chosen
                if (player === bot || player.isEventBot || !bot.isWithinDistance(player, RADIUS) ||
                    player.usernameHash in bot.ignores || bot.memory.people.holdsGrudge(player.username)) continue
                if (Random.nextInt(++matches) == 0) chosen = player
            }
        }
        return chosen
    }
}
