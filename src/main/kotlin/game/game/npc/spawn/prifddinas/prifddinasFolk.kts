package game.npc.spawn.prifddinas

import api.predef.*
import game.npc.spawn.Townsfolk
import io.luna.util.parser.impl.ImportedNpcs

// The elves in the streets and on the walls of Prifddinas.
Townsfolk.talk((9054..9090) + (9106..9117),
    "Good day, traveller. Mind the crystal, it bruises worse than stone.",
    "You came in through the gates? Then the guards must like the look of you.",
    "Every tower here was sung, not built. Listen closely and you can still hear the tune.",
    "Eight clans and one city. Dinner invitations are a nightmare.",
    "The forest is no place for a stroll. Stay on the paths, and off the leaves that look too tidy.",
    "I have lived here for two hundred years and I still take the wrong turn at the Tower of Voices.",
    "Do you humans always walk so loudly?",
    "Try the cake at the food stall. The bread is only for the brave.")

Townsfolk.talk(mapOf(
    9053 to "I trade in crystal, but nobody has sung any new shards lately. Come back when the seams are full again.",
    9119 to "Magic is a conversation, human. Most people only ever shout at it.",
    9120 to "The Cadarn have watched over this city for longer than your kingdoms have had names. Behave, and we will get along.",
    9121 to "Look at these walls. Not a chisel mark on them. That is what Ithell voices can do.",
    9122 to "Mind your head around my workshop. My clan would rather dig than talk, and so would I.",
    9123 to "Plant something, water it, wait. If only people were as simple as trees.",
    9124 to "Whatever is wrong with you, there is a leaf for it. Finding the leaf is the hard part.",
    9125 to "Breathe in. Now breathe out. There, you are already better at this than you were a minute ago.",
    9126 to "A quiet blade is a kept promise. Remember that while you are inside our walls.",
    9137 to "I find homes for people. Yours seems to be on your back, by the size of that pack.",
    9139 to "The gardens are open to all. The flower beds are not.",
    9148 to "The herbs must be cut before the sun is on them. Do not ask me how early that is.",
    9151 to "It is a long way down from here. The view is worth the stairs, though.",
    9152 to "I keep count of everybody who trains here. Most people lie to me about it, but the numbers never do.",
    9162 to "Oh, I am only looking. The spice stall is his, not mine.",
    9170 to "The finest elven clothes, and all of them spoken for. My seamstresses will need a season or two.",
    9175 to "Hammer and pick, that is all we have up here. It suits us.",
    9176 to "I always think ahead. It is why I am still standing here while everybody else went down to the city.",
    9177 to "Shh! The rock moves when it thinks that nobody is listening.",
    9178 to "Life is good out here. Quiet neighbours, clean air and only the odd wolf.",
    9179 to "I may not see you, but I can hear that your left boot has a loose sole.",
    9180 to "I dance on graves. Politely, and only by request.",
    9200 to "Don't mind me. I'm just resting where it's nice and quiet.",
    9202 to "In she comes and out she goes. I could watch the water all day, and most days I do.",
    9239 to "Keep your voice down near the tower, would you? Some of us are trying to listen.",
    9240 to "The Ithell quarter is up ahead. If a wall hums at you, step back.",
    9241 to "I am waiting for somebody. No, not you. Sorry.",
    9242 to "Welcome to Prifddinas. Keep your weapons sheathed and we shall keep ours sheathed too."))

// Those without a chat head.
for ((npc, line) in mapOf(
    9192 to "The raven tilts its head and croaks at you.",
    9196 to "Surma nods to you and plays on.",
    9197 to "Slippers taps a foot and does not miss a note.")) {
    npc1(ImportedNpcs.npc(npc)) { plr.sendMessage(line) }
}
