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

        private const val COINS = 995

        /**
         * The coins that a Shantay pass costs.
         */
        const val PASS_PRICE = 5

        /**
         * Everybody may cross.
         */
        val FREE = CrossingRule { _, _ -> true }

        /**
         * Going into the desert takes a Shantay pass, and coming back is free. The gate sells a pass to players without
         * one, so that nobody who came in for free is shut in.
         * TODO Once the Shantay guards of Unkah are added, let them sell the passes.
         */
        val SHANTAY_PASS = CrossingRule { plr, entering ->
            when {
                !entering -> true
                plr.inventory.remove(Item(ShantayPass.PASS)) -> {
                    plr.sendMessage("You hand over a Shantay pass.")
                    true
                }
                plr.inventory.computeAmountForId(COINS) >= PASS_PRICE &&
                    plr.inventory.remove(Item(COINS, PASS_PRICE)) -> {
                    plr.sendMessage("You buy a Shantay pass for $PASS_PRICE coins and hand it over.")
                    true
                }
                else -> {
                    plr.sendMessage("You need a Shantay pass or $PASS_PRICE coins to buy one to get through this gate.")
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
