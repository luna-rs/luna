package game.content.christmasCrisis

import game.content.christmasCrisis.ChristmasCrisis.Stage
import io.luna.game.event.impl.NpcClickEvent.NpcFirstClickEvent
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*
import io.luna.game.model.mob.interact.InteractionAction
import io.luna.game.model.mob.interact.InteractionActionListener
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import kotlin.random.Random

/**
 * Adds Christmas Crisis conversations to the talkable NPCs in Lumbridge.
 *
 * @author lare96
 */
internal object ChristmasCrisisLocals {
    private const val DONIE = 2238
    // The cache also spawns Donie at the northern farm. Only the Donie by the castle has the clue.
    private val DONIE_CASTLE_SPAWN = Position(3235, 3225, 0)
    private val LUMBRIDGE_TOWN = Area.of(3190, 3198, 3263, 3263, -1)

    private val otherReplies = listOf(
        listOf("Not sure, to be honest. I keep to myself."),
        listOf("I've been hearing digging noises lately.", "I couldn't tell you where they're coming from, though."),
        listOf("No, I don't know anything.")
    )

    fun wrapTalkTo(event: NpcFirstClickEvent, normal: List<InteractionActionListener>): List<InteractionActionListener> {
        if (!canAsk(event)) return normal

        val player = event.plr
        val npc = event.targetNpc
        val policy = normal.firstOrNull { it.policy.type != InteractionType.UNSPECIFIED }?.policy
            ?: InteractionPolicy.STANDARD_SIZE
        return listOf(InteractionActionListener(policy) {
            if (!canAsk(event)) {
                continueTalkTo(event, normal)
            } else {
                npc.interact(player)
                if (normal.isEmpty()) {
                    ask(player, npc)
                } else {
                    player.newDialogue().options(
                        "Talk about Anti-Santa's factory.", {
                            if (canAsk(event) && player.world.collisionManager.reached(player, npc, policy)) {
                                ask(player, npc)
                            }
                        },
                        "Talk about something else.", { continueTalkTo(event, normal) }
                    ).open()
                }
            }
        })
    }

    private fun canAsk(event: NpcFirstClickEvent): Boolean {
        val player = event.plr
        val npc = event.targetNpc
        if (!player.isAlive || npc.state != EntityState.ACTIVE || !npc.isAlive ||
            !LUMBRIDGE_TOWN.contains(npc.basePosition) || !LUMBRIDGE_TOWN.contains(npc.position) ||
            !npc.def().actions.firstOrNull().equals("Talk-to", ignoreCase = true)) return false
        val stage = ChristmasCrisis.stage(player)
        return stage == Stage.INVESTIGATE_LUMBRIDGE || stage == Stage.INVESTIGATE_CELLAR
    }

    private fun continueTalkTo(event: NpcFirstClickEvent, normal: List<InteractionActionListener>) {
        val player = event.plr
        val npc = event.targetNpc
        if (!player.isAlive || player.isLocked || npc.state != EntityState.ACTIVE || !npc.isAlive ||
            !player.position.isViewable(npc.position) || !player.controllers.checkEvent(event)) return
        player.overlays.closeWindows()
        player.submitAction(InteractionAction(player, normal.toMutableList(), npc, event))
    }

    private fun ask(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().player(QUIZZICAL, "Have you seen anything strange around here lately?")
        if (npc.baseId == DONIE && npc.basePosition == DONIE_CASTLE_SPAWN) {
            dialogue.npc(npc.id, WORRIED, "Yes! I've seen a strange man dressed like Santa hanging around here.")
                .npc(npc.id, WORRIED, "He yells at anyone who tries to go down into the Lumbridge Castle cellar.")
                .npc(npc.id, ANGRY, "I've complained to the duke plenty of times, but he doesn't care.")
                .npc(npc.id, WORRIED, "Once I saw him crawl under one of the cellar tables. He never came back out!")
                .npc(npc.id, SAD, "It was creepy. I was too scared to go and look.")
                .player(NEUTRAL, "Thanks, Donie. I appreciate the tip.")
                .then(ChristmasCrisis::learnAboutCellar)
        } else if (Random.nextInt(3) == 0) {
            dialogue.npc(npc.id, NEUTRAL, "You should ask Donie, right outside the castle grounds.",
                "She knows everything that goes on around here.")
        } else {
            dialogue.npc(npc.id, NEUTRAL, *otherReplies.random().toTypedArray())
        }
        dialogue.open()
    }
}
