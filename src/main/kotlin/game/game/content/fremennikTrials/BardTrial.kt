package game.content.fremennikTrials

import game.content.dragonSlayer.DragonSlayer
import game.content.fremennikTrials.FremennikTrials.Trial
import game.content.heroesQuest.HeroesQuest
import game.item.teleport.EnchantedLyre
import game.player.Jingles
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.action.DeathInterruptible
import io.luna.game.action.impl.LockedAction
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.dialogue.DialogueQueueBuilder.DialogueOption

/**
 * Olaf's request and the native musical tree and lyre recipes. The ingredients keep their ordinary skill checks.
 *
 * @author lare96
 */
object BardTrial {
    const val OLAF = 1269
    const val LALLI = 1270
    const val ASKELADDEN = 1295
    const val TREE = 4142
    const val CAULDRON = 4149
    const val BACKSTAGE_DOOR = 4148
    const val FLEECE = 3693
    const val STRING = 3694
    const val BRANCH = 3692
    const val UNSTRUNG = 3688
    const val PERFORMANCE_LYRE = 3690
    const val ROCK = 3695
    const val KNIFE = 946
    const val OFFER = "Ask about the Bard's trial"
    const val ACCEPT = "Yes, I'll play for your audience."
    const val OTHER_HUMAN = "Other human?"
    const val ASK_FOR_ROCK = "Ask about Lalli's pet rock"
    const val BUY_FLEECE = "Buy golden fleece for 1,000 coins."
    const val ASK_FOR_WOOL = "Ask about the golden wool"
    const val BLESS = "Tune my lyre for Olaf's performance."
    const val CHARGE = "Enchant my lyre for travel."
    private val fleecePrice = Item(995, 1_000)
    private const val LEARNED_OLAF = 1 shl 9
    private const val STEW = 0x78000000
    val tree = Position(2738, 3638)
    val cauldron = Position(2772, 3623)
    val backstageDoor = Position(2667, 3683)
    val ingredients = mapOf(1965 to (1 shl 27), 1957 to (1 shl 28), ROCK to (1 shl 29), 1942 to (1 shl 30))

    fun stage(player: Player): Int = FremennikTrials.trialStage(player, Trial.OLAF)

    fun onStage(player: Player): Boolean = player.z == 0 && player.x in 2655..2662 && player.y in 3682..3685

    internal fun needsIngredient(player: Player, id: Int): Boolean =
        FremennikTrials.bits(player) and ingredients.getValue(id) == 0

    fun canTakeRock(player: Player): Boolean =
        FremennikTrials.active(player) && stage(player) in 2..4 && !owns(player, ROCK)

    fun olaf(player: Player) {
        val merchant = MerchantTrial.option(player, OLAF)
        if (!FremennikTrials.active(player)) {
            player.newDialogue().npc(OLAF, "Welcome to Rellekka, home of many a ballad!").open()
        } else if (merchant == null) {
            offer(player)
        } else {
            player.newDialogue().npc(OLAF, "What can I do for you, outerlander?")
                .options(listOf(DialogueOption(OFFER, ::offer), merchant)).open()
        }
    }

    private fun offer(player: Player) {
        val dialogue = player.newDialogue()
        when (stage(player)) {
            0 -> dialogue.npc(OLAF, "Prove your musical ability in front of the longhall audience",
                "and I will vote for you at the council.")
                .npc(OLAF, "Cut a branch from the musical tree and make a lyre.",
                    "Lalli has the golden wool for its strings.")
                .npc(OLAF, "Take the strung lyre and a worthy fish to Fossegrimen.",
                    "Then play the enchanted lyre on the longhall stage.")
                .options(ACCEPT, {
                    if (FremennikTrials.advanceTrial(it, Trial.OLAF, 0, 1)) {
                        FremennikTrials.updateBits(it, LEARNED_OLAF, LEARNED_OLAF)
                    }
                    it.overlays.closeWindows()
                }, "No, thank you.", { it.overlays.closeWindows() })
            Trial.OLAF.passed -> dialogue.npc(OLAF, "You have my vote. Perhaps we can play a duet some day!")
            else -> dialogue.npc(OLAF, "Bring a lyre to Fossegrimen and play for the longhall audience.")
                .options(listOf(
                    DialogueOption("Remind me how to make a lyre.") {
                        reminder(it, "Carve a branch from the musical tree and attach the golden string.")
                    },
                    DialogueOption("Remind me about Fossegrimen.") {
                        reminder(it, "Take your lyre and a worthy fish to the altar south-west of town.")
                    },
                    DialogueOption("Remind me about the performance.") {
                        reminder(it, "Play your tuned lyre on the stage in the longhall.")
                    },
                    DialogueOption("I remember now.") { it.overlays.closeWindows() }
                ))
        }
        dialogue.open()
    }

    private fun reminder(player: Player, text: String) = player.newDialogue().npc(OLAF, text).open()

    fun lalli(player: Player) {
        val sale = DialogueOption(BUY_FLEECE, ::sellFleece)
        val options = mutableListOf(sale)
        if (FremennikTrials.active(player) && stage(player) in 1..5) {
            options += DialogueOption(ASK_FOR_WOOL, ::discussWool)
        }
        options += DialogueOption("Farewell.") { it.overlays.closeWindows() }
        player.newDialogue().npc(LALLI, "Lalli sell golden fleece for a thousand coins.")
            .options(options).open()
    }

    private fun sellFleece(player: Player) {
        if (!player.inventory.hasSpaceFor(Item(FLEECE)) && player.inventory.computeAmountForId(995) != 1_000) {
            player.sendMessage("You need a free inventory space for the fleece.")
        } else if (player.inventory.remove(fleecePrice)) {
            player.inventory.add(FLEECE)
            player.sendMessage("You buy golden fleece from Lalli.")
        } else {
            player.sendMessage("You need 1,000 coins to buy golden fleece.")
        }
    }

    private fun discussWool(player: Player) {
        val dialogue = player.newDialogue()
        when (stage(player)) {
            1 -> dialogue.npc(LALLI, "Me give golden wool to another human already.")
                .options(OTHER_HUMAN, {
                    if (FremennikTrials.advanceTrial(it, Trial.OLAF, 1, 2)) {
                        it.newDialogue().npc(LALLI, "His name Askeladden. He give Lalli good present.").open()
                    }
                }, "Farewell.", { it.overlays.closeWindows() })
            3 -> if (player.inventory.contains(ROCK)) {
                dialogue.npc(LALLI, "Lalli already have pet rock. Me no want two!",
                    "Only trade for tasty food now.").then {
                    FremennikTrials.advanceTrial(it, Trial.OLAF, 3, 4)
                }
            } else {
                dialogue.npc(LALLI, "You have nothing Lalli wants.")
            }
            4 -> dialogue.npc(LALLI, "Lalli hungry. Come back when you have something tasty.")
            5 -> dialogue.npc(LALLI, "Your soup good. Here, take golden fleece.").then {
                if (stage(it) == 5 && !owns(it, FLEECE) && !it.inventory.add(FLEECE)) {
                    it.sendMessage("You need a free inventory space for the fleece.")
                }
            }
            else -> dialogue.npc(LALLI, "Go away, human. No golden apples for you!")
        }
        dialogue.open()
    }

    fun askeladden(player: Player) {
        val options = mutableListOf(DialogueOption("Farewell.") { it.overlays.closeWindows() })
        if (FremennikTrials.active(player) && stage(player) in 2..4) {
            options += DialogueOption(ASK_FOR_ROCK, ::rock)
        }
        MerchantTrial.option(player, ASKELADDEN)?.let(options::add)
        val dialogue = player.newDialogue().npc(ASKELADDEN,
            "I'm taking my trials too, buddy. Brundt can point you to the council.")
        if (options.size > 1) dialogue.options(options)
        dialogue.open()
    }

    private fun rock(player: Player) {
        player.newDialogue().npc(ASKELADDEN, "I traded Lalli a pet rock for the golden wool.",
            "Here's another. I doubt he'll fall for the same trick twice, though.").then {
            if (!canTakeRock(it)) return@then
            if (it.inventory.add(ROCK) && stage(it) == 2) FremennikTrials.advanceTrial(it, Trial.OLAF, 2, 3)
        }.open()
    }

    fun addIngredient(player: Player, id: Int, slot: Int) {
        if (stage(player) != 4 || player.inventory[slot]?.id != id) return
        val bit = ingredients.getValue(id)
        if (FremennikTrials.bits(player) and bit != 0) {
            player.sendMessage("You already added that to the stew.")
            return
        }
        player.inventory.set(slot, null)
        FremennikTrials.updateBits(player, bit, bit)
        player.sendMessage("You add the ${Item(id).itemDef.name.lowercase()} to Lalli's stew.")
        if (FremennikTrials.bits(player) and STEW == STEW &&
            FremennikTrials.advanceTrial(player, Trial.OLAF, 4, 5)) {
            player.newDialogue().npc(LALLI, "That soup smells good, human. Lalli should taste it!").open()
        }
    }

    fun chop(player: Player) {
        if (player.skill(Skill.WOODCUTTING).level < 40) {
            player.sendMessage("You need level 40 Woodcutting to cut a branch from the musical tree.")
            return
        }
        val axe = Axe.computeAxeType(player)
        if (axe == null) {
            Axe.sendNoAxeMessages(player)
        } else if (player.inventory.add(BRANCH)) {
            player.animation(axe.animation)
            player.skill(Skill.WOODCUTTING).let { it.experience += 1.0 }
            player.sendMessage("You cut a branch from the musical tree.")
        } else {
            player.sendMessage("You need a free inventory space for the branch.")
        }
    }

    fun carve(player: Player, branchSlot: Int) {
        if (player.inventory[branchSlot]?.id != BRANCH || !player.inventory.contains(KNIFE)) return
        if (player.skill(Skill.CRAFTING).level < 40) {
            player.sendMessage("You need level 40 Crafting to make a lyre.")
            return
        }
        player.inventory.set(branchSlot, Item(UNSTRUNG))
        player.skill(Skill.CRAFTING).let { it.experience += 1.0 }
        player.sendMessage("You carve an unstrung lyre from the branch.")
    }

    fun weave(player: Player, fleeceSlot: Int) {
        if (player.inventory[fleeceSlot]?.id != FLEECE) return
        player.animation(Animation(894))
        player.inventory.set(fleeceSlot, Item(STRING))
        player.skill(Skill.CRAFTING).let { it.experience += 2.5 }
        player.sendMessage("You spin the fleece into golden string.")
    }

    fun string(player: Player, lyreSlot: Int, stringSlot: Int) {
        if (player.inventory[lyreSlot]?.id != UNSTRUNG || player.inventory[stringSlot]?.id != STRING) return
        if (player.skill(Skill.FLETCHING).level < 25) {
            player.sendMessage("You need level 25 Fletching to string the lyre.")
            return
        }
        player.inventory.set(stringSlot, null)
        player.inventory.set(lyreSlot, Item(EnchantedLyre.LYRE))
        player.skill(Skill.FLETCHING).let { it.experience += 1.0 }
        player.sendMessage("You attach the golden strings to the lyre.")
    }

    fun canBless(player: Player): Boolean = FremennikTrials.active(player) &&
        stage(player) in 1 until Trial.OLAF.passed && !owns(player, PERFORMANCE_LYRE)

    fun bless(player: Player, fishId: Int, slot: Int) {
        if (!canBless(player) || player.inventory[slot]?.id != fishId) return
        if (player.inventory.remove(EnchantedLyre.LYRE)) {
            player.inventory.set(slot, Item(PERFORMANCE_LYRE))
            player.sendMessage("Fossegrimen tunes your lyre for the performance.")
        }
    }

    fun play(player: Player, slot: Int) {
        if (player.inventory[slot]?.id != PERFORMANCE_LYRE || player.isLocked) return
        if (!onStage(player)) {
            player.animation(Animation(1320))
            player.music.playJingle(Jingles.PERFECTLY_TUNED)
            return
        }
        val current = stage(player)
        if (!FremennikTrials.active(player) || current !in 1 until Trial.OLAF.passed) {
            player.sendMessage("You have no performance to give here.")
            return
        }
        val song = verse(player)
        player.submitAction(object : LockedAction(player), DeathInterruptible {
            override fun onLock() {
                mob.walking.clear()
                mob.face(Position(2658, 3670))
                mob.animation(Animation(1318))
            }

            override fun run(): Boolean {
                if (!mob.isAlive || stage(mob) != current || mob.inventory[slot]?.id != PERFORMANCE_LYRE) return true
                if (executions == 13) {
                    if (FremennikTrials.advanceTrial(mob, Trial.OLAF, current, Trial.OLAF.passed)) {
                        mob.inventory.set(slot, Item(EnchantedLyre.LYRE))
                        FremennikTrials.updateBits(mob, STEW, 0)
                        mob.music.playJingle(Jingles.PERFECTLY_TUNED)
                        mob.animation(Animation(1319))
                        mob.sendMessage("Olaf promises you his vote. The lyre's performance enchantment fades.")
                    }
                    return true
                }
                if (executions > 0 && (executions - 1) % 3 == 0) {
                    val line = (executions - 1) / 3
                    mob.music.playJingle(if (line == 0) Jingles.BALLAD_OPENING else Jingles.BALLAD_REFRAIN)
                    mob.animation(Animation(1321))
                    mob.speak(song[line])
                }
                return false
            }
        })
    }

    private fun verse(player: Player): List<String> {
        val musicalSkill = listOf(Skill.COOKING, Skill.WOODCUTTING, Skill.FLETCHING, Skill.FISHING, Skill.FIREMAKING,
            Skill.CRAFTING, Skill.SMITHING, Skill.MINING, Skill.HERBLORE, Skill.AGILITY, Skill.THIEVING, Skill.RUNECRAFTING)
            .firstOrNull { player.skill(it).staticLevel == 99 }
        if (musicalSkill != null) {
            val skillName = Skill.NAMES[musicalSkill]
            return listOf("When people speak of training,", "Some people think they're fine.",
                "But they all seem quite jealous that", "My $skillName's ninety-nine!")
        }
        if (HeroesQuest.stage(player) == HeroesQuest.COMPLETE) {
            return listOf("I've fought my share of battles,",
                "And had my share of woes.",
                "But every trial brought me closer",
                "To the guild of heroes.")
        }
        if (DragonSlayer.stage(player) == DragonSlayer.COMPLETE) {
            return listOf("The thought of lots of questing", "Leaves some people unfulfilled.",
                "But I have done my simple best", "And entered the Champions' Guild.")
        }
        return listOf("${player.username} is my name,", "I haven't much to say.",
            "But since I have to sing this song,", "I'll just go ahead and play.")
    }

    private fun owns(player: Player, id: Int) = player.inventory.contains(id) || player.bank.contains(id)
}
