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
    private val appraisal = if (kind == Kind.CERTERS) APPRAISALS.random() else null
    private var dialogue: DialogueQueue? = null
    private var preferredOption: String? = null
    private var age = 0
    private var finished = false
    private var hostile = false
    private var deathClaimed = false

    override val resumeKey get() = kind.name
    override val blocksNewEvents get() = !finished
    override val awaitingResponse get() = !finished && !isHyde
    internal val isHyde get() = kind == Kind.DR_JEKYLL && hostile

    init {
        npc.combat.isDisabled = true
        npc.interact(player)
        npc.navigator.follow(player)
        npc.speak(when (kind) {
            Kind.SANDWICH_LADY -> "Fresh food here, ${player.username}!"
            Kind.CAPN_HAND -> "${player.username}, a word before I set sail?"
            Kind.RICK_TURPENTINE -> "${player.username}, I've something for you."
            Kind.DR_JEKYLL -> "${player.username}, could you help with a remedy?"
            Kind.CERTERS -> "${player.username}, care to help identify a sample?"
            else -> error("Unsupported local visitor: $kind")
        })
    }

    override fun tick(): Boolean {
        if (finished || npc.state != EntityState.ACTIVE || npc.position.z != player.position.z) return false
        if (!npc.isAlive) return isHyde
        age++
        if (hostile && !npc.position.isWithinDistance(player.position, 9)) {
            RandomEvents.logOutcome(this, "escaped")
            return false
        }
        if (hostile) return age < 85
        if (!npc.position.isWithinDistance(player.position, 12)) return false
        if (age == 30) npc.speak("Have you got a moment, ${player.username}?")
        if (age < 60) return true
        if (kind == Kind.SANDWICH_LADY || kind == Kind.CERTERS) return false
        hostile = true
        npc.navigator.cancel()
        if (isHyde) {
            closeDialogue()
            npc.transform(HYDE_IDS.first + SkillGuardianRandomEvent.combatTier(player.combatLevel))
            npc.respawnTicks = -1
        }
        npc.combat.retreatPolicy = RetreatPolicy.NONE
        npc.combat.isDisabled = false
        npc.speak("I'll have your attention one way or another!")
        RandomEvents.beginHostile(this)
        return true
    }

    override fun talk(visitor: Player) {
        if (visitor !== player || !RandomEvents.owns(this) || !awaitingResponse) return
        when (kind) {
            Kind.SANDWICH_LADY -> {
                val (label, item) = checkNotNull(requestedSnack)
                offerChoice("Try the ${label.lowercase()}. Which one is it?", snacks.map { it.first }, label) { choice ->
                    if (choice == label) {
                        finish(listOf(Item(item)))
                        player.sendMessage("The Sandwich Lady hands you your snack.")
                    } else {
                        finish(emptyList(), "wrong choice")
                        player.sendMessage("The Sandwich Lady packs up her tray and leaves.")
                    }
                }
            }
            Kind.CERTERS -> {
                val (prompt, answer, options) = checkNotNull(appraisal)
                offerChoice(prompt, options.shuffled(), answer) { choice ->
                    finish(if (choice == answer) kind.rewards() else emptyList(),
                           if (choice == answer) "completed" else "wrong choice")
                    player.sendMessage(if (choice == answer) "The appraiser thanks you and pays for your help."
                                       else "The appraiser takes a closer look and packs up the sample.")
                }
            }
            Kind.DR_JEKYLL -> offerHerbTrade()
            else -> {
                finish(kind.rewards())
                player.sendMessage(if (kind == Kind.CAPN_HAND) "The captain shares a little of his cargo."
                                   else "Rick presses a small gift into your hands.")
            }
        }
    }

    private fun offerHerbTrade() {
        val herb = HERB_TRADES.firstOrNull { player.inventory.contains(it.herbId) }
        if (herb == null) {
            finish(emptyList(), "excused")
            player.sendMessage("Dr. Jekyll thanks you for stopping. He'll look for herbs elsewhere.")
            return
        }
        val trade = "Give a ${herb.label.lowercase()}."
        offerChoice("May I have a ${herb.label.lowercase()}? I have a potion to trade.",
                    listOf(trade, "Keep my herb."), trade) { choice ->
            if (choice != trade) {
                finish(emptyList(), "declined")
            } else if (player.inventory.remove(Item(herb.herbId))) {
                finish(listOf(Item(herb.potionId)))
                player.sendMessage("Dr. Jekyll takes your herb and gives you a potion.")
            } else {
                finish(emptyList(), "excused")
                player.sendMessage("Dr. Jekyll couldn't find the herb you offered.")
            }
        }
    }

    private fun offerChoice(prompt: String, options: List<String>, answer: String, choose: (String) -> Unit) {
        if (ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java))) return
        if (dialogue == null) age = age.coerceAtMost(45)
        preferredOption = answer
        player.newDialogue()
            .npc(npc.id, prompt)
            .options(options.map { label -> DialogueOption(label) { chooser ->
                if (chooser !== player || !RandomEvents.owns(this) || !awaitingResponse ||
                    !ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java)) ||
                    !npc.position.isWithinDistance(player.position, 2)) return@DialogueOption
                choose(label)
            } })
            .open()
        dialogue = player.dialogues
    }

    /**
     * Gives the bot the appropriate choice for this exact dialogue. The bot uses the normal option packet.
     */
    internal fun responseOption(page: DialogueInterface?): String? = preferredOption?.takeIf { ownsDialogue(page) }

    private fun ownsDialogue(page: DialogueInterface?): Boolean = dialogue?.owns(page) == true

    internal fun canAttack(other: Mob): Boolean = hostile && !finished && other === player &&
        RandomEvents.owns(this) && npc.combat.target === player && npc.state == EntityState.ACTIVE && npc.isAlive &&
        player.state == EntityState.ACTIVE && player.isAlive

    internal fun canFightHyde(other: Mob): Boolean = isHyde && !finished && !deathClaimed && other === player &&
        RandomEvents.owns(this) && npc.state == EntityState.ACTIVE && npc.isAlive && player.isAlive

    internal fun claimHydeDeath(killer: Mob?): Boolean {
        if (!isHyde || deathClaimed || killer !== player || npc.isAlive || !RandomEvents.owns(this)) return false
        deathClaimed = true
        RandomEvents.logOutcome(this, "defeated")
        return true
    }

    private fun finish(rewards: List<Item>, outcome: String = "completed") {
        finished = true
        npc.combat.target = null
        npc.navigator.cancel()
        RandomEvents.answered(this)
        RandomEvents.logOutcome(this, outcome)
        for (reward in rewards) {
            if (!player.inventory.add(reward)) world.addItem(reward, player.position, player)
        }
    }

    override fun close() {
        finished = true
        npc.combat.target = null
        npc.navigator.cancel()
        closeDialogue()
        if (npc.state != EntityState.INACTIVE) world.removeNpc(npc)
    }

    private fun closeDialogue() {
        if (ownsDialogue(player.overlays.getOverlay(DialogueInterface::class.java))) player.overlays.closeWindows()
    }

    companion object {
        val HYDE_IDS = 2541..2546

        private val SNACKS = listOf("Baguette" to 6961, "Triangle sandwich" to 6962, "Bread roll" to 6963,
                                   "Square sandwich" to 6965, "Chocolate bar" to 1973)
        private val APPRAISALS = listOf(
            Triple("Which of these gems is blue?", "Sapphire", listOf("Ruby", "Emerald", "Sapphire")),
            Triple("Which of these fish is usually caught with a lobster pot?", "Lobster", listOf("Trout", "Lobster", "Herring")),
            Triple("Which metal goes with copper to make bronze?", "Tin", listOf("Tin", "Silver", "Iron"))
        )
        private val HERB_TRADES = listOf(
            HerbTrade("Guam leaf", 249, 121),
            HerbTrade("Marrentill", 251, 175),
            HerbTrade("Tarromin", 253, 115),
            HerbTrade("Harralander", 255, 127)
        )

        /**
         * An identified herb exchanged for a three-dose potion.
         *
         * @author lare96
         */
        private data class HerbTrade(val label: String, val herbId: Int, val potionId: Int)
    }
}
