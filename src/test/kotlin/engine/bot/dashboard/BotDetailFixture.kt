package engine.bot.dashboard

import api.bot.script.BotScript
import api.bot.script.BotScriptData
import api.bot.script.InventoryProductionFixtures
import api.bot.zone.Zone
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotEmotion
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.brain.BotPreference
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.script.BotScriptManager
import io.luna.game.model.mob.bot.script.BotScriptStack
import kotlinx.coroutines.awaitCancellation
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * A mocked bot whose items, skills, scripts, wants, memory, emotions and logs are real.
 *
 * @author cbartram
 */
internal class BotDetailFixture(username: String = "tester") {

    /**
     * A script that never ends and must not be asked for its saved state.
     *
     * @author cbartram
     */
    class WorkScript(bot: Bot) : BotScript(bot) {
        override suspend fun run(): Boolean = awaitCancellation()
        override fun snapshot(): BotScriptData? = throw AssertionError("The dashboard asked a script for its state.")
    }

    /**
     * The bot's time online in milliseconds.
     */
    var online = 0L

    val world: World = mock(World::class.java, RETURNS_DEEP_STUBS)

    val bot: Bot = InventoryProductionFixtures.bot()

    init {
        // The log manager names its file after the bot.
        `when`(bot.username).thenReturn(username)
        val skills = SkillSet(bot).also { it.isFiringEvents = false }
        val equipment = Equipment(bot).also { it.stopEvents() }
        val memory = BotMemory({ online }, System::currentTimeMillis, { BotPersonality.DEFAULT },
            { skills.getSkill(it).experience })
        val preferences = BotPreference(HashMap<BotActivity, Double>(), HashSet(), HashMap(), HashSet())
        val emotions = BotEmotion(bot)
        val logs = BotLogManager(bot)
        val stack = BotScriptStack(bot, mock(BotScriptManager::class.java))
        preferences.bot = bot
        `when`(bot.world).thenReturn(world)
        `when`(bot.isBot).thenReturn(true)
        `when`(bot.combatLevel).thenReturn(3)
        `when`(bot.position).thenReturn(Position(3222, 3219, 1))
        `when`(bot.zone).thenReturn(Zone.LUMBRIDGE)
        `when`(bot.personality).thenReturn(BotPersonality.DEFAULT)
        `when`(bot.skills).thenReturn(skills)
        `when`(bot.equipment).thenReturn(equipment)
        `when`(bot.memory).thenReturn(memory)
        `when`(bot.preferences).thenReturn(preferences)
        `when`(bot.emotions).thenReturn(emotions)
        `when`(bot.logManager).thenReturn(logs)
        `when`(bot.scriptStack).thenReturn(stack)
    }
}
