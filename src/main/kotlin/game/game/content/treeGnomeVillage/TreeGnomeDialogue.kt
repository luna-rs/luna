package game.content.treeGnomeVillage

import game.content.treeGnomeVillage.TreeGnomeVillage as Quest
import game.obj.entrances.Entrances
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.`object`.GameObject

/**
 * Native conversations and the ballista and ceremony scenes.
 *
 * @author lare96
 */
internal object TreeGnomeDialogue {
    fun king(player: Player) {
        player.newDialogue().npc(Quest.BOLREN, "Welcome, traveller. What can I do for you?")
            .options(Quest.QUEST, { story(it) }, Quest.REQUEST_AMULET, { Quest.giveAmulet(it) },
                "Nothing, thank you.", {}).open()
    }

    private fun story(player: Player) {
        when (Quest.stage(player)) {
            0 -> player.newDialogue().npc(Quest.BOLREN, "I am Bolren, king of the tree gnomes.",
                "I'm surprised you made it through our maze.")
                .npc(Quest.BOLREN, "My people are in grave danger.")
                .options(Quest.HELP, { explain(it) }, "I'll leave you to it then.", {}).open()
            Quest.STARTED, Quest.SPOKEN_MONTAI, Quest.GIVEN_LOGS, Quest.FIND_TRACKERS, Quest.FIRED ->
                player.newDialogue().npc(Quest.BOLREN, "The orb is being held at the battlefield north of the maze.").open()
            Quest.RECOVERED -> if (!player.inventory.contains(Quest.ORB)) {
                player.newDialogue().npc(Quest.BOLREN, "Please return the orb. We need it to survive.").open()
            } else {
                player.newDialogue().npc(Quest.BOLREN, "Oh my... The misery, the horror!")
                    .npc(Quest.BOLREN, "Khazard troops came in the night. They slaughtered many, even my wife.")
                    .npc(Quest.BOLREN, "They stole the remaining two orbs and headed north of the stronghold.")
                    .npc(Quest.BOLREN, "A warlord is carrying them.")
                    .options(Quest.RETURN_ORBS, { acceptReturn(it) }, "I'm sorry but I can't help.", {}).open()
            }
            Quest.RETURNED -> player.newDialogue().npc(Quest.BOLREN,
                "The warlord has taken the orbs north of the battlefield.").open()
            Quest.DEFEATED -> if (!player.inventory.contains(Quest.ORBS)) {
                player.newDialogue().npc(Quest.BOLREN, "Please bring back the orbs.").open()
            } else {
                player.newDialogue().npc(Quest.BOLREN, "You made it back! You've saved us!")
                    .npc(Quest.BOLREN, "We must begin the ceremony and pay our respects to the ancient tree.")
                    .then { ceremony(it) }.open()
            }
            else -> player.newDialogue().npc(Quest.BOLREN, "It's good to see you again, friend.").open()
        }
    }

    private fun explain(player: Player) {
        player.newDialogue().npc(Quest.BOLREN, "The Spirit Tree protects us with three sacred orbs.")
            .npc(Quest.BOLREN, "Many of our gnomes have fallen fighting the forces of General Khazard.")
            .npc(Quest.BOLREN, "In desperation we took an orb to the battlefield, where Khazard's troops seized it.")
            .npc(Quest.BOLREN, "Now we are defenceless. Would you retrieve it?")
            .options(Quest.ACCEPT, { acceptStart(it) }, "I'm sorry but I won't be involved.", {}).open()
    }

    private fun acceptStart(player: Player) {
        if (Quest.stage(player) != 0) return
        player.newDialogue().npc(Quest.BOLREN, "Thank you. Commander Montai is on the battlefield north of the maze.")
            .npc(Quest.BOLREN, "My assistant will guide you out. Good luck, friend.")
            .then { if (Quest.advance(it, 0, Quest.STARTED)) Quest.leaveMaze(it) }.open()
    }

    private fun acceptReturn(player: Player) {
        player.newDialogue().npc(Quest.BOLREN, "You are brave. I will safeguard this orb and pray for your return.")
            .then { Quest.returnOrb(it) }.openQueued()
    }

    fun montai(player: Player) {
        when (Quest.stage(player)) {
            0 -> player.newDialogue().npc(Quest.MONTAI, "I can't talk now. We're trying to win a battle here!").open()
            Quest.STARTED -> player.newDialogue().npc(Quest.MONTAI, "Excellent, we need all the help we can get.")
                .npc(Quest.MONTAI, "The orb is in the stronghold to the north. We must weaken their defences.")
                .npc(Quest.MONTAI, "First we need six normal logs for our battlements.")
                .options(Quest.GATHER, {
                    acceptOrder(it, Quest.STARTED, Quest.SPOKEN_MONTAI, "Bring me six normal logs as soon as you can.")
                }, "Sorry, I no longer want to be involved.", {}).open()
            Quest.SPOKEN_MONTAI -> if (player.inventory.computeAmountForId(Quest.LOGS) < 6) {
                player.newDialogue().npc(Quest.MONTAI, "We still need six loads of normal logs.").open()
            } else player.newDialogue().npc(Quest.MONTAI, "Have you brought the six loads of logs?")
                .then { Quest.handLogs(it) }.openQueued()
            Quest.GIVEN_LOGS -> player.newDialogue().npc(Quest.MONTAI, "The ballista can breach the stronghold walls.")
                .npc(Quest.MONTAI, "We need its firing coordinates. Three tracker gnomes are out on the battlefield.")
                .npc(Quest.MONTAI, "Find them and set the ballista for a direct hit.")
                .options("No, I've had enough of your battle.", {}, Quest.TRACK, {
                    acceptOrder(it, Quest.GIVEN_LOGS, Quest.FIND_TRACKERS,
                        "Thank you. Get the coordinates from all three trackers, then fire the ballista.")
                }).open()
            Quest.FIND_TRACKERS -> player.newDialogue().npc(Quest.MONTAI,
                "Get the coordinates from the trackers and fire the ballista.").open()
            Quest.FIRED -> player.newDialogue().npc(Quest.MONTAI, "You've breached the stronghold! Go and recover the orb.").open()
            Quest.RECOVERED -> player.newDialogue().npc(Quest.MONTAI, "Return the orb to the village as quickly as you can.").open()
            else -> player.newDialogue().npc(Quest.MONTAI, "Khazard's troops still won't give up. We'll hold them back.").open()
        }
    }

    private fun acceptOrder(player: Player, from: Int, to: Int, reply: String) {
        if (Quest.advance(player, from, to)) {
            player.newDialogue().npc(Quest.MONTAI, reply).openQueued()
        }
    }

    fun tracker(player: Player, id: Int) {
        if (Quest.stage(player) != Quest.FIND_TRACKERS) {
            player.newDialogue().npc(id, "I can't talk now, we're fighting a battle here.").open()
            return
        }
        val dialogue = player.newDialogue()
        when (id) {
            481 -> dialogue.npc(id, "I managed to get one coordinate, although it wasn't easy.")
                .npc(id, "The height coordinate is 4.")
            482 -> dialogue.npc(id, "They caught me spying and beat me, but I told them nothing!")
                .npc(id, "The y coordinate is 5. Now go before they find you!")
            483 -> dialogue.npc(id, "Monsters and demons, they're all around me!")
                .npc(id, "More than me, less than our feet.")
                .npc(id, "More than we, and Khazard's men are beat.")
        }
        dialogue.then { Quest.recordHint(it, id) }.open()
    }

    fun fire(player: Player, obj: GameObject) {
        when (Quest.stage(player)) {
            in 0 until Quest.FIND_TRACKERS -> player.sendMessage("The ballista is damaged. The gnomes are still repairing it.")
            Quest.FIND_TRACKERS -> player.newDialogue().text(Quest.BALLISTA_OPENING)
                .then { coordinate(it, obj, emptyList()) }.open()
            else -> player.sendMessage("The Khazard stronghold has already been breached.")
        }
    }

    private fun coordinate(player: Player, obj: GameObject, chosen: List<Int>) {
        if (Quest.stage(player) != Quest.FIND_TRACKERS) return
        if (chosen.size == 3) {
            obj.animate(730)
            val start = Position(2509, 3213)
            LocalProjectile.followPath(player.context).setSourcePosition(start).setTargetPosition(start.translate(0, 41))
                .setId(182).setStartHeight(23).setEndHeight(0).setTiming(0, 110).setInitialSlope(7).build().display()
            if (chosen == listOf(4, 3, 5)) {
                Quest.advance(player, Quest.FIND_TRACKERS, Quest.FIRED)
                player.sendMessage("The huge spear crashes into the stronghold and reduces the entrance to rubble!")
            } else player.sendMessage("The spear flies over the stronghold. You've missed the target.")
            return
        }
        val name = listOf("height", "x", "y")[chosen.size]
        player.newDialogue().options("0001", { coordinate(it, obj, chosen + 1) },
            "0002", { coordinate(it, obj, chosen + 2) }, "0003", { coordinate(it, obj, chosen + 3) },
            "0004", { coordinate(it, obj, chosen + 4) }, "0005", { coordinate(it, obj, chosen + 5) })
            .title("Enter the $name-coordinate of the stronghold").open()
    }

    private fun ceremony(player: Player) {
        if (Quest.stage(player) != Quest.DEFEATED || !player.inventory.contains(Quest.ORBS)) return
        val king = player.world.locator.findNpcs(Quest.king, 8) { it.id == Quest.BOLREN }.firstOrNull()
        val chanters = player.world.locator.findNpcs(Quest.king, 8) { it.id == 485 }
        fun chant(words: String) {
            chanters.forEach { it.animation(Animation(197)); it.speak(words) }
        }
        player.sendMessage("The gnomes begin to chant as King Bolren holds out the orbs.")
        Entrances.sequence(player, { chant("Su tana.") }, { chant("En tania.") }, { chant("Su tana.") },
            { chant("En tania.") }, { king?.animation(Animation(199)); king?.graphic(Graphic(79, 124, 0)) },
            null, null, {
                player.sendMessage("The orbs of protection come to rest in the ancient spirit tree.")
                Quest.finish(player)
            })
    }
}
