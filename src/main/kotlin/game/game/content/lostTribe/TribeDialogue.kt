package game.content.lostTribe

import game.content.lostTribe.LostTribe as Quest
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder

/**
 * The cellar investigation and negotiations. Inventory and stage checks run again at hand-in.
 *
 * @author lare96
 */
object TribeDialogue {
    const val ACCEPT = "I'll find out what happened."
    const val DUKE_TOPIC = "About the castle cellar..."
    const val RELDO_TOPIC = "Do you recognise this brooch?"
    const val GUIDE = "Please show me the way."
    private const val DUKE = 741
    private const val SIGMUND = 2082

    fun sigmund(p: Player) {
        val d = p.newDialogue()
        when (Quest.stage(p)) {
            0 -> if (!Quest.qualified(p)) {
                d.npc(SIGMUND, "The Duke needs an experienced investigator.",
                    "Check The Lost Tribe in your quest journal.")
            } else {
                d.npc(SIGMUND, "Something broke through the castle cellar wall.",
                    "I suspect goblins. His Grace wants a witness.")
                    .options(ACCEPT, {
                        it.newDialogue().npc(SIGMUND, "Ask the people of Lumbridge.",
                            "Someone must have seen the intruder.")
                            .then { if (Quest.qualified(it)) Quest.advance(it, 0) }.open()
                    }, "I'd rather stay out of it.", {})
            }
            Quest.WITNESS -> d.npc(SIGMUND, "Try the kitchen. The cook uses the cellar.")
            Quest.THEFT -> d.npc(SIGMUND, "My private chest? Keep your hands off it!")
            else -> d.npc(SIGMUND, "Those creatures are a menace. We must act!")
        }
        d.open()
    }

    fun witness(p: Player) {
        p.newDialogue().npc(278, "I heard a crash while I was fetching flour.",
            "A little fellow with huge eyes ran for the wall!")
            .npc(278, "Sigmund says I imagined it. Please tell the Duke",
                "I really did see something down there.")
            .then { Quest.advance(it, Quest.WITNESS) }.open()
    }

    fun duke(p: Player) {
        val d = p.newDialogue()
        when (val stage = Quest.stage(p)) {
            Quest.REPORT -> d.npc(DUKE, "A goblin, you say? Sigmund wants troops sent in.",
                "Clear the rubble and find out what really happened.")
                .then { Quest.advance(it, stage) }
            Quest.TUNNEL -> if (p.inventory.contains(Quest.BROOCH)) {
                d.npc(DUKE, "That mark is unfamiliar. Take it to Reldo,",
                    "the librarian at Varrock Palace. He'll know.")
                    .then { if (it.inventory.contains(Quest.BROOCH)) Quest.advance(it, stage) }
            } else d.npc(DUKE, "Look for anything the intruder dropped.")
            Quest.CONTACT -> d.npc(DUKE, "A lost goblin tribe? Go as my envoy.",
                "Give their leader the bow the generals taught you.")
                .then(Quest::permit)
            Quest.PEACE -> d.npc(DUKE, "I wish I could believe Mistag, but all our",
                "silverware has gone missing. Find the real thief",
                "before Sigmund sends the guards down there.")
                .then { Quest.advance(it, stage) }
            Quest.THEFT -> when {
                Quest.found(p) && p.inventory.contains(Quest.SILVERWARE) ->
                    d.npc(DUKE, "My silverware! Sigmund planted it with H.A.M.",
                        "to make me declare war. He is dismissed!")
                        .npc(DUKE, "Here are my terms for peace. Please carry",
                            "this treaty to Mistag.")
                        .then {
                            if (Quest.stage(it) == stage && Quest.found(it) &&
                                Quest.exchange(it, Quest.SILVERWARE, Quest.TREATY)) Quest.advance(it, stage)
                        }
                Quest.flag(p, Quest.CHEST) -> d.npc(DUKE, "H.A.M. robes? Look for our silverware in",
                    "their hideout west of the castle.")
                else -> d.npc(DUKE, "Sigmund keeps his papers in a locked chest.",
                    "If he knows anything, the proof will be there.")
            }
            Quest.DELIVER -> d.npc(DUKE, "Take my treaty to Mistag. There is no time to lose.")
                .then { if (Quest.stage(it) == stage) Quest.recover(it, Quest.TREATY) }
            else -> d.npc(DUKE, "What have you discovered? Check your journal.")
        }
        d.open()
    }

    fun reldo(p: Player) {
        val d = p.newDialogue()
        if (p.inventory.contains(Quest.BROOCH)) {
            d.npc(2661, "A tribal badge! Each goblin tribe had its own.",
                "Search the bookcase just west of me for",
                "A History of the Goblin Race. Compare the marks.")
                .then(Quest::consult)
        } else d.npc(2661, "I'd need to see the brooch. Try the caves again.")
        d.open()
    }

    fun generals(p: Player, general: Int) {
        p.newDialogue().npc(general, 581, "Dorgeshuun? They refuse to fight for Big High",
            "War God. Hide under ground a long time ago.")
            .npc(general, 581, "Goblin bow shows you come in peace.",
                "Then do goblin salute, like this!")
            .then {
                Quest.advance(it, Quest.VILLAGE)
                it.sendMessage("You learn the goblin bow and goblin salute.")
            }.open()
    }

    fun mistag(p: Player) {
        val d = p.newDialogue()
        when (Quest.stage(p)) {
            Quest.DELIVER -> if (p.inventory.contains(Quest.TREATY)) {
                d.npc(Quest.MISTAG, "A treaty! I shall summon Ur-tag, our headman.")
                    .npc(2087, "We followed an iron vein into your cellar.",
                        "We ask to mine in peace beneath your lands.")
                    .npc(2088, "Then let our signatures bind us both.",
                        "Lumbridge welcomes its neighbours.")
                    .npc(2087, "Our mines are open to you, friend.",
                        "Mistag and Kazgar will guide you safely.")
                    .then {
                        if (it.position.isWithinDistance(TribeCaves.mine, 10)) Quest.finish(it)
                    }
            } else d.npc(Quest.MISTAG, "We need the Duke's treaty to seal the peace.")
            Quest.PEACE, Quest.THEFT -> d.npc(Quest.MISTAG, "Please tell your ruler that we want peace.")
            Quest.COMPLETE -> guide(Quest.MISTAG, d)
            else -> d.npc(Quest.MISTAG, "Stay back, surface dweller! Don't hurt us!")
        }
        d.open()
    }

    fun bow(p: Player) {
        if (Quest.stage(p) != Quest.CONTACT || !p.position.isWithinDistance(TribeCaves.mine, 10)) return
        val mistag = p.world.locator.findNpcs(p.position, 5) {
            it.id == Quest.MISTAG && it.z == p.z && it.isAlive
        }.firstOrNull() ?: return
        if (!Quest.permission(p)) {
            p.sendMessage("I should ask the Duke before speaking for Lumbridge.")
            return
        }
        p.newDialogue().npc(Quest.MISTAG, "You know our greeting! I am Mistag.",
            "We broke into your cellar by accident.",
            "We were following a vein of iron.")
            .npc(Quest.MISTAG, "We blocked the opening and fled in fear.",
                "Please tell your ruler we wish to make peace.")
            .then {
                if (mistag.isAlive && it.position.isWithinDistance(mistag.position, 8)) Quest.advance(it, Quest.CONTACT)
            }.open()
    }

    fun kazgar(p: Player) {
        if (Quest.stage(p) < Quest.THEFT) return
        val d = p.newDialogue()
        guide(2086, d)
        d.open()
    }

    private fun guide(id: Int, d: DialogueQueueBuilder) {
        d.npc(id, "Would you like me to lead you through the tunnels?")
            .options(GUIDE, {
                if (Quest.stage(it) >= Quest.THEFT) TribeCaves.guide(it, id)
            }, "I'll find my own way.", {})
    }
}
