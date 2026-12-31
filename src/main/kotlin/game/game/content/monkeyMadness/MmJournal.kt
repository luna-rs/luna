package game.content.monkeyMadness

import game.content.monkeyMadness.MonkeyMadness as Mm
import game.content.grandTree.GrandTree
import game.content.treeGnomeVillage.TreeGnomeVillage
import game.player.QuestJournalInterface
import io.luna.game.model.mob.Player

/**
 * Chapter and progress text from Lost City revision 291, using Luna's saved quest fields.
 *
 * @author lare96
 */
internal object MmJournal {

    fun open(player: Player) {
        val stage = Mm.stage(player)
        val jailCount = Mm.jailCount[player]
        val text = buildString {
            if (stage == 0) {
                if (GrandTree.stage(player) < GrandTree.COMPLETE || TreeGnomeVillage.stage(player) < TreeGnomeVillage.COMPLETE) {
                    append("@dbl@I must complete @dre@The Grand Tree@dbl@ to start this quest.|@dbl@I must complete @dre@Tree Gnome Village@dbl@ to start this quest.")
                } else {
                    append("@dbl@In @dre@The Grand Tree@dbl@, I exposed the treachery of @dre@King Narnode Shareen's@dbl@ then High Tree Guardian, @dre@Glough@dbl@. @dre@Glough@dbl@ has since been deposed. To start this quest I must check how @dre@King Shareen@dbl@ is faring.")
                }
                append("||@dbl@To complete this quest I need:|@dbl@- To be able to defeat a @dre@level 195 Jungle Demon")
                return@buildString
            }
            append("@dre@Chapter 1:||")
            if (stage > Mm.SHOWN_SEAL) {
                append("@str@I have found that the 10th squad were indeed blown off ")
                append("@str@course and never reached the shipyard. I am currently on a ")
                append("@str@mission for King Narnode Shareen to investigate their|")
                append("@str@whereabouts.")
            } else {
                if (Mm.narnode[player] > 0) {
                    append("@dre@King Narnode Shareen:||")
                    append("@str@The 10th squad of Narnode's Royal Guard went missing during ")
                    append("@str@a mission to decommission Glough's ship building facilities ")
                    append("@str@in Karamja.||")
                    append("@str@Narnode has asked if I would find out if the 10th squad ever ")
                    append("@str@reached the shipyard.||")
                    if (Mm.narnode[player] >= 3) {
                        append("@str@Narnode has given me a copy of the Royal Seal so that I may ")
                        append("@str@identify myself as his envoy.||")
                    }
                    if (Mm.caranock[player] > 2) {
                        append("@str@I have investigated the Karamjan shipyard.||")
                    } else {
                        append("@dbl@I have agreed to investigate the @dre@Karamjan@dbl@ shipyard.||")
                    }
                    if (Mm.narnode[player] >= 7) {
                        append("@str@Narnode has given me some handwritten orders.||")
                        if (Mm.daero[player] > 1) {
                            append("@str@I have taken the orders to Daero.||")
                        } else {
                            append("@dbl@I must take the orders to the new High Tree @dbl@Guardian,|@dre@Daero@dbl@, @dbl@who works on the @dre@Grand Tree@dbl@.||")
                        }
                    }
                }
                if (Mm.caranock[player] > 0) {
                    append("@dre@G.L.O. Caranock:||")
                    if (Mm.foreman.on(player)) {
                        append("@str@The foreman told me that Caranock is the Gnome Liason|@str@Officer at the shipyard.||")
                    }
                    append("@str@I have told Caranock that the 10th squad are missing.||")
                    if (Mm.caranock[player] > 1) {
                        append("@str@Caranock said that the 10th squad never made it to the|")
                        append("@str@shipyard. He mentioned something about seriously strong|")
                        append("@str@southern winds.||")
                        if (Mm.narnode[player] >= 4) {
                            append("@str@I have reported back to King Narnode.||")
                        } else {
                            append("@dbl@I should report back to @dre@King Narnode@dbl@.||")
                        }
                    }
                }
                if (Mm.daero[player] > 0) {
                    append("@dre@High Tree Guardian Daero:||")
                    append("@str@I found Daero 'working' in the Grand Tree Bar.")
                    if (Mm.daero[player] > 1) {
                        append("||@str@I have given Narnode's orders to Daero.")
                    }
                    if (Mm.daero[player] > 2) {
                        append("||@str@The orders say I am to undertake a reconnaisance mission|")
                        append("@str@far to the south of Karamja to investigate Caranock's|")
                        append("@str@claim that Garkor's squad were blown off course.")
                    }
                    if (Mm.daero[player] > 3) {
                        append("||@str@I have been taken to the Underground Military Glider Hangar.")
                    }
                    if (Mm.daero[player] > 5) {
                        append("||@str@I have completed reinitialisation.")
                    } else if (Mm.daero[player] == 5) {
                        append("||@dbl@I cannot go on the mission until reinitialisation has been|@dbl@completed.")
                    }
                }
                if (Mm.waydar[player] > 0) {
                    append("||@dre@Flight Commander Waydar:||")
                    append("@str@Waydar and I landed our glider on a small island far to the|@str@south of Karamja.")
                }
                if (Mm.lumdo[player] > 0) {
                    append("||@dre@Foot Soldier Lumdo:||")
                    append("@str@I found Lumdo standing on a beach near ten crashed gnome|@str@gliders.")
                    if (Mm.lumdo[player] > 1) {
                        append("||@str@Lumdo said the 10th squad were blown off course to the|")
                        append("@str@south before they ever reached the shipyard. After|")
                        append("@str@crashing on a small island, they collected enough wood to|")
                        append("@str@make two boats. All the squad, apart from Lumdo, sailed to|")
                        append("@str@the larger island to the west. Lumdo was left to|")
                        append("@str@guard the crashed gliders.")
                    }
                    append("||@dbl@I have asked to be taken to the western island, but @dre@Lumdo@dbl@|@dbl@refuses to leave his post.")
                }
            }

            if (stage > Mm.SHOWN_SEAL) {
                append("||@dre@Chapter 2:")
            }

            if (stage > Mm.ARRIVED_ATOLL) {
                append("||@str@I have made contact with the rest of the 10th squad, who are ")
                append("@str@stranded on an island called Ape Atoll. I have been working ")
                append("@str@with Sergeant Garkor and High Mage Zooknock to create items ")
                append("@str@which will allow me to spy on the monkeys: an amulet of ")
                append("@str@monkey speak and a monkey greegree.")
            } else if (stage == Mm.ARRIVED_ATOLL) {
                if (jailCount > 0) {
                    append("||@str@I have made my rather painful way to a large village|")
                    append("@str@populated by various types of monkey.")
                    if (jailCount > 254) {
                        append("||@str@I have been caught and jailed far too many times to keep @str@count.")
                    } else if (jailCount > 1) {
                        append("||@str@I have been caught and jailed $jailCount times.")
                    }
                }
                if (Mm.garkor[player] > 0) {
                    append("||@dre@Sergeant Garkor:||")
                    append("@str@I found Sergeant Gakor hiding towards the east of the village. ")
                    append("@str@Having eavesdropped on Awowogei's plans, he has|@str@come to ")
                    append("the conclusion that they need a monkey on the|@str@inside.")
                    if (Mm.garkor[player] == 2) {
                        if (Mm.zooknock[player] > 3) {
                            append("||@str@I have seen Zooknock about the so called monkey 'disguise'.")
                        } else {
                            append("||@dbl@I must see the squad mage, @dre@Zooknock@dbl@, about obtaining a|")
                            append("@dbl@monkey disguise.|")
                        }
                    }
                }
                if (Mm.zooknock[player] > 0) {
                    append("||@dre@High Mage Zooknock:||")
                    append("@str@I found Zooknock and the sappers Waymottin and|@str@Bunkwicket")
                    append(" working at the end of an underground cave|@str@system.")
                    if (Mm.zooknock[player] > 2) {
                        append("||@str@Zooknock and the sappers are attempting to tunnel their way ")
                        append("@str@beneath the jail. However, progress is slow.")
                    }
                    if (Mm.zooknock[player] > 3) {
                        append("||@str@Zooknock is capable of transforming my body into that of a ")
                        append("@str@monkey. He can also help me communicate with the|@str@monkeys.")
                    }
                    if (Mm.zooknock[player] == 5) {
                        append("||@dbl@I am collecting items for @dre@Zooknock@dbl@ so that he may cast his|@dbl@spells.")
                        if (Mm.collectingAmulet.on(player)) {
                            append("||@dbl@For the monkey amulet I still need to give him:")
                        } else {
                            append("||@str@For the monkey amulet I needed to give him:")
                        }
                        if (Mm.gaveGoldBar.on(player)) {
                            append("|@str@ - A gold bar.")
                        } else {
                            append("|@dre@ - A gold bar.")
                        }
                        if (Mm.gaveMould.on(player)) {
                            append("|@str@ - A monkey amulet mould.")
                        } else {
                            append("|@dre@ - A monkey amulet mould.")
                        }
                        if (Mm.gaveDentures.on(player)) {
                            append("|@str@ - Something to do with monkey speech.")
                        } else {
                            append("|@dre@ - Something to do with monkey speech.")
                        }
                        append("||@dbl@For the monkey talisman I still need:")
                        if (Mm.gaveTalisman.on(player)) {
                            append("|@str@ - An authentic magical monkey talisman.")
                        } else {
                            append("|@dre@ - An authentic magical monkey talisman.")
                        }
                        if (Mm.gaveRemains.on(player)) {
                            append("|@str@ - Some kind of monkey remains.")
                        } else {
                            append("|@dre@ - Some kind of monkey remains.")
                        }
                    }
                }
            }

            if (stage >= Mm.DEMON_DEFEATED) {
                append("||@dre@Chapter 3:")
                append("||@str@On Garkor's advice, I disguised myself as a Karamjan monkey ")
                append("@str@and proposed an alliance with Awowogei. Having proved my ")
                append("@str@worthiness by rescuing a monkey from Ardougne Zoo, I earnt ")
                append("@str@Awowogei's favour.")
            } else if (stage >= Mm.CHAPTER_2_DONE) {
                append("||@dre@Chapter 3:")
                if (jailCount > 0) {
                    append("||@str@I have made my rather painful way to a large village|")
                    append("@str@populated by various types of monkey.")
                    if (jailCount > 254) {
                        append("||@str@I have been caught and jailed far too many times to keep @str@count.")
                    } else if (jailCount > 1) {
                        append("||@str@I have been caught and jailed $jailCount times.")
                    }
                }
                if (Mm.garkor[player] > 0) {
                    append("||@dre@Sergeant Garkor:||")
                    append("@str@I found Sergeant Gakor hiding towards the east of the village. ")
                    append("@str@Having eavesdropped on Awowogei's plans, he has|@str@come to ")
                    append("the conclusion that they need a monkey on the|@str@inside.")
                    if (Mm.garkor[player] >= 2) {
                        if (Mm.zooknock[player] > 3) {
                            append("||@str@I have seen Zooknock about the so called monkey @str@'disguise'.")
                        } else {
                            append("||@dbl@I must see the squad mage, @dre@Zooknock@dbl@, about obtaining a|")
                            append("@dbl@monkey disguise.|")
                        }
                    }
                    if (Mm.garkor[player] > 2) {
                        append("||@str@Garkor wants me to seek audience with Awowogei, @str@pretending that I am an envoy from the monkeys of Karamja.")
                    }
                    if (Mm.awowogei[player] == 0) {
                        if (Mm.garkor[player] > 3) {
                            append("||@str@I have disguised myself as a Karamjan monkey.")
                        } else if (Mm.garkor[player] == 3) {
                            append("||@dbl@I must disguise myself as a Karamjan monkey.")
                        }
                    }
                    if (Mm.garkor[player] > 3 && Mm.awowogei[player] == 0) {
                        append("||@dbl@I must seek audience with @dre@Awowogei@dbl@, proposing an alliance from the monkeys of @dre@Karamja@dbl@.")
                    }
                    if (Mm.garkor[player] > 5) {
                        append("||@str@Waymottin and Bunkwicket overheard Caranock and Waydar @str@Colluding with Awowogei to destroy the 10th squad. They plan @str@to use a spell to teleport all the squad to a single location. In ")
                        append("@str@order to fool this spell, Garkor has given me a sigil which @str@identifies me with the squad. When the spell is used, I will be @str@teleported along with the squad. Together we should be able @str@to face whatever we find.")
                    }
                    if (Mm.garkor[player] == 6) {
                        append("||@dre@I have been warned not to wear the sigil until I am ready.")
                    }
                }
                if (Mm.awowogei[player] > 0) {
                    append("||@dre@Awowogei:||")
                    if (Mm.awowogei[player] > 1) {
                        append("@str@I have rescued one of the monkeys from the zoo in Ardougne@str@and have shown the evidence to Awowogei. I appear to have@str@earnt Awowogei's favour.")
                    } else if (Mm.awowogei[player] == 1) {
                        append("@dbl@To demonstrate my worthiness, I have been asked to rescue one of the Karamjan type of monkey from the zoo in @dre@Ardougne@dbl@.")
                    }
                }
            }

            if (stage > Mm.DEMON_DEFEATED) {
                append("||@str@With the help of the 10th squad I managed to slay Glough's ")
                append("@str@'pet,' which turned out to be of all things a|@str@Jungle Demon. ")
                append("Somehow I don't think that is the last I'll be @str@seeing of Glough, his demons or the monkeys...")
                append("||@str@I have reported to King Narnode.")
            } else if (stage == Mm.DEMON_DEFEATED) {
                append("||@dbl@With the help of the 10th squad I managed to slay @dre@Glough's@dbl@ ")
                append("'pet,' which turned out to be of all things a|@dre@Jungle Demon@dbl@. ")
                append("Somehow I don't think that is the last I'll be seeing of @dre@Glough@dbl@, his demons or the monkeys...")
                append("||@dbl@I must now report to @dre@King Narnode@dbl@.")
            }

            if (stage > Mm.REPORTED) {
                append("||@str@He gave me a huge stack of gold coins and several |@str@diamonds.")
            }

            if (stage >= Mm.COMPLETE) {
                append("||@red@QUEST COMPLETE!")
            }

            if (stage > Mm.COMPLETE) {
                append("||@str@I found Daero and enrolled in the Royal Guard training @str@programme. I underwent a series of exercises designed to @str@increase strength and stamina. This was followed by training @str@my attack and defence techniques.")
            } else if (stage == Mm.COMPLETE) {
                append("||@dbl@I should find Daero and enroll with the Royal Guard training programme.")
            }
        }
        val journal = QuestJournalInterface("Monkey Madness")
        journal.addText(text)
        player.overlays.open(journal)
    }
}
