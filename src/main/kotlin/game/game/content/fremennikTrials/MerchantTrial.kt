package game.content.fremennikTrials

import game.content.fremennikTrials.FremennikTrials.Trial
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.game.model.mob.dialogue.DialogueUtils

/**
 * Sigmund's chain of requests, followed in reverse to exchange Askeladden's promise for the rare flower.
 *
 * @author lare96
 */
object MerchantTrial {
    const val SIGMUND = 1282
    const val ASKELADDEN = 1295
    const val OPTION = "Ask about the Merchant's trial"
    const val ACCEPT = "Yes, I'll find the flower."
    const val PAY = "Pay 5,000 coins."
    const val COST = 5000
    const val PROMISE = 3709
    const val FLOWER = 3698
    const val ASKELADDEN_STAGE = 13

    /**
     * Each request's source, the item requested in exchange, and the item it pays.
     *
     * @author lare96
     */
    enum class Exchange(val npc: Int, val wants: Int, val gives: Int, val request: String) {
        SAILOR(1304, 3699, FLOWER, "A romantic ballad from Olaf would help me court the woman I love."),
        OLAF(1269, 3700, 3699, "Yrsa could make me some boots. Find me a pair and I'll write that ballad."),
        YRSA(1301, 3708, 3700, "I need Brundt to promise to lower the taxes I pay on my goods."),
        BRUNDT(1294, 3701, 3708, "Bring me Sigli's map so the whole tribe can use his hunting grounds."),
        SIGLI(1281, 3702, 3701, "I need a custom bowstring from Skulgrimen before I part with my map."),
        SKULGRIMEN(1303, 3703, 3702, "Bring me the rare fish the fisherman caught. I want it for my wall."),
        FISHERMAN(1302, 3704, 3703, "Ask Swensen for a map of the best deep-sea fishing spots."),
        SWENSEN(1283, 3705, 3704, "I need a weather forecast from Peer before I can chart those waters."),
        PEER(1288, 3710, 3705, "I need a warrior like Thorvald to act as my bodyguard."),
        THORVALD(1289, 3706, 3710, "Manni has a token that will get me a place at the champions' table."),
        MANNI(1286, 3707, 3706, "If you can get me Thora's legendary cocktail, I'll give you my token."),
        THORA(1300, PROMISE, 3707, "Bring me a written promise from Askeladden to keep out of the longhall.");

        val discoveryStage: Int get() = ordinal + 1
    }

    val tradeGoods: Set<Int> = Exchange.entries.mapTo(mutableSetOf(PROMISE)) { it.gives }
    private val trades = Exchange.entries.associateBy { it.npc }
    private val cost = Item(995, COST)

    fun stage(player: Player): Int = FremennikTrials.trialStage(player, Trial.SIGMUND)

    fun option(player: Player, npc: Int): DialogueOption? {
        if (!FremennikTrials.active(player)) return null
        if (npc != SIGMUND && (stage(player) !in 1..ASKELADDEN_STAGE || npc !in trades && npc != ASKELADDEN)) return null
        return DialogueOption(OPTION) { talk(it, npc) }
    }

    fun menu(player: Player, npc: Int, vararg choices: DialogueOption): List<DialogueOption> =
        choices.toList() + listOfNotNull(option(player, npc))

    internal fun hint(player: Player): String? {
        val stage = stage(player)
        if (stage !in 1..ASKELADDEN_STAGE) return null
        if (tradeGoods.any { owns(player, it) }) return "I should exchange my trade goods for the rare flower."
        return if (stage == ASKELADDEN_STAGE) "Thora wants a written promise from Askeladden."
        else "I should ask around Rellekka for the next trade."
    }

    private fun talk(player: Player, npc: Int) {
        if (!FremennikTrials.active(player)) return
        val stage = stage(player)
        if (npc == SIGMUND) {
            talkToSigmund(player, stage)
            return
        }
        if (stage !in 1..ASKELADDEN_STAGE) return
        if (npc == ASKELADDEN) {
            if (stage == ASKELADDEN_STAGE) promise(player)
            else player.newDialogue().npc(ASKELADDEN, "I don't have anything to trade just now.").open()
            return
        }
        val trade = trades[npc] ?: return
        val dialogue = player.newDialogue()
        when {
            player.inventory.contains(trade.wants) && stage >= trade.discoveryStage && !owns(player, trade.gives) -> {
                val received = Item(trade.gives)
                dialogue.npc(npc, "You've got it! Here's what I promised you.")
                    .then {
                        if (FremennikTrials.active(it) && stage(it) in trade.discoveryStage..ASKELADDEN_STAGE &&
                            !owns(it, received.id) && it.inventory.remove(trade.wants)) {
                            it.inventory.add(received)
                            it.sendMessage("You receive ${received.itemDef.name.lowercase()}.")
                        }
                    }
            }
            stage == trade.discoveryStage -> dialogue.npc(npc, *DialogueUtils.splitChatLines(trade.request))
                .then { FremennikTrials.advanceTrial(it, Trial.SIGMUND, stage, stage + 1) }
            stage == trade.discoveryStage + 1 -> dialogue.npc(npc, *DialogueUtils.splitChatLines(trade.request))
            else -> dialogue.npc(npc, "I'm afraid I can't help you with that trade.")
        }
        dialogue.open()
    }

    private fun talkToSigmund(player: Player, stage: Int) {
        val dialogue = player.newDialogue()
        when {
            stage == 0 -> dialogue.npc(SIGMUND, "Find me a rare flower from a far-off land.",
                "Someone in Rellekka has one. Show me what sort of merchant you are.")
                .options(ACCEPT, {
                    if (FremennikTrials.advanceTrial(it, Trial.SIGMUND, 0, 1)) {
                        it.newDialogue().npc(SIGMUND, "Ask around the village to find who has it.").open()
                    }
                }, "No, thank you.", { it.overlays.closeWindows() })
            stage == Trial.SIGMUND.passed -> dialogue.npc(SIGMUND, "You have my vote at the council.")
            player.inventory.contains(FLOWER) -> dialogue.player("I have the flower you wanted.")
                .npc(SIGMUND, "Impressive work, outerlander. You have my vote.")
                .then {
                    if (it.inventory.contains(FLOWER) &&
                        FremennikTrials.advanceTrial(it, Trial.SIGMUND, stage, Trial.SIGMUND.passed)) {
                        it.inventory.remove(FLOWER)
                    }
                }
            stage == ASKELADDEN_STAGE && tradeGoods.none { owns(player, it) } ->
                dialogue.npc(SIGMUND, "Lost the goods? You'll need to start the trades over.")
                    .then {
                        if (tradeGoods.none { id -> owns(it, id) }) {
                            FremennikTrials.changeTrial(it, Trial.SIGMUND, ASKELADDEN_STAGE, 1)
                        }
                    }
            else -> dialogue.npc(SIGMUND, "Ask around Rellekka. A good merchant knows where to look.")
        }
        dialogue.open()
    }

    private fun promise(player: Player) {
        if (tradeGoods.any { owns(player, it) }) {
            player.newDialogue().npc(ASKELADDEN, "You already have something to trade.").open()
            return
        }
        player.newDialogue().npc(ASKELADDEN, "Thora wants me out of the longhall?",
            "I'll give you that promise for 5,000 coins.")
            .options(PAY, {
                if (stage(it) != ASKELADDEN_STAGE || tradeGoods.any { id -> owns(it, id) }) return@options
                if (it.inventory.computeRemainingSize() == 0) {
                    it.sendMessage("You need a free inventory slot for the written promise.")
                } else if (!it.inventory.contains(cost)) {
                    it.sendMessage("You need 5,000 coins for the written promise.")
                } else if (it.inventory.remove(cost)) {
                    it.inventory.add(PROMISE)
                    it.newDialogue().npc(ASKELADDEN, "Here you go. Let me know if you need anything else.").open()
                }
            }, "No, thank you.", { it.overlays.closeWindows() }).open()
    }

    private fun owns(player: Player, item: Int): Boolean =
        player.inventory.contains(item) || player.bank.contains(item) || player.equipment.contains(item)
}
