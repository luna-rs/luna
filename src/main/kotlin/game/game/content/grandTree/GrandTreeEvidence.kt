package game.content.grandTree

import game.content.grandTree.GrandTree as Quest
import game.player.book.BookInterface
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.net.msg.out.WidgetColourMessageWriter

/**
 * The books and scrolls used to decipher the message and investigate Glough.
 *
 * @author lare96
 */
internal object GrandTreeEvidence {
    fun read(player: Player, item: Int) {
        val overlay = when (item) {
            Quest.BOOK -> BookInterface("Gnome-English Translation", listOf(
                listOf("Gnome-English\nTranslation\n\nWritten by Anita\n\nAncient Gnome words\ntranslated into English.",
                    "- A -\narpos: rocks\nando: gate\nandra: city\nataris: cow\n\n- C -\ncef: threat\ncheray: lazy\nCinqo: King\ncretor: bucket"),
                listOf("- E -\neis: me\nes: a\net: and\neto: will\n\n- G -\ngandius: jungle\nGal: all\ngentis: leaf\ngutus: banana",
                    "gomondo: branch\n\n- H -\nhar: old\nharij: harpoon\nhewo: grass\n\n- I -\nip: you\nimindus: quest\nirno: translate"),
                listOf("- K -\nkar: no\nkai: boat\nko: sail\n\n- L -\nlauf: eye\nlaquinay: common sense\nlemanto: man\nlemantolly: stupid man\nlovos: gave",
                    "- M -\nmeso: came\nmeriz: kill\nmina: time\nmos: coin\nmi: I\nmond: seal\n\n- P -\nprit: with\npriw: tree"),
                listOf("por: long\npro: to\n\n- Q -\nQui: guard\nQuir: guardian\n\n- R -\nrentos: agility",
                    "- S -\nsarko: Begone\nsind: big\n\n- T -\nta: the\ntuzo: open\n\n- U -\nUndri: lands\nUmesco: Soul")))
            Quest.GLOUGHS_JOURNAL -> BookInterface("Journal", listOf(
                listOf("@red@The migration failed!\n\nWe spent half a century\nhiding underground. The\nliberation King Healthorg\npromised never came. Now\nwe hide in trees and the\ngnome maze.",
                    "@red@They must be stopped!\n\nKhazard's troops killed\nthree more gnomes. I will\ncall on our people to take\nup arms and defend\nthemselves."),
                listOf("@red@Gaining support\n\nSome gnomes believe\nhumans can be trusted. I\nmust convince them that\nthey are wrong, before\nwe are destroyed.", "")))
            Quest.MESSAGE -> Scroll(listOf("", "", "", "", "Es lemanto meso pro eis prit ta Cinqo mond.",
                "Mi lovos ta lemanto Daconia arpos", "et Daconia arpos eto meriz ta priw!"))
            Quest.ORDER -> Scroll(listOf("", "@red@Karamja Shipyard", "", "@gre@Order", "",
                "Order for 30 Karamja battleships", "Lumber required: 2000", "Troop capacity: 300"))
            Quest.PLANS -> Scroll(listOf("@red@Invasion", "", "Troops board three fleets at Karamja.",
                "@gre@Fleet one", "Attacks Misthalin from the south.", "@gre@Fleet two",
                "Gathers at Crandor and attacks Asgarnia from the west.", "@gre@Fleet three",
                "Attacks Kandarin from the south, supported by", "foot soldiers from the Gnome Stronghold.",
                "", "@red@Take no prisoners!"))
            else -> return
        }
        player.overlays.open(overlay)
    }

    /**
     * The native notes interface, with all twelve text rows reset on each read.
     *
     * @author lare96
     */
    private class Scroll(private val lines: List<String>) : StandardInterface(1136) {
        override fun onOpen(plr: Player) {
            for (index in 0..11) {
                plr.sendText(lines.getOrElse(index) { "" }, 1139 + index)
                plr.queue(WidgetColourMessageWriter(1139 + index, 0xffff00))
            }
        }
    }
}
