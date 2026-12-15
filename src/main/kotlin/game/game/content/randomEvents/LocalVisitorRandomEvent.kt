package game.content.randomEvents

import api.predef.ext.addItem
import api.predef.ext.removeNpc
import api.predef.world
import game.content.randomEvents.RandomEvents.Kind
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueue
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * An owner-bound visit with a short conversation or an on-the-spot food choice. Armed visitors
 * give the owner time to answer, then attack briefly if ignored and leave if the owner gets away.
 *
 * @author lare96
 */
internal class LocalVisitorRandomEvent(
    override val player: Player,
    override val npc: Npc,
    val kind: Kind
) : RandomEventEncounter {
    private val snacks = if (kind == Kind.SANDWICH_LADY) SNACKS.shuffled() else emptyList()
    private val requestedSnack = snacks.randomOrNull()
    private var dialogue: DialogueQueue? = null
    private var age = 0
    private var finished = false
    private var hostile = false

    override val resumeKey get() = kind.name
    override val blocksNewEvents get() = !finished
    override val awaitingResponse get() = !finished

    init {
        npc.combat.isDisabled = true
        npc.interact(player)
        npc.navigator.follow(player)
        npc.speak(when (kind) {
            Kind.SANDWICH_LADY -> "Fresh food here, ${player.username}!"
            Kind.CAPN_HAND -> "${player.username}, a word before I set sail?"
            Kind.RICK_TURPENTINE -> "${player.username}, I've something for you."
            else -> error("Unsupported local visitor: $kind")
        })
    }

    override fun tick(): Boolean {
        if (finished || npc.state != EntityState.ACTIVE || !npc.isAlive ||
            npc.position.z != player.position.z) return false
        age++
        if (hostile && !npc.position.isWithinDistance(player.position, 9)) {
            RandomEvents.logOutcome(this, "escaped")
            return false
        }
        if (hostile) return age < 85
        if (!npc.position.isWithinDistance(player.position, 12)) return false
        if (age == 30) npc.speak("Have you got a moment, ${player.username}?")
        if (age < 60) return true
        if (requestedSnack != null) return false
        hostile = true
        npc.navigator.cancel()
        npc.combat.retreatPolicy = RetreatPolicy.NONE
        npc.combat.isDisabled = false
        npc.speak("I'll have your attention one way or another!")
        RandomEvents.beginHostile(this)
        return true
    }

    override fun talk(visitor: Player) {
        if (visitor !== player || !RandomEvents.owns(this) || !awaitingResponse) return
        val snack = requestedSnack
        if (snack == null) {
            finish(kind.rewards())
            player.sendMessage(if (kind == Kind.CAPN_HAND) "The captain shares a little of his cargo."
                               else "Rick presses a small gift into your hands.")
            return
        }
        if (ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java))) return
        if (dialogue == null) age = age.coerceAtMost(45)
        player.newDialogue()
            .npc(npc.id, "Try the ${snack.first.lowercase()}. Which one is it?")
            .options(snacks.map { (label, id) -> DialogueOption(label) { chooser ->
                if (chooser !== player || !RandomEvents.owns(this) || !awaitingResponse ||
                    !ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java)) ||
                    !npc.position.isWithinDistance(player.position, 2)) return@DialogueOption
                if (id == snack.second) {
                    finish(listOf(Item(id)))
                    player.sendMessage("The Sandwich Lady hands you your snack.")
                } else {
                    finish(emptyList())
                    player.sendMessage("The Sandwich Lady packs up her tray and leaves.")
                }
            } })
            .open()
        dialogue = player.dialogues
    }

    /**
     * Gives the bot the spoken choice for this exact dialogue. The bot answers through the normal option packet.
     */
    internal fun snackAnswer(page: DialogueInterface?): String? = requestedSnack?.first?.takeIf { ownsDialogue(page) }

    private fun ownsDialogue(page: DialogueInterface?): Boolean = dialogue?.owns(page) == true

    internal fun canAttack(other: Mob): Boolean = hostile && !finished && other === player &&
        RandomEvents.owns(this) && npc.combat.target === player && npc.state == EntityState.ACTIVE && npc.isAlive &&
        player.state == EntityState.ACTIVE && player.isAlive

    private fun finish(rewards: List<Item>) {
        finished = true
        npc.combat.target = null
        npc.navigator.cancel()
        RandomEvents.answered(this)
        RandomEvents.logOutcome(this, if (rewards.isEmpty()) "wrong choice" else "completed")
        for (reward in rewards) {
            if (!player.inventory.add(reward)) world.addItem(reward, player.position, player)
        }
    }

    override fun close() {
        finished = true
        npc.combat.target = null
        npc.navigator.cancel()
        if (ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java))) player.overlays.closeWindows()
        if (npc.state != EntityState.INACTIVE) world.removeNpc(npc)
    }

    companion object {
        private val SNACKS = listOf("Baguette" to 6961, "Triangle sandwich" to 6962, "Bread roll" to 6963,
                                   "Square sandwich" to 6965, "Chocolate bar" to 1973)
    }
}
