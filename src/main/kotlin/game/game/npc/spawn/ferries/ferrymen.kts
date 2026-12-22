package game.npc.spawn.ferries

import api.predef.*
import io.luna.util.parser.impl.ImportedNpcs

for (ferryman in Ferryman.values()) {
    val id = ImportedNpcs.npc(ferryman.npc)
    npc2(id) { ferryman.sail(plr) }
    npc1(id) {
        plr.newDialogue()
            .npc(id, ferryman.offer)
            .options("Let's go.", { ferryman.sail(it) },
                     "Not now, thanks.", { it.newDialogue().player("Not now, thanks.").open() })
            .open()
    }
}
