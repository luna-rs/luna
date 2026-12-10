package game.content.knightsSword

import game.content.knightsSword.KnightsSword as Quest
import io.luna.game.model.mob.Player

/**
 * Story conversations for the Squire, Thurgo and Reldo.
 *
 * @author lare96
 */
object KnightsSwordDialogue {
    const val SQUIRE_LIFE = "And how is life as a squire?"
    const val OFFER_SWORD = "I can make a new sword if you like..."
    const val ASK_DWARVES = "So would these dwarves make another one?"
    const val ACCEPT = "Ok, I'll give it a go."
    const val ASK_IMCANDO = "What do you know about the Imcando dwarves?"
    const val OFFER_PIE = "Would you like a redberry pie?"
    private const val ASK_LOST = "Do you know where you lost it?"
    private const val ASK_ANGRY = "Is he angry?"
    private const val ASK_AREA = "Do you know roughly where you lost it?"
    private const val OTHER_SWORDS = "Couldn't you get another sword?"
    private const val DECLINE = "I hope you find it soon."
    private const val ASK_THURGO = "Are you an Imcando dwarf?"

    fun squire(player: Player) {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            0 -> chat.npc(Quest.SQUIRE, "Hello. I'm Sir Vyvin's squire.")
                .options(SQUIRE_LIFE, ::squireLife, "Wouldn't you prefer to be my squire?", {
                    it.newDialogue().npc(Quest.SQUIRE, "No, I'm loyal to Sir Vyvin.").open()
                })
            Quest.GAVE_PIE -> chat.npc(Quest.SQUIRE, "Have you found anyone who can help?")
                .player("I found an Imcando dwarf named Thurgo. I've given him a redberry pie.")
                .npc(Quest.SQUIRE, "I hope he can make a replacement.")
            Quest.SPOKE_TO_THURGO -> chat.npc(Quest.SQUIRE, "How are you getting on with the sword?")
                .player("Thurgo needs a picture of the sword before he can make it.")
                .npc(Quest.SQUIRE, "There's a portrait of Sir Vyvin's father with the sword.",
                    "He keeps it in a cupboard in his room. Please don't let him catch you!")
                .then { Quest.advance(it, Quest.SPOKE_TO_THURGO, Quest.SEEK_PORTRAIT) }
            Quest.SEEK_PORTRAIT -> chat.npc(Quest.SQUIRE, if (Quest.PORTRAIT in player.inventory)
                "You've found the portrait! Please take it to Thurgo." else "Please hurry and find that portrait.")
            Quest.SEEK_MATERIALS -> when {
                Quest.SWORD in player.inventory -> chat.npc(Quest.SQUIRE, "You found a replacement!",
                    "Thank you. I thought I'd have to tell Sir Vyvin what happened.")
                    .text("You hand the replacement sword to the Squire.")
                    .then { Quest.finish(it) }
                Quest.SWORD in player.equipment -> chat.npc(Quest.SQUIRE, "Could you take off the sword and hand it over?")
                Quest.SWORD in player.bank -> chat.npc(Quest.SQUIRE, "Please fetch the sword from your bank.")
                else -> chat.npc(Quest.SQUIRE, "Have you found the materials for the sword yet?")
            }
            Quest.COMPLETE -> chat.npc(Quest.SQUIRE, "Sir Vyvin never noticed the difference. Thanks for saving my job!")
            else -> chat.npc(Quest.SQUIRE, "Any luck finding an Imcando dwarf? Please be quick.")
        }
        chat.open()
    }

    private fun squireLife(player: Player) {
        player.newDialogue().npc(Quest.SQUIRE, "Sir Vyvin is good to work for, but I've got myself into trouble.",
            "I've lost his sword!")
            .options(ASK_LOST, { lostSword(it, "If I knew that I wouldn't have lost it, would I?") },
                OFFER_SWORD, ::describeSword, ASK_ANGRY, { lostSword(it, "He doesn't know yet.") }).open()
    }

    private fun lostSword(player: Player, reply: String) {
        player.newDialogue().npc(Quest.SQUIRE, reply)
            .options(ASK_AREA, ::lostArea, OFFER_SWORD, ::describeSword, OTHER_SWORDS, ::describeSword,
                DECLINE, ::leaveSquire).open()
    }

    private fun lostArea(player: Player) {
        player.newDialogue().npc(Quest.SQUIRE, "I carried it from Lumbridge. It must have slipped out of my pack.")
            .options(OFFER_SWORD, ::describeSword, OTHER_SWORDS, ::describeSword, DECLINE, ::leaveSquire).open()
    }

    private fun leaveSquire(player: Player) {
        player.newDialogue().npc(Quest.SQUIRE, "I hope so too. He'll need it for the parade next week.").open()
    }

    private fun describeSword(player: Player) {
        player.newDialogue().npc(Quest.SQUIRE, "It's an heirloom that's been in his family for five generations.",
            "The Imcando dwarves made it. I doubt anyone else could copy their work.")
            .options(ASK_DWARVES, {
                it.newDialogue().npc(Quest.SQUIRE, "I'm not sure any of the Imcando are left.",
                    "Reldo, the Varrock Palace librarian, might know.")
                    .npc(Quest.SQUIRE, "Could you try to find one for me?")
                    .options(ACCEPT, { helper ->
                        if (Quest.advance(helper, 0, Quest.STARTED)) {
                            helper.newDialogue().npc(Quest.SQUIRE, "Thank you! Start with Reldo in Varrock.").open()
                        }
                    }, "I've got other things to do.", ::leaveSquire).open()
            }, DECLINE, ::leaveSquire).open()
    }

    fun imcando(player: Player, reldo: Int) {
        player.newDialogue().npc(reldo, "The Imcando were the most skilled smiths for centuries.",
            "Most died in the barbarian invasions about a hundred years ago.")
            .npc(reldo, "A few survivors live near the cliffs on the southern Asgarnian peninsula.",
                "They keep to themselves, but they have a weakness for redberry pie.")
            .then { Quest.advance(it, Quest.STARTED, Quest.SPOKE_TO_RELDO) }.open()
    }

    fun thurgo(player: Player) {
        val chat = player.newDialogue()
        when (Quest.stage(player)) {
            Quest.SPOKE_TO_RELDO -> {
                chat.npc(Quest.THURGO, "Who wants to know?")
                if (Quest.PIE in player.inventory) chat.options(ASK_THURGO, ::askThurgo, OFFER_PIE, ::givePie)
                else chat.npc(Quest.THURGO, "I don't make swords anymore. I'm getting old.")
            }
            Quest.GAVE_PIE -> chat.npc(Quest.THURGO, "After that pie, I'll see what I can do. What sort of sword is it?")
                .player("I need a copy of a Falador knight's sword. His squire lost the original.")
                .npc(Quest.THURGO, "The knights each had their own designs. I'll need a picture of it.")
                .then { Quest.advance(it, Quest.GAVE_PIE, Quest.SPOKE_TO_THURGO) }
            Quest.SEEK_PORTRAIT -> if (Quest.PORTRAIT in player.inventory) {
                chat.npc(Quest.THURGO, "Let's have a look at that portrait.")
                    .npc(Quest.THURGO, "Bring me two iron bars and one piece of blurite ore for the hilt.",
                        "You can mine blurite in the cave under this cliff. Watch out for the ice giants.")
                    .then { Quest.exchange(it, Quest.SEEK_PORTRAIT, Quest.SEEK_MATERIALS, Quest.PORTRAIT) }
            } else chat.npc(Quest.THURGO, "Come back when you have a picture of the sword.")
            Quest.SPOKE_TO_THURGO -> chat.npc(Quest.THURGO, "Come back when you have a picture of the sword.")
            Quest.SEEK_MATERIALS -> when {
                Quest.SWORD in player.inventory -> chat.npc(Quest.THURGO, "Take the sword to the squire.")
                Quest.BLURITE !in player.inventory || player.inventory.computeAmountForId(Quest.IRON_BAR) < 2 ->
                    chat.npc(Quest.THURGO, "I still need two iron bars and one piece of blurite ore.")
                else -> chat.npc(Quest.THURGO, "You've got everything I need. I'll make it now.")
                    .then {
                        if (Quest.makeSword(it)) {
                            it.newDialogue().npc(Quest.THURGO, "Here's the sword. Call in with more pie sometime!").open()
                        }
                    }
            }
            Quest.COMPLETE -> chat.npc(Quest.THURGO, "Glad I could help.")
            else -> chat.text("Thurgo doesn't seem interested in talking.")
        }
        chat.open()
    }

    private fun askThurgo(player: Player) {
        player.newDialogue().npc(Quest.THURGO, "Maybe. What do you want?")
            .options(OFFER_PIE, ::givePie, "Could you make me a special sword?", {
                it.newDialogue().npc(Quest.THURGO, "I don't make swords anymore.").open()
            }).open()
    }

    private fun givePie(player: Player) {
        player.newDialogue().npc(Quest.THURGO, "I'd never say no to a redberry pie!")
            .then {
                if (Quest.exchange(it, Quest.SPOKE_TO_RELDO, Quest.GAVE_PIE, Quest.PIE)) {
                    it.newDialogue().npc(Quest.THURGO, "By Guthix, that was good pie!").open()
                }
            }.open()
    }
}
