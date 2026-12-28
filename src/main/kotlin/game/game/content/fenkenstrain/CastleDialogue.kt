package game.content.fenkenstrain

import game.content.fenkenstrain.Fenkenstrain as Q
import api.predef.ext.*
import game.content.natureSpirit.NatureSpirit
import game.content.priestInPeril.PriestInPeril
import game.content.questRewards.QuestRewards
import game.content.quests.QuestGates
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player

/**
 * Conversations in Canifis and the castle. Each callback rechecks the state of the player making the choice.
 *
 * @author lare96
 */
object CastleDialogue {
    const val APPLY = "I've come about the job."
    const val CHARACTER = "Braindead."
    const val SKILL = "Grave-digging."
    const val BUY = "I'll pay 50 coins."
    const val BOOKS = "Which book shall I pull?"
    const val WEST = "The Joy of Gravedigging"
    const val EAST = "Handy Maggot Avoidance Techniques"
    const val KEY = "May I borrow the key to the shed?"
    const val FOLLOW = "Show me where you lost your head."
    const val HELP = "I'll put an end to his experiments."

    fun sign(p: Player) {
        if (Q.stage(p) == 0 && Q.canStart(p)) {
            Q.mark(p, Q.SIGN_READ)
            Q.advance(p, 0)
        }
        p.newDialogue().text(when {
            Q.stage(p) == 0 -> "I need Priest in Peril, The Restless Ghost, 20 Crafting and 25 Thieving."
            Q.stage(p) >= Q.STEAL -> "Someone has scrawled 'HELP!' across the notice."
            else -> "Wanted at the castle north-east of Canifis: a braindead servant. Grave-digging essential. Apply within."
        }).open()
    }

    fun doctor(p: Player, id: Int) {
        val stage = Q.stage(p)
        if ((id == Q.PRISONER) != (stage == Q.COMPLETE)) return
        if (!QuestGates.enabled() && p.isAlive && !Q.ownsRing(p) && QuestRewards.give(p, Q.RING)) {
            p.newDialogue().npc(1670, "Take this Ring of Charos. Wear it and the werewolves",
                "will think you're one of them.").open()
            return
        }
        if (stage == Q.NOTICE) {
            p.newDialogue().npc(1670, "An applicant? Let me see your qualifications.")
                .options(APPLY, { interview(it, false) }, "I've changed my mind.", {}).open()
            return
        }
        Q.deliver(p)
        val d = p.newDialogue()
        when (Q.stage(p)) {
            0 -> d.npc(1670, "If you're after work, read my notice in Canifis.")
            Q.PARTS -> d.npc(1670, "I need arms, legs, a torso and a head. Bring them as you find them.",
                "A head without a brain is no use to me. Try the inn in Canifis.")
                .npc(1670, "My upstairs books hide the way to the experiments.",
                    "Try the books on gravedigging and avoiding maggots.")
            Q.STITCH -> d.npc(1670, "Now to stitch them together. I'll need a needle and five lots of thread.",
                "Check your journal for what I still need.")
            Q.REPAIR -> d.npc(1670, "The lightning conductor on the south roof needs a new silver tip.",
                "The mould disappeared up the chimney in the west bedroom.")
                .npc(1670, "Ask the gardener for a brush. Use wire to attach three canes to it.",
                    "Cast the new tip at a furnace and take a hammer to the roof.")
            Q.ALIVE, Q.TOWER -> d.npc(1670, "It lives! It knew my name. I locked it in the north tower.",
                "Take this key and destroy it before it gets out!")
                .then {
                    if (Q.stage(it) in Q.ALIVE..Q.TOWER) {
                        if (!Q.has(it, Q.TOWER_OPEN)) Q.collect(it, Q.TOWER_KEY)
                        if (Q.has(it, Q.TOWER_OPEN) || Q.TOWER_KEY in it.inventory) Q.advance(it, Q.ALIVE)
                    }
                }
            Q.STEAL -> d.npc(1670, "Why are you looking at my hands? Get back up that tower!")
            else -> d.npc(1670, "Locked in my own tower! My experiments are over. Are you satisfied?")
        }
        d.open()
    }

    private fun interview(p: Player, second: Boolean) {
        if (Q.stage(p) != Q.NOTICE) return
        val question = if (second) "What is your best skill?" else "Describe yourself in one word."
        val wrong: (Player) -> Unit = { it.newDialogue().npc(1670, "Quite unsuitable. Next!").open() }
        val right: (Player) -> Unit = {
            if (!second) interview(it, true)
            else if (Q.stage(it) == Q.NOTICE && Q.canStart(it)) {
                Q.advance(it, Q.NOTICE)
                doctor(it, Q.DOCTOR)
            }
        }
        p.newDialogue().npc(1670, question)
            .options(if (second) "Cooking." else "Stunning.", wrong,
                if (second) "Magic." else "Breathtaking.", wrong,
                if (second) SKILL else CHARACTER, right).open()
    }

    fun book(p: Player, east: Boolean) {
        if (Q.stage(p) != Q.PARTS) return p.sendMessage("You find some rather dusty books.")
        val pull: (Player) -> Unit = {
            if (Q.stage(it) == Q.PARTS && !Q.has(it, Q.MEMORIAL) && !PriestInPeril.owns(it, Q.STAR)) {
                Q.collect(it, if (east) 4187 else 4188)
            }
        }
        val read: (Player) -> Unit = { it.sendMessage("A margin note mentions a star-shaped recess in the memorial.") }
        p.newDialogue().text(BOOKS).options(if (east) EAST else WEST, pull,
            if (east) "Human Taxidermy for Beginners" else "Chimney Sweeping on a Budget", read,
            "Leave the books alone.", {}).open()
    }

    fun brain(p: Player) {
        p.newDialogue().npc(1042, "That's a pickled brain. Best in the house. Fifty coins.")
            .options(BUY, {
                when {
                    !Q.needs(it, Q.HEAD) || PriestInPeril.owns(it, Q.BRAIN) || PriestInPeril.owns(it, Q.HEAD) ->
                        it.sendMessage("You have no use for another brain.")
                    it.inventory.computeAmountForId(995) < 50 -> it.sendMessage("You need 50 coins.")
                    it.inventory.computeRemainingSize() == 0 && it.inventory.computeAmountForId(995) > 50 ->
                        it.sendMessage("Make room for the brain first.")
                    it.inventory.removeExactly(Item(995, 50)) -> it.inventory.add(Item(Q.BRAIN))
                }
            }, "I think I'll pass.", {}).open()
    }

    fun gardener(p: Player) {
        if (Q.stage(p) !in Q.PARTS..Q.COMPLETE) return p.sendMessage("The ghost is busy pruning the roses.")
        if (!NatureSpirit.ghostSpeak(p)) return p.sendMessage("The ghost makes a muffled gurgling noise.")
        p.newDialogue().npc(1675, "It's hard to see what I'm pruning these days.")
            .options(FOLLOW, {
                if (Q.stage(it) == Q.PARTS && NatureSpirit.ghostSpeak(it)) {
                    it.sendMessage("The ghost points south-east, towards the grave of Ed Lestwit.")
                    Q.mark(it, Q.GARDENER_MET)
                    GardenerGuide.start(it)
                }
            }, KEY, {
                if (Q.stage(it) == Q.REPAIR && NatureSpirit.ghostSpeak(it) && !Q.has(it, Q.SHED_OPEN)) {
                    Q.collect(it, Q.SHED_KEY)
                } else it.sendMessage("The gardener only lends the key to servants on repair duty.")
            }, "What happened to you?", {
                it.newDialogue().npc(1675, "I caught the doctor digging up my master's grave.",
                    "He's been using my head as a paperweight ever since.").open()
            }).open()
    }

    fun monster(p: Player) {
        if (Q.stage(p) != Q.TOWER || !Q.has(p, Q.TOWER_OPEN)) return
        p.newDialogue().npc(1673, "Please, don't strike. I remember this castle. I was its lord, Rologarth.")
            .npc(1673, "Fenkenstrain murdered us and sold our flesh to the werewolves.",
                "His ring lets him pass for one of them. Take it and he loses his protection.")
            .options(HELP, { Q.advance(it, Q.TOWER) }, "I need time to think.", {}).open()
    }
}
