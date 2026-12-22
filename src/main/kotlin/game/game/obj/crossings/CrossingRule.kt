package game.obj.crossings

import api.predef.*
import api.predef.ext.*
import game.content.quests.Quest
import game.content.quests.QuestGates
import game.npc.spawn.shantayPass.ShantayPass
import game.skill.agility.Agility
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * What an [AreaCrossing] asks of a player. Going in means from the first end of a lane to the second.
 *
 * Quests that Luna does not have ask for nothing.
 *
 * @author cbartram
 */
fun interface CrossingRule {

    /**
     * Whether [plr] may cross now, telling them why not. Takes the toll if there is one.
     */
    fun admit(plr: Player, entering: Boolean): Boolean

    companion object {

        /**
         * The coins that a Shantay pass costs.
         */
        const val PASS_PRICE = 5

        /**
         * Everybody may cross.
         */
        val FREE = CrossingRule { _, _ -> true }

        /**
         * Going into the desert takes a Shantay pass, which the guard at the gate sells, and coming back is free.
         */
        val SHANTAY_PASS = CrossingRule { plr, entering ->
            when {
                !entering -> true
                plr.inventory.remove(Item(ShantayPass.PASS)) -> {
                    plr.sendMessage("You hand over a Shantay pass.")
                    true
                }
                else -> {
                    plr.sendMessage("You need a Shantay pass to get through this gate. The guard sells them.")
                    false
                }
            }
        }

        /**
         * Meiyerditch's obstacles ask for 25 Agility, which boosts don't count towards.
         */
        val MEIYERDITCH = CrossingRule { plr, _ ->
            val enough = plr.agility.staticLevel >= 25
            if (!enough) {
                plr.sendMessage("You need an Agility level of 25 to do this.")
            }
            enough
        }

        /**
         * Going in takes [level] Agility. Coming out takes none, so that nobody is shut in once a boost runs out.
         */
        fun agilityToEnter(level: Int) = CrossingRule { plr, entering ->
            !entering || Agility.checkLevel(plr, level)
        }

        /**
         * Going into the resource area of Corsair Cove takes 30 Agility and Dragon Slayer.
         */
        val RESOURCE_AREA = CrossingRule { plr, entering ->
            when {
                !entering -> true
                !QuestGates.passes(plr, Quest.DRAGON_SLAYER) -> {
                    plr.sendMessage("You need to complete the Dragon Slayer quest to climb these rocks.")
                    false
                }
                else -> Agility.checkLevel(plr, 30)
            }
        }
    }
}
