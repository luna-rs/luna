package game.content.monkeyMadness

import game.content.monkeyMadness.MonkeyMadness as Mm
import game.content.grandTree.GrandTree
import game.content.treeGnomeVillage.TreeGnomeVillage
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player

/**
 * The quest journal. Each chapter is written out step by step while it is being played and folds into a short
 * summary once it is over.
 *
 * @author TheLining
 */
internal object MmJournal {
    private const val WIDTH = 52
    private const val DONE = "@str@"
    private const val TODO = "@dbl@"
    private const val NAME = "@dre@"
    private val tag = Regex("@[a-z0-9]{3}@")

    /**
     * Collects wrapped lines, stopping short of the journal's hundred.
     *
     * @author TheLining
     */
    private class Page {
        val lines = ArrayList<String>()

        fun gap() {
            if (lines.isNotEmpty() && lines.last().isNotEmpty()) lines += ""
        }

        fun heading(text: String) {
            gap()
            lines += NAME + text
            lines += ""
        }

        fun add(text: String, done: Boolean = true) {
            var colour = if (done) DONE else TODO
            var line = StringBuilder(colour)
            var width = 0
            for (word in text.split(' ')) {
                val visible = word.replace(tag, "").length
                if (width > 0 && width + 1 + visible > WIDTH) {
                    lines += line.toString()
                    line = StringBuilder(colour)
                    width = 0
                }
                if (width > 0) {
                    line.append(' ')
                    width++
                }
                line.append(word)
                width += visible
                tag.findAll(word).lastOrNull()?.let { colour = it.value }
            }
            if (width > 0) lines += line.toString()
            lines += ""
        }
    }

    fun open(player: Player) {
        val page = Page()
        val stage = Mm.stage(player)
        if (stage == 0) {
            page.add("In ${NAME}The Grand Tree$TODO I exposed the treachery of Glough, then High Tree Guardian to " +
                "${NAME}King Narnode Shareen$TODO. Glough has been made to resign, but the King may yet have " +
                "need of me. I should speak to him in the ${NAME}Grand Tree$TODO.", false)
            page.add("To complete this quest I need:", false)
            page.add("- To have finished The Grand Tree", GrandTree.stage(player) == GrandTree.COMPLETE)
            page.add("- To have finished Tree Gnome Village", TreeGnomeVillage.stage(player) == TreeGnomeVillage.COMPLETE)
            page.add("- To be able to defeat a ${NAME}level 195 Jungle Demon", false)
        } else {
            chapterOne(page, player, stage)
            if (stage > Mm.SHOWN_SEAL) chapterTwo(page, player, stage)
            if (stage >= Mm.CHAPTER_2_DONE) chapterThree(page, player, stage)
            ending(page, player, stage)
        }
        val journal = QuestJournalInterface("Monkey Madness")
        page.lines.dropLastWhile { it.isEmpty() }.take(100).forEach(journal::addLine)
        player.overlays.open(journal)
    }

    private fun chapterOne(page: Page, player: Player, stage: Int) {
        page.heading("Chapter 1:")
        if (stage > Mm.SHOWN_SEAL) {
            page.add("The 10th squad never reached the shipyard: they were blown off course. King Narnode " +
                "Shareen sent me south to find out what became of them.")
            return
        }
        val narnode = Mm.narnode[player]
        val caranock = Mm.caranock[player]
        val daero = Mm.daero[player]
        if (narnode > 0) {
            page.heading("King Narnode Shareen:")
            page.add("The 10th squad of the Royal Guard went missing on a mission to decommission Glough's " +
                "shipyard in Karamja. Narnode asked me to find out whether they ever arrived.")
            if (narnode >= Mm.NARNODE_SEAL) {
                page.add("He gave me a copy of the Royal Seal to show that I act for him.")
            }
            if (caranock > Mm.CARANOCK_DENIED) page.add("I have investigated the Karamjan shipyard.")
            else page.add("I agreed to investigate the ${NAME}Karamjan$TODO shipyard.", false)
            if (narnode >= Mm.NARNODE_ORDERS) {
                page.add("Narnode gave me handwritten orders.")
                if (daero > Mm.DAERO_FOUND) page.add("I took the orders to Daero.")
                else page.add("I must take the orders to the new High Tree Guardian, ${NAME}Daero$TODO, who " +
                    "works on the ${NAME}Grand Tree$TODO.", false)
            }
        }
        if (caranock > 0) {
            page.heading("G.L.O. Caranock:")
            if (Mm.foreman.on(player)) {
                page.add("The foreman says Caranock is the Gnome Liaison Officer at the shipyard.")
            }
            page.add("I told Caranock that the 10th squad are missing.")
            if (caranock > Mm.CARANOCK_MET) {
                page.add("Caranock says they never came, and spoke of strong southerly winds.")
                if (narnode >= Mm.NARNODE_HEARD_SHIPYARD) page.add("I have reported back to King Narnode.")
                else page.add("I should report back to ${NAME}King Narnode$TODO.", false)
            }
        }
        if (daero > 0) {
            page.heading("High Tree Guardian Daero:")
            page.add("I found Daero 'working' in the Grand Tree's bar.")
            if (daero > Mm.DAERO_FOUND) page.add("I gave him Narnode's orders.")
            if (daero > Mm.DAERO_ORDERS) {
                page.add("The orders send me on reconnaissance far south of Karamja, to test Caranock's claim " +
                    "that Garkor's squad was blown off course.")
            }
            if (daero > Mm.DAERO_MISSION) page.add("Daero took me to the underground military glider hangar.")
            if (daero > Mm.DAERO_REINIT) page.add("I have completed reinitialisation.")
            else if (daero == Mm.DAERO_REINIT) {
                page.add("The mission cannot begin until ${NAME}reinitialisation$TODO is complete.", false)
            }
        }
        if (Mm.waydar[player] > 0) {
            page.heading("Flight Commander Waydar:")
            page.add("Waydar and I landed our glider on a small island far to the south of Karamja.")
        }
        val lumdo = Mm.lumdo[player]
        if (lumdo > 0) {
            page.heading("Foot Soldier Lumdo:")
            page.add("I found Lumdo on a beach beside ten wrecked gnome gliders.")
            if (lumdo > Mm.LUMDO_ASKED_PROOF) {
                page.add("He says the squad was blown south before it reached the shipyard. They built two " +
                    "boats, and all but Lumdo sailed for the larger island to the west.")
            }
            page.add("I asked to be taken to the western island, but ${NAME}Lumdo$TODO will not leave his " +
                "post.", false)
        }
    }

    private fun jailed(page: Page, player: Player) {
        val count = Mm.jailCount[player]
        if (count == 0) return
        page.add("I made my rather painful way to a large village of monkeys.")
        if (count > 254) page.add("I have been caught and jailed too many times to count.")
        else if (count > 1) page.add("I have been caught and jailed $count times.")
    }

    private fun chapterTwo(page: Page, player: Player, stage: Int) {
        page.heading("Chapter 2:")
        if (stage > Mm.ARRIVED_ATOLL) {
            page.add("I found the rest of the 10th squad stranded on Ape Atoll. With Sergeant Garkor and High " +
                "Mage Zooknock I made what I need to spy on the monkeys: an amulet of monkey speak and a " +
                "monkey greegree.")
            return
        }
        jailed(page, player)
        val garkor = Mm.garkor[player]
        val zooknock = Mm.zooknock[player]
        if (garkor > 0) {
            page.heading("Sergeant Garkor:")
            page.add("I found Garkor hiding in the east of the village. He has listened in on Awowogei and " +
                "wants a monkey on the inside.")
            if (garkor == Mm.GARKOR_SENT_TO_ZOOKNOCK) {
                if (zooknock > Mm.ZOOKNOCK_TOLD_STORY) page.add("I have seen Zooknock about the 'disguise'.")
                else page.add("I must see the squad mage, ${NAME}Zooknock$TODO, about a monkey disguise.", false)
            }
        }
        if (zooknock > 0) {
            page.heading("High Mage Zooknock:")
            page.add("I found Zooknock with the sappers Waymottin and Bunkwicket at the end of the caves " +
                "under the island.")
            if (zooknock > Mm.ZOOKNOCK_HEARD_STORY) {
                page.add("They are tunnelling towards the jail, but it is slow work.")
            }
            if (zooknock > Mm.ZOOKNOCK_TOLD_STORY) {
                page.add("Zooknock can turn my body into a monkey's and help me speak with the monkeys.")
            }
            if (zooknock == Mm.ZOOKNOCK_ITEMS) items(page, player)
        }
    }

    private fun items(page: Page, player: Player) {
        page.add("I am collecting items for ${NAME}Zooknock$TODO to cast his spells on.", false)
        val amulet = Mm.collectingAmulet.on(player)
        page.add(if (amulet) "For the monkey amulet he still needs:" else "For the monkey amulet he needed:",
            !amulet)
        page.lines.removeLast()
        page.add("- A gold bar.", Mm.gaveGoldBar.on(player) || !amulet)
        page.lines.removeLast()
        page.add("- A monkey amulet mould.", Mm.gaveMould.on(player) || !amulet)
        page.lines.removeLast()
        page.add("- Something to do with monkey speech.", Mm.gaveDentures.on(player) || !amulet)
        val talisman = Mm.collectingTalisman.on(player)
        page.add(if (talisman) "For the monkey talisman he still needs:" else "For the monkey talisman he needed:",
            !talisman)
        page.lines.removeLast()
        page.add("- An authentic magical monkey talisman.", Mm.gaveTalisman.on(player) || !talisman)
        page.lines.removeLast()
        page.add("- Some kind of monkey remains.", Mm.gaveRemains.on(player) || !talisman)
    }

    private fun chapterThree(page: Page, player: Player, stage: Int) {
        page.heading("Chapter 3:")
        if (stage >= Mm.DEMON_DEFEATED) {
            page.add("On Garkor's advice I went to Awowogei as a Karamjan monkey and proposed an alliance. I " +
                "proved myself by freeing a monkey from Ardougne Zoo and won his favour.")
            return
        }
        jailed(page, player)
        val garkor = Mm.garkor[player]
        val awowogei = Mm.awowogei[player]
        if (garkor > 0) {
            page.heading("Sergeant Garkor:")
            if (garkor > Mm.GARKOR_SENT_TO_ZOOKNOCK) {
                page.add("Garkor wants me to seek an audience with Awowogei, posing as an envoy from the " +
                    "monkeys of Karamja.")
            } else {
                page.add("I should show ${NAME}Garkor$TODO my monkey disguise.", false)
            }
            if (awowogei == 0) {
                if (garkor > Mm.GARKOR_WRONG_MONKEY) {
                    page.add("I have disguised myself as a Karamjan monkey.")
                    page.add("I must seek an audience with ${NAME}Awowogei$TODO and propose an alliance " +
                        "from the monkeys of ${NAME}Karamja$TODO.", false)
                } else if (garkor == Mm.GARKOR_WRONG_MONKEY) {
                    page.add("I must disguise myself as a ${NAME}Karamjan monkey$TODO.", false)
                }
            }
            if (garkor > Mm.GARKOR_PLAN) {
                page.add("Waymottin and Bunkwicket overheard Caranock and Waydar plotting with Awowogei to " +
                    "destroy the 10th squad with a spell that gathers them in one place. Garkor gave me a " +
                    "sigil that marks me as one of the squad, so the spell will take me too.")
            }
            if (garkor == Mm.GARKOR_SIGIL) {
                page.add("I have been warned not to wear the ${NAME}sigil$TODO until I am ready.", false)
            }
        }
        if (awowogei > 0) {
            page.heading("Awowogei:")
            if (awowogei > Mm.AWOWOGEI_TASK) {
                page.add("I freed a monkey from the zoo in Ardougne and showed it to Awowogei. I seem to " +
                    "have earned his trust.")
                if (garkor < Mm.GARKOR_PLAN) page.add("I should tell ${NAME}Garkor$TODO.", false)
            } else {
                page.add("To prove my worth I must free a Karamjan monkey from the zoo in " +
                    "${NAME}Ardougne$TODO and bring it to ${NAME}Awowogei$TODO.", false)
            }
        }
    }

    private fun ending(page: Page, player: Player, stage: Int) {
        if (stage >= Mm.DEMON_DEFEATED) {
            page.heading("Chapter 4:")
            page.add("With the 10th squad's help I slew Glough's 'pet', which proved to be a Jungle Demon. I " +
                "doubt I have seen the last of Glough, his demons or the monkeys.", stage > Mm.DEMON_DEFEATED)
            if (stage == Mm.DEMON_DEFEATED) page.add("I must now report to ${NAME}King Narnode$TODO.", false)
            else page.add("I have reported to King Narnode.")
        }
        if (stage > Mm.REPORTED) page.add("He gave me a huge stack of gold coins and several diamonds.")
        if (stage >= Mm.COMPLETE) {
            page.lines += "@red@QUEST COMPLETE!"
            page.lines += ""
            if (stage > Mm.COMPLETE) {
                page.add("I found Daero and enrolled in the Royal Guard's training programme.")
            } else {
                page.add("I should find ${NAME}Daero$TODO and enrol in the Royal Guard's training " +
                    "programme.", false)
            }
        }
    }
}
