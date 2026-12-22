package game.npc.spawn.slepe

import api.predef.*
import game.content.ectofuntus.Ectofuntus
import game.npc.spawn.Townsfolk
import io.luna.util.parser.impl.ImportedNpcs

// The people of Slepe, and the ghost guards at the barrier south of Port Phasmatys.
Townsfolk.talk(8300..8307,
    "This village sleeps because we allow it to.",
    "You are up late, morsel.")
Townsfolk.talk(9836..9848 step 2,
    "Is it time for the story yet?",
    "I can walk with my eyes shut. Everybody here can!",
    "Don't wake my dad. He gets cross when he wakes up outside.")

Townsfolk.talk(mapOf(
    8269 to "We three have a riddle for every guest. Sadly we have forgotten all of the answers.",
    8270 to "He tells the riddles, I do the laughing.",
    8271 to "Ask me my name backwards. Go on. No? Nobody ever does.",
    8273 to "The church is always open, my child. The doors no longer close.",
    8274 to "I pray for the sleepers. There are more of them every night.",
    8275 to "Bless you, traveller. Do lock your door this evening, if you stay.",
    8276 to "Somebody has to tend to the graves. They will not stay tidy by themselves.",
    9823 to "I'd not go out after dark if I were you. Trouble is, it's always after dark.",
    9825 to "The family is not receiving anybody. See yourself out.",
    9826 to "My house has stood here for four hundred years. So have I, some mornings.",
    9827 to "Do you like the paint? It keeps the bad dreams out.",
    9828 to "Shh, it's about to begin!",
    9830 to "I only came along for the free food.",
    9832 to "Stand over there, dear, you're blocking the view.",
    9834 to "The children love it. I think that they are the only ones who do."))

// Only somebody who wears an amulet of ghostspeak understands the guards.
npc1(ImportedNpcs.npc(3007)) {
    plr.newDialogue().npc(targetNpc.id, if (Ectofuntus.GHOSTSPEAK_IDS.any { it in plr.equipment })
        "None shall pass the barrier without paying the toll. Old bones like mine have little else to look after."
        else "Woooo wooo wooooo.").open()
}
