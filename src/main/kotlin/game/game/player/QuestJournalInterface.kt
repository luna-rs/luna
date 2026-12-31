package game.player

import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetScrollPositionMessageWriter

/**
 * A [StandardInterface] implementation representing the quest journal interface.
 *
 * @author lare96 
 */
class QuestJournalInterface(private val title: String) : StandardInterface(8134) {

    companion object {

        /**
         * Inline formatting codes interpreted by the revision 377 client.
         */
        private val INLINE_FORMATTING = Regex("@[a-z0-9]{3}@")

        /**
         * The title line id.
         */
        const val TITLE_LINE = 8144

        /**
         * The first line id.
         */
        const val FIRST_LINE = 8145

        /**
         * Subsequent line ids in the revision 377 journal's scroll container.
         */
        val CONTENT_LINES = (8147..8195).toList() + (12174..12223).toList()

        /**
         * All one hundred body widgets, in display order.
         */
        private val LINE_IDS = listOf(FIRST_LINE) + CONTENT_LINES
    }

    /**
     * The lines to display, retained when the journal is closed and reopened.
     */
    private val lines = ArrayList<Any>(100)

    /**
     * The amount of lines displayed.
     */
    val size: Int
        get() = lines.size

    override fun onOpen(plr: Player) {
        plr.queue(WidgetScrollPositionMessageWriter(8143, 0))
        plr.sendText(title, TITLE_LINE)
        for ((index, id) in LINE_IDS.withIndex()) {
            plr.sendText(lines.getOrNull(index) ?: "", id)
        }
    }

    override fun onClose(plr: Player) {
        plr.sendText("", TITLE_LINE)
        for (id in LINE_IDS) {
            plr.sendText("", id)
        }
    }

    /**
     * Adds a Lost City entry with explicit row separators, including intentional blank rows.
     */
    fun addText(text: String) {
        text.trimEnd('|').split('|').forEach(::addLine)
    }

    /**
     * Adds text to the journal. Authored line breaks start new centered rows and carry the inline formatting forward.
     */
    fun addLine(obj: Any) {
        val rows = if (obj is String) {
            var formatting = ""
            obj.split('\n').flatMap { row ->
                val styled = formatting + row
                formatting += INLINE_FORMATTING.findAll(row).joinToString("") { it.value }
                QuestText.wrap(styled, 326)
            }
        } else {
            listOf(obj)
        }
        if (size + rows.size > 100) {
            throw IllegalStateException("Maximum lines reached! (100)")
        }
        lines.addAll(rows)
    }

    /**
     * Adds a blank newline to be displayed.
     */
    fun newLine() {
        addLine("")
    }
}
