package game.content.christmasCrisis

import game.content.christmasCrisis.ChristmasCrisis.Stage
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.mob.dialogue.Expression.*

/**
 * The pre-factory confrontation, its private opponent, and the return visit to Anti-Santa.
 *
 * @author lare96
 */
internal object ChristmasConfrontation {
    const val SPEAKER = 3855
    const val FIGHTER = 3856
    val playerTile = Position(3726, 4444)
    val actorTile = Position(3728, 4444)

    fun show(player: Player, actor: Actor) {
        if (ChristmasCrisis.stage(player) != Stage.CONFRONT_ANTI_SANTA) return
        actor.face(player.position)
        player.face(actor.position)
        val dialogue = player.newDialogue()
            .npc(actor.id, ANGRY, "So you're the one Santa sent to spoil my plans?")
            .player(NEUTRAL, "...")
            .npc(actor.id, ANGRY, "He can send whoever he likes. I'll die before I let him stop me!")
        if (!BatteredJournal.hasRead(player)) {
            dialogue.then {
                if (ChristmasCrisis.stage(it) == Stage.CONFRONT_ANTI_SANTA && ChristmasFactory.isQuestFactory(it)) {
                    ChristmasCrisis.advance(it, Stage.FIGHT_ANTI_SANTA)
                }
            }.open()
            return
        }
        dialogue.player(WORRIED, "Wait. I read your journal. I think I know how you feel.")
            .npc(actor.id, HAPPY, "I knew I couldn't be the only one!")
            .player(ANGRY, "He sent me down here without so much as a thank-you.",
                "And I didn't get a RuneStation 5 last year either.")
            .npc(actor.id, SHOCKED, "The travesty!")
            .npc(actor.id, NEUTRAL, "Well, if I was Santa you definitely would've gotten a RuneStation 5.")
            .player(QUIZZICAL, "Really? Are you still going to fight me?")
            .npc(actor.id, NEUTRAL, "Why would I? Sounds like Santa's given us both a raw deal.")
            .npc(actor.id, QUIZZICAL, "Now that we're... friends, how about helping me take over Christmas?")
            .player(NEUTRAL, "Well... what choice have I got? What do you need?")
        if (ChristmasEnding.hasDiscoveredSecret(player)) {
            dialogue.npc(actor.id, NEUTRAL, "Take the Christmas secret you got and bring it to Aggie",
                "with six pieces of silk. She'll make a forgery.")
        } else {
            dialogue.npc(actor.id, NEUTRAL, "I'll shut down the factory and give you the Christmas secret.",
                "Take it to Aggie with six pieces of silk. She'll make a forgery.")
        }
        dialogue.npc(actor.id, NEUTRAL, "Give Santa the forgery. Let him think Christmas is saved.")
            .player(NEUTRAL, "All right. I'll come back once I've given Santa the fake.")
            .then {
                if (ChristmasCrisis.stage(it) == Stage.CONFRONT_ANTI_SANTA && ChristmasFactory.isQuestFactory(it)) {
                    ChristmasCrisis.advance(it, Stage.ALLIED_WITH_ANTI_SANTA)
                    ChristmasFactory.cutPower(it)
                    if (!ChristmasEnding.hasDiscoveredSecret(it)) offerSecret(it, actor)
                }
            }.open()
    }

    fun talk(player: Player, npc: Npc) {
        val actor = npc as? Actor ?: return
        if (actor.owner !== player || !ChristmasFactory.isQuestFactory(player)) return
        when (ChristmasCrisis.stage(player)) {
            Stage.ALLIED_WITH_ANTI_SANTA -> {
                if (ChristmasEnding.hasGivenOriginalToAggie(player)) {
                    player.newDialogue().npc(actor.id, NEUTRAL, "Give Santa the forgery. Let him think Christmas is saved.").open()
                } else if (!player.inventory.contains(ChristmasEnding.SECRET) && !player.bank.contains(ChristmasEnding.SECRET)) {
                    offerSecret(player, actor)
                } else {
                    player.newDialogue()
                        .npc(actor.id, NEUTRAL, "Take the Christmas secret and six pieces of silk to Aggie.")
                        .npc(actor.id, NEUTRAL, "Give Santa the forgery she makes and come back to me.").open()
                }
            }
            Stage.FORGERY_DELIVERED -> ChristmasEnding.finishAntiSanta(player, actor)
            else -> Unit
        }
    }

    private fun offerSecret(player: Player, actor: Actor) {
        player.newDialogue()
            .npc(actor.id, NEUTRAL, "Here, take the secret.")
            .then {
                if (ChristmasCrisis.stage(it) == Stage.ALLIED_WITH_ANTI_SANTA && ChristmasFactory.isQuestFactory(it)) {
                    ChristmasEnding.giveSecret(it, "Anti-Santa gives you the Christmas secret.")
                }
            }.open()
    }

    fun defeated(victim: Mob, source: Mob?) {
        val actor = victim as? Actor ?: return
        val player = actor.owner
        if (source !== player || !ChristmasFactory.isQuestFactory(player) ||
            ChristmasCrisis.stage(player) != Stage.FIGHT_ANTI_SANTA) return
        ChristmasCrisis.advance(player, Stage.DEFEATED_ANTI_SANTA)
        player.sendMessage("You defeat Anti-Santa.")
    }

    /**
     * Uses the approved Anti-Santa appearance in both states. Only the combat form can fight its owner.
     *
     * @author lare96
     */
    internal class Actor(val owner: Player, id: Int, tile: Position) :
        Npc(owner.context, id, tile), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean = id == FIGHTER && opponent === owner &&
            owner.state == EntityState.ACTIVE && ChristmasFactory.connected(owner) &&
            ChristmasFactory.isQuestFactory(owner) && ChristmasCrisis.stage(owner) == Stage.FIGHT_ANTI_SANTA
    }
}
