package game.content.monkeyMadness

import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.obj.doors.QuestDoors
import game.player.Sound
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.`object`.GameObject

/**
 * King Narnode Shareen's part in the quest, and the visit to Glough's old shipyard he asks for.
 *
 * @author TheLining
 */
object MmNarnode {
    private const val EYE_PATCH = 1025

    private fun DialogueQueueBuilder.king(vararg text: String) = npc(Mm.NARNODE, *text)

    private fun DialogueQueueBuilder.king(expression: Expression, vararg text: String) =
        npc(Mm.NARNODE, expression, *text)

    /**
     * The King's conversation once The Grand Tree is over. Returns `false` when he has nothing to say about the
     * 10th squad, so the caller keeps its own greeting.
     */
    fun talk(player: Player, npc: Npc): Boolean {
        if (!Mm.mayStart(player)) return false
        val stage = Mm.stage(player)
        when {
            stage >= Mm.COMPLETE -> player.talk {
                player("Hello there, King Narnode.")
                king(Expression.HAPPY, "Good of you to stop by, human.")
                player("How fares the kingdom today?")
                king("All seems well, as far as I can tell. I'll let you know if there's any trouble.")
            }
            stage == Mm.REWARDED -> Mm.complete(player)
            stage == Mm.REPORTED -> reward(player)
            stage == Mm.DEMON_DEFEATED -> report(player)
            stage >= Mm.STARTED && Mm.narnode[player] == Mm.NARNODE_ORDERS -> mission(player)
            else -> when (Mm.narnode[player]) {
                Mm.NARNODE_HEARD_WINDS -> player.talk {
                    king("Welcome back, adventurer.")
                    king("Do you believe what Caranock said about the southerly winds?")
                    then(::orders)
                }
                Mm.NARNODE_HEARD_CARANOCK -> player.talk {
                    king("Welcome back, adventurer.")
                    king("Did you learn anything about my 10th squad?")
                    then(::winds)
                }
                Mm.NARNODE_HEARD_SHIPYARD -> player.talk {
                    king("Welcome back, adventurer.")
                    king("What did you find at the shipyard?")
                    then(::caranock)
                }
                Mm.NARNODE_SEAL -> returned(player)
                Mm.NARNODE_ASKED -> player.talk {
                    king("Are you ready to look into the shipyard for me?")
                    player("What do I have to do?")
                    king("The 10th squad went to oversee the shipyard's decommission. I've heard nothing since.")
                    then(::offer)
                }
                Mm.NARNODE_WORRIED -> worried(player)
                else -> player.talk {
                    king(Expression.HAPPY, "Adventurer! It's good to see you again.")
                    player("And you, King. How is the tree?")
                    king("The tree? It's well, as it has been since we foiled Glough's plans.")
                    player("Good. What became of Glough?")
                    king("I made him resign. I have a new Head Tree Guardian now, Daero. He learns quickly.")
                    mark { Mm.narnode[it] = Mm.NARNODE_WORRIED }
                    then(::worried)
                }
            }
        }
        return true
    }

    private fun worried(player: Player) = player.talk {
        player("King, you look worried. Is something the matter?")
        king("Nothing in particular... Well, yes. There is.")
        player("What is it?")
        king("Do you remember Glough's shipyard in Karamja?")
        player("On the eastern coast, yes. What of it?")
        king("After you beat Glough's demon I sent the 10th squad of my Royal Guard to see it decommissioned. " +
            "They had leave to use force.")
        player("I see. Did they manage it?")
        king(Expression.WORRIED, "I don't know. I've heard nothing. I can't even say they reached the shipyard!")
        player("It is a long way...")
        king("These are elite soldiers. I can't ignore their disappearance, and I can't wait any longer.")
        mark { Mm.narnode[it] = Mm.NARNODE_ASKED }
        king("So I ask you: will you go to Glough's old shipyard in Karamja and find out whether the 10th squad " +
            "ever arrived?")
        then(::offer)
    }

    private fun offer(player: Player) = player.talk {
        choose(option("Yes") {
            if (!Mm.mayStart(it) || !Mm.advance(it, Mm.STARTED)) return@option
            Mm.narnode[it] = Mm.NARNODE_SEAL
            MmTalk.hand(it, Mm.ROYAL_SEAL)
            it.talk {
                player("Ok, I'll do it.")
                box(Mm.ROYAL_SEAL, "Narnode hands you a copy of the Royal Seal.")
                king("Thank you. The Royal Seal will show that you are my envoy, should you need to prove it.")
                king("Report to me as soon as you learn anything.")
                then { reader -> MmScenes.chapter(reader, 1) }
            }
        }, option("No") {
            it.talk {
                player("I'm afraid I am too busy right now.")
                king("As you wish. Come back when you have the time.")
            }
        })
        title("Start Monkey Madness?")
    }

    private fun returned(player: Player) {
        if (Mm.caranock[player] > Mm.CARANOCK_MET) {
            player.talk {
                king("Welcome back, adventurer.")
                player("Hello. I've looked into the shipyard.")
                mark { Mm.narnode[it] = Mm.NARNODE_HEARD_SHIPYARD }
                king("Thank you for doing this. What did you find?")
                then(::caranock)
            }
        } else {
            player.talk {
                king("Welcome back, adventurer.")
                then(::errand)
            }
        }
    }

    private fun errand(player: Player) = player.talk {
        val options = arrayListOf(option("What am I meant to do?") {
            it.talk {
                player("What am I meant to do?")
                king("Go to Glough's old shipyard on Karamja's eastern coast and find out what happened to the " +
                    "10th squad.")
                king("They were to oversee its decommission, and I've heard nothing from them.")
                then(::errand)
            }
        }, option("How did the 10th squad travel?") {
            it.talk {
                player("How did the 10th squad travel?")
                king("Each of them flew a gnome glider.")
                then(::errand)
            }
        })
        if (!player.inventory.contains(Mm.ROYAL_SEAL)) {
            options += option("I've lost my copy of the Royal Seal...") {
                it.talk {
                    player("I've lost my copy of the Royal Seal...")
                    king(Expression.ANGRY, "What?! Do you know what could happen if it fell into the wrong hands?")
                    king("Still, this mission matters more. Take a spare for now.")
                    mark { reader -> MmTalk.hand(reader, Mm.ROYAL_SEAL) }
                    box(Mm.ROYAL_SEAL, "Narnode hands you a copy of the Royal Seal.")
                    then(::errand)
                }
            }
        }
        options += option("I'll be back later.") { it.talk { player("I'll be back later.") } }
        options(options)
    }

    private fun caranock(player: Player) = player.talk {
        player("I met a gnome who goes by the name of Caranock. Do you know it?")
        king("It sounds a little familiar, but he is nobody I know.")
        mark { Mm.narnode.raise(it, Mm.NARNODE_HEARD_CARANOCK) }
        player("He calls himself a Gnome Liaison Officer. He seemed a little... odd.")
        king("Never mind that. Did you find out anything about my 10th squad?")
        then(::winds)
    }

    private fun winds(player: Player) = player.talk {
        player("Caranock thinks strong southerly winds blew them off course.")
        mark { Mm.narnode.raise(it, Mm.NARNODE_HEARD_WINDS) }
        king("Do you believe him?")
        then(::orders)
    }

    private fun orders(player: Player) = player.talk {
        player("I have nothing else to go on right now.")
        king("Very well. I'll prepare some orders. Take them to Daero, my new High Tree Guardian.")
        then { write(it, true) }
    }

    /**
     * The King writes out his orders. A first set is followed by where to find Daero.
     */
    private fun write(player: Player, first: Boolean) {
        MmScenes.timeline(player, null,
            0 to { it: Player ->
                it.overlays.closeWindows()
                it.sendMessage("Narnode begins to write strange glyphs on a scroll of paper.")
            },
            3 to { it: Player ->
                Mm.narnode[it] = Mm.NARNODE_ORDERS
                MmTalk.hand(it, Mm.ORDERS)
                it.talk {
                    box(Mm.ORDERS, "Narnode hands you some handwritten orders.")
                    if (first) {
                        player("Where will I find Daero?")
                        king("Somewhere on the Grand Tree, attending to business.")
                    }
                }
            })
    }

    private fun mission(player: Player) {
        if (Mm.daero[player] < Mm.DAERO_ORDERS && !player.inventory.contains(Mm.ORDERS)) {
            player.talk {
                player("Excuse me...")
                king("Yes, adventurer?")
                player("You know those orders you gave me -")
                king("You've lost them?")
                player("Yes. How did you know?")
                king("It often happens. Luckily I wrote them in a secret code, on self-destructing paper.")
                king("Here, take another.")
                then { write(it, false) }
            }
        } else {
            player.talk {
                king("How goes the mission?")
                player("I'm still working on it...")
            }
        }
    }

    private fun report(player: Player) = player.talk {
        player("King Narnode!")
        king("Yes? How goes the mission? It has been some time since I sent you on your way.")
        player(Expression.HAPPY, "It's over. It's finally over.")
        king("What do you mean, 'over'?")
        player("I mean 'finished'.")
        king("Yes, all right. Report on what happened.")
        player("With respect, sir, you wouldn't believe me if I told you. I expect Sergeant Garkor will send a " +
            "full report soon enough.")
        king("And what of my 10th squad?")
        player("They all live. We suffered no casualties.")
        king("'We', ${player.username}?")
        player("I, uh, I'm part of the 10th squad now. I even have the sigil.")
        if (Mm.carries(player, Mm.SIGIL)) box(Mm.SIGIL, "You show King Narnode your sigil.")
        king("Well, now. I can't argue with that. Garkor plainly thinks highly of you, as do I.")
        then {
            Mm.advance(it, Mm.REPORTED)
            reward(it)
        }
    }

    private fun reward(player: Player) = player.talk {
        king("No service like yours goes unrewarded in my kingdom. I went to the Royal Treasury myself to fetch " +
            "your reward.")
        if (!player.inventory.hasSpaceForAll(Mm.rewardItems())) {
            king("You don't have room to carry what I want to give you!")
        } else {
            then {
                if (Mm.stage(it) != Mm.REPORTED || !it.inventory.hasSpaceForAll(Mm.rewardItems())) return@then
                Mm.advance(it, Mm.REWARDED)
                it.inventory.addAll(Mm.rewardItems())
                it.talk {
                    box(Mm.DIAMOND, "King Narnode hands you a huge stack of gold coins and several diamonds!")
                    then(Mm::complete)
                }
            }
        }
    }

    /**
     * The King's parting advice, once the completion scroll is closed beside him.
     */
    internal fun training(player: Player) {
        if (MmTalk.find(player, Mm.NARNODE, 5) == null) return
        player.talk {
            king("So you're officially a member of the 10th squad?")
            player("I suppose so...")
            king("Then you had better sign up for training.")
            player("Training?")
            king("Yes. Every member of the Royal Guard must complete the training programme.")
            player("Where do I sign up?")
            king("Daero, the High Tree Guardian, is in charge of it. You should know where to find him by now.")
        }
    }

    /**
     * The shipyard's western gate. While the quest's first errand stands, the worker beside it wants to know who is
     * asking before he lets the player through.
     */
    fun crossShipyardGate(player: Player, gate: GameObject) {
        val worker = MmTalk.find(player, Mm.SHIPYARD_WORKER, 5)
        if (Mm.stage(player) != Mm.STARTED || player.x >= gate.position.x || worker == null) {
            QuestDoors.cross(player, gate)
            return
        }
        val id = Mm.SHIPYARD_WORKER
        player.talk {
            npc(id, Expression.ANGRY, "Hey you! What are you up to?")
            player("I'm trying to open the gate!")
            npc(id, "I can see that! Why?")
            player(Expression.ANGRY, "I am on a special mission for King Narnode of the Gnomes.")
            npc(id, "Narnode? I don't believe you. He wouldn't send a human!")
            player("Well, he did...")
            npc(id, Expression.ANGRY, "Tough.")
            if (player.inventory.contains(Mm.ROYAL_SEAL)) {
                player(Expression.ANGRY, "Look, I have the Gnome Royal Seal.")
                mark { Mm.advance(it, Mm.SHOWN_SEAL) }
                box(Mm.ROYAL_SEAL, "You show the shipyard worker the Royal Seal.")
                npc(id, "Wow. I haven't seen one of these since...")
                player("Since when?")
                npc(id, "... since Glough used to visit.")
                npc(id, "Anyway. Please step inside, ${if (player.appearance.isMale) "sir" else "madam"}.")
                then {
                    it.overlays.closeWindows()
                    it.world.scheduleOnce(5) { _ ->
                        if (it.isAlive && !it.isLocked && it.position.isWithinDistance(gate.position, 3)) {
                            QuestDoors.cross(it, gate)
                        }
                    }
                }
            }
        }
    }

    /**
     * The foreman, asked about the Royal Guard once the seal has got the player in.
     */
    fun foreman(player: Player) {
        val id = Mm.FOREMAN
        player.talk {
            if (!Mm.foreman.on(player)) {
                npc(id, "Hello. Do I know you? You seem remarkably familiar...")
                player("Erm, no. You don't know me.")
                npc(id, "If you say so. What do you want?")
                mark { Mm.foreman.mark(it) }
            }
            player("Have you seen any of King Narnode's Royal Guard lately? They were meant to be doing... some " +
                "work in the area.")
            npc(id, "I wouldn't know anything about that. You should see Caranock.")
            player("Who is Caranock?")
            npc(id, "Our Gnome Liaison Officer.")
        }
    }

    fun caranock(player: Player, npc: Npc) {
        val id = Mm.CARANOCK
        val narnode = Mm.narnode[player]
        when {
            !Mm.started(player) -> player.talk { text("Caranock seems too busy to talk.") }
            Mm.stage(player) >= Mm.DEMON_DEFEATED -> player.talk {
                npc(id, Expression.ANGRY, "Get out of my office! We WILL have our revenge, human!")
            }
            narnode >= Mm.NARNODE_HEARD_SHIPYARD -> player.talk {
                npc(id, Expression.ANGRY, "Get out of my office, human. You do not belong here.")
            }
            Mm.caranock[player] == Mm.CARANOCK_DISMISSED -> player.talk {
                npc(id, "Why are you still here? You should report to the King at once!")
            }
            Mm.caranock[player] == Mm.CARANOCK_DENIED -> dismissed(player)
            Mm.caranock[player] == Mm.CARANOCK_MET -> player.talk {
                player("Do you know anything about the 10th squad?")
                then(::denied)
            }
            else -> player.talk {
                player("Hello!")
                npc(id, "Who are you? Did Glough send you?")
                player("Glough? No. The King has made him resign.")
                npc(id, Expression.SHOCKED, "Made him resign??")
                player("He was plotting a war between the gnomes and humankind.")
                mark { Mm.caranock[it] = Mm.CARANOCK_MET }
                player("I'm here on another matter. The 10th squad of King Narnode's Royal Guard came this way on " +
                    "a mission and vanished. I am looking into it.")
                then(::denied)
            }
        }
    }

    private fun denied(player: Player) = player.talk {
        val id = Mm.CARANOCK
        npc(id, "Royal Guard? I know nothing about them. Absolutely nothing.")
        player("You have no idea why they disappeared?")
        npc(id, "None whatsoever. What were they here to do?")
        player("They were to oversee the decommission of the shipyard.")
        mark { Mm.caranock[it] = Mm.CARANOCK_DENIED }
        npc(id, "Decommission the shipyard... I see. Well, we've had some very strong southerly winds of late. " +
            "They may have been blown off course in flight.")
        then(::dismissed)
    }

    private fun dismissed(player: Player) = player.talk {
        npc(Mm.CARANOCK, "I shall see to the decommission myself. You should report to the King at once.")
        mark { Mm.caranock[it] = Mm.CARANOCK_DISMISSED }
    }

    /**
     * Glough, where the quest touches him. Returns `false` to leave him to The Grand Tree.
     */
    fun glough(player: Player): Boolean {
        val id = Mm.GLOUGH
        when {
            Mm.stage(player) >= Mm.DEMON_DEFEATED -> player.talk {
                player("Hello?")
                npc(id, Expression.ANGRY, "This isn't the last you'll see of me, human. Mark my words: the " +
                    "monkeys are listening.")
                mark { it.playSound(Sound.OOKS) }
                box(Mm.BACKPACK_MONKEY, "Whatever could he mean?")
            }
            Mm.daero[player] == Mm.DAERO_REINIT -> player.talk {
                player("Hello?")
                npc(id, "You look frustrated, human.")
                player("I've been told to wait while the hangar is reinitialised. They mentioned your name.")
                npc(id, "Of course they did. I'm the only one who knows how to do it.")
                player("This is really quite embarrassing, but...")
                npc(id, "Let me guess. You need my help...")
                choose(option("Yes, I suppose I do.") { bribe(it) },
                    option("No, I'd rather skin a monkey than take your help!") {
                        it.talk {
                            player("No, I'd rather skin a monkey than take your help!")
                            npc(id, "You don't know how to do that yet!")
                        }
                    })
            }
            else -> return false
        }
        return true
    }

    private fun bribe(player: Player) = player.talk {
        val id = Mm.GLOUGH
        player("Yes, I suppose I do.")
        npc(id, "I am able to reinitialise it from here...")
        player("But...?")
        npc(id, "It will cost you...")
        player(Expression.ANGRY, "How much?")
        npc(id, "Oh... a mere 200,000 coins. Yes, I think that will do me nicely.")
        if (player.inventory.computeAmountForId(Mm.COINS) < 200_000) {
            player("I don't have that kind of money on me right now.")
        } else {
            choose(option("Ok then. You win again, Glough.") {
                if (Mm.daero[it] != Mm.DAERO_REINIT || !it.inventory.remove(Item(Mm.COINS, 200_000))) {
                    return@option
                }
                Mm.puzzleSolved.mark(it)
                it.talk {
                    player("Ok then. You win again, Glough.")
                    npc(id, "It's been a pleasure doing business with you.")
                    player("Indeed. I wish I could say the same.")
                }
            }, option("That's outrageous!") { it.talk { player(Expression.ANGRY, "That's outrageous!") } })
        }
    }

    internal const val BLINDFOLD = EYE_PATCH
}
