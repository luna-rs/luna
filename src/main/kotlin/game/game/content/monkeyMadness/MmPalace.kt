package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import engine.obj.LadderDestination
import game.content.monkeyMadness.MmTalk.gibberish
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.item.greegree.Greegree
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.`object`.GameObject
import kotlin.random.Random

/**
 * Winning Awowogei's trust: the elder guards at his door, Kruk who can open it, the audience itself, and the
 * monkey that has to be smuggled out of Ardougne Zoo to prove the envoy's worth.
 *
 * @author TheLining
 */
object MmPalace {
    const val THRONE = 4771
    private const val NOD = 1398
    private const val WILD_MONKEY = 132
    private val audience = Position(2802, 2762)
    private val doorstep = Position(2802, 2756)
    private val cage = Position(2604, 3281)
    private val monkeyFood = setOf(4012, 4014, 4016)

    private var Player.monkeyChatters by Attr.boolean()

    /**
     * The monkeys let out of a backpack, with whose they are.
     */
    private val freed = HashMap<Npc, Player>()

    private fun DialogueQueueBuilder.awowogei(vararg text: String) = npc(Mm.AWOWOGEI, *text)

    private fun DialogueQueueBuilder.pack(expression: Expression, vararg text: String) =
        npc(Mm.ZOO_MONKEY, expression, *text)

    private fun karamjan(player: Player) = Greegree.held(player) == Greegree.KARAMJAN_MONKEY

    private fun needAmulet(player: Player) = player.talk {
        text("You will need an amulet of monkey speak to talk to him.")
    }

    fun elderGuardWest(player: Player) {
        if (!ApeAtoll.disguised(player)) return
        player.talk {
            if (!Mm.wearsAmulet(player)) gibberish(Mm.ELDER_GUARD_WEST)
            else npc(Mm.ELDER_GUARD_WEST, if (Random.nextBoolean()) "Grr... Get out of my way..." else "Move!")
        }
    }

    fun elderGuardEast(player: Player, npc: Npc) {
        if (!ApeAtoll.disguised(player)) return
        val id = Mm.ELDER_GUARD_EAST
        if (!Mm.wearsAmulet(player)) {
            MmTalk.lost(player, id)
            return
        }
        player.talk {
            npc(id, "Grrr... What do you want?")
            when {
                player.y > npc.position.y + 1 -> {
                    player("I would like to leave now.")
                    npc(id, "As you wish.")
                    then { step(it, doorstep) }
                }
                Mm.kruk[player] == 1 -> {
                    player("I must speak with Awowogei again.")
                    npc(id, "As you wish.")
                    then { step(it, npc.position.translate(1, 2)) }
                }
                Mm.garkor[player] == Mm.GARKOR_ALLIANCE -> {
                    player("I'd like to speak with Awowogei, please.")
                    npc(id, "Only the Captain of the Monkey Guard, or those he allows, may enter this building. You " +
                        "will need his leave.")
                    player("Who is the Captain of the Monkey Guard?")
                    mark { Mm.elderGuard.raise(it, 1) }
                    npc(id, "He goes by the name of Kruk.")
                }
                else -> player("Oh, nothing... I'm just passing by.")
            }
        }
    }

    /**
     * The guard stands aside and the monkey walks past him.
     */
    private fun step(player: Player, destination: Position) {
        val landing = if (LadderDestination.canLand(destination)) destination else audience
        MmScenes.timeline(player, landing,
            0 to { it: Player -> it.overlays.closeWindows() },
            2 to { it: Player -> it.move(landing) })
    }

    fun kruk(player: Player) {
        if (!ApeAtoll.disguised(player)) return
        if (!Mm.wearsAmulet(player)) {
            needAmulet(player)
            return
        }
        val id = Mm.KRUK
        player.talk {
            player("Hello?")
            if (Mm.kruk[player] == 1) {
                npc(id, "Sorry, I am far too busy dealing with the invaders right now.")
            } else {
                npc(id, "What brings you up here, monkey?")
                if (Mm.elderGuard[player] == 0) {
                    player("Nothing... I'm just exploring.")
                    npc(id, "You would do better to explore elsewhere. We are very busy at the moment.")
                } else {
                    player("I have come to seek an audience with Awowogei. I am told I need your leave.")
                    npc(id, "That's right, you do. What business have you on our island?")
                    player("I am an envoy from the monkeys of Karamja. I have come to propose an alliance.")
                    if (!karamjan(player)) {
                        npc(id, "I don't believe you. You don't look like any Karamja monkey I've seen.")
                        npc(id, "Stop wasting my time.")
                    } else {
                        mark { Mm.kruk[it] = 1 }
                        npc(id, "I see. Very well, you look genuine enough. Follow me.")
                        then {
                            MmScenes.fadeTravel(it, audience, out = 3, back = 4,
                                arrive = { guest -> guest.sendMessage("Kruk escorts you to Awowogei.") })
                        }
                    }
                }
            }
        }
    }

    fun adviser(player: Player, npc: Npc) {
        if (!ApeAtoll.disguised(player)) {
            ApeAtoll.summon(player, true)
            return
        }
        if (!Mm.wearsAmulet(player)) {
            needAmulet(player)
            return
        }
        player.talk {
            if (npc.id == Mm.UWOGO) {
                player("Good day, Uwogo.")
                npc(npc.id, "Get away from me, you foul commoner!")
            } else {
                player("Good day, Muruwoi.")
                npc(npc.id, "Good day, visitor. You should speak to Awowogei.")
            }
        }
    }

    /**
     * Awowogei on his throne.
     */
    fun throne(player: Player, throne: GameObject) {
        if (!ApeAtoll.disguised(player)) {
            ApeAtoll.alarm(player)
            return
        }
        if (!Mm.wearsAmulet(player)) {
            needAmulet(player)
            return
        }
        when (Mm.awowogei[player]) {
            Mm.AWOWOGEI_PLEASED -> player.talk {
                awowogei("We are still pondering your proposal... We will let you know when we have decided.")
            }
            Mm.AWOWOGEI_TASK -> {
                val loose = freed.entries.firstOrNull {
                    it.value === player && it.key.state == EntityState.ACTIVE && MmTalk.near(player, it.key, 10)
                }?.key
                player.talk {
                    awowogei("Have you brought a captive with you?")
                    when {
                        player.inventory.contains(Mm.BACKPACK_MONKEY) -> {
                            player("Yes, I have.")
                            then {
                                if (it.inventory.remove(Item(Mm.BACKPACK_MONKEY))) {
                                    it.playSound(Sound.OOKS)
                                    letOut(it, Mm.FREED_MONKEY)
                                    pleased(it, throne)
                                }
                            }
                        }
                        loose != null -> {
                            player("Yes, here it is.")
                            then { pleased(it, throne) }
                        }
                        else -> {
                            player("No, not yet.")
                            awowogei("Then hurry, visitor. I am beginning to lose my faith in you.")
                        }
                    }
                }
            }
            else -> proposal(player, throne)
        }
    }

    private fun proposal(player: Player, throne: GameObject) = player.talk {
        player("Greetings, Awowogei.")
        mark { throne.animate(NOD) }
        awowogei("Greetings, visitor. What brings you to my island?")
        player("I am an envoy from the monkeys of Karamja. We wish to propose an alliance.")
        awowogei("I see. Ours is a strong and mighty line of monkey, visitor. What could yours offer us?")
        player("Awowogei, please weigh my offer with care.")
        player("We offer strength in numbers, and our island would be a northern platform for your defence. All " +
            "we ask in return is your friendship.")
        if (MmTalk.find(player, Mm.UWOGO, 7) != null && MmTalk.find(player, Mm.MURUWOI, 7) != null) {
            npc(Mm.UWOGO, "I don't believe him, Awowogei. Never trust a northern monkey.")
            awowogei("What is your opinion, Muruwoi?")
            npc(Mm.MURUWOI, "I think he seems trustworthy, sir.")
            awowogei("I must admit I have always thought your kind beneath us.")
            awowogei("Yet I know well that you may have a few things to teach us.")
            npc(Mm.UWOGO, "Don't listen to him, Awowogei!")
            awowogei(Expression.ANGRY, "Be silent, Uwogo.")
            awowogei("I have heard your kind are very resourceful. I would see it for myself.")
            awowogei("You must know that your kind are hunted and trapped by the humans.")
            awowogei("You may have heard of such things in a place they call Ardougne, where they keep a zoo.")
            mark { Mm.awowogei.raise(it, Mm.AWOWOGEI_TASK) }
            awowogei("Several of your kind are held captive there. I challenge you to free one and bring it to me.")
            player("How am I meant to free one of them?")
            awowogei("That is for you to decide, visitor.")
            player("Very well. I will be back later, with one of the captives.")
        }
    }

    private fun DialogueQueueBuilder.awowogei(expression: Expression, vararg text: String) =
        npc(Mm.AWOWOGEI, expression, *text)

    private fun pleased(player: Player, throne: GameObject) {
        if (Mm.awowogei[player] != Mm.AWOWOGEI_TASK) return
        Mm.awowogei[player] = Mm.AWOWOGEI_PLEASED
        throne.animate(NOD)
        player.talk {
            awowogei(Expression.HAPPY, "Well done!")
            awowogei("You have shown yourself to be very resourceful. You have freed one of your kind from the " +
                "humans' own stronghold.")
            player("Thank you.")
            awowogei("You clearly know the ways of this world well. We will think on what you have said.")
            awowogei("Until then, stay on my island as long as you like.")
            player("What about the alliance, Awowogei?")
            awowogei("I must think on it further and speak with my advisers.")
        }
    }

    /**
     * The monkey shown to Awowogei straight from the pack.
     */
    fun showMonkey(player: Player, throne: GameObject) {
        if (!ApeAtoll.disguised(player) || !Mm.wearsAmulet(player) || Mm.awowogei[player] != Mm.AWOWOGEI_TASK) {
            player.sendMessage("Nothing interesting happens.")
            return
        }
        player.talk {
            player("I have the captive here, Awowogei.")
            then { pleased(it, throne) }
        }
    }

    internal fun inCage(position: Position) = position.z == 0 &&
        ((position.x in 2598..2600 && position.y in 3274..3278) || (position.x in 2600..2604 && position.y in 3276..3282))

    fun minder(player: Player, npc: Npc) {
        val id = Mm.MONKEY_MINDER
        if (inCage(player.position)) {
            if (ApeAtoll.disguised(player)) {
                player.talk { npc(id, Expression.ANGRY, if (Random.nextBoolean()) "Stop hassling me!" else "Be quiet, you monkey!") }
            } else {
                player.talk {
                    npc(id, "My word, what are you doing in there?")
                    player("I... er... I don't know! One minute I was asleep, and the next I was here among the " +
                        "monkeys!")
                    npc(id, "Well, don't worry. We'll have you out of there shortly.")
                    then {
                        val outside = (0 until 30).asSequence()
                            .map { npc.position.translate(Random.nextInt(-3, 4), Random.nextInt(-3, 4)) }
                            .firstOrNull { tile -> !inCage(tile) && LadderDestination.canLand(tile) } ?: npc.position
                        MmScenes.fadeTravel(it, outside, out = 3, back = 4, after = { saved ->
                            saved.talk {
                                player("Thank you.")
                                npc(id, "No problem.")
                            }
                        })
                    }
                }
            }
            return
        }
        if (ApeAtoll.disguised(player)) {
            player.talk {
                player("Ook Ook!")
                if (!karamjan(player)) {
                    npc(id, "I don't know what kind of monkey you think you are, but you're not getting anywhere " +
                        "near my monkeys!")
                } else {
                    npc(id, "Why do you monkeys keep trying to escape? Good thing I caught you before you got " +
                        "away, you little scoundrel.")
                    player("Ook!")
                    npc(id, "Let's put you back in your cage where you belong...")
                    player("Ok!")
                    npc(id, "What??")
                    player("Err... Ook?")
                    npc(id, "I must be imagining things... monkeys can't talk.")
                    then { MmScenes.fadeTravel(it, cage, out = 3, back = 4) }
                }
            }
            return
        }
        player.talk {
            if (Mm.minder[player] == 0) {
                player("Hello there.")
                npc(id, "Hello, ${if (player.appearance.isMale) "sir" else "madam"}.")
                player("I haven't seen Monkey Minders here before...")
                npc(id, "No, you wouldn't have. We have only just been posted here.")
                player("But why do we need Monkey Minders?")
                npc(id, "We have to have them. Just look at the monkeys. They've been multiplying out of control!")
                npc(id, "Every time we turn our backs another one tries to break free. It's almost as if they're " +
                    "plotting to escape!")
                mark { Mm.minder[it] = 1 }
            }
            val topics = arrayListOf(option("Why have the monkeys been multiplying?") {
                it.talk {
                    player("Why have the monkeys been multiplying?")
                    npc(id, "We just don't know. Perhaps it's the weather. Perhaps it's the food. Perhaps it's the " +
                        "time of year.")
                    npc(id, "Your guess is as good as ours.")
                }
            }, option("What are you going to do about the monkeys?") {
                it.talk {
                    player("What are you going to do about the monkeys?")
                    npc(id, "We'll post enough men here to hold the monkeys if they do get out.")
                    player("Is that very likely?")
                    npc(id, "Stranger things have happened in Ardougne.")
                }
            })
            if (Mm.awowogei[player] == Mm.AWOWOGEI_TASK) {
                topics += option("Try to convince the minder to let the monkeys go.") {
                    it.talk {
                        player("Don't you think this is all a bit cruel?")
                        npc(id, "What do you mean?")
                        player("Keeping so many monkeys shut in that crowded pen. I bet they dream of being back " +
                            "in the jungle...")
                        player("Don't you ever dream?")
                        npc(id, "I... er... used to dream of being a Monkey Minder when I was a young boy...")
                        player("And look at you now, all grown up with your dreams come true! Would you deny me " +
                            "mine? Would you deny a monkey its dreams?")
                        npc(id, "Er, look, stop wasting my time.")
                        player("I -")
                        npc(id, "Leave me alone now. Some of us have work to do.")
                    }
                }
                topics += option("Try to trick the minder into giving you a monkey.") {
                    it.talk {
                        player("I've just thought of a way to solve your little monkey problem...")
                        npc(id, "Oh, what's that then?")
                        player("Well, you have too many monkeys, don't you?")
                        npc(id, "Yes...")
                        player("Then give them away to people who would look after them. You could even start " +
                            "with me!")
                        npc(id, "I'm sorry, I don't think I'm allowed to do that. I've been ordered not to let any " +
                            "monkeys escape.")
                    }
                }
            }
            options(topics)
        }
    }

    fun zooMonkey(player: Player, npc: Npc) {
        if (player.inventory.contains(Mm.BACKPACK_MONKEY)) {
            player.talk { box(Mm.BACKPACK_MONKEY, "You cannot fit another monkey in your backpack.") }
            return
        }
        val id = Mm.ZOO_MONKEY
        if (npc.id == Mm.FREED_MONKEY) {
            player.talk {
                player("Hello there, monkey.")
                if (!Mm.wearsAmulet(player)) {
                    gibberish(id)
                    text("You cannot understand what it is saying.")
                } else if (freed[npc] !== player) {
                    npc(id, "Go away! I don't know you!")
                } else {
                    npc(id, "Are we there yet??")
                    player("Not quite yet... you should get back in my backpack now.")
                    then {
                        if (freed[npc] === it && npc.state == EntityState.ACTIVE && it.inventory.add(Item(Mm.BACKPACK_MONKEY))) {
                            freed.remove(npc)
                            world.removeNpc(npc)
                            it.playSound(Sound.OOKS)
                            chatter(it)
                        }
                    }
                }
            }
            return
        }
        player.talk {
            player("Hello there, little monkey.")
            if (!Mm.wearsAmulet(player)) {
                gibberish(id)
                text("You cannot understand what it is saying.")
            } else {
                npc(id, if (ApeAtoll.disguised(player)) "Hello there!" else "Hello there! I've never met a talking human!")
                player("How would you like to get out of here?")
                npc(id, "Escape!? It's all I ever think about!")
                player("That's convenient. When would you like to leave?")
                npc(id, "Where will you be taking me?")
                player("Erm... to the happy, sunny jungle of Karamja...")
                npc(id, "Wowee! I was born there, you know!")
                player("That's nice. Are you ready to go?")
                npc(id, "Yes. Actually, can I bring some of my friends?")
                player(Expression.ANGRY, "No, I only have space for one.")
                npc(id, "Pleeeeease?")
                player(Expression.ANGRY, "No!")
                npc(id, "Pretty pleeeeease?")
                player(Expression.ANGRY, "No!!")
                npc(id, "Pretty please with a banana on top?")
                player("Look, I already said no. If you want to come, jump into my backpack.")
                npc(id, "Ook!")
                then {
                    if (!it.inventory.contains(Mm.BACKPACK_MONKEY) && it.inventory.add(Item(Mm.BACKPACK_MONKEY))) {
                        it.playSound(Sound.OOKS)
                        chatter(it)
                    } else it.sendMessage("You have no room in your backpack for a monkey.")
                }
            }
        }
    }

    private fun letOut(player: Player, id: Int): Npc? {
        val tile = (0 until 20).asSequence()
            .map { player.position.translate(Random.nextInt(-1, 2), Random.nextInt(-1, 2)) }
            .firstOrNull { it != player.position && LadderDestination.canLand(it) } ?: player.position
        val monkey = Npc(player.context, id, tile)
        monkey.respawnTicks = -1
        world.addNpc(monkey)
        if (id == Mm.FREED_MONKEY) freed[monkey] = player
        world.scheduleOnce(50) {
            freed.remove(monkey)
            if (monkey.state == EntityState.ACTIVE) world.removeNpc(monkey)
        }
        return monkey
    }

    private fun inKaramjaJungle(position: Position) = position.z == 0 &&
        ((position.x in 2752..3007 && position.y in 2880..3135) || (position.x in 2688..2943 && position.y in 3136..3199) ||
            (position.x in 2688..2751 && position.y in 3200..3263))

    /**
     * Letting the monkey out of the pack. On Karamja it is home and runs off; anywhere else it waits to be picked up.
     */
    fun release(player: Player, slot: Int): Boolean {
        if (player.inventory[slot]?.id != Mm.BACKPACK_MONKEY) return false
        player.inventory[slot] = null
        player.overlays.closeWindows()
        player.playSound(Sound.OOKS)
        if (inKaramjaJungle(player.position)) {
            letOut(player, WILD_MONKEY)
            val thieving = player.skill(Skill.THIEVING)
            thieving.addExperience(thieving.staticLevel * 2.0)
            player.talk { pack(Expression.HAPPY, "Yay! I'm free!") }
        } else {
            letOut(player, Mm.FREED_MONKEY)
        }
        return true
    }

    fun poke(player: Player) {
        player.playSound(Sound.OOKS)
        player.talk {
            if (!Mm.wearsAmulet(player)) gibberish(Mm.ZOO_MONKEY)
            else pack(Expression.ANGRY, listOf("What are you trying to do to me!?", "Oww!", "Oi!", "That hurt!").random())
        }
    }

    /**
     * Something offered to the monkey in the pack.
     */
    fun feed(player: Player, slot: Int, item: Int) {
        if (player.inventory[slot]?.id != item) return
        val understood = Mm.wearsAmulet(player)
        when (item) {
            in monkeyFood -> {
                if (Random.nextInt(5) < 2) player.inventory.remove(slot, Item(item))
                player.talk { if (understood) pack(Expression.ANGRY, "I don't want that!") else gibberish(Mm.ZOO_MONKEY) }
            }
            Mm.BANANA -> {
                player.inventory.remove(slot, Item(item))
                player.talk {
                    if (understood) {
                        pack(Expression.HAPPY, listOf("Mmmm - you shouldn't have!", "Mmmm - bananas!",
                            "Mmmm - my favourite!", "Mmmm - thank you!").random())
                    } else gibberish(Mm.ZOO_MONKEY)
                }
            }
            else -> player.talk {
                if (understood) pack(Expression.ANGRY, "What are you trying to do to me!?") else gibberish(Mm.ZOO_MONKEY)
            }
        }
    }

    /**
     * The monkey in the pack pipes up every so often, and helps itself to the odd banana.
     */
    fun chatter(player: Player) {
        if (player.monkeyChatters || !player.inventory.contains(Mm.BACKPACK_MONKEY)) return
        player.monkeyChatters = true
        world.scheduleOnce(rand(5, 50)) {
            player.monkeyChatters = false
            if (player.state != EntityState.ACTIVE || !player.inventory.contains(Mm.BACKPACK_MONKEY)) return@scheduleOnce
            chatter(player)
            if (!player.isAlive || player.isLocked || !player.walking.isEmpty ||
                player.overlays.has(DialogueInterface::class.java) || player.combat.inCombat()) return@scheduleOnce
            if (player.inventory.contains(Mm.BANANA) && Random.nextInt(5) < 2) player.inventory.remove(Item(Mm.BANANA))
            if (!Mm.wearsAmulet(player)) {
                player.talk { gibberish(Mm.ZOO_MONKEY) }
                return@scheduleOnce
            }
            val crowded = player.inventory.computeRemainingSize() < 5
            when (Random.nextInt(if (crowded) 6 else 5)) {
                0 -> player.talk { pack(Expression.DEFAULT, "Are we nearly there yet?") }
                1 -> player.talk { pack(Expression.HAPPY, "In the jungle, the mighty jungle...") }
                2 -> player.talk { pack(Expression.DEFAULT, "I'm tired!") }
                3 -> player.talk { pack(Expression.DEFAULT, "I'm hungry!") }
                4 -> player.talk {
                    pack(Expression.SHOCKED, "*snore* ... Ook? Argh!! It's the Shaihakan!")
                    player("The what?")
                    pack(Expression.DEFAULT, "Oh, nothing. It was just a bad dream...")
                }
                else -> player.talk { pack(Expression.ANGRY, "It's really crowded in here!") }
            }
        }
    }
}
