package game.content.familyCrest

import game.content.familyCrest.FamilyCrestQuest as Quest
import game.content.questRewards.FamilyCrest
import game.content.questRewards.FamilyCrest.Son
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Conversations for the Family Crest story and the Fitzharmons' public gauntlet services.
 *
 * @author lare96
 */
object FitzharmonDialogue {
    const val ASK_CREST = "What happened to your family crest?"
    const val ACCEPT = "I'll help you find it."
    const val RETURN_CREST = "I have retrieved your crest."
    const val ASK_CALEB = "Are you Caleb Fitzharmon?"
    const val ACCEPT_FISH = "I'll get those fish."
    const val GIVE_FISH = "I have all five fish with me."
    const val ASK_AVAN = "Where can I find your brothers?"
    const val TRADER_HINT = "I'm looking for Avan Fitzharmon."
    const val ASK_BOOT = "I'm looking for some very high-quality gold."
    const val GIVE_JEWELLERY = "I have the ring and necklace right here."
    const val ASK_JOHNATHON = "Are you Johnathon Fitzharmon?"
    const val RECOVER = "I lost the piece you gave me."

    private const val LEAVE = "I'll be on my way."
    internal const val GAUNTLETS = "I'd like to ask about the gauntlets."

    fun dimintheis(player: Player, npc: Npc) {
        val id = npc.id
        val stage = Quest.stage(player)
        if (stage == Quest.COMPLETE) {
            FamilyCrest.talkToDimintheis(player)
            return
        }
        val hasCrest = stage == Quest.JOHNATHON_CURED && player.inventory.contains(Quest.CREST)
        val dialogue = player.newDialogue().npc(id, "My name is Dimintheis, of the noble family Fitzharmon.")
        dialogue.options(when {
            stage == 0 -> ASK_CREST
            hasCrest -> RETURN_CREST
            else -> "Can you remind me where Caleb went?"
        }, { p ->
            when {
                stage == 0 -> p.newDialogue()
                    .npc(id, "My three sons rode off to war with the family crest. I haven't seen it since.",
                        "The King has taken my estate until I can show him the crest again.")
                    .options(ACCEPT, { helper ->
                        if (Quest.advance(helper, npc, 0)) {
                            helper.newDialogue().npc(id, "Thank you! Look for Caleb beyond White Wolf Mountain.",
                                "I hear he's making a name for himself as a chef.").open()
                        }
                    }, LEAVE, { it.newDialogue().npc(id, "I know it's a great deal to ask.").open() }).open()
                hasCrest -> p.newDialogue().npc(id, "You have restored our family honour. Please accept these gauntlets.")
                    .then { Quest.finish(it, npc) }.open()
                else -> p.newDialogue().npc(id, "The last I heard, Caleb was working as a chef beyond White Wolf Mountain.")
                    .open()
            }
        }, GAUNTLETS, { if (Quest.near(it, npc)) FamilyCrest.talkToDimintheis(it) }, LEAVE, {}).open()
    }

    fun son(player: Player, npc: Npc, son: Son) {
        val stage = Quest.stage(player)
        if (stage == Quest.COMPLETE) {
            FamilyCrest.talkToSon(player, son)
            return
        }
        val actions = mutableListOf<DialogueOption>()
        val greeting = when (son) {
            Son.CALEB -> caleb(player, npc, stage, actions)
            Son.AVAN -> avan(player, npc, stage, actions)
            Son.JOHNATHON -> johnathon(npc, stage, actions)
        }
        actions += DialogueOption(GAUNTLETS) { if (Quest.near(it, npc)) FamilyCrest.talkToSon(it, son) }
        actions += DialogueOption(LEAVE) {}
        player.newDialogue().npc(npc.id, greeting).options(actions).open()
    }

    private fun caleb(player: Player, npc: Npc, stage: Int, actions: MutableList<DialogueOption>): String {
        val id = npc.id
        when (stage) {
            Quest.STARTED -> actions += DialogueOption(ASK_CALEB) { p ->
                p.newDialogue().npc(id, "My brothers and I split the crest when we fell out over the inheritance.",
                    "I'll give you my piece if you help with my fish salad.",
                    "I need cooked swordfish, bass, tuna, salmon and shrimps.")
                    .options(ACCEPT_FISH, { Quest.advance(it, npc, Quest.STARTED) },
                        "Why don't you just give me the crest?", {
                            if (Quest.advance(it, npc, Quest.STARTED)) {
                                it.newDialogue().npc(id, "It's a family heirloom. Help me first.").open()
                            }
                        }).open()
            }
            Quest.CALEB_MET -> if (Quest.fish.all(player.inventory::contains)) {
                actions += DialogueOption(GIVE_FISH) { p ->
                    p.newDialogue().npc(id, "That's everything for my salad. Here's my piece of the crest.")
                        .then { Quest.handIn(it, npc, Quest.CALEB_MET, Quest.fish, Quest.CALEB_PART) }.open()
                }
            }
            Quest.CALEB_PAID -> actions += DialogueOption(ASK_AVAN) { p ->
                p.newDialogue().npc(id, "Avan went looking for gold somewhere in the desert. Ask around there.")
                    .then { Quest.advance(it, npc, Quest.CALEB_PAID) }.open()
            }
        }
        if (stage >= Quest.AVAN_HINT) recover(player, npc, actions, Quest.CALEB_PART, Quest.AVAN_HINT,
            "A customer found my piece and brought it back. Take better care of it this time.")
        return when (stage) {
            Quest.CALEB_MET -> "How is the fish collecting going?"
            in Quest.CALEB_PAID..Quest.JOHNATHON_CURED -> "How are you getting on with the crest?"
            else -> "Who are you? What are you after?"
        }
    }

    private fun avan(player: Player, npc: Npc, stage: Int, actions: MutableList<DialogueOption>): String {
        val id = npc.id
        when (stage) {
            Quest.TRADER_MET -> actions += DialogueOption(TRADER_HINT) { p ->
                p.newDialogue().npc(id, "You have found him. If my father wants the crest back, I'll help.",
                    "Bring me a ruby ring and a ruby necklace made of perfect gold.",
                    "A dwarf named Boot knows where to find it. Look for him in the mountains.")
                    .then { Quest.advance(it, npc, Quest.TRADER_MET) }.open()
            }
            Quest.BOOT_MET -> if (Quest.jewellery.all(player.inventory::contains)) {
                actions += DialogueOption(GIVE_JEWELLERY) { p ->
                    p.newDialogue().npc(id, "These are exquisite! Here is my fragment.",
                        "Johnathon hunts demons and spends his time in an inn near the Wilderness.")
                        .then { Quest.handIn(it, npc, Quest.BOOT_MET, Quest.jewellery, Quest.AVAN_PART) }.open()
                }
            }
        }
        if (stage >= Quest.JOHNATHON_MET) recover(player, npc, actions, Quest.AVAN_PART, Quest.JOHNATHON_MET,
            "I gave you a replica before. Here is my real fragment. Please don't lose it.")
        return when (stage) {
            Quest.AVAN_MET, Quest.BOOT_MET -> "How are you getting on with my perfect gold jewellery?"
            Quest.AVAN_PAID -> "Try the inn near the Wilderness if you're looking for Johnathon."
            else -> "I'm looking for gold here. What do you want?"
        }
    }

    private fun johnathon(npc: Npc, stage: Int, actions: MutableList<DialogueOption>): String {
        if (stage == Quest.AVAN_PAID) actions += DialogueOption(ASK_JOHNATHON) { p ->
            p.newDialogue().npc(npc.id, "That I am. The poison... My head won't stop spinning.")
                .then { Quest.advance(it, npc, Quest.AVAN_PAID) }.open()
        }
        return when (stage) {
            Quest.JOHNATHON_MET -> "What did that spider do to me? I can hardly think."
            Quest.JOHNATHON_CURED -> "Use all four elemental Blast spells against Chronozon, below the Air Obelisk."
            else -> "I'm so tired... Please let me rest."
        }
    }

    fun boot(player: Player, npc: Npc) {
        val dialogue = player.newDialogue().npc(Quest.BOOT, "Hello tall person.")
        if (Quest.stage(player) in Quest.AVAN_MET..Quest.BOOT_MET) {
            dialogue.options(ASK_BOOT, { p ->
                p.newDialogue().npc(Quest.BOOT, "The best gold I know of is underground just east of Ardougne.",
                    "You'll have to go deep into Witchaven Dungeon to find the rocks.")
                    .then { Quest.advance(it, npc, Quest.AVAN_MET) }.open()
            }, LEAVE, {})
        }
        dialogue.open()
    }

    fun cure(player: Player, npc: Npc, item: Int, slot: Int) {
        if (Quest.stage(player) != Quest.JOHNATHON_MET || !Quest.near(player, npc)) return
        if (!player.inventory.remove(slot, Item(item)) || !Quest.advance(player, npc, Quest.JOHNATHON_MET)) return
        player.newDialogue().npc(npc.id, "Thank you! That's cured me.",
            "Chronozon took my piece of the crest. His lair is below the Air Obelisk.",
            "Hit him with each of the four elemental Blast spells before you defeat him.").open()
    }

    private fun recover(player: Player, npc: Npc, actions: MutableList<DialogueOption>, part: Int,
                        firstStage: Int, reply: String) {
        if (!Quest.missing(player, part)) return
        actions += DialogueOption(RECOVER) { p ->
            p.newDialogue().npc(npc.id, reply).then {
                if (Quest.near(it, npc) && Quest.stage(it) in firstStage until Quest.COMPLETE && Quest.missing(it, part)) {
                    if (!it.inventory.add(Item(part))) it.sendMessage("You need a free inventory space.")
                }
            }.open()
        }
    }
}
