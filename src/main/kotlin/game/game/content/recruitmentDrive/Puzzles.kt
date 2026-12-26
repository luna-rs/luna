package game.content.recruitmentDrive

import io.luna.game.model.Position
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp

/**
 * The bank opposite the recruit must be safe after every trip, including a return trip.
 *
 * @author lare96
 */
class Crossing {
    private var left = 0
    private var carried = 0
    var west = false
        private set
    var trips = 0
        private set

    fun click(s: TrialSession, id: Int) {
        val p = s.player
        if (id == 7286 || id == 7287) {
            if ((id == 7287) != west) return
            val unattended = (if (west) left else 7 xor left) and carried.inv()
            if (unattended and 2 != 0 && unattended and 5 != 0) {
                s.fail("You left a hungry animal with its dinner.")
                return
            }
            west = !west
            trips++
            p.move(s.tile(Position(if (west) 2476 else 2484, 4972)))
            p.sendMessage("You cross the bridge carefully.")
            return
        }
        // The grain starts on an even object ID, unlike the fox and chicken.
        val onWestBank = id == 7276 || id == 7280 || id == 7283
        if (onWestBank != west) return
        val load = when (id) {
            7275, 7276 -> 1
            7279, 7280 -> 2
            7282, 7283 -> 4
            else -> return
        }
        if (carried != 0 || (left and load != 0) != west) return
        carried = load
        show(s)
        p.sendMessage("You pick up the ${cargo()}. Use Drop to set it down on this bank.")
        p.inventory.add(io.luna.game.model.item.Item(cargoId()))
    }

    fun putDown(s: TrialSession, id: Int) {
        if (carried == 0 || id != cargoId() || !s.player.inventory.remove(io.luna.game.model.item.Item(id))) return
        left = if (west) left or carried else left and carried.inv()
        s.player.sendMessage("You set down the ${cargo()}.")
        carried = 0
        show(s)
        if (left == 7 && west) s.pass()
    }

    private fun cargo() = when (carried) {
        1 -> "fox"
        2 -> "chicken"
        else -> "grain"
    }

    private fun cargoId() = when (carried) {
        1 -> 5608
        2 -> 5609
        else -> 5607
    }

    private fun show(s: TrialSession) {
        var bits = 0
        for (i in 0..2) {
            val load = 1 shl i
            val status = when {
                carried == load -> 1
                left and load != 0 -> 8
                else -> 0
            }
            bits = bits or (status shl (7 * i))
        }
        s.player.varpManager.setAndSendValue(PersistentVarp.RECRUITMENT_ROOM, bits)
    }
}

/**
 * A question and the choices shown by Ms. Hynn Terprett.
 *
 * @author lare96
 */
data class Riddle(val clue: String, val choices: List<String>, val answer: String)

/**
 * Trial prompts and the four wheels on Sir Ren's door.
 *
 * @author lare96
 */
object Riddles {
    // For each native missing-statue setting, the base object that appears when the setting clears.
    val statues = listOf(7295, 7294, 7293, 7292, 7291, 7290, 7299, 7300, 7301, 7298, 7297, 7296)
    val poems = listOf(
        listOf("Beneath my helm I hide a grin.", "I flash my teeth as you draw near.",
            "Take care when reaching further in.", "Even a hound knows what to fear."),
        listOf("Far from the sun I roam.", "In silver scales I gleam.",
            "Salt or fresh, I call it home.", "Hunt me with a hook in a stream."),
        listOf("Look to the end of every race.", "All others got there first.",
            "Somebody has to take this place.", "The slowest or the worst."),
        listOf("Many a hunter brings me back.", "Even a wolf desires a share.",
            "At supper I fill what you lack.", "The butcher has me on display."),
        listOf("Rattling on a window pane,", "A thousand drops are falling.",
            "In a cloud I form again.", "Now hear the thunder calling."),
        listOf("Though I run, I have no feet.", "I leave a trace on every face.",
            "Measure me by every beat.", "Even kings must keep my pace.")
    )
    val questions = listOf(
        Riddle("Multiply the finger counts of every creature's left hand. A snake is included. What is the product?",
            listOf("Zero", "Five", "A million", "Ten"), "Zero"),
        Riddle("Only one of these four claims is true. How many claims are false?",
            listOf("One is false", "Two are false", "Three are false", "Four are false"), "Three are false"),
        Riddle("A father is four times his daughter's age. In twenty years he'll be twice her age. How old is she now?",
            listOf("Five", "Ten", "Fifteen", "Twenty"), "Ten"),
        Riddle("You must choose a danger. The wolves have had no food for three months. Which do you face?",
            listOf("A lake of acid", "A bonfire", "Starving wolves", "A high fall"), "Starving wolves"),
        Riddle("Four buckets cool to the temperatures below. Which one can form ice to support a stone?",
            listOf("32 F", "33 F", "34 F", "35 F"), "32 F")
    )

    fun ask(s: TrialSession) {
        val q = s.question
        fun choose(index: Int) {
            if (TrialSession.current(s.player) !== s || s.room != Trial.RIDDLE || s.passed) return
            if (q.choices[index] == q.answer) s.pass() else s.fail("That answer won't do. Try again with Sir Tiffy.")
        }
        s.player.newDialogue().npc(s.room.examiner, q.clue)
            .options(q.choices[0], { choose(0) }, q.choices[1], { choose(1) },
                q.choices[2], { choose(2) }, q.choices[3], { choose(3) }).open()
    }

    fun open(s: TrialSession, slot: Int = 0) {
        if (TrialSession.current(s.player) !== s || s.room != Trial.LOCK || s.passed) return
        val label = s.lock.mapIndexed { i, letter -> if (i == slot) "[$letter]" else " $letter " }.joinToString(" ")
        s.player.newDialogue().options("Next letter   $label", { turn(s, slot, 1) },
            "Previous letter", { turn(s, slot, 25) },
            "Move to next wheel", { open(s, (slot + 1) % 4) },
            "Try the lock", {
                if (TrialSession.current(it) === s && s.room == Trial.LOCK && !s.passed) {
                    if (s.lock.concatToString() == s.poem.map { line -> line.first() }.joinToString("")) s.pass()
                    else s.fail("The lock jams. That was the wrong combination.")
                }
            }).open()
    }

    private fun turn(s: TrialSession, slot: Int, amount: Int) {
        s.lock[slot] = 'A' + ((s.lock[slot] - 'A' + amount) % 26)
        open(s, slot)
    }
}
