package game.content.fightArena

import api.predef.ext.*
import game.content.fightArena.FightArena as Quest
import game.obj.entrances.Entrances
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * The Servils, the prison and Khazard's challenge.
 *
 * @author lare96
 */
object ArenaDialogue {
    const val HELP = "Can I help you?"
    const val RELEASE = "Let the Servils go!"
    const val FIGHT = "I'll fight you."
    const val LEAVE = "I'm leaving with the Servils."
    val jail = Position(2605, 3141)
    val entrance = Position(2604, 3152)

    internal fun near(player: Player, npc: Npc) = player.isAlive && npc.isAlive &&
        npc.state == EntityState.ACTIVE && player.position.isWithinDistance(npc.position, 4)

    internal fun lady(player: Player, npc: Npc) {
        when (Quest.stage(player)) {
            0 -> player.newDialogue().npc(npc.id, "General Khazard has taken my son and husband!")
                .options(HELP, {
                    it.newDialogue().npc(npc.id, "Please find Jeremy. He's in the cells east of the arena.")
                        .npc(npc.id, "His father Justin has been taken to fight. Please save them both!")
                        .then { rescuer ->
                            if (near(rescuer, npc)) Quest.advance(rescuer, 0, Quest.STARTED)
                        }.open()
                }, "I hope they get out safely.", { }).open()
            Quest.FREE, Quest.GENERAL_DEAD -> player.newDialogue()
                .npc(npc.id, "Jeremy and Justin have come home! I can hardly believe it.")
                .npc(npc.id, "Please take this reward for saving my family.")
                .then { if (near(it, npc)) Quest.reward(it) }.open()
            Quest.COMPLETE, Quest.VICTORIOUS -> player.newDialogue()
                .npc(npc.id, "We are together again thanks to you.").open()
            else -> player.newDialogue().npc(npc.id, "Please hurry. My family is still in Khazard's hands.").open()
        }
    }

    internal fun jeremy(player: Player, npc: Npc) {
        val stage = Quest.stage(player)
        val dialogue = player.newDialogue()
        if (npc.id == Quest.JEREMY) {
            dialogue.npc(npc.id, when {
                stage >= Quest.RESCUED -> "Jeremy has already left his cell."
                player.inventory.contains(Quest.KEYS) -> "Use the keys on my cell gate! Dad is in the arena!"
                else -> "Please help us! The guard at the end of the corridor carries the keys."
            })
        } else when (stage) {
            Quest.OGRE_DEAD -> dialogue.npc(npc.id, "You saved my dad! Look out, the General's coming!")
                .npc(Quest.GENERAL, "You have won the honour of fighting for me.")
                .npc(Quest.GENERAL, "Guards! Take our new fighter to the cells.")
                .then {
                    if (near(it, npc) && ArenaFights.inside(it) && Quest.advance(it, stage, Quest.JAILED)) {
                        Entrances.travel(it, jail, "The guards march you to jail.")
                    }
                }
            Quest.RESCUED, Quest.SCORPION_DEAD -> dialogue.npc(npc.id, "Watch out behind you!")
                .then { if (near(it, npc)) ArenaFights.resume(it) }
            else -> dialogue.npc(npc.id, "My father and I just want to go home.")
        }
        dialogue.open()
    }

    internal fun hengrad(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().npc(npc.id, "I was taken as a child. I've spent my life fighting here.")
        if (Quest.stage(player) == Quest.JAILED) {
            dialogue.npc(npc.id, "Quiet! The guard's coming. You're next in the arena!")
                .then {
                    if (near(it, npc) && Quest.stage(it) == Quest.JAILED) enter(it)
                }
        }
        dialogue.open()
    }

    internal fun enter(player: Player) {
        Entrances.travel(player, entrance, "The guards lead you into the arena.") { ArenaFights.resume(it) }
    }

    internal fun general(player: Player, npc: Npc) {
        val dialogue = player.newDialogue()
        if (!ArenaFights.inside(player) || npc.z != 0) {
            dialogue.npc(npc.id, "I decide who fights here.")
        } else when (Quest.stage(player)) {
            Quest.BOUNCER_DEAD -> dialogue.npc(npc.id, "Bouncer! You've killed my faithful hound!")
                .options(RELEASE, {
                    if (near(it, npc) && ArenaFights.inside(it) && Quest.advance(it, Quest.BOUNCER_DEAD, Quest.FREE)) {
                        it.newDialogue().npc(npc.id, "The Servils can go. Now face me yourself!")
                            .options(FIGHT, { fighter -> ArenaFights.resume(fighter) },
                                LEAVE, { fighter -> fighter.sendMessage("The Servils have escaped. Return to Lady Servil.") })
                            .open()
                    }
                }, "I'll come back.", { })
            Quest.FREE -> dialogue.npc(npc.id, "Will you face me?").options(FIGHT, {
                if (near(it, npc)) ArenaFights.resume(it)
            }, LEAVE, { })
            else -> dialogue.npc(npc.id, "The crowds are waiting for a fight!")
        }
        dialogue.open()
    }
}
