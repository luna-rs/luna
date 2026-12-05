package game.content.monkeyMadness

import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.content.nativeTravel.NativeVoyages
import game.content.quests.Quest
import game.content.quests.QuestGates
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.Expression

/**
 * The way south: Daero and the hangar under the Stronghold, Flight Commander Waydar and Lumdo's boat. Their repeat
 * journeys are the native voyages; this decides who is taken and tells the story on the way.
 *
 * @author TheLining
 */
object MmFlight {
    private val poweredHangar = Position(2649, 4516)
    private val strengthRoom = Position(2482, 3481, 1)
    private val techniqueRoom = Position(2484, 3490, 1)

    private fun DialogueQueueBuilder.daero(vararg text: String) = npc(Mm.DAERO, *text)

    private fun DialogueQueueBuilder.waydar(vararg text: String) = npc(Mm.WAYDAR, *text)

    private fun DialogueQueueBuilder.lumdo(vararg text: String) = npc(Mm.LUMDO, *text)

    private fun inHangar(position: Position) = HangarPuzzle.inUnpoweredHangar(position) ||
        (position.x in 2560..2687 && position.y in 4480..4607)

    private fun onCrashIsland(position: Position) = position.x in 2880..2943 && position.y in 2688..2751

    private fun inArena(position: Position) = position.x in 2688..2751 && position.y in 9152..9215

    private fun onApeAtoll(position: Position) = position.x in 2688..2815 && position.y in 2688..2815

    internal fun canBoard(player: Player, route: NativeVoyages.Route): Boolean {
        val openVoyage = !Mm.started(player) && QuestGates.passes(player, Quest.MONKEY_MADNESS)
        return when (route) {
            NativeVoyages.Route.TO_MILITARY_HANGAR -> openVoyage || Mm.daero[player] >= Mm.DAERO_REINIT_DONE
            NativeVoyages.Route.TO_CRASH_ISLAND -> openVoyage || Mm.daero[player] >= Mm.DAERO_DONE
            NativeVoyages.Route.TO_APE_ATOLL -> openVoyage || Mm.lumdo[player] >= Mm.LUMDO_SAILED
            else -> true
        }
    }

    /**
     * Whether the quest answers for [npc]. A player who has not begun it is left to the open voyages unless quests
     * are gated.
     */
    fun talk(player: Player, npc: Npc): Boolean {
        if (!Mm.started(player) && NativeVoyages.route(npc)?.let { canBoard(player, it) } == true) return false
        when (npc.id) {
            Mm.DAERO -> daero(player, npc)
            Mm.WAYDAR -> waydar(player, npc)
            Mm.LUMDO -> lumdo(player, npc)
            else -> return false
        }
        return true
    }

    private fun daero(player: Player, npc: Npc) {
        val stage = Mm.stage(player)
        val progress = Mm.daero[player]
        when {
            inHangar(npc.position) -> hangar(player)
            Mm.narnode[player] < Mm.NARNODE_ORDERS -> player.talk {
                text("Daero seems like he is enjoying himself too much to talk.")
            }
            stage == Mm.TRAINED -> player.talk {
                player("I need to return to Crash Island.")
                daero("You know the routine...")
                box(MmNarnode.BLINDFOLD, "You wear the blindfold Daero hands you.")
                then(::toHangar)
            }
            stage == Mm.COMPLETE -> training(player)
            progress >= Mm.DAERO_HANGAR -> player.talk {
                daero("Hello again, adventurer. Would you like to return to the hangar?")
                choose(option("Yes") {
                    it.talk {
                        player("Yes please.")
                        box(MmNarnode.BLINDFOLD, "You wear the blindfold Daero hands you.")
                        then(::toHangar)
                    }
                }, option("No") {
                    it.talk {
                        player("Not right now, thanks.")
                        daero("Very well. Come back when you do.")
                    }
                })
            }
            progress == Mm.DAERO_MISSION -> briefing(player)
            progress == Mm.DAERO_ORDERS -> player.talk {
                player("What do the orders say?")
                then(::decode)
            }
            progress == Mm.DAERO_FOUND -> handOver(player)
            else -> player.talk {
                player("Are you Daero?")
                daero("Indeed I am. And you are?")
                player("An adventurer. I'm in the service of your King at present.")
                mark { Mm.daero[it] = Mm.DAERO_FOUND }
                daero("I see. You must be the one who helped bring down my predecessor, Glough. I hope you'll find " +
                    "me a more honest replacement.")
                then(::handOver)
            }
        }
    }

    private fun handOver(player: Player) = player.talk {
        player("King Narnode asked me to bring you his orders.")
        daero("Then hand them over.")
        if (!player.inventory.contains(Mm.ORDERS)) {
            player("However, I seem to have lost them...")
            daero("Then you had better find them quickly. Our enemies could learn a great deal from them.")
        } else {
            then {
                if (Mm.daero[it] != Mm.DAERO_FOUND || !it.inventory.remove(Mm.ORDERS)) return@then
                Mm.daero[it] = Mm.DAERO_ORDERS
                it.talk {
                    box(Mm.ORDERS, "You hand King Narnode's orders to Daero.")
                    then(::decode)
                }
            }
        }
    }

    private fun decode(player: Player) = player.talk {
        daero("It's written in an old military code. Bear with me while I decode it.")
        then {
            MmScenes.timeline(it, null,
                0 to { reader: Player ->
                    reader.overlays.closeWindows()
                    reader.sendMessage("Daero starts decoding the orders.")
                },
                3 to { reader: Player ->
                    reader.talk {
                        daero("I hope you feel like a quest, adventurer...")
                        player("Why is that?")
                        daero("... because you're going to get one.")
                        player(Expression.ANGRY, "Tell me what the orders say!")
                        daero("Since you uncovered and dealt with a threat at the very top of the gnome hierarchy, " +
                            "the King has decreed that you are to be sent on a reconnaissance mission.")
                        player("Where to?")
                        mark { Mm.daero[it] = Mm.DAERO_MISSION }
                        daero("Far to the south of Karamja, further than any gnome has meant to travel. You are to " +
                            "test Caranock's claim that Garkor's squad was blown off course.")
                        daero("You must really have impressed the King.")
                        then(::briefing)
                    }
                })
        }
    }

    private fun briefing(player: Player) = player.talk {
        val topics = arrayListOf(option("Talk about the journey...", ::journey),
            option("Talk about the 10th squad...", ::squad), option("Talk about Caranock...", ::liaison))
        if (Mm.daeroJourney.on(player) && Mm.daeroSquad.on(player) && Mm.daeroCaranock.on(player)) {
            topics += option("Leave...", ::leave)
        }
        options(topics)
    }

    private fun DialogueQueueBuilder.back() = option("@blu@Return to previous menu.", ::briefing)

    private fun journey(player: Player) {
        Mm.daeroJourney.mark(player)
        player.talk {
            choose(option("What lies to the south of Karamja?") {
                it.talk {
                    player("What lies to the south of Karamja?")
                    daero("We don't know. The first reports spoke of a large atoll full of monkeys.")
                    player("Monkeys? Like the ones on Karamja?")
                    daero("From what I've heard, not quite like those monkeys...")
                    then(::journey)
                }
            }, option("How will I travel?") {
                it.talk {
                    player("How will I travel?")
                    daero("Arranging that is my job. We'll shortly visit a colleague of mine who will go with you.")
                    then(::journey)
                }
            }, option("Are you coming with me?") {
                it.talk {
                    player("Are you coming with me?")
                    daero("I'm afraid not. I must stay and safeguard the Grand Tree. A gnome agent will travel " +
                        "with you.")
                    then(::journey)
                }
            }, back())
        }
    }

    private fun squad(player: Player) {
        Mm.daeroSquad.mark(player)
        player.talk {
            choose(option("Why did the King send a squad of the Royal Guard?") {
                it.talk {
                    player("Why did the King send a squad of the Royal Guard?")
                    daero("The Royal Guard are elite soldiers, proven in battle and sworn to protect the Grand " +
                        "Tree, its King and his people.")
                    daero("In the face of danger they can more than look after themselves.")
                    player("So the King fears we've met a foe just as formidable?")
                    daero("He fears that, yes.")
                    then(::squad)
                }
            }, option("Who is Garkor?") {
                it.talk {
                    player("Who is Garkor?")
                    daero("Sergeant Garkor commands the 10th squad. He is a very able soldier. If his men are in " +
                        "trouble he'll be working without rest to get them out of it.")
                    daero("You should try to make contact with him.")
                    then(::squad)
                }
            }, option("Why are the 10th squad so famous?") {
                it.talk {
                    player("Why are the 10th squad so famous?")
                    daero("They are, as you humans say, the best of the best. Besides Sergeant Garkor they have a " +
                        "High Mage, two sappers and soldiers hardened by many battles.")
                    player("What is a sapper?")
                    daero("Think of an engineer. Or perhaps a munitions expert.")
                    then(::squad)
                }
            }, back())
        }
    }

    private fun liaison(player: Player) {
        Mm.daeroCaranock.mark(player)
        player.talk {
            choose(option("Who is Caranock?") {
                it.talk {
                    player("Who is Caranock?")
                    daero("I've never heard of him. By your report to the King he is the Gnome Liaison Officer at " +
                        "the eastern Karamja shipyard.")
                    then(::liaison)
                }
            }, option("What is a Gnome Liaison Officer?") {
                it.talk {
                    player("What is a Gnome Liaison Officer?")
                    daero("A post Glough created. They coordinate work between gnomes and other peoples in an area.")
                    then(::liaison)
                }
            }, option("I'm not so sure about Caranock...") {
                it.talk {
                    player("I'm not so sure about Caranock...")
                    daero("In what way?")
                    player("I can't say. He seemed a little suspicious, and very keen to see me go.")
                    daero("I don't know him. He's from before my time, so Glough will have picked him himself.")
                    then(::liaison)
                }
            }, back())
        }
    }

    private fun leave(player: Player) = player.talk {
        player("Let us go then.")
        daero("First I must introduce you to the colleague who will go with you on your mission.")
        choose(option("Who is it?") {
            it.talk {
                player("Who is it?")
                daero("His name is Flight Commander Waydar.")
                then(::blindfold)
            }
        }, option("I work better on my own...") {
            it.talk {
                player(Expression.ANGRY, "I work better on my own...")
                daero("Tough. You will be working with Flight Commander Waydar.")
                then(::blindfold)
            }
        })
    }

    private fun blindfold(player: Player) = player.talk {
        daero("We must go and meet Waydar now. For security I must ask you to wear a blindfold.")
        box(MmNarnode.BLINDFOLD, "You wear the blindfold Daero hands you.")
        then {
            Mm.daero.raise(it, Mm.DAERO_HANGAR)
            toHangar(it)
        }
    }

    private fun toHangar(player: Player) {
        val hangar = if (Mm.daero[player] < Mm.DAERO_REINIT_DONE) HangarPuzzle.unpoweredHangar() else poweredHangar
        MmScenes.fadeTravel(player, hangar)
    }

    /**
     * Daero inside the hangar.
     */
    private fun hangar(player: Player) {
        when (Mm.daero[player]) {
            Mm.DAERO_DONE -> player.talk { daero("Speak to Waydar when you are ready to leave.") }
            Mm.DAERO_REINIT_DONE -> player.talk {
                daero("Well done, adventurer. You have broken Glough's code. With reinitialisation complete, your " +
                    "journey can truly begin.")
                player("I've had some practice in the past.")
                daero("You are clearly a ${if (player.appearance.isMale) "man" else "woman"} of many talents.")
                if (MmTalk.find(player, Mm.WAYDAR, 14) != null) {
                    mark { Mm.daero[it] = Mm.DAERO_DONE }
                    daero("Flight Commander Waydar, now that reinitialisation is complete, I order you to fly to " +
                        "the south of Karamja with ${player.username}.")
                    waydar("Yes sir.")
                    daero("You are to keep ${if (player.appearance.isMale) "him" else "her"} safe on what may " +
                        "be a dangerous mission.")
                    waydar("Understood.")
                    daero("${player.username}, speak to Waydar when you are ready to leave.")
                    daero("And... good luck.")
                }
            }
            Mm.DAERO_REINIT -> player.talk {
                choose(option("Where is the hangar?") {
                    it.talk {
                        player("Where is the hangar?")
                        daero("We try to keep that secret. If you must know something, know that it lies directly " +
                            "beneath the Stronghold.")
                    }
                }, option("How do I leave?") {
                    it.talk {
                        player("How do I leave?")
                        daero("There is a teleporter round the corner. You must use that.")
                    }
                }, option("How do I return here later?") {
                    it.talk {
                        player("How do I return later?")
                        daero("Come and find me on the Grand Tree. I'll probably be at the bar.")
                    }
                }, option("What is reinitialisation?") {
                    it.talk {
                        player("What is reinitialisation?")
                        daero("Glough left a code on this place. It has to be entered now and then or the power " +
                            "fails.")
                        daero("Without it we can't power the machinery that deploys the military gliders.")
                    }
                })
            }
            Mm.DAERO_HANGAR -> player.talk {
                daero("Welcome, adventurer, to the Underground Military Glider Hangar.")
                player("Wow! Why would gnomes need such a place?")
                daero("We don't, in truth. It was part of Glough's planning. Had his attacks by land and sea " +
                    "failed, he meant to strike from the air.")
                daero("It is lucky you exposed him. These gliders are prototypes for a much improved design.")
                daero("Let me introduce you to Flight Commander Waydar.")
                if (MmTalk.find(player, Mm.WAYDAR, 14) != null) {
                    daero("Flight Commander Waydar, I would like you to meet ${player.username}.")
                    waydar("Greetings, High Tree Guardian.")
                    waydar("And greetings to you too, visitor.")
                    daero("Not just any visitor, Waydar. This is the one who exposed Glough and beat his demon.")
                    waydar("I see. Well, there are no demons left here.")
                    daero("Quite. ${if (player.appearance.isMale) "He" else "She"} is now on a secret mission for " +
                        "the King.")
                    daero("As you know, the 10th squad vanished on their way to decommission the eastern shipyard.")
                    daero("We still don't know what happened, but the evidence says they were blown far to the " +
                        "south.")
                    waydar("Their standard gliders must have fallen prey to the tropical weather.")
                    daero("When reinitialisation is complete, you are to fly south of Karamja with " +
                        "${player.username} and stay at ${if (player.appearance.isMale) "his" else "her"} side.")
                    waydar("We are no nearer to reinitialising, sir. The code is too hard. Glough may be the only " +
                        "one who could break it.")
                    daero(Expression.ANGRY, "That gnome will never set foot in this hangar again. He was and is a " +
                        "menace. Do you understand me?")
                    waydar("Yes sir.")
                    daero("Very well. Tell me when you have managed to reinitialise.")
                    mark { Mm.daero[it] = Mm.DAERO_REINIT }
                    daero("${player.username}, you will have to wait until reinitialisation is complete.")
                }
            }
        }
    }

    private fun DialogueQueueBuilder.daero(expression: Expression, vararg text: String) =
        npc(Mm.DAERO, expression, *text)

    private fun waydar(player: Player, npc: Npc) {
        when {
            onCrashIsland(npc.position) -> crashIsland(player, npc)
            Mm.daero[player] == Mm.DAERO_DONE -> player.talk {
                if (Mm.stage(player) < Mm.ARRIVED_ATOLL) {
                    waydar("Stock up well on food before we go. I can carry only enough for myself.")
                    waydar("And be wary of the local wildlife. I hear the bite is far worse than the noise.")
                    waydar("Do you wish to fly right now?")
                } else {
                    waydar("Shall we return to Crash Island?")
                }
                choose(option("Yes") {
                    it.talk {
                        player("Yes, let's go.")
                        waydar("As you wish.")
                        then { flyer -> if (MmTalk.near(flyer, npc)) NativeVoyages.travel(flyer, npc) }
                    }
                }, option("No") { it.talk { player("Not yet. I'll be back later.") } })
            }
            Mm.daero[player] == Mm.DAERO_REINIT_DONE -> player.talk {
                waydar("Well done on breaking the code. You should speak to the High Tree Guardian.")
            }
            Mm.daero[player] == Mm.DAERO_REINIT -> player.talk {
                choose(option("What are military gliders?") {
                    it.talk {
                        player("What are military gliders?")
                        waydar("As Daero said, a prototype for a new glider: reinforced, yet built of lighter " +
                            "materials. They fly further and carry more.")
                    }
                }, option("Why are the gliders folded against the wall?") {
                    it.talk {
                        player("Why are the gliders folded against the wall?")
                        waydar("It is the most compact way to store them. They will stay like that until the " +
                            "hangar is fully powered, and that needs reinitialisation.")
                    }
                }, option("When will reinitialisation be completed?") {
                    it.talk {
                        player("When will reinitialisation be completed?")
                        waydar("I can't be sure. It is a hard code. It may happen the next instant, or it may not.")
                        waydar("You could even try to solve it yourself.")
                    }
                }, option("Where is the reinitialisation code?") {
                    it.talk {
                        player("Where is the reinitialisation code?")
                        waydar("It must be entered at the red control panel, by the wall over there.")
                    }
                })
            }
            else -> player.talk { waydar("Sorry, I am not authorised to talk to you.") }
        }
    }

    private fun crashIsland(player: Player, npc: Npc) {
        if (Mm.waydar[player] == 0) {
            player.talk {
                player("Where are we?")
                waydar("I'm not sure. This seems to be where the 10th squad came down: the number of gliders is " +
                    "right. Sadly for them, theirs look past repair.")
                mark { Mm.waydar[it] = Mm.WAYDAR_LANDED }
                player("Did our glider survive?")
                waydar("Of course.")
            }
            return
        }
        if (Mm.stage(player) > Mm.SHOWN_SEAL) {
            player.talk {
                choose(option("Are you sure you cannot come to the island?") {
                    it.talk {
                        player("Are you sure you cannot come to the island?")
                        waydar("I am sure.")
                    }
                }, option("I need to return to your kingdom.") {
                    it.talk {
                        player("I need to return to your kingdom.")
                        if (Mm.stage(it) > Mm.ARRIVED_ATOLL) {
                            waydar("Hmmm... as you wish... Why are you looking at me like that?")
                            player("Oh, no reason...")
                        } else {
                            waydar("As you wish...")
                        }
                        then { flyer -> flyHome(flyer, npc) }
                    }
                })
            }
            return
        }
        player.talk {
            val topics = arrayListOf(option("What shall we do now?") {
                it.talk {
                    player("What shall we do now?")
                    waydar("As we came down I saw a large inhabited island far to the west. I suggest we try to " +
                        "make our way there.")
                }
            }, option("Do you recognise the gnome on the beach?") {
                it.talk {
                    player("Do you recognise the gnome on the beach?")
                    waydar("If I recall correctly, and I probably do, he is Lumdo of the 10th squad. I imagine he " +
                        "was left to guard their gliders.")
                }
            }, option("Can you take me back to your kingdom?") {
                it.talk {
                    player("Can you take me back to your kingdom?")
                    waydar("Let me remind you that we are on a mission for King Narnode. We must attend to it.")
                    player(Expression.ANGRY, "My mission involves leaving this island!")
                    waydar("This is highly irregular.")
                    then { flyer -> flyHome(flyer, npc) }
                }
            })
            if (Mm.lumdo[player] > Mm.LUMDO_ASKED_PROOF) {
                topics += option("I cannot convince Lumdo to take us to the island...") { overrule(it) }
            }
            options(topics)
        }
    }

    private fun flyHome(player: Player, npc: Npc) {
        if (MmTalk.near(player, npc)) NativeVoyages.travel(player, npc)
    }

    private fun overrule(player: Player) = player.talk {
        player("I cannot convince Lumdo to take us to the island...")
        waydar("What is the problem?")
        player("He says Garkor ordered him to guard their gliders until the others return.")
        waydar("His zeal is to be expected. The Royal Guard, and the 10th squad above all, are known for their " +
            "fierce loyalty.")
        player("Can you do anything?")
        waydar("I would rather not be involved. My mission is to protect you.")
        player(Expression.ANGRY, "You must do something!")
        waydar("You are becoming tiresome, human. As you wish.")
        if (MmTalk.find(player, Mm.LUMDO, 10) != null) {
            waydar("Foot soldier Lumdo of the 10th squad.")
            lumdo("Yes?")
            waydar("I am Flight Commander Waydar. I believe your Sergeant ordered you to guard these gliders?")
            lumdo("That is correct, Commander.")
            waydar("I need not remind you that I outrank Garkor. From this moment your orders are to carry the " +
                "human to the atoll and wait there until you are needed.")
            lumdo("Garkor will not be pleased!")
            waydar("Then he can take it up with me himself.")
            player("Waydar! Won't you come with me to the island?")
            waydar("No. After all, somebody has to look after the gliders.")
            player(Expression.ANGRY, "But it is your mission to protect me!")
            waydar("Enough. Return here when you are done.")
            then { MmScenes.play(it, shipyardScene) }
        }
    }

    private val shipyardScene = MmScenes.Scene(
        caption = "Meanwhile, far away in Karamja...",
        viewer = Position(2596, 4581), camera = Position(2599, 4581), cameraHeight = 400,
        focus = Position(2609, 4581), focusHeight = 160, landing = Mm.APE_ATOLL_LANDING,
        script = { dialogue, _ ->
            val foreman = Mm.FOREMAN_SCENE
            val caranock = Mm.CARANOCK_SCENE
            dialogue.npc(foreman, "The workers are getting restless, Caranock.")
                .npc(caranock, "I know...")
                .npc(foreman, "All this talk of Glough being replaced is doing nothing for their... morale.")
                .npc(caranock, Expression.ANGRY, "Look, I know.")
                .npc(foreman, Expression.ANGRY, "These men have children to feed and wives to worry for them. We " +
                    "all depend on this shipyard.")
                .npc(foreman, Expression.ANGRY, "If nothing is done soon they will revolt, and I won't be able to " +
                    "stop them.")
                .npc(caranock, Expression.ANGRY, "Stop worrying. I'm working on something -")
                .npc(foreman, Expression.ANGRY, "On what? You're always working on something, and all we hear is " +
                    "bad news.")
                .npc(foreman, Expression.ANGRY, "First Glough vanishes. Then word of a missing squad of the Royal " +
                    "Guard near here. And what of that human the King sent?")
                .npc(caranock, Expression.ANGRY, "The human means nothing. If it becomes a nuisance I will have " +
                    "it... removed. Until then, let it go on hunting for that blasted 10th squad.")
                .npc(foreman, "I'm still worried. What am I to tell the men?")
                .npc(caranock, "Glough left a few of his agents in the gnome airforce. I'm working with them.")
                .npc(caranock, "For now, have your men carry on with the battleships. Give me some time.")
                .npc(foreman, "I hope you're right, Caranock. For your sake, for mine, for all our sakes...")
        },
        finish = {
            Mm.advance(it, Mm.ARRIVED_ATOLL)
            Mm.lumdo[it] = Mm.LUMDO_SAILED
        },
        after = { MmScenes.chapter(it, 2) })

    private fun lumdo(player: Player, npc: Npc) {
        when {
            inArena(npc.position) -> return
            onApeAtoll(npc.position) -> player.talk {
                player("Can you take me back to Crash Island?")
                lumdo("As you wish.")
                then { if (MmTalk.near(it, npc)) NativeVoyages.travel(it, npc) }
            }
            Mm.lumdo[player] == Mm.LUMDO_SAILED -> player.talk {
                player("Can you take me back to Ape Atoll?")
                lumdo("As you wish.")
                then { if (MmTalk.near(it, npc)) NativeVoyages.travel(it, npc) }
            }
            Mm.lumdo[player] == Mm.LUMDO_REFUSED -> player.talk {
                player("Will you take me to the atoll?")
                lumdo("I am under direct orders to remain here.")
            }
            Mm.lumdo[player] == Mm.LUMDO_ASKED_PROOF -> story(player)
            else -> player.talk {
                lumdo("Who are you two?")
                player("We are on a mission for King Narnode Shareen. I am ${player.username} and this is Flight " +
                    "Commander Waydar.")
                lumdo("What business have you here?")
                player("We are looking into the disappearance of the 10th squad of the Royal Guard. Am I right " +
                    "to think that you, Lumdo, are one of them?")
                lumdo("I might be. Can you prove you are who you say you are?")
                mark { Mm.lumdo[it] = Mm.LUMDO_ASKED_PROOF }
                if (player.inventory.contains(Mm.ROYAL_SEAL)) {
                    player(Expression.ANGRY, "I have the Gnome Royal Seal.")
                    box(Mm.ROYAL_SEAL, "You show Lumdo the Royal Seal.")
                    lumdo("I see. Forgive my distrust.")
                } else {
                    player(Expression.ANGRY, "We flew here on a military gnome glider. Is that not proof enough?")
                    lumdo("I suppose it is. Forgive my distrust.")
                }
                then(::story)
            }
        }
    }

    private fun story(player: Player) = player.talk {
        player("So are you Lumdo of the 10th squad?")
        lumdo("I am indeed -")
        player("Where is the rest of your squad? Where is your Sergeant?")
        lumdo("Let me begin at the beginning, human.")
        lumdo("We were on our way to decommission Glough's old shipyard in eastern Karamja, as you likely know. " +
            "We chose a bad day to fly.")
        lumdo("With one gnome to a glider each was very light. The wind carried us south like leaves before we " +
            "ever reached that island.")
        player("Did you crash straight here?")
        lumdo("Yes. The wind drove us into the treetops and tore the canvas from our gliders. We dragged what " +
            "was left onto this beach.")
        player("What did you do then?")
        lumdo("As we fell, Sergeant Garkor saw a large inhabited atoll to our west. You can't see it from here, " +
            "but it is within sailing distance.")
        lumdo("We gathered wood enough for two boats. The Sergeant took the rest of the squad in the larger one " +
            "to explore the island.")
        player("And you are to guard the gliders until they return?")
        lumdo("Affirmative.")
        mark { Mm.lumdo[it] = Mm.LUMDO_REFUSED }
        player("You must take us to the island. The High Tree Guardian has ordered me to reach your Sergeant.")
        lumdo(Expression.ANGRY, "And the Sergeant has ordered me to stay here.")
        player("You will not take me?")
        lumdo(Expression.ANGRY, "I will not take orders from you.")
    }

    private fun DialogueQueueBuilder.lumdo(expression: Expression, vararg text: String) =
        npc(Mm.LUMDO, expression, *text)

    /**
     * The Royal Guard training Daero gives to a new member of the 10th squad.
     */
    private fun training(player: Player) = player.talk {
        player("Good day, High Tree Guardian.")
        daero("Hello there. I hear your mission is complete.")
        player("News travels fast on this tree. I expect you also know that I'm to join the Royal Guard's training " +
            "programme.")
        daero("Indeed I do.")
        player("How long does it take?")
        daero("For you, it should take hardly any time at all.")
        player("Then let us begin.")
        daero("Enthusiasm. I like that. We begin with exercises to build your strength and stamina.")
        daero("Then we follow them by improving your attack and defence techniques.")
        daero("Let us begin. You must choose what you want to focus on:")
        choose(option("Focus on increasing strength and stamina...") { train(it, true) },
            option("Focus on improving attack and defence techniques...") { train(it, false) })
    }

    private fun train(player: Player, strength: Boolean) {
        if (Mm.stage(player) != Mm.COMPLETE) return
        val room = if (strength) strengthRoom else techniqueRoom
        val home = player.position
        MmScenes.timeline(player, home,
            0 to { it: Player ->
                it.overlays.closeWindows()
                MmScenes.fade(it, MmScenes.FADE_OUT)
            },
            3 to { it: Player ->
                it.move(room)
                MmScenes.card(it, first = "Several hours later...")
            },
            12 to { it: Player ->
                it.overlays.closeWindows()
                MmScenes.fade(it, MmScenes.FADE_IN)
            },
            15 to { it: Player ->
                MmScenes.clearFade(it)
                if (Mm.advance(it, Mm.TRAINED)) {
                    val major = if (strength) listOf(Skill.STRENGTH, Skill.HITPOINTS) else listOf(Skill.ATTACK, Skill.DEFENCE)
                    val minor = if (strength) listOf(Skill.ATTACK, Skill.DEFENCE) else listOf(Skill.STRENGTH, Skill.HITPOINTS)
                    major.forEach { skill -> it.skill(skill).addExperience(35_000.0) }
                    minor.forEach { skill -> it.skill(skill).addExperience(20_000.0) }
                    val names = mapOf(Skill.ATTACK to "Attack", Skill.DEFENCE to "Defence",
                        Skill.STRENGTH to "Strength", Skill.HITPOINTS to "Hitpoints")
                    major.forEach { skill -> it.sendMessage("You gain 35,000 ${names[skill]} XP.") }
                    minor.forEach { skill -> it.sendMessage("You gain 20,000 ${names[skill]} XP.") }
                }
            })
    }
}
