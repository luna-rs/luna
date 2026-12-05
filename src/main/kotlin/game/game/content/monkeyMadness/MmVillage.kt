package game.content.monkeyMadness

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.monkeyMadness.MmTalk.gibberish
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.obj.entrances.Entrances
import game.player.Sound
import game.skill.Skills
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder
import io.luna.game.model.mob.dialogue.Expression
import io.luna.game.model.`object`.GameObject

/**
 * The monkeys' village: its crates and banana grove, the monkey child and its family, the temple's fires where the
 * amulet is made, and the monkeys who only speak to their own kind.
 *
 * @author TheLining
 */
object MmVillage {
    const val HOLE_CRATE = 4714
    const val PYRE = 4767
    const val BRIDGE_END = 4745
    const val PINEAPPLE = 4827
    const val BOOKCASE = 4798
    val FLAME_WALLS = listOf(4765, 4766)
    val BANANA_TREES = 4749..4754
    private const val SMELT = 899
    private const val LAND_HARD = 1408
    private const val LAND_GET_UP = 1409
    private const val LAND_CAT = 1407
    private val cavern = Position(2801, 9169)
    private val shore = Position(2803, 2724)

    /**
     * The crates that are full of one thing, with what is said on finding it.
     */
    val CRATES = mapOf(
        4715 to (Mm.DENTURES to "magical monkey talking dentures!"),
        4716 to (4008 to "slimy gnome eyes!"),
        4717 to (1733 to "needles."),
        4718 to (1734 to "crafting thread."),
        4719 to (590 to "tinderboxes."),
        4720 to (1321 to "bronze scimitars!"),
        4721 to (1323 to "iron scimitars!"),
        4722 to (Mm.BANANA to "bananas."),
        4723 to (Mm.BANANA to "bananas."),
        4724 to (Mm.AMULET_MOULD to "monkey amulet moulds!"),
        4725 to (1755 to "chisels."),
        4726 to (2347 to "hammers."))

    /**
     * The world tick from which the child's aunt has handed over its new toy. Unset after a login, so the toy is
     * ready then.
     */
    private var Player.toyReady by Attr.long()
    private var Player.childCries by Attr.long()
    private val regrowing = HashSet<Position>()

    private fun DialogueQueueBuilder.child(vararg text: String) = npc(Mm.MONKEY_CHILD, *text)

    private fun DialogueQueueBuilder.child(expression: Expression, vararg text: String) =
        npc(Mm.MONKEY_CHILD, expression, *text)

    fun crate(player: Player, id: Int) {
        val (item, contents) = CRATES[id] ?: return
        player.sendMessage("You search the crate.")
        MmScenes.timeline(player, null, 2 to { it: Player ->
            it.talk {
                box(item, "This crate is full of ... $contents")
                choose(option("Yes") { taker -> taker.inventory.add(Item(item)) }, option("No") {})
                title(if (id == 4718) "Do you wish to take some?" else "Do you wish to take one?")
            }
        })
    }

    /**
     * The crate in the eastern building that hides the way down to the cavern.
     */
    fun holeCrate(player: Player) {
        player.sendMessage("You search the crate.")
        MmScenes.timeline(player, null, 2 to { it: Player ->
            it.talk {
                text("You find a hole in the floor under the crate! All you can see is the faint glimmer of light " +
                    "from extremely far below.")
                choose(option("Yes, I'm sure.") { climber ->
                    climber.talk {
                        text("You begin to lower yourself into the hole...")
                        then(::descend)
                    }
                }, option("No, not yet.") { other ->
                    other.talk { text("You push the crate over the hole again.") }
                })
                title("Would you like to go down?")
            }
        })
    }

    private fun descend(player: Player) {
        MmScenes.fadeTravel(player, cavern, out = 3, back = 2, after = {
            if (Skills.success(150, 300, it.skill(Skill.AGILITY).level)) {
                it.animation(Animation(LAND_CAT))
                it.talk {
                    text("... and using your catlike agility land on all fours at the bottom of a large cavern!")
                    then { lander -> lander.animation(Animation.CANCEL) }
                }
            } else {
                it.damage(it.health / 3)
                it.animation(Animation(LAND_HARD))
                it.talk {
                    text("... and fall to the bottom of a very deep cavern!")
                    then { lander -> lander.animation(Animation(LAND_GET_UP)) }
                }
            }
        })
    }

    /**
     * The enchanted bar is worked into an amulet in the fire below the Temple of Marimbo.
     */
    fun smithBar(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != Mm.ENCHANTED_BAR) return
        if (!player.inventory.contains(Mm.AMULET_MOULD)) {
            player.talk { text("You do not have anything suitable for smithing an enchanted gold bar.") }
            return
        }
        player.animation(Animation(SMELT))
        player.playSound(Sound.FURNACE)
        MmScenes.timeline(player, null, 2 to { it: Player ->
            if (it.inventory[slot]?.id == Mm.ENCHANTED_BAR && it.inventory.remove(slot, Item(Mm.ENCHANTED_BAR))) {
                it.inventory.add(slot, Item(Mm.UNSTRUNG_AMULET))
                it.skill(Skill.CRAFTING).addExperience(200.0)
                it.sendMessage("You smith the enchanted gold into an amulet.")
            }
        })
    }

    fun heatBar(player: Player) {
        player.animation(Animation(SMELT))
        player.playSound(Sound.FURNACE)
        MmScenes.timeline(player, null, 2 to { it: Player ->
            it.sendMessage("It becomes hot and a bit gloopy, but not much else happens.")
        })
    }

    fun stringAmulet(player: Player) {
        if (!player.inventory.contains(Mm.UNSTRUNG_AMULET) || !player.inventory.contains(Mm.BALL_OF_WOOL)) return
        player.inventory.remove(Item(Mm.UNSTRUNG_AMULET))
        player.inventory.remove(Item(Mm.BALL_OF_WOOL))
        player.inventory.add(Item(Mm.AMULET))
        player.skill(Skill.CRAFTING).addExperience(4.0)
        player.sendMessage("You put some string on your amulet. It makes a slight 'Ook' sound.")
    }

    fun bananaTree(player: Player, tree: GameObject) {
        if (tree.id == BANANA_TREES.last) {
            player.sendMessage("There are no bananas left on the tree.")
            return
        }
        if (!player.inventory.add(Item(Mm.BANANA))) {
            player.sendMessage("You don't have enough room for the banana.")
            return
        }
        player.animation(Animation(832))
        player.playSound(Sound.PICK)
        player.sendMessage("You pull a banana off the tree.")
        val place = tree.position
        Entrances.replace(tree, tree.id + 1)
        if (regrowing.add(place)) {
            world.scheduleOnce(100) {
                regrowing.remove(place)
                world.objects.findAll(place).filter { it.id in BANANA_TREES }.findFirst()
                    .ifPresent { picked -> Entrances.replace(picked, BANANA_TREES.first) }
            }
        }
    }

    fun pineapple(player: Player, plant: GameObject) {
        if (!player.inventory.add(Item(2114))) {
            player.sendMessage("You don't have enough room for the pineapple.")
            return
        }
        Entrances.replace(plant, 1413, 50)
        player.playSound(Sound.PICK)
        player.sendMessage("You pick a pineapple.")
    }

    /**
     * Jumping from the end of the broken bridge into the water below.
     */
    fun jumpOffBridge(player: Player) {
        if (ApeAtoll.disguised(player)) {
            player.sendMessage("You do not want to do that as a monkey.")
            return
        }
        player.damage(1)
        MmScenes.fadeTravel(player, shore, out = 2, back = 2)
    }

    fun child(player: Player) {
        val progress = Mm.child[player]
        if (!Mm.wearsAmulet(player)) {
            player.talk {
                if (progress == 0) player("Hello there little monkey.")
                else if (progress == Mm.CHILD_MET) player("Hello again little monkey.")
                gibberish(Mm.MONKEY_CHILD)
                text("You cannot understand what he is saying.")
            }
            return
        }
        when (progress) {
            0 -> player.talk {
                player("Hello there little monkey.")
                child("Hello big-big. Aunty told me not to talk to strangers.")
                player("Oh, I'm not a stranger...")
                mark { Mm.child[it] = Mm.CHILD_MET }
                child("You look strange to me!")
            }
            Mm.CHILD_MET -> player.talk {
                player("Hello again little monkey.")
                child("You're strange! Go away!")
                player("I'm not a stranger...!")
                child("Then what are you?")
                mark { Mm.child[it] = Mm.CHILD_ASKED_WHO }
                then(::whoAmI)
            }
            Mm.CHILD_ASKED_WHO -> player.talk {
                child("You never said what you were!")
                then(::whoAmI)
            }
            Mm.CHILD_UNCLE -> player.talk {
                child("You look a lot bigger than last time, Uncle!")
                player("I've been... eating more bananas... just as you should be!")
                child("I'm bored.")
                player("Why are you bored?")
                mark { Mm.child[it] = Mm.CHILD_TOY }
                child("Aunty told me to pick loads of bananas. She said if I got bananas she'd give me a new toy!")
                then(::toyTopics)
            }
            Mm.CHILD_TOY -> toyTopics(player)
            Mm.CHILD_BANANAS -> if (!player.inventory.contains(Mm.BANANA)) {
                player.talk {
                    child("Did you get any bananas, Uncle?")
                    player("No, not yet. I'm still trying to get them.")
                }
            } else {
                player.talk {
                    child("Did you get any bananas, Uncle?")
                    player("Yes, I have some here.")
                    then(::giveBananas)
                }
            }
            Mm.CHILD_GIVEN -> if (world.currentTick < player.toyReady) {
                player.talk {
                    player("Has Aunty given you the toy yet?")
                    child(Expression.SAD, "No, not yet... she said she's too busy dealing with something called " +
                        "humans.")
                }
            } else {
                player.talk {
                    player("Has Aunty given you the toy yet?")
                    child(Expression.HAPPY, "Yeah, it's really neat!")
                    player("Can I borrow it now then?")
                    child("But I only just got it!")
                    player("Please?")
                    child("Ok then...")
                    then(::lendToy)
                }
            }
            Mm.CHILD_TALISMAN -> player.talk {
                choose(option("How are you today?") {
                    it.talk {
                        player("How are you today?")
                        if (Mm.childWantsToy.on(it)) child("I'm good, uncle! I'd quite like my toy back now...")
                        else child(Expression.HAPPY, "I'm good, uncle!")
                    }
                }, option("I've lost that toy you gave me...") {
                    it.talk {
                        player("I've lost that toy you gave me...")
                        child(Expression.SAD, "You lost it!? What am I going to play with now?")
                        then { loser ->
                            Mm.child[loser] = Mm.CHILD_LOST_TOY
                            loser.childCries = world.currentTick + 100
                            loser.sendMessage("The monkey child begins to cry...")
                        }
                    }
                })
            }
            else -> if (world.currentTick < player.childCries) {
                player.sendMessage("The monkey child is too busy crying...")
            } else {
                player.talk {
                    child("I'm feeling a bit better now...")
                    player("It's good to see you've cheered up then.")
                    child(Expression.HAPPY, "Yes. Aunty gave me a new toy!")
                    choose(option("That's really sweet of her!") { it.talk { player("That's really sweet of her!") } },
                        option("Wow - can I borrow it?") {
                            it.talk {
                                player("Wow - can I borrow it?")
                                child("Only if you promise to give it back...")
                                choose(option("Ok, I promise!") { borrower ->
                                    borrower.talk {
                                        player("Ok, I promise!")
                                        then(::lendToy)
                                    }
                                }, option("Actually, I don't really need it.") { other ->
                                    other.talk { player("Actually, I don't really need it.") }
                                })
                            }
                        })
                }
            }
        }
    }

    private fun lendToy(player: Player) {
        if (Mm.child[player] != Mm.CHILD_GIVEN && Mm.child[player] != Mm.CHILD_LOST_TOY) return
        Mm.child[player] = Mm.CHILD_TALISMAN
        Mm.childWantsToy.mark(player)
        MmTalk.hand(player, Mm.TALISMAN)
        player.talk { box(Mm.TALISMAN, "The monkey child gives you some kind of talisman.") }
    }

    private fun whoAmI(player: Player) = player.talk {
        choose(option("I'm a monkey's brother!") {
            it.talk {
                player(Expression.HAPPY, "I'm a monkey's brother!")
                child("Ook! But I don't have any brothers!")
            }
        }, option("I knew your sister's mother!") {
            it.talk {
                player(Expression.HAPPY, "I knew your sister's mother!")
                child("But I don't have any sisters! Ook Ook!")
            }
        }, option("I'm just a monkey lover!") {
            it.talk {
                player(Expression.HAPPY, "I'm just a monkey lover!")
                child("Aunty told me not to talk to monkey lovers! Ook!")
            }
        }, option("Well I'll be a monkey's uncle!") {
            it.animation(Animation(861))
            it.talk {
                player(Expression.HAPPY, "Well I'll be a monkey's uncle!")
                mark { reader -> Mm.child[reader] = Mm.CHILD_UNCLE }
                child("Uh ah! You do look like my uncle!")
            }
        })
    }

    private fun toyTopics(player: Player) = player.talk {
        choose(option("What kind of toy did Aunty say she'd give you?") {
            it.talk {
                player("What kind of toy did Aunty say she'd give you?")
                child(Expression.HAPPY, "She said it would be something from the magic shop!")
            }
        }, option("How many bananas did Aunty want?") {
            it.talk {
                player("How many bananas did Aunty want?")
                child(Expression.HAPPY, "Twenty! But I can't count! It's very mean of her, isn't it, Uncle?")
                player("Yes, very mean... do you want me to get the bananas for you?")
                child(Expression.HAPPY, "Ok! Ook Ook!")
                player("But only if you promise to let me borrow your toy...")
                mark { reader -> Mm.child[reader] = Mm.CHILD_BANANAS }
                child(Expression.HAPPY, "Ok, Uncle!")
            }
        })
    }

    private fun giveBananas(player: Player) {
        val bananas = player.inventory.computeAmountForId(Mm.BANANA)
        if (bananas < 5) {
            player.talk {
                child(Expression.SAD, "That doesn't look like twenty bananas, Uncle! Aunty will be so angry with me!")
                player("Don't worry, I'll get some more.")
            }
            return
        }
        if (Mm.child[player] != Mm.CHILD_BANANAS) return
        player.inventory.remove(Item(Mm.BANANA, bananas))
        Mm.child[player] = Mm.CHILD_GIVEN
        Mm.childWantsToy.mark(player)
        player.toyReady = world.currentTick + 100
        player.talk {
            child(Expression.HAPPY, "Wow, that's a lot of bananas! Are there twenty?")
            player("Yes, of course there are.")
            box(Mm.BANANA, "You give the monkey child your bananas.")
            child(Expression.HAPPY, "Aunty will be so happy!")
        }
    }

    /**
     * Something held out to the monkey child.
     */
    fun offerChild(player: Player, slot: Int, item: Int) {
        if (world.currentTick < player.childCries) {
            player.sendMessage("The monkey child is far too busy crying...")
            return
        }
        if (!Mm.wearsAmulet(player)) {
            MmTalk.lost(player, Mm.MONKEY_CHILD)
            return
        }
        if (Mm.child[player] <= Mm.CHILD_ASKED_WHO) {
            player.talk { child("I don't know you. Go away!") }
            return
        }
        when {
            item == Mm.BANANA && Mm.child[player] == Mm.CHILD_BANANAS -> player.talk {
                child(Expression.HAPPY, "Hello there, uncle!")
                then(::giveBananas)
            }
            item == Mm.TALISMAN && player.inventory.remove(slot, Item(Mm.TALISMAN)) -> {
                Mm.childWantsToy.clear(player)
                player.talk {
                    child(Expression.HAPPY, "Hello there, uncle!")
                    child(Expression.HAPPY, "Thank you, uncle. I love you!")
                    box(Mm.BACKPACK_MONKEY, "The monkey child gives you a hug!")
                }
            }
            else -> player.talk {
                child(Expression.HAPPY, "Hello there, uncle!")
                child("I have no use for that.")
            }
        }
    }

    fun aunt(player: Player) {
        val id = Mm.MONKEYS_AUNT
        if (!ApeAtoll.disguised(player)) {
            ApeAtoll.alarm(player)
            player.talk { if (Mm.wearsAmulet(player)) npc(id, "Guards! Here's a human!") else gibberish(id) }
        } else if (!Mm.wearsAmulet(player)) {
            MmTalk.lost(player, id, "she")
        } else {
            player.talk {
                npc(id, "Hello! What's a monkey like you doing here?")
                player("I'm just passing through actually.")
                npc(id, "Fair enough then.")
            }
        }
    }

    fun uncle(player: Player) {
        val id = Mm.MONKEYS_UNCLE
        if (!ApeAtoll.disguised(player)) {
            ApeAtoll.summon(player, true)
            player.talk { if (Mm.wearsAmulet(player)) npc(id, "Guards! A human!") else gibberish(id) }
        } else if (!Mm.wearsAmulet(player)) {
            MmTalk.lost(player, id)
        } else {
            player.talk {
                npc(id, "What are you doing in my house?")
                player("I'm just passing through!")
                npc(id, "Well, I don't give a monkey's uncle!")
            }
        }
    }

    fun dugopul(player: Player) {
        val id = Mm.DUGOPUL
        if (!ApeAtoll.disguised(player)) {
            ApeAtoll.alarm(player)
            player.talk { if (Mm.carries(player, Mm.AMULET)) npc(id, "Guards! I've found a human!") else gibberish(id) }
        } else if (!Mm.wearsAmulet(player)) {
            MmTalk.lost(player, id)
        } else {
            player.talk {
                npc(id, "Not many monkeys come down here...")
                player("That's quite understandable really.")
                npc(id, "I don't understand it at all. I've spent my life here.")
            }
        }
    }

    /**
     * The priests of Marimbo and the temple's servants.
     */
    fun priest(player: Player, npc: Npc) {
        val id = npc.id
        if (!Mm.wearsAmulet(player)) {
            if (ApeAtoll.disguised(player)) MmTalk.lost(player, id) else player.talk { gibberish(id) }
            return
        }
        player.talk {
            when {
                id == Mm.HAFUBA && !ApeAtoll.disguised(player) -> npc(id, "I don't know what you think you are " +
                    "doing here, human, but I do know you will not live long enough to leave.")
                id == Mm.HAFUBA -> {
                    npc(id, "Welcome to the temple of Marimbo, child. In quieter times I would bless you, but I " +
                        "have no time to spare at the moment.")
                    npc(id, "Stay here as long as you need, though.")
                    player("Thank you.")
                }
                id == Mm.LOFU && !ApeAtoll.disguised(player) -> npc(id, "You're one of those humans everybody " +
                    "has been talking about! The Marimbo Guard will kill you on the spot!")
                id == Mm.DENADU && !ApeAtoll.disguised(player) ->
                    npc(id, "The Marimbo Guard will kill you on the spot, foolish human!")
                else -> {
                    if (id == Mm.LOFU) npc(id, "Get out of my way, you fool! Can't you see I'm busy?")
                    else npc(id, "Get out of my way, you fool! Never again interrupt Denadu!")
                    player("I'm sorry...")
                    npc(id, "Monkeys these days... you'll be acting like one of those awful gnomes next...")
                }
            }
        }
    }

    fun padulah(player: Player) {
        val id = Mm.PADULAH
        if (!Mm.wearsAmulet(player)) {
            if (ApeAtoll.disguised(player)) MmTalk.lost(player, id) else player.talk { gibberish(id) }
        } else if (!ApeAtoll.disguised(player)) {
            player.talk { npc(id, "Come no closer to the sacred statue, human!") }
        } else {
            player.talk {
                npc(id, "What do you want?")
                player("Oh, nothing in particular really.")
                npc(id, "Then stop distracting me. I'm meant to be guarding this sacred statue from the temple of " +
                    "Marimbo.")
                choose(option("Where is the temple of Marimbo?") {
                    it.talk {
                        player("Where is the temple of Marimbo?")
                        npc(id, "You're not from around here, are you?")
                        player("Actually, I'm not. I'm a visitor from foreign lands.")
                        npc(id, "Very well. The temple is to the east of the village.")
                    }
                }, option("What is the statue of?") {
                    it.talk {
                        player("What is the statue of?")
                        npc(id, "It's of Marimbo, you cretin!")
                    }
                }, option("I'll be back later.") {
                    it.talk {
                        player("I'll be back later.")
                        npc(id, "I wouldn't count on it.")
                        player("What!?")
                        npc(id, "Oh, nothing.")
                    }
                })
            }
        }
    }

    /**
     * A trader faced with a customer. Returns `true` when the customer is a human and the guards are called
     * instead.
     */
    fun traderAlarm(player: Player, npc: Npc): Boolean {
        if (!ApeAtoll.hunted(player)) return false
        ApeAtoll.summon(player, true)
        player.talk { if (Mm.wearsAmulet(player)) npc(npc.id, "Guards! I've found a human!") else gibberish(npc.id) }
        return true
    }
}
