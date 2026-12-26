package game.content.chompyHunting

import api.predef.*
import api.predef.ext.*
import game.content.chompyHunting.ChompyHunting.COOKED_CHOMPY
import game.content.chompyHunting.ChompyHunting.RAW_CHOMPY
import game.content.chompyHunting.ChompyQuest as Quest
import game.skill.Skills
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation

/**
 * The family's individual orders and the ogre spit north of Rantz.
 *
 * @author lare96
 */
object ChompyMeal {
    const val SPIT = 6895
    private const val RUINED = 2880

    /**
     * One pair of alternatives for each diner, stored in the quest details varp.
     *
     * @author lare96
     */
    private enum class Diner(val npc: Int, val who: String, val shift: Int, val first: Int, val second: Int) {
        RANTZ(Quest.RANTZ, "Rantz", 1, 1942, 1957),
        BUGS(Quest.BUGS, "Bugs", 2, 2128, 1965),
        FYCIE(Quest.FYCIE, "Fycie", 4, 1982, 1573);

        fun choice(plr: Player): Int {
            val value = Quest.flags(plr) shr shift
            return if (this == RANTZ) 1 + (value and 1) else value and 3
        }

        fun ingredient(plr: Player) = when (choice(plr)) {
            1 -> first
            2 -> second
            else -> null
        }
    }

    fun order(plr: Player, npc: Int): String {
        val diner = Diner.entries.first { it.npc == npc }
        if (diner.ingredient(plr) == null || diner == Diner.RANTZ && Quest.stage(plr) == Quest.KILLED) {
            val value = if (diner == Diner.RANTZ) rand(1) else rand(1, 2)
            Quest.mark(plr, value shl diner.shift)
        }
        return Item(requireNotNull(diner.ingredient(plr))).itemDef.name.lowercase()
    }

    fun orders(plr: Player) = Diner.entries.map {
        val id = it.ingredient(plr)
        if (id == null) "I need to ask " + it.who + "." else it.who + " wants " + Item(id).itemDef.name.lowercase() + "."
    }

    fun knows(plr: Player, npc: Int) = Diner.entries.first { it.npc == npc }.ingredient(plr) != null

    fun requested(plr: Player) = Diner.entries.mapNotNull { it.ingredient(plr) }

    fun roast(plr: Player) {
        if (plr.cooking.level < 30) {
            plr.sendMessage("You need a Cooking level of 30 to use the spit roast.")
            return
        }
        val requested = requested(plr)
        val family = Quest.stage(plr) in Quest.MEAL..Quest.COOKED
        val ingredients = Diner.entries.mapNotNull { diner ->
            val preferred = diner.ingredient(plr)
            listOfNotNull(preferred, diner.first, diner.second).firstOrNull { plr.inventory.contains(it) }
        }
        val exact = family && requested.size == 3 && ingredients == requested
        if (family && !exact) {
            val chat = plr.newDialogue().text("The family wants a particular seasoning.")
            orders(plr).forEach { chat.text(it) }
            chat.options("Cook it anyway.", { cook(it, ingredients) }, "I'll get what they asked for.", {}).open()
        } else cook(plr, ingredients)
    }

    private fun cook(plr: Player, ingredients: List<Int>) {
        val seasoned = ingredients.size == 3
        val recipe = if (seasoned) ingredients else emptyList()
        if (plr.cooking.level < 30 || !plr.inventory.contains(RAW_CHOMPY) ||
            !recipe.all { plr.inventory.contains(it) }) return
        plr.sendMessage("You carefully place the chompy bird on the spit-roast.")
        plr.animation(Animation(883))
        plr.lock(4) {
            val items = (recipe + RAW_CHOMPY).map { Item(it) }
            if (!plr.inventory.containsAll(items)) return@lock
            plr.inventory.removeAll(items)
            if (rand(Skills.successRate(200, 255, plr.cooking.level))) {
                plr.inventory.add(Item(if (seasoned) Quest.SEASONED else COOKED_CHOMPY))
                plr.cooking.addExperience(if (seasoned) 142.0 else 140.0)
                plr.sendMessage(if (seasoned) "You cook a seasoned chompy." else "You cook the chompy.")
                if (seasoned && recipe == requested(plr)) Quest.advance(plr, Quest.MEAL, Quest.COOKED)
            } else {
                plr.inventory.add(Item(RUINED))
                plr.sendMessage("You accidentally burn the chompy.")
            }
        }
    }
}
