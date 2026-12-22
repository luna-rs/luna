package api.bot.social

import api.bot.isRealBot
import io.luna.game.event.impl.PrivacyListChangeEvent.AddFriendEvent
import io.luna.game.event.impl.PrivacyListChangeEvent.RemoveFriendEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory.Event
import io.luna.util.StringUtils

/**
 * Turns what bots feel about each other into friendships, which are kept on their ordinary friends lists.
 *
 * Two bots become friends once both like each other by [BotPeopleMemory.FRIENDSHIP] and neither bears a grudge. A real
 * player has no memory of feelings, so having the bot on their friends list is how they say that they like it. A
 * friendship ends with a grudge, or when little liking is left. Game thread only.
 *
 * @author cbartram
 */
object BotFriendships {

    /**
     * How little liking ends a friendship. It is well below what begins one, so that friends do not come and go.
     */
    const val FADED = BotPeopleMemory.FRIENDSHIP / 2

    /**
     * How many team mates to either side somebody remembers after a match, so that a large team costs little.
     */
    private const val REMEMBERED_MATES = 2

    /**
     * The most names the game allows on a friends list.
     */
    private const val LIST_LIMIT = 200

    /**
     * Whether [bot] counts [other] as a friend.
     */
    fun areFriends(bot: Bot, other: Player): Boolean = other.usernameHash in bot.friends && keeps(bot, other)

    /**
     * Records a whole conversation between two bots.
     */
    fun talked(first: Bot, second: Bot) {
        first.memory.people.talked(second.username)
        second.memory.people.talked(first.username)
        review(first, second)
    }

    /**
     * Records that [bot] completed a trade with [other], from the side of [bot] alone.
     */
    fun traded(bot: Bot, other: Player) {
        bot.memory.people.remember(other.username, Event.TRADED)
        review(bot, other)
    }

    /**
     * Records that two players achieved something together.
     */
    fun teamed(first: Player, second: Player) {
        if (first === second) return
        for ((one, other) in listOf(first to second, second to first)) {
            if (!other.isEventBot) rememberer(one)?.memory?.people?.remember(other.username, Event.TEAMED)
        }
        val bot = rememberer(first)
        if (bot != null) review(bot, second) else rememberer(second)?.let { review(it, first) }
    }

    /**
     * Records a match that a whole team played. Everybody remembers a few of the others.
     */
    fun teamed(team: Collection<Player>) {
        val mates = team.filterNot { it.isEventBot }.shuffled()
        val pairs = HashSet<Pair<Int, Int>>()
        for (place in mates.indices) {
            for (step in 1..REMEMBERED_MATES) {
                val other = (place + step) % mates.size
                if (other != place) pairs += minOf(place, other) to maxOf(place, other)
            }
        }
        pairs.forEach { (one, other) -> teamed(mates[one], mates[other]) }
    }

    /**
     * Begins or ends the friendship of [bot] and [other] if their feelings ask for it.
     */
    fun review(bot: Bot, other: Player) {
        if (rememberer(bot) == null || other === bot) return
        val otherBot = rememberer(other)
        if (other.isBot && otherBot == null) return
        if (!keeps(bot, other) || otherBot != null && !keeps(otherBot, bot)) {
            end(bot, other)
            otherBot?.let { end(it, bot) }
        } else if (wants(bot, other) && wants(other, bot)) {
            begin(bot, other)
            otherBot?.let { begin(it, bot) }
        }
    }

    /**
     * Ends the friendship of [bot] with a real player who took it off their friends list.
     */
    fun left(bot: Bot, player: Player) = end(bot, player)

    /**
     * Takes everybody off the friends list of [bot] whom it no longer likes, also those who are offline.
     */
    fun prune(bot: Bot) {
        if (rememberer(bot) == null || bot.friends.isEmpty()) return
        val liked = bot.memory.people.known().filter { it.liking >= FADED && it.grudge < BotPeopleMemory.GRUDGE_HELD }
            .mapTo(HashSet()) { StringUtils.encodeToBase37(it.name) }
        for (friend in bot.friends.filter { it !in liked }) bot.plugins.post(RemoveFriendEvent(bot, friend))
    }

    /**
     * The bot that a player is, if it remembers people from one login to the next.
     */
    private fun rememberer(player: Player): Bot? =
        if (player.isRealBot() && !player.isEventBot && !player.isTemporary) player else null

    private fun wants(player: Player, other: Player): Boolean {
        val people = rememberer(player)?.memory?.people
            ?: return !player.isBot && other.usernameHash in player.friends
        return people.liking(other.username) >= BotPeopleMemory.FRIENDSHIP && !people.holdsGrudge(other.username)
    }

    private fun keeps(bot: Bot, other: Player): Boolean {
        val people = bot.memory.people
        return people.liking(other.username) >= FADED && !people.holdsGrudge(other.username)
    }

    private fun begin(bot: Bot, other: Player) {
        if (other.usernameHash !in bot.friends && bot.friends.size < LIST_LIMIT) {
            bot.plugins.post(AddFriendEvent(bot, other.usernameHash))
            bot.log("Became friends with ${other.username}.")
        }
    }

    private fun end(bot: Bot, other: Player) {
        if (other.usernameHash in bot.friends) {
            bot.plugins.post(RemoveFriendEvent(bot, other.usernameHash))
            bot.log("Is no longer friends with ${other.username}.")
        }
    }
}
