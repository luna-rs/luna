package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.item.greegree.Greegree
import game.player.Sound
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.Expression

/**
 * The 10th squad on Ape Atoll: the three in the jail, Karam in the grass, Sergeant Garkor by the palace, and
 * Zooknock with his sappers at the end of the caves.
 *
 * @author TheLining
 */
object MmSquad {
    private const val CAST = 1415
    private const val WIPE_WALL = 1414
    private const val SPELL_FLASH = 160

    /**
     * Set once Zooknock has handed over the first greegree, until the scene that follows has been shown.
     */
    private var Player.sceneOwed by Attr.boolean().persist("mm_chapter_three_scene")

    private fun DialogueQueueBuilder.lumo(vararg text: String) = npc(Mm.LUMO, *text)

    private fun DialogueQueueBuilder.garkor(vararg text: String) = npc(Mm.GARKOR, *text)

    private fun DialogueQueueBuilder.zooknock(vararg text: String) = npc(Mm.ZOOKNOCK, *text)

    private fun DialogueQueueBuilder.karam(vararg text: String) = npc(Mm.KARAM, *text)

    private fun karamjan(player: Player) = Greegree.held(player) == Greegree.KARAMJAN_MONKEY

    fun lumo(player: Player) {
        when {
            !Mm.started(player) -> player.talk { text("Lumo seems too busy to talk.") }
            Mm.stage(player) >= Mm.DEMON_DEFEATED -> player.talk {
                player("How did you get back in there?")
                lumo("Simple. We got caught again.")
                player("On purpose?")
                lumo("Yes. We are working undercover here. Isn't that right, lads?")
                npc(Mm.CARADO, "Whatever you say, boss.")
                lumo("See.")
            }
            else -> player.talk {
                if (Mm.lumo[player] == 0) {
                    player("Hello?")
                    lumo("Hello. Who are you?")
                    player("I serve King Narnode Shareen. He sent me to find the missing 10th squad of his Royal " +
                        "Guard.")
                    lumo("Well, we're certainly missing home, I'll give you that.")
                    player("How long have you been here?")
                    lumo("Oh, not too long... and the jail guards keep us entertained now and then.")
                    lumo("Isn't that right, Bunkdo?")
                    npc(Mm.BUNKDO, "That's right, Lumo. Remember when they got in a muddle changing shifts?")
                    lumo("Oh yeah. Trefaji and Aberab. Thick as bricks, the pair of them. They do pack a punch " +
                        "though.")
                    npc(Mm.BUNKDO, "Indeed. My backside is still a little sore...")
                    lumo("Your backside??")
                    npc(Mm.BUNKDO, "I turned round at the wrong moment...")
                    npc(Mm.CARADO, "Serves you bloody right too.")
                    lumo("Now, now, lads, mind your language. You'll have to excuse them, human. They're only " +
                        "soldiers!")
                    npc(Mm.CARADO, "Excuse me -")
                    player("Oh, that's quite all right...")
                    mark { Mm.lumo[it] = 1 }
                    lumo("So, human, what can we do for you?")
                } else {
                    lumo("What can I do for you, human?")
                }
                player("Well, I suppose I ought to help you escape.")
                npc(Mm.BUNKDO, "No, it's all right ${if (player.appearance.isMale) "laddy" else "lass"}, we quite " +
                    "like it in here.")
                lumo("Do your best to ignore him...")
                if (!ApeAtoll.inOwnCell(player.position)) {
                    lumo("Not all of us were caught. If you haven't yet, you should find the ones who got away.")
                    lumo("I'm sure Sergeant Garkor is working on a way to get us out.")
                } else {
                    lumo("To be fair, human, you're not much help stuck in there.")
                    player("Well, how do I get out?")
                    lumo("You could try picking the lock on your door. Watch out for the guards though.")
                    lumo("We've been trying to pick ours, but no luck so far.")
                }
            }
        }
    }

    fun bunkdo(player: Player) = player.talk {
        if (!Mm.started(player)) text("Bunkdo seems too busy to talk.")
        else {
            npc(Mm.BUNKDO, "What are you looking at, then? Never seen a gnome in a monkey jail before?")
            player("Not before I came here, no...")
        }
    }

    fun carado(player: Player) = player.talk {
        if (!Mm.started(player)) text("Carado seems too busy to talk.")
        else {
            npc(Mm.CARADO, "Well, I'm not complaining. This cell is bigger than my room in the Grand Tree! A " +
                "little bare, mind.")
            player("We'll get you out of there soon enough.")
            if (Mm.stage(player) >= Mm.DEMON_DEFEATED) npc(Mm.CARADO, "I'm meant to be here now. We're undercover.")
            else npc(Mm.CARADO, "No hurry...")
        }
    }

    fun jailGuard(player: Player, npc: Npc) {
        if (!ApeAtoll.disguised(player)) return
        if (!Mm.wearsAmulet(player)) MmTalk.lost(player, npc.id)
        else player.talk { npc(npc.id, "Grr... Get out of my way...") }
    }

    fun karam(player: Player) {
        if (Mm.stage(player) >= Mm.DEMON_DEFEATED) {
            player.talk {
                player("What are you doing now?")
                karam("My squad and I are to stay on this island in secret. The monkeys think we mean to break " +
                    "our friends out of the jail. In truth we are watching them.")
            }
        } else if (Mm.karam[player] == 0) {
            player.talk {
                player("Hello? Is anybody there?")
                karam("That depends on who is asking...")
                player("I serve King Narnode Shareen. He sent me to find the missing 10th squad of his Royal Guard.")
                karam("I see. As you can tell, this is a dangerous place to be.")
                player("It certainly is... who are you?")
                karam("Karam, 10th squad, Royal Guard. High Assassin, at your service.")
                mark { Mm.karam[it] = 1 }
                then(::karamTopics)
            }
        } else karamTopics(player)
    }

    private fun karamTopics(player: Player) = player.talk {
        choose(option("What are you doing here?") {
            it.talk {
                player("What are you doing here?")
                karam("Thinking of a way to free my friends. Until then I help those who further my cause.")
                then(::karamTopics)
            }
        }, option("How do you remain unseen?") {
            it.talk {
                player("How do you remain unseen?")
                karam("It is a gift from Zooknock, our squad mage. I have saved his life more than once.")
                player("Is there any way I could be like that?")
                karam("Your best chance is to hide in this grass, human.")
                then(::karamTopics)
            }
        }, option("How can you be everywhere?") {
            it.talk {
                player("How can you be everywhere?")
                karam("I move quickly.")
                then(::karamTopics)
            }
        }, option("I'll be back later.") { it.talk { player("I'll be back later.") } })
    }

    fun garkor(player: Player) {
        if (Mm.stage(player) >= Mm.DEMON_DEFEATED) {
            player.talk {
                player("What are you doing now?")
                garkor("My squad and I are to stay on this island as undercover operatives. I am gathering " +
                    "what I can on Awowogei and his plans.")
            }
            return
        }
        when (Mm.garkor[player]) {
            Mm.GARKOR_SIGIL -> player.talk {
                val topics = arrayListOf(option("What should I do now?") {
                    it.talk {
                        player("What should I do now?")
                        garkor("Gather your thoughts and your belongings, then wear our squad sigil. Hurry, " +
                            "human. We do not want to go into this fight without you.")
                    }
                }, option("What kind of enemy do we face?") {
                    it.talk {
                        player("What kind of enemy do we face?")
                        garkor("I don't know. I truly don't know.")
                    }
                })
                if (!Mm.carries(player, Mm.SIGIL)) {
                    topics += option("I've lost the sigil.") {
                        it.talk {
                            player("I've lost the sigil...")
                            garkor("For all your power, your kind can be remarkably foolish. Find Waymottin and " +
                                "ask him to make another. I have none to spare.")
                        }
                    }
                }
                options(topics)
            }
            Mm.GARKOR_PLAN -> player.talk {
                player("What shall we do?")
                garkor("Zooknock and I have a plan.")
                player("What kind of plan?")
                garkor("I hope you were listening. The spell they were given will teleport ALL of the 10th " +
                    "squad, wherever we are.")
                garkor("In effect it will break Lumo, Bunkdo and Carado out of the jail for us.")
                player("But it will drop you straight into whatever trap they've laid!")
                garkor("Indeed. That is where you come in. Remember that we are the 10th squad of the Royal " +
                    "Guard, and more than able to look after ourselves.")
                garkor("With your help we should defeat whatever is thrown at us.")
                player("But how will I join you?")
                garkor("Simple. We fool the spell into taking you for one of our squad.")
                player("What?")
                garkor("Zooknock knows Glough's magic well. He believes the spell is tied to the sigils we all " +
                    "carry.")
                garkor("It is the sigil that marks each of us as a member of the squad.")
                mark {
                    if (Mm.garkor[it] == Mm.GARKOR_PLAN) {
                        Mm.garkor[it] = Mm.GARKOR_SIGIL
                        MmTalk.hand(it, Mm.SIGIL)
                    }
                }
                box(Mm.SIGIL, "Garkor hands you some kind of medallion.")
                garkor("Welcome to the 10th squad, ${player.username}.")
                player("What is it?")
                garkor("A copy of our squad sigil that Waymottin has made. Wear it when the spell is cast and " +
                    "you will be summoned with the rest of us.")
                garkor("Prepare yourself. Gather your thoughts and your belongings, then wear the sigil. Hurry, " +
                    "human. We do not want to go into this fight without you.")
                player("All I have to do is wear this sigil?")
                garkor("Yes. But not until you are ready.")
            }
            Mm.GARKOR_ALLIANCE -> alliance(player)
            Mm.GARKOR_WRONG_MONKEY -> when {
                !ApeAtoll.disguised(player) -> player.talk {
                    garkor("I said come back when you look like a Karamjan monkey. You still look like a human " +
                        "to me...")
                }
                !karamjan(player) -> player.talk {
                    garkor("You don't look much like a Karamjan monkey to me. It will certainly not fool " +
                        "Awowogei.")
                }
                else -> player.talk {
                    garkor("Well done. You look just like a Karamjan monkey.")
                    then(::alliance)
                }
            }
            Mm.GARKOR_SENT_TO_ZOOKNOCK -> disguise(player)
            Mm.GARKOR_MET -> player.talk {
                player("How are you going to find an insider?")
                garkor("I've already found one. You.")
                then(::insider)
            }
            else -> player.talk {
                player("Hello?")
                garkor("A fine day you picked to visit this hellish island, human.")
                player("Good day to you too, Sergeant. Your King Narnode sent me to -")
                garkor("Look into the mysterious disappearance of my squad. Yes, I know.")
                player("How did you know that?")
                garkor("The King and I still speak, now and then. I decided I needed a human of your calibre. I " +
                    "am pleased to see he chose well.")
                player("Why do you need a human?")
                garkor("There is more going on here than meets your eye, human. Did it not seem strange to send " +
                    "a whole squad to decommission one shipyard?")
                player("Well -")
                garkor("Indeed. But other matters press. Three of my squad have been caught and put in the jail, " +
                    "where they are watched day and night.")
                garkor("We must rescue them before we can return to our mission.")
                player("I know about the guards. I had to slip out between their shifts.")
                garkor("Believe me, we thought of that. One might manage it. Three could not.")
                garkor("We have thought of many things. My mage and sappers are at work beneath us now, and my " +
                    "assassin Karam moves about the village.")
                garkor("I stay here so that I can overhear Awowogei's plans.")
                player("Awowogei?")
                mark { Mm.garkor[it] = Mm.GARKOR_MET }
                garkor("The self-styled ruler of this island. I have listened to him for some time. I believe " +
                    "we will lose fewest if we have someone on the inside.")
                player("Have you seen these monkeys? You'll never talk one of them into working for you!")
                garkor("I wasn't thinking of talking one of them round, human. I was thinking of you.")
                then(::insider)
            }
        }
    }

    private fun insider(player: Player) = player.talk {
        player(Expression.SHOCKED, "Don't be ridiculous! I'm a human, not a monkey!")
        garkor("Don't be so sceptical... you humans are thought to be quite closely related to monkeys.")
        player(Expression.SHOCKED, "Yes, but -")
        mark { Mm.garkor[it] = Mm.GARKOR_SENT_TO_ZOOKNOCK }
        garkor("Go and see my squad mage, Zooknock. Tell him I want you 'disguised' as a monkey so that you can " +
            "get into the village. You will find him in the caves under the island.")
        player(Expression.SHOCKED, "I can't even talk to the monkeys!")
        garkor(Expression.ANGRY, "Just go and find my squad mage, human.")
    }

    private fun DialogueQueueBuilder.garkor(expression: Expression, vararg text: String) =
        npc(Mm.GARKOR, expression, *text)

    private fun disguise(player: Player) {
        if (ApeAtoll.disguised(player)) {
            player.talk {
                garkor("My, my. Zooknock has outdone himself this time. You really do look like a monkey.")
                player("I know.")
                if (!karamjan(player)) {
                    garkor("But you are the wrong sort of monkey. My plan needs you to look like one of the monkeys " +
                        "of mainland Karamja.")
                    player("What exactly is your plan?")
                    garkor("When the time comes you will pose as an envoy from the monkeys of Karamja, come to " +
                        "seek an alliance.")
                    player("How do you know that will work?")
                    mark { Mm.garkor[it] = Mm.GARKOR_WRONG_MONKEY }
                    garkor("As I said, I have been listening to Awowogei for some time. Come back when you look " +
                        "like a Karamjan monkey.")
                } else {
                    garkor("And by happy chance you are just the right sort of monkey.")
                    then(::alliance)
                }
            }
            return
        }
        player.talk {
            garkor("Have you spoken to Zooknock about the monkey disguise yet?")
            when (Mm.zooknock[player]) {
                Mm.ZOOKNOCK_GREEGREE -> {
                    player("Yes. I now have an amulet of monkey speak and a monkey greegree.")
                    garkor("Very good. Speak to me in your monkey disguise in a moment, so that I can judge it.")
                }
                Mm.ZOOKNOCK_ITEMS -> {
                    player("Yes. I'm collecting the things we need for the disguise.")
                    garkor("Very well. Come back when it is done.")
                }
                Mm.ZOOKNOCK_MISSION -> Unit
                else -> {
                    player("No, not yet.")
                    garkor("You must hurry. He is working somewhere beneath Ape Atoll.")
                }
            }
        }
    }

    private fun alliance(player: Player) {
        Mm.garkor.raise(player, Mm.GARKOR_ALLIANCE)
        if (Mm.awowogei[player] == Mm.AWOWOGEI_PLEASED) {
            player.talk {
                garkor("Well done on winning Awowogei's trust. I heard it all from here.")
                garkor("But your efforts may have been for nothing...")
                player("What do you mean?")
                garkor("Progress in the caves has been slow. While you were in Ardougne, Bunkwicket and Waymottin " +
                    "overheard a troubling conversation.")
                player("Who was speaking? What was said?")
                garkor("Listen closely while I tell you...")
                then { MmScenes.play(it, palaceScene) }
            }
        } else {
            player.talk {
                garkor("Now I need you to seek an audience with Awowogei. Say you are an envoy from the monkeys " +
                    "of Karamja, come to seek an alliance.")
                garkor("You must win his trust if we are to succeed.")
            }
        }
    }

    private val palaceScene = MmScenes.Scene(
        caption = "Somewhere far below the Ape Atoll...",
        viewer = Position(2671, 4579, 1), camera = Position(2671, 4579, 1), cameraHeight = 740,
        focus = Position(2677, 4579, 1), focusHeight = 240, landing = null,
        script = { dialogue, player ->
            val awowogei = Mm.AWOWOGEI
            val waydar = Mm.WAYDAR_SCENE
            val caranock = Mm.CARANOCK_SCENE
            dialogue.npc(caranock, "Good evening, Awowogei.")
                .npc(awowogei, "It is always dark here, gnome. Why did you ask to see me alone?")
                .npc(waydar, "Caranock and I have a suggestion.")
                .npc(awowogei, "Then be quick about it.")
                .npc(waydar, "The foot soldiers of the Royal Guard in your jail...")
                .npc(caranock, "Would it not be simpler if they were just to... die?")
                .npc(awowogei, "Why would I want that? Your king would declare war on my island.")
                .npc(caranock, "I assure you he will not. We will lay the blame at the humans' feet.")
                .npc(caranock, "Narnode will indeed go to war: not with you, but with humankind.")
                .npc(waydar, "You are of course welcome to your share of the profits.")
                .npc(awowogei, "Intriguing. I have lately made an alliance with the northern monkeys, which may " +
                    "prove useful.")
                .npc(awowogei, "What would you have me do?")
                .npc(caranock, "Kill the foot soldiers and the rest of the 10th squad. My superior has sent you " +
                    "a few tricks that may help.")
                .npc(awowogei, "Such as?")
                .npc(caranock, "High magic: the power to summon the whole 10th squad to one place. And -")
                .npc(awowogei, "Even those who escaped?")
                .npc(caranock, "Yes. And of course you will have the use of one of his 'pets'.")
                .npc(caranock, "Take care. Each can be used only once. Set your trap well. None must live to " +
                    "spread the truth.")
                .npc(waydar, "What of my human?")
                .npc(awowogei, Expression.ANGRY, "What human??")
                .npc(caranock, "Ignore ${if (player.appearance.isMale) "him" else "her"}. My colleague's official " +
                    "mission was to mind a human in the area, but don't worry: it is probably dead already.")
                .npc(awowogei, Expression.ANGRY, "I should hope so, for both your sakes.")
                .npc(awowogei, "Very well. I shall tell you when I have dealt with the Royal Guard.")
                .npc(caranock, "Good luck, Awowogei.")
                .npc(awowogei, "With one of Glough's 'pets' at my call, I don't think I'll need it...")
        },
        finish = {
            Mm.advance(it, Mm.CHAPTER_3_DONE)
            Mm.garkor.raise(it, Mm.GARKOR_PLAN)
        },
        after = { MmScenes.chapter(it, 4) })

    private val cliffScene = MmScenes.Scene(
        caption = "Meanwhile, somewhere far below the Ape Atoll...",
        viewer = Position(2671, 4572), camera = Position(2671, 4568), cameraHeight = 600,
        focus = Position(2671, 4559), focusHeight = 160, landing = null,
        script = { dialogue, _ ->
            val waydar = Mm.WAYDAR_SCENE
            val caranock = Mm.CARANOCK_SCENE
            dialogue.npc(caranock, "It is good of you to meet me, Waydar.")
                .npc(waydar, "Good to see you again, Caranock. A strange island, this one the monkeys keep.")
                .npc(caranock, "Well observed. How have you been keeping busy?")
                .npc(waydar, "I am a Flight Commander now. I test Glough's prototype military glider.")
                .npc(caranock, "My, my. How things have changed since Glough's day... Now, what of the human?")
                .npc(waydar, "The human? Somebody Narnode has taken a liking to. It is hard to say why. I suspect " +
                    "it had a hand in Glough's fall.")
                .npc(caranock, "You may be right. No matter. Greater things are afoot. With Glough gone it falls " +
                    "to us to carry on his plans.")
                .npc(caranock, "And the shipyard workers are growing restless.")
                .npc(waydar, "I see. What do you have in mind?")
                .npc(caranock, "Money for me, Waydar, and promotion for you. As you know, the 10th squad of the " +
                    "Royal Guard is somewhat the worse for wear on this island.")
                .npc(waydar, Expression.ANGRY, "That I know. I don't see how it leads to money or promotion.")
                .npc(caranock, "What if they were to die? A whole squad of the Royal Guard lost in the jungle of " +
                    "Karamja... We could blame it on the humans.")
                .npc(waydar, Expression.SHOCKED, "Narnode would be furious!")
                .npc(caranock, "Exactly. He might even order an invasion. At the least he will strengthen the " +
                    "defences. More orders for me, promotion for you.")
                .npc(waydar, "Very clever. We might also remind Narnode of Bolren's troubles.")
                .npc(caranock, "Ah yes, that business with the Khazard. I last heard Bolren had his orbs of " +
                    "protection back. Some human lent a hand, it seems.")
                .npc(waydar, "Really? Typical meddling human. Still, it will feed the worry. The battle goes " +
                    "on, after all.")
                .npc(caranock, "Agreed. Now, we don't want your human wondering where you are. When the time is " +
                    "right, don't hesitate to... dispose of it.")
                .npc(waydar, "Understood. Military gliders are, after all, an untested form of transport...")
        },
        finish = {
            Mm.advance(it, Mm.CHAPTER_2_DONE)
            Mm.zooknock.raise(it, Mm.ZOOKNOCK_GREEGREE)
            it.sceneOwed = false
        },
        after = { MmScenes.chapter(it, 3) })

    /**
     * Shows the scene that follows the first greegree as soon as [player] is free to watch it.
     */
    fun owedScene(player: Player) {
        if (!player.sceneOwed) return
        if (Mm.stage(player) >= Mm.CHAPTER_2_DONE) {
            player.sceneOwed = false
        } else if (!player.overlays.has(DialogueInterface::class.java) && !player.isLocked) {
            MmScenes.play(player, cliffScene)
        }
    }

    fun zooknock(player: Player) {
        if (Mm.collectingAmulet.on(player) && Mm.gaveGoldBar.on(player) && Mm.gaveMould.on(player) &&
            Mm.gaveDentures.on(player)) {
            amuletReady(player)
            return
        }
        if (Mm.collectingTalisman.on(player) && Mm.gaveTalisman.on(player) && Mm.gaveRemains.on(player)) {
            talismanReady(player)
            return
        }
        when (Mm.zooknock[player]) {
            Mm.ZOOKNOCK_ITEMS, Mm.ZOOKNOCK_GREEGREE -> player.talk {
                val amulet = if (Mm.collectingAmulet.on(player)) {
                    option("What do we need for the monkey amulet?", ::amuletNeeds)
                } else option("I've lost the monkey amulet...", ::lostAmulet)
                val talisman = if (Mm.collectingTalisman.on(player)) {
                    option("What do we need for the monkey talisman?", ::talismanNeeds)
                } else option("Can you make another monkey talisman?", ::anotherTalisman)
                choose(amulet, talisman)
            }
            Mm.ZOOKNOCK_MISSION -> requirements(player)
            Mm.ZOOKNOCK_TOLD_STORY -> if (Mm.garkor[player] < Mm.GARKOR_SENT_TO_ZOOKNOCK) {
                player.talk {
                    player("How goes the tunnelling work?")
                    zooknock("Slow, as ever. Can't you tell?")
                }
            } else {
                player.talk {
                    player("Zooknock?")
                    zooknock("Yes?")
                    player("Your Sergeant sent me. He thinks the best way to rescue your squad with the fewest " +
                        "losses is to put someone on the inside.")
                    zooknock("At last. He wants me to turn you into a monkey.")
                    then(::revelation)
                }
            }
            Mm.ZOOKNOCK_HEARD_STORY -> theirStory(player)
            Mm.ZOOKNOCK_FOUND -> player.talk {
                player("How did you get here?")
                then(::myStory)
            }
            else -> player.talk {
                player("Hello?")
                zooknock("A human... here? What business have you on Ape Atoll?")
                player("I am on a mission for King Narnode Shareen of the gnomes.")
                player("He sent me to find the 10th squad of his Royal Guard, which went missing on a recent " +
                    "mission.")
                zooknock("Well, you've found us. What is left of us, that is.")
                zooknock("I am Zooknock, the 10th squad's mage. These are Bunkwicket and Waymottin, two of our " +
                    "finest sappers. I take it you will be helping us.")
                mark { Mm.zooknock[it] = Mm.ZOOKNOCK_FOUND }
                player("Of course.")
                then(::myStory)
            }
        }
    }

    private fun myStory(player: Player) = player.talk {
        zooknock("Your story first, human. What possessed you to come to this forsaken island?")
        player("I serve your King at present. I am the human who exposed Glough's plans for war and beat his " +
            "demon.")
        player("As I understand it, the 10th squad was sent to see Glough's shipyard in east Karamja " +
            "decommissioned.")
        player("Rumour has it you were blown off course. The King feared for you and sent me to find out.")
        zooknock("You were sent alone?")
        player("No. Flight Commander Waydar came with me. We flew south on a special glider and landed on a " +
            "small island.")
        zooknock("Crash Island, as we call it. We left one of our number there, Lumdo, to guard our gliders.")
        player("Yes, we've met. He ferried me across to the atoll.")
        zooknock(Expression.ANGRY, "He did!? He had clear orders to guard the gliders! How did this happen? Who " +
            "guards them now?")
        player("Waydar ordered him to leave his post. He is guarding the gliders himself.")
        mark { Mm.zooknock.raise(it, Mm.ZOOKNOCK_HEARD_STORY) }
        zooknock("Flight Commander Waydar, you said? For some reason that name is familiar...")
        then(::theirStory)
    }

    private fun DialogueQueueBuilder.zooknock(expression: Expression, vararg text: String) =
        npc(Mm.ZOOKNOCK, expression, *text)

    private fun theirStory(player: Player) = player.talk {
        player("So why are you here?")
        zooknock("The rumours are right. We were blown off course. Luckily we found a small island to bring our " +
            "gliders down on.")
        player("Then you gathered wood for two boats, and your Sergeant took the rest of the squad to this " +
            "island in the larger one.")
        zooknock("Correct. Lumdo told you this, I take it?")
        player("Yes. What happened when you landed here?")
        zooknock("We split into small groups to look for places a glider could launch from. We knew the island " +
            "was inhabited. We did not know by what.")
        player("...")
        zooknock(Expression.ANGRY, "Monkeys. Lots of monkeys. Like no monkey we had met before. Not the usual " +
            "wild sort at all: these are armed and organised.")
        zooknock("We were outnumbered. Some of us got away. The rest were taken.")
        player("Who got away?")
        zooknock("Myself, the Sergeant, and Bunkwicket and Waymottin here. Karam, our assassin, probably did " +
            "too. He usually does.")
        player("And the rest?")
        zooknock("Lumo, Bunkdo and Carado were caught, as I said. We believe they are in the jail. We are " +
            "working on a way to reach them.")
        zooknock("We are trying to tunnel to that northern cavern and then go up from there.")
        player("Why not just go overground?")
        zooknock("We thought of it, but every way in seems heavily guarded.")
        mark { Mm.zooknock.raise(it, Mm.ZOOKNOCK_TOLD_STORY) }
        if (Mm.garkor[player] < Mm.GARKOR_SENT_TO_ZOOKNOCK) {
            player("I'll be back later.")
        } else {
            player("I see.")
            player("I have spoken to your Sergeant. He thinks the best way to rescue your squad with the fewest " +
                "losses is to put someone on the inside.")
            zooknock("Aha. He wants me to turn you into a monkey.")
            then(::revelation)
        }
    }

    private fun revelation(player: Player) = player.talk {
        player("Actually, it was more along the lines of a disguise...")
        zooknock("I think you misunderstand, human. Do you know why you were sent here?")
        player(Expression.ANGRY, "King Narnode Shareen asked me to...")
        zooknock("Indeed. But King Narnode Shareen is still in touch with Garkor! You were sent because Garkor " +
            "asked for you.")
        player(Expression.ANGRY, "Why wasn't I told?")
        zooknock("Before you reached this island, knowing it would have put both you and the mission in danger.")
        player(Expression.ANGRY, "But why a human? Why me?")
        mark { Mm.zooknock.raise(it, Mm.ZOOKNOCK_MISSION) }
        zooknock("Garkor decided long ago that we need a monkey on the inside. I have the magic to change a " +
            "shape, but I needed someone to change.")
        player(Expression.ANGRY, "Why don't you just transform a gnome?")
        zooknock("It has been tried, and the results were far from... satisfactory. We are related to the " +
            "monkeys, as you are, but you are much the closer kin.")
        then(::requirements)
    }

    private fun requirements(player: Player) = player.talk {
        player(Expression.ANGRY, "Right. What do I have to do?")
        zooknock("There are two sides to your transformation. First we must see that you can understand the " +
            "monkeys and speak with them.")
        zooknock("We must also change your body, so that you can pass among them unnoticed.")
        zooknock("So that my spells do not last for ever, I will put their power into magical items which you " +
            "must find. You can then put them on and take them off as you please.")
        player("What kind of items?")
        zooknock("For the spells to take hold fully, they must have something to do with the monkeys.")
        zooknock("I suggest the power to speak with the monkeys goes into an authentic monkey amulet.")
        zooknock("In the same way, the transformation should be stored in a monkey talisman of some kind.")
        mark {
            if (Mm.zooknock[it] < Mm.ZOOKNOCK_ITEMS) {
                Mm.zooknock[it] = Mm.ZOOKNOCK_ITEMS
                Mm.collectingAmulet.mark(it)
                Mm.collectingTalisman.mark(it)
            }
        }
        choose(option("What do we need for the monkey amulet?", ::amuletNeeds),
            option("What do we need for the monkey talisman?", ::talismanNeeds))
    }

    private fun amuletNeeds(player: Player) = player.talk {
        player("What do we need for the monkey amulet?")
        zooknock(amuletStatus(player))
        then(::amuletHelp)
    }

    private fun amuletHelp(player: Player) = player.talk {
        choose(option("Where do I find a gold bar?") {
            it.talk {
                player("Where do I find a gold bar?")
                zooknock("I am not sure. You look wealthy enough to know the answer yourself.")
                then(::amuletHelp)
            }
        }, option("Where do I find a monkey amulet mould?") {
            it.talk {
                player("Where do I find a monkey amulet mould?")
                zooknock("They ought to be sold in the village. Be careful, though: you will hardly be able to " +
                    "walk in and buy one.")
                then(::amuletHelp)
            }
        }, option("Where do I find something to do with monkey speech?") {
            it.talk {
                player("Where do I find something to do with monkey speech?")
                zooknock("I don't know. I'm sure you'll think of something.")
                then(::amuletHelp)
            }
        }, option("I'll be back later.") { it.talk { player("I'll be back later.") } })
    }

    private fun talismanNeeds(player: Player) = player.talk {
        player("What do we need for the monkey talisman?")
        zooknock(talismanStatus(player))
        then(::talismanHelp)
    }

    private fun talismanHelp(player: Player) = player.talk {
        choose(option("Where do I find monkey remains?") {
            it.talk {
                player("Where do I find monkey remains?")
                zooknock("I leave that to your better judgement... But bear in mind that the kind of remains may " +
                    "decide the kind of monkey you become.")
                player("What if I need to be another type of monkey?")
                zooknock("Then bring me different monkey remains and another talisman.")
                then(::talismanHelp)
            }
        }, option("Where do I find a magical monkey talisman?") {
            it.talk {
                player("Where do I find a magical monkey talisman?")
                zooknock("There ought to be something in the village. I cannot be sure. I have spent little " +
                    "time there.")
                then(::talismanHelp)
            }
        }, option("I'll be back later.") { it.talk { player("I'll be back later.") } })
    }

    private fun lostAmulet(player: Player) = player.talk {
        player("I've lost the monkey amulet...")
        zooknock("Are you sure?")
        choose(option("Yes") {
            Mm.gaveGoldBar.clear(it)
            Mm.gaveDentures.clear(it)
            Mm.gaveMould.clear(it)
            Mm.collectingAmulet.mark(it)
            it.talk {
                player("Yes.")
                zooknock("Careless human. No matter. Bring me the same materials again and I will make you " +
                    "another.")
            }
        }, option("No") { it.talk { player("Actually, I'm not so sure.") } })
    }

    private fun anotherTalisman(player: Player) = player.talk {
        player("Can you make another monkey talisman?")
        zooknock("Are you sure?")
        choose(option("Yes") {
            Mm.gaveTalisman.clear(it)
            Mm.gaveRemains.clear(it)
            Mm.collectingTalisman.mark(it)
            it.talk {
                player("Yes.")
                zooknock("Very well. Bring me the materials again and I will make you another.")
            }
        }, option("No") { it.talk { player("Actually, I'm not that sure.") } })
    }

    private fun amuletStatus(player: Player): String {
        val missing = ArrayList<String>()
        if (!Mm.gaveGoldBar.on(player)) missing += "the gold bar"
        if (!Mm.gaveMould.on(player)) missing += "the monkey amulet mould"
        if (!Mm.gaveDentures.on(player)) missing += "something to do with monkey speech"
        return when (missing.size) {
            3 -> "We need a gold bar, a monkey amulet mould and something to do with monkey speech."
            0 -> "I have everything I need for the amulet."
            else -> "We still need ${missing.joinToString(" and ")}."
        }
    }

    private fun talismanStatus(player: Player) = when {
        !Mm.gaveTalisman.on(player) && !Mm.gaveRemains.on(player) ->
            "We need some kind of monkey remains as well as an authentic magical monkey talisman."
        !Mm.gaveRemains.on(player) -> "We still need some kind of monkey remains."
        !Mm.gaveTalisman.on(player) -> "We still need an authentic magical monkey talisman."
        else -> "I have everything I need for the talisman."
    }

    private fun praise() = listOf("Nicely done.", "Well done, human.", "Good work.", "Excellent.").random()

    /**
     * An item handed to Zooknock.
     */
    fun give(player: Player, slot: Int, item: Int) {
        if (Mm.zooknock[player] < Mm.ZOOKNOCK_ITEMS || player.inventory[slot]?.id != item) {
            player.sendMessage("Nothing interesting happens.")
            return
        }
        val amuletPart = when (item) {
            Mm.DENTURES -> Triple(Mm.gaveDentures, "some dentures", "You hand Zooknock the magical monkey dentures.")
            Mm.GOLD_BAR -> Triple(Mm.gaveGoldBar, "a gold bar", "You hand Zooknock the gold bar.")
            Mm.AMULET_MOULD -> Triple(Mm.gaveMould, "the amulet mould", "You hand Zooknock the monkey amulet mould.")
            else -> null
        }
        when {
            amuletPart != null -> {
                val (flag, name, text) = amuletPart
                if (!Mm.collectingAmulet.on(player)) player.sendMessage("Nothing interesting happens.")
                else if (flag.on(player)) player.talk {
                    zooknock("You have already given me $name.")
                    then(::amuletReady)
                } else if (player.inventory.remove(slot, Item(item))) {
                    flag.mark(player)
                    player.talk {
                        box(item, text)
                        zooknock(praise())
                        then(::amuletReady)
                    }
                }
            }
            item in Mm.REMAINS -> remains(player, slot, item)
            item == Mm.TALISMAN -> {
                if (!Mm.collectingTalisman.on(player)) player.sendMessage("Nothing interesting happens.")
                else if (Mm.gaveTalisman.on(player)) player.talk {
                    zooknock("You have already given me a monkey talisman.")
                    then(::talismanReady)
                } else if (player.inventory.remove(slot, Item(item))) {
                    Mm.gaveTalisman.mark(player)
                    player.talk {
                        box(item, "You hand Zooknock the monkey talisman.")
                        zooknock(praise())
                        then(::talismanReady)
                    }
                }
            }
            item in Mm.GREEGREES -> {
                if (!Mm.collectingTalisman.on(player)) player.sendMessage("Nothing interesting happens.")
                else player.talk { zooknock("I have already empowered that talisman.") }
            }
            else -> player.sendMessage("Nothing interesting happens.")
        }
    }

    private fun remains(player: Player, slot: Int, item: Int) {
        val kind = Mm.REMAINS.keys.indexOf(item) + 1
        val hand = { giver: Player ->
            if (Mm.collectingTalisman.on(giver) && giver.inventory.remove(slot, Item(item))) {
                Mm.gaveRemains.mark(giver)
                Mm.remainsKind[giver] = kind
                giver.talk {
                    box(item, "You hand Zooknock the monkey remains.")
                    zooknock(praise())
                    then(::talismanReady)
                }
            }
        }
        when {
            !Mm.collectingTalisman.on(player) -> player.sendMessage("Nothing interesting happens.")
            Mm.gaveRemains.on(player) -> player.talk {
                zooknock("You have already given me some monkey remains. Would you like me to use these instead?")
                choose(option("Yes") { hand(it) }, option("No") {
                    it.talk {
                        player("Actually, no.")
                        then(::talismanReady)
                    }
                })
            }
            else -> hand(player)
        }
    }

    private fun enchant(player: Player, after: (Player) -> Unit) {
        val mage = MmTalk.find(player, Mm.ZOOKNOCK, 8)
        MmScenes.timeline(player, null,
            0 to { it: Player -> it.overlays.closeWindows() },
            4 to { it: Player ->
                it.playSound(Sound.SUPERHEAT_ALL)
                mage?.graphic(Graphic(SPELL_FLASH, 80))
                after(it)
            })
    }

    private fun amuletReady(player: Player) {
        if (!Mm.gaveGoldBar.on(player) || !Mm.gaveMould.on(player) || !Mm.gaveDentures.on(player)) {
            player.talk { zooknock(amuletStatus(player)) }
            return
        }
        if (!Mm.collectingAmulet.on(player)) return
        player.talk {
            zooknock("Now listen closely, human. I will cast a spell to enchant this gold bar with the power held " +
                "in these monkey dentures.")
            zooknock("You must then smith the gold in the monkey amulet mould. But unless you do it in a place of " +
                "religious meaning to the monkeys, the spell will be lost.")
            player("Where do I find a place of religious meaning to monkeys?")
            zooknock("Somewhere in the village. It ought to be obvious. Now give me a moment.")
            then {
                enchant(it) { maker ->
                    if (!Mm.collectingAmulet.on(maker)) return@enchant
                    Mm.collectingAmulet.clear(maker)
                    MmTalk.hand(maker, Mm.ENCHANTED_BAR)
                    MmTalk.hand(maker, Mm.AMULET_MOULD)
                    maker.talk {
                        box(Mm.ENCHANTED_BAR, "Zooknock hands you back the gold bar and the monkey amulet mould.")
                    }
                }
            }
        }
    }

    private fun talismanReady(player: Player) {
        if (!Mm.gaveTalisman.on(player) || !Mm.gaveRemains.on(player)) {
            player.talk { zooknock(talismanStatus(player)) }
            return
        }
        if (!Mm.collectingTalisman.on(player)) return
        player.talk {
            zooknock("Bear with me, human. I must now cast a very powerful spell. We do not often succeed in " +
                "putting the power to change shape into an object.")
            then {
                enchant(it) { maker ->
                    if (!Mm.collectingTalisman.on(maker)) return@enchant
                    val greegree = Mm.REMAINS.values.elementAtOrNull(Mm.remainsKind[maker] - 1) ?: Mm.KARAMJAN_GREEGREE
                    Mm.collectingTalisman.clear(maker)
                    MmTalk.hand(maker, greegree)
                    if (Mm.stage(maker) < Mm.CHAPTER_2_DONE) maker.sceneOwed = true
                    maker.talk {
                        box(greegree, "Zooknock hands you back the talisman. It seems to glow slightly.")
                        zooknock("I am afraid I could not put all of my power into that talisman. You may use it, " +
                            "but it will go on drawing its strength from me.")
                        zooknock("There is a limit to how far I can sustain it. I cannot promise it will work away " +
                            "from the atoll.")
                        zooknock("And you will not be able to attack while you use it, so be careful. Perhaps when I " +
                            "have refined my spells I can look into that.")
                    }
                }
            }
        }
    }

    fun sapper(player: Player, npc: Npc) {
        if (ApeAtoll.underground(npc.position) && npc.position.x in 2688..2751 && npc.position.y in 9152..9215) return
        val busy = listOf("Can't you see I'm busy?", "Can't talk now.", "I'm too busy to talk, sorry.").random()
        player.talk {
            npc(npc.id, busy)
            if (npc.id == Mm.WAYMOTTIN && Mm.stage(player) == Mm.CHAPTER_3_DONE &&
                Mm.garkor[player] == Mm.GARKOR_SIGIL && !Mm.carries(player, Mm.SIGIL)) {
                player("Sergeant Garkor sent me. He asks you to make another copy of the 10th squad sigil, so " +
                    "that I can join you.")
                npc(Mm.WAYMOTTIN, "Already made one. Thought it might come in handy.")
                npc(Mm.BUNKWICKET, "He's cleverer than he looks, is that Waymottin.")
                npc(Mm.WAYMOTTIN, "Oi!")
                player("Can I have it then?")
                npc(Mm.WAYMOTTIN, "Of course.")
                mark { if (!Mm.carries(it, Mm.SIGIL)) MmTalk.hand(it, Mm.SIGIL) }
                box(Mm.SIGIL, "Waymottin hands you some kind of medallion.")
            }
        }
    }

    /**
     * Zooknock blasting at the rock face and the sappers working it, seen by whoever is near.
     */
    fun tunnelling(player: Player) {
        if (!player.position.isWithinDistance(Position(2804, 9145), 14) || world.currentTick % 8 != 0L) return
        for (npc in world.locator.findNpcs(Position(2804, 9146), 4) {
            it.id == Mm.ZOOKNOCK || it.id == Mm.BUNKWICKET || it.id == Mm.WAYMOTTIN
        }) {
            if (npc.id == Mm.ZOOKNOCK) {
                npc.face(Position(2804, 9148))
                npc.animation(Animation(CAST))
                player.playSound(Sound.FIRE_BLAST_ALL)
            } else {
                npc.face(npc.position.translate(0, 1))
                npc.animation(Animation(WIPE_WALL))
            }
        }
    }
}
