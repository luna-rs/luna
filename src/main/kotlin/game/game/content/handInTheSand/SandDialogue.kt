package game.content.handInTheSand

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.ext.*
import game.content.handInTheSand.HandInTheSand as Quest
import game.player.Sound
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption
import io.luna.net.msg.out.CameraTargetMessageWriter
import io.luna.net.msg.out.ResetCameraMessageWriter
import io.luna.net.msg.out.SoundMessageWriter

/**
 * Leads and evidence exchanges for the Yanille investigation.
 *
 * @author lare96
 */
object SandDialogue {
    const val ACCEPT = "I'll look into the hand."
    const val DELIVERY = "Could you deliver my sand?"
    const val DYE_ORDER = "Make me some pink dye."
    val tricks = listOf("Your ship's drifting away!", "Is that a customs officer?", "Someone's stealing your sand!")
    val questions = listOf("Why change the rota?", "What did you do to Bert?", "What happened to Clarence?")
    private val replies = listOf(
        "Longer shifts meant I could sack half the staff and pocket their pay.",
        "I paid a wizard to make Bert forget his old hours. Cheap at twice the price.",
        "Clarence wanted to tell the guild. I killed him and split the remains between my sandpits."
    )

    private var Player.usedLift by Attr.boolean().persist("hand_sand_lift")

    private fun say(p: Player, id: Int, text: String) {
        p.newDialogue().npc(id, text).openQueued()
    }

    private fun recover(p: Player, id: Int, item: Int, line: String) {
        if (Quest.give(p, item)) say(p, id, line)
    }

    fun bert(p: Player) {
        val bag = p.inventory
        when (Quest.stage(p)) {
            Quest.START -> if (!Quest.qualified(p)) {
                say(p, Quest.BERT, "I need someone with 49 Crafting and 17 Thieving to help me out.")
            } else {
                p.newDialogue().npc(Quest.BERT, "I found a hand in the sandpit! If I tell the guards, they'll think I did it.")
                    .options(ACCEPT, {
                        if (Quest.stage(it) == Quest.START && Quest.qualified(it) && Quest.give(it, Quest.HAND)) {
                            Quest.advance(it, Quest.START, Quest.REPORT)
                            it.sendMessage("Bert gives you the hand. The Guard Captain is at the Dragon Inn.")
                        }
                    }, "I'd rather keep out of this.", {}).openQueued()
            }
            Quest.REPORT -> if (Quest.HAND !in bag) recover(p, Quest.BERT, Quest.HAND, "Here. Try to keep hold of it.")
                else say(p, Quest.BERT, "Tell the captain down at the Dragon Inn.")
            Quest.IDENTIFY -> say(p, Quest.BERT, "Ask the Guard Captain about the hand. Have you tried the guild bell?")
            Quest.HOURS -> if (Quest.give(p, Quest.BERT_ROTA)) {
                Quest.advance(p, Quest.HOURS, Quest.SEARCH)
                say(p, Quest.BERT, "Sunrise to sunset, same as always. Here's my rota. Sandy keeps his in Brimhaven.")
            }
            Quest.SEARCH, Quest.COMPARE -> when {
                Quest.BERT_ROTA !in bag -> recover(p, Quest.BERT, Quest.BERT_ROTA, "Here's another copy of my shifts.")
                Quest.SANDY_ROTA !in bag -> say(p, Quest.BERT, "Try Sandy's desk in Brimhaven.")
                else -> {
                    bag.remove(Quest.SANDY_ROTA)
                    bag.replace(Quest.BERT_ROTA, Quest.SCROLL)
                    Quest.advance(p, Quest.COMPARE, Quest.SPELL)
                    say(p, Quest.BERT, "I used to finish at noon? Funny, this scroll appeared the day my hours changed.")
                }
            }
            Quest.SPELL -> recover(p, Quest.BERT, Quest.SCROLL, "Another scroll! I'd better let a wizard look at this.")
            Quest.COMPLETE -> p.newDialogue().npc(Quest.BERT,
                "I've got my afternoons back! I'll bank 84 buckets of sand for you every day if you ask.")
                .options(DELIVERY, Quest::deliver, "Enjoy your afternoon!", {}).openQueued()
            else -> say(p, Quest.BERT, "Any luck finding out how that hand got into my sandpit?")
        }
    }

    fun captain(p: Player) {
        val bag = p.inventory
        when {
            Quest.stage(p) == Quest.IDENTIFY && Quest.WET_HAND !in bag ->
                recover(p, Quest.CAPTAIN, Quest.WET_HAND, "Found it in my other pint.")
            Quest.stage(p) != Quest.REPORT -> say(p, Quest.CAPTAIN, "Keep the peace, especially in my pub.")
            Quest.HAND !in bag -> say(p, Quest.CAPTAIN, "Fetch the evidence from Bert.")
            1917 !in bag -> say(p, Quest.CAPTAIN, "A hand? I'll need a beer before I can face that.")
            else -> {
                bag.remove(1917)
                bag.replace(Quest.HAND, Quest.WET_HAND)
                Quest.advance(p, Quest.REPORT, Quest.IDENTIFY)
                say(p, Quest.CAPTAIN, "Whoops! It slipped into my pint. That's a wizard's ring. Try the guild bell.")
            }
        }
    }

    private fun offerLift(p: Player) {
        p.newDialogue().npc(Quest.ZAVISTIC, "I can send you straight to Betty's in Port Sarim.",
            "I'll need a spare empty vial to hold the spell.")
            .options("Use a spare vial to teleport.", {
                if (!it.usedLift && Quest.stage(it) == Quest.POTION && it.inventory.remove(229)) {
                    it.usedLift = true
                    it.move(Position(3014, 3259))
                } else it.sendMessage("You need an empty vial for the spell.")
            }, "I'll make my own way there.", {}).openQueued()
    }

    fun wizard(p: Player) {
        val bag = p.inventory
        val step = Quest.stage(p)
        when (step) {
            Quest.IDENTIFY -> if (bag.remove(Quest.WET_HAND)) {
                Quest.advance(p, step, Quest.HOURS)
                say(p, Quest.ZAVISTIC, "Clarence's ring! My apprentice is missing. Has Bert noticed any change in his hours?")
            } else say(p, Quest.ZAVISTIC, "Bring the hand from the Guard Captain.")
            Quest.SPELL -> if (bag.replace(Quest.SCROLL, Quest.ORB)) {
                Quest.advance(p, step, Quest.POTION)
                say(p, Quest.ZAVISTIC, "A memory charm! Record Sandy with this orb. Betty in Port Sarim knows a truth potion.")
            } else say(p, Quest.ZAVISTIC, "Ask Bert for the scroll.")
            in Quest.POTION..Quest.QUESTION -> when {
                step == Quest.POTION && Quest.ORB in bag && !p.usedLift -> offerLift(p)
                bag.containsAny(Quest.ORB, Quest.ACTIVE_ORB) -> say(p, Quest.ZAVISTIC, "Ask Betty for help and record Sandy's confession.")
                Quest.ACTIVE_ORB in p.bank -> p.sendMessage("Your activated orb is in the bank.")
                else -> recover(p, Quest.ZAVISTIC, Quest.ORB, "Try to keep this orb safe.")
            }
            Quest.RECORDING -> if (bag.remove(Quest.ACTIVE_ORB)) {
                Quest.advance(p, step, Quest.SUPPLIES)
                say(p, Quest.ZAVISTIC, "Murder! I'll see Sandy arrested. Bring five earth runes and a bucket of sand to free Bert.")
            } else recover(p, Quest.ZAVISTIC, Quest.ACTIVE_ORB, "I can recall the last recording into a fresh orb.")
            Quest.SUPPLIES -> if (1783 in bag && bag.computeAmountForId(557) >= 5) {
                bag.remove(1783)
                bag.remove(Item(557, 5))
                Quest.advance(p, step, Quest.SANDPIT)
                p.newDialogue().npc(Quest.ZAVISTIC, "Earth to earth, grain to grain...")
                    .npc(Quest.ZAVISTIC, "The pit will refill itself. Bert can finally put his shovel down.")
                    .openQueued()
            } else say(p, Quest.ZAVISTIC, "I'll need five earth runes and a bucket of sand.")
            Quest.SANDPIT -> showSandpit(p)
            Quest.RETURN -> if (Quest.HEAD in bag) {
                p.newDialogue().npc(Quest.ZAVISTIC, "Poor Clarence. We can finally give him a proper burial. Thank you.")
                    .then { Quest.finish(it) }.openQueued()
            } else say(p, Quest.ZAVISTIC, "Ask Mazion for Clarence's head again.")
            Quest.COMPLETE -> say(p, Quest.ZAVISTIC, "Sandy is under arrest. Bert has a delivery for you.")
            else -> say(p, Quest.ZAVISTIC, "I'm the guild secretary. Please use the bell if you need me.")
        }
    }

    private fun showSandpit(p: Player) {
        val origin = p.position
        val pit = Position(2542, 3103)
        val seat = Position(2546, 3100)
        p.submitAction(object : LockedAction(p) {
            override fun onLock() {
                mob.walking.clear()
                mob.move(seat)
            }

            override fun run(): Boolean {
                if (!mob.isAlive || Quest.stage(mob) != Quest.SANDPIT) return true
                when (executions) {
                    2 -> {
                        mob.queue(CameraTargetMessageWriter(Position(2547, 3098), 550, 100, 100, false))
                        mob.queue(CameraTargetMessageWriter(pit, 50, 100, 100, true))
                        mob.sendMessage("Zavistic shows you Bert's sandpit through the guild's scrying glass.")
                    }
                    4 -> {
                        mob.world.locator.findObjectsOnTile(pit) { it.id == 10814 }.firstOrNull()?.animate(3037)
                        mob.queue(SoundMessageWriter(Sound.HANDSAND_SANDSWIRL.id, 1, 0))
                        mob.sendMessage("The sand rises in a spiral and settles level with the rim.")
                    }
                    9 -> {
                        Quest.advance(mob, Quest.SANDPIT, Quest.ENTRANA)
                        mob.sendMessage("Zavistic asks you to check the Entrana sandpit for more of Clarence.")
                        return true
                    }
                }
                return false
            }

            override fun onUnlock() {
                mob.queue(ResetCameraMessageWriter())
                if (mob.isAlive && mob.position == seat) mob.move(origin)
            }

            override fun getPersistencePosition() = origin
        })
    }

    fun mazion(p: Player) {
        val step = Quest.stage(p)
        if (step in Quest.ENTRANA..Quest.RETURN && Quest.give(p, Quest.HEAD)) {
            Quest.advance(p, Quest.ENTRANA, Quest.RETURN)
            say(p, Quest.MAZION, "I found a head in the sandpit. Please take it to the wizards in Yanille.")
        } else say(p, Quest.MAZION, "This sand gets absolutely everywhere.")
    }

    fun betty(p: Player, openShop: (Player) -> Unit): Boolean {
        val bag = p.inventory
        val step = Quest.stage(p)
        when (step) {
            Quest.POTION -> if (bag.replace(229, Quest.WATER)) {
                Quest.advance(p, step, Quest.MIX)
                say(p, Quest.BETTY, "Redberries first, then white berries. Use the dye on a lantern lens to focus the light.")
            } else say(p, Quest.BETTY, "Bring an empty vial. We'll need two for this potion and I've only got one.")
            Quest.MIX -> if (!bag.containsAny(Quest.WATER, Quest.JUICE, Quest.DYE, Quest.LENS) &&
                (Quest.WATER..Quest.LENS).none { it in p.bank }) {
                recover(p, Quest.BETTY, Quest.WATER, "Here's more water. Start with the redberries.")
            } else say(p, Quest.BETTY, "Stand in my doorway and aim the pink lens at the vial on the counter.")
            Quest.SAMPLE_NEEDED -> when {
                Quest.SERUM !in bag -> recover(p, Quest.BETTY, Quest.SERUM, "I saved a little of the original batch.")
                bag.remove(Quest.SAMPLE) -> {
                    Quest.advance(p, step, Quest.DISTRACT)
                    say(p, Quest.BETTY, "The sand fizzes in the serum. Now put it in Sandy's coffee while he looks away.")
                }
                else -> say(p, Quest.BETTY, "I need something from Sandy. Try taking a sample from his pocket.")
            }
            Quest.DISTRACT -> if (Quest.SERUM !in bag) recover(p, Quest.BETTY, Quest.SERUM, "Here's the rest of Sandy's dose.")
                else say(p, Quest.BETTY, "Use the serum on his coffee while he's distracted.")
            Quest.COMPLETE -> p.newDialogue().npc(Quest.BETTY, "Pink dye is twenty coins. Or you can see my usual stock.")
                .options(DYE_ORDER, {
                    if (Quest.stage(it) == Quest.COMPLETE && it.inventory.computeAmountForId(995) >= 20 &&
                        it.inventory.computeRemainingSize() > 0 && it.inventory.remove(Item(995, 20))) {
                        it.inventory.add(Quest.DYE)
                    } else it.sendMessage("You need 20 coins and a free space.")
                }, "Can I see your wares?", { openShop(it) }, "No thanks.", {}).openQueued()
            else -> return false
        }
        return true
    }

    fun sandy(p: Player) {
        when (Quest.stage(p)) {
            Quest.DISTRACT -> p.newDialogue().npc(3112, "I'm a busy man. Make it quick.")
                .options(tricks.mapIndexed { index, line -> DialogueOption(line) { Quest.distract(it, index) } }).openQueued()
            Quest.QUESTION -> {
                if (!Quest.recording(p)) {
                    say(p, 3112, "That's odd. I suddenly feel like telling the truth.")
                    return
                }
                val options = questions.mapIndexedNotNull { index, line ->
                    if (Quest.answers(p) and (1 shl index) != 0) null else DialogueOption(line) {
                        if (Quest.recording(it) && Quest.stage(it) == Quest.QUESTION) {
                            Quest.record(it, index)
                            say(it, 3112, replies[index])
                        }
                    }
                }
                p.newDialogue().npc(3112, "What would you like to know?")
                    .options(options + DialogueOption("That's all for now.") {}).openQueued()
            }
            else -> say(p, 3112, "Time is money, and you're costing me both.")
        }
    }
}