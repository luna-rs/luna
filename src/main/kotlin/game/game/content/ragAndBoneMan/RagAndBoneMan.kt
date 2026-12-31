package game.content.ragAndBoneMan

import api.predef.ext.addItem
import api.predef.ext.playJingle
import api.quest.QuestProgress
import game.player.Jingles
import game.player.QuestJournalInterface
import io.luna.game.model.chunk.ChunkUpdatableView
import io.luna.game.model.item.DeathGroundItem
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter
import io.luna.net.msg.out.WidgetItemModelMessageWriter

/**
 * The original museum collection. The low bits of varp 714 hold the quest
 * stage and the next eight bits record individual deliveries.
 *
 * @author lare96
 */
object RagAndBoneMan {
    const val JOURNAL_BUTTON = 18684
    const val OLD_MAN = 3670
    const val ACCEPT = "I'll help you collect the bones."
    const val DELIVER = "I've brought some clean bones."
    const val COLLECTING = 1
    const val COMPLETE = 2
    private val varp = PersistentVarp.RAG_AND_BONE_MAN
    private val progress = QuestProgress(varp, COMPLETE, 1, COMPLETE, 3)

    /**
     * Each triple in the 377 item table consists of the drop, its pot and the clean bone.
     *
     * @author lare96
     */
    enum class Bone(val label: String, val raw: Int, val hint: String, vararg val sources: Int) {
        GOBLIN("Goblin skull", 7812, "Goblins around Lumbridge", 100, 101, 298, 299, 1769, 1770, 1771, 1772, 1773,
            1774, 1775, 1776, 2678, 2679, 2680, 2681, 3266, 3267),
        BEAR("Bear ribs", 7815, "Bears near the Varrock mines", 105, 106, 1195, 1326),
        FROG("Big frog leg", 7908, "Big frogs in Lumbridge Swamp Caves", 1829),
        RAM("Ram skull", 7818, "Rams in the Lumbridge sheep fields", 3673),
        UNICORN("Unicorn bone", 7821, "Unicorns south of Varrock", 89),
        MONKEY("Monkey paw", 7854, "Monkeys on Karamja", 132),
        RAT("Giant rat bone", 7824, "Giant rats in Lumbridge Swamp", 86, 87, 446, 748, 950, 2722, 2723),
        BAT("Giant bat wing", 7827, "Giant bats near Keep Le Faye", 78);

        val pot = raw + 1
        val clean = raw + 2
        val items = listOf(raw, pot, clean)
        val bit = 1 shl (ordinal + 2)

        fun delivered(player: Player) = player.varpManager.getValue(varp) and bit != 0

        fun held(player: Player) = items.any { player.inventory.contains(it) || player.bank.contains(it) } ||
            Boiler.loaded(player) == pot
    }

    private val drops = Bone.values().flatMap { bone -> bone.sources.map { it to bone } }.toMap()

    fun stage(player: Player) = progress.stage(player)

    fun drop(player: Player, npc: Npc) {
        val bone = drops[npc.id] ?: return
        if (stage(player) != COLLECTING || bone.delivered(player) || kotlin.random.Random.nextInt(4) != 0 ||
            bone.held(player)) return
        val view = ChunkUpdatableView.localView(player)
        if (player.world.locator.findItems(npc.position, 12) {
                it.id == bone.raw && it is DeathGroundItem && it.view.isViewableFor(player)
            }.isEmpty()) {
            player.world.addItem(DeathGroundItem(player.context, bone.raw, 1, npc.position, view, npc))
        }
    }

    fun talk(player: Player) {
        val dialogue = player.newDialogue()
        when (stage(player)) {
            0 -> dialogue.npc(OLD_MAN, "Shh! My sack says you're standing on a fine specimen.",
                "Oh, that's your foot. Sorry. I'm building a display for the museum.",
                "Could you find me eight intact bones?")
                .options(ACCEPT, {
                    if (it.isAlive && progress.advance(it, COLLECTING)) {
                        refresh(it)
                        instructions(it)
                    }
                }, "I'd rather keep my feet.", {}).open()
            COMPLETE -> dialogue.npc(OLD_MAN, "The museum sends its thanks. My sack does too.",
                "At least, I think that was a thank you.").open()
            else -> dialogue.npc(OLD_MAN, "How's the collection coming along?")
                .options(DELIVER, { deliver(it) }, "Which bones are missing?", { journal(it) },
                    "How do I clean them?", { instructions(it) }).open()
        }
    }

    private fun instructions(player: Player) {
        player.newDialogue().npc(OLD_MAN, "I've written the eight specimens in your journal.",
            "Ask Fortunato in Draynor for vinegar. Pour it into an empty pot and add a bone.",
            "Put logs under my pot-boiler, hang the pot and light the logs with a tinderbox.",
            "Bring the bones back when they're clean. A few at a time is fine.").open()
    }

    fun deliver(player: Player) {
        if (!player.isAlive || stage(player) != COLLECTING) return
        val manager = player.varpManager
        var flags = manager.getValue(varp)
        for (bone in Bone.values()) {
            if (flags and bone.bit == 0 && player.inventory.remove(bone.clean)) flags = flags or bone.bit
        }
        val changed = flags != manager.getValue(varp)
        if (changed) manager.setAndSendValue(varp, flags)
        val left = Bone.values().count { !it.delivered(player) }
        if (left > 0) {
            val message = if (changed) "Just what I needed! I still need $left more."
                else "I need clean bones. Check your journal for the ones I'm missing."
            player.newDialogue().npc(OLD_MAN, message).open()
            return
        }
        if (!progress.complete(player, COLLECTING)) return
        player.skill(Skill.COOKING).experience += 500.0
        player.skill(Skill.PRAYER).experience += 500.0
        refresh(player)
        player.playJingle(Jingles.QUEST_COMPLETE_1)
        player.overlays.open(object : StandardInterface(12140) {
            override fun onOpen(plr: Player) {
                plr.sendText("You have completed\\nRag and Bone Man!", 12144)
                plr.queue(WidgetItemModelMessageWriter(12145, 220, Bone.GOBLIN.clean))
                plr.sendText("1 Quest Point", 12150)
                plr.sendText("500 Cooking XP", 12151)
                plr.sendText("500 Prayer XP", 12152)
                for (id in 12153..12155) plr.sendText("", id)
            }
        })
    }

    fun refresh(player: Player) {
        val colour = when (stage(player)) {
            0 -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    fun journal(player: Player) {
        val journal = QuestJournalInterface("Rag and Bone Man")
        when (stage(player)) {
            0 -> {
                journal.addLine("@dbl@Talk to the @dre@Odd Old Man@dbl@ by the limestone")
                journal.addLine("@dbl@quarry north-east of Varrock.")
            }
            COLLECTING -> {
                journal.addLine("@dbl@Fortunato in Draynor sells jugs of vinegar.")
                journal.addLine("@dbl@Pour one into a pot and add a bone.")
                journal.addLine("@dbl@Use logs, then the pot, then a tinderbox")
                journal.addLine("@dbl@on the Odd Old Man's pot-boiler.")
                journal.addLine("@dbl@Bring him the clean bones as I finish them.")
                journal.newLine()
                for (bone in Bone.values()) {
                    journal.addLine(when {
                        bone.delivered(player) -> "@str@${bone.label} delivered"
                        Boiler.loaded(player) == bone.pot -> "@dbl@${bone.label} - on the boiler"
                        player.inventory.contains(bone.clean) -> "@dbl@${bone.label} - ready to give"
                        player.inventory.contains(bone.pot) -> "@dbl@${bone.label} - in vinegar"
                        player.inventory.contains(bone.raw) -> "@dbl@${bone.label} - needs cleaning"
                        bone.held(player) -> "@dbl@${bone.label} - in my bank"
                        else -> "@dre@${bone.label}@dbl@ - ${bone.hint}"
                    })
                }
            }
            COMPLETE -> {
                journal.addLine("@str@I cleaned all eight bones for the museum.")
                journal.addLine("@str@I gave the collection to the Odd Old Man.")
                journal.addLine("@red@QUEST COMPLETE!")
            }
        }
        player.overlays.open(journal)
    }
}
