package game.skill.slayer

import api.predef.*
import game.skill.slayer.Slayer.activeSlayerTask
import io.luna.game.model.mob.Player

/**
 * The enchanted gem, which contacts a Slayer Master from anywhere. Shared by the item plugin and by bots that carry it.
 *
 * @author cbartram
 */
object EnchantedGem {

    /**
     * The enchanted gem item id.
     */
    const val ID = 4155

    /**
     * The reply that ends the conversation after the master has answered a question.
     */
    const val FAREWELL = "That's all thanks."

    /**
     * The questions the gem can put to a Slayer Master.
     */
    enum class Question(val text: String) {
        PROGRESS("How am I doing so far?"),
        WHO("Who are you?"),
        WHERE("Where are you?"),
        TIPS("Got any tips for me?")
    }

    /**
     * The master who gave the current task, or with no task the highest master the player can take one from.
     */
    fun contactedMaster(plr: Player): SlayerMaster =
        plr.activeSlayerTask?.assignee
            ?: SlayerMaster.entries.last { plr.combatLevel >= it.combatLevel && plr.slayer.level >= it.slayerLevel }
}
