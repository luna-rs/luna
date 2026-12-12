package game.content.mortton

import game.player.book.BookInterface
import io.luna.game.model.mob.Player

/**
 * Herbi Flax's account of the affliction, ending with the notes needed to decipher the serum.
 *
 * @author lare96
 */
class HerbiFlaxDiary : BookInterface("Diary of Herbi Flax", entries.map { (left, right) -> listOf(left, right) }) {
    override fun onPageRendered(player: Player, page: Int) {
        if (page == entries.lastIndex) {
            ShadesOfMortton.advance(player, ShadesOfMortton.UNSTARTED, ShadesOfMortton.READ_DIARY)
        }
    }

    companion object {
        private val entries = listOf(
            "@red@Page 11\n\nRazmire has brought in more\nfirewood. He'll supply ashes if\nI stop calling them fyrneght." to
                "Tarromin looks promising for\nsolution 194. I could use a\nmore reliable supply.",
            "@red@Page 12\n\nThe smell from the east is\nworse. At the market I saw\nthree people staring into space." to
                "The old temple north of town\nseems to have been built for\nsome kind of elemental rite.",
            "@red@Page 13\n\nLiornish Stemplehair helped\nme take samples from the\nswamp. Nothing conclusive." to
                "I found limestone in the ruins\nand signs of intense heat near\nthe centre.",
            "@red@Page 14\n\nRazmire raised his prices again.\nHe says trade fell off when\nthe temple was left to ruin." to
                "Guam yielded nothing.\nTarromin dissolves cleanly\nin water.",
            "@red@Page 15\n\nThe villagers call the temple\nFlamtaer. They say its flame\ncould make things permanent." to
                "I've heard stories of figures\nmoving in the shadows.\nI have seen no evidence.",
            "@red@Page 16\n\nThe mists are getting thicker.\nThe afflicted talk, though\nfew words make sense." to
                "Every day more people show\nsymptoms. Ulsquire says the\nold flame may have an answer.",
            "@red@Page 17\n\nSolution 194 worked for a\nfew minutes on a patient\nwith mild symptoms." to
                "I will try adding ashes next.\nI should leave while I can\nstill think clearly.",
            "@red@Page 18\n\nI fear I have left it too late.\nMy colleagues in Varrock\nmay never read this." to
                "I laughed at Ulsquire's faith\nin that flame. Today I find\nmyself hoping he's right.",
            "@red@Page 19\n\nSnake weed went into solution\n198. It was worse than 194." to
                "I must find a way to make\nthe treatment last longer.",
            "@red@Page 20\n\nAdded fyrneght to solution\n194. The result is 207. The\neffect lasts a little longer." to
                "It still wears off. Whatever\nis happening here, there is\nmore to it than illness.",
            "@red@Page 21\n\nMy hand won't keep still.\nAll this mist. I can't..." to
                "@red@Page 22\n\nThe ink trails off.",
            "@red@Page 23" to "@red@Page 24",
            "@red@Page 25\n\nSolution index\nWater: 100\nTarromin: 94\nFyrneght (ashes): 13" to
                "Water and tarromin: 194\nWater and fyrneght: 113\n\nWater, tarromin and\nfyrneght: 207"
        )
    }
}
