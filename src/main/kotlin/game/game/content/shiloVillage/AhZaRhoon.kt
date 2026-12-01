package game.content.shiloVillage

import api.predef.agility
import api.predef.crafting

import game.obj.entrances.Entrances
import game.skill.Skills
import io.luna.game.model.Position
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import game.content.shiloVillage.ShiloVillage as Quest

/**
 * Player investigation at the temple and the independent ways through its scenery.
 *
 * @author lare96
 */
object AhZaRhoon {
    val mound = Position(2921, 2999)
    val stone = Position(2901, 9379)
    val northRubble = Position(2887, 9373)
    val southRubble = Position(2886, 9283)
    val bookcase = Position(2885, 9317)
    val sacks = Position(2939, 9285)
    val gallows = Position(2934, 9325)
    val raftTable = Position(2896, 9377)
    val waterfalls = listOf(Position(2940, 9349), Position(2940, 9353))

    const val ENTER = "Yes, I'll give it a go!"
    const val WRIGGLE = "Yes, I'll wriggle through."
    const val SEARCH_BOOKCASE = "Yes, I'm quite sure."
    const val REMOVE_REMAINS = "Yes, I may find something else on the corpse."
    const val FOLLOW_PATH = "Yes, I'll follow the path."
    const val MAKE_RAFT = "A crude raft"

    private val dig = Animation(830)
    private val pickUp = Animation(827)

    val regions = setOf(northRubble.region.id, southRubble.region.id)

    fun inside(position: Position) = position.region.id in regions

    fun inspectMound(player: Player, search: Boolean) {
        val stage = Quest.stage(player)
        when {
            stage in Quest.STARTED..Quest.SEARCHED_MOUND -> {
                Quest.advance(player, if (search) Quest.SEARCHED_MOUND else Quest.FOUND_MOUND)
                moundHint(player, "Something seems to be buried here. A spade might help you investigate.", search)
            }
            stage == Quest.DUG_MOUND || stage == Quest.LIT_MOUND -> {
                val hint = if (stage == Quest.DUG_MOUND) "It is too dark to see into the fissure."
                           else "There is a steep drop and a place to anchor a rope."
                moundHint(player, hint, search)
            }
            !search -> player.newDialogue().text("You see a narrow fissure with a rope attached.").open()
            else -> offerEntry(player)
        }
    }

    private fun moundHint(player: Player, hint: String, search: Boolean) {
        val dialogue = player.newDialogue().text(hint)
        if (search) dialogue.options(ENTER, ::climbIn, "No, I will investigate further.", { it.overlays.closeWindows() })
        dialogue.open()
    }

    /**
     * The existing Agility route always remains available. Exploring the excavation advances only the quest.
     */
    fun offerEntry(player: Player) {
        player.newDialogue().text("A rope leads down through the narrow fissure. Would you like to climb down?")
            .options(ENTER, ::climbIn, "No, I'll stay here.", { it.overlays.closeWindows() })
            .title("Climb into the fissure?").open()
    }

    private fun climbIn(player: Player) {
        player.overlays.closeWindows()
        if (player.agility.level < 32) {
            player.sendMessage("You need a level 32 Agility to attempt this.")
            return
        }
        Entrances.sequence(player, {
            player.sendMessage("You squeeze through the narrow fissure.")
            player.animation(pickUp)
        }, null, {
            player.move(Position(2898, 9401))
            player.agility.addExperience(3.0)
            if (Quest.stage(player) == Quest.ROPED_MOUND) Quest.advance(player, Quest.ENTERED_TEMPLE)
        })
    }

    fun useMound(player: Player, id: Int, slot: Int) {
        if (!player.inventory.contains(slot, id) || !player.isAlive) return
        val stage = Quest.stage(player)
        when {
            id == Quest.SPADE && stage in Quest.STARTED..Quest.SEARCHED_MOUND -> {
                player.animation(dig)
                Quest.advance(player, Quest.DUG_MOUND)
                player.sendMessage("You strike granite and unearth a narrow fissure.")
            }
            id in Quest.lights && stage == Quest.DUG_MOUND -> {
                if (!player.inventory.remove(slot, Item(id))) return
                player.animation(pickUp)
                Quest.advance(player, Quest.LIT_MOUND)
                player.sendMessage("The light reveals a long drop and a place where you could tie a rope.")
            }
            id == Quest.ROPE && stage == Quest.LIT_MOUND -> {
                if (!player.inventory.remove(slot, Item(id))) return
                player.animation(pickUp)
                Quest.advance(player, Quest.ROPED_MOUND)
                player.sendMessage("You fasten the rope to the rock above the fissure.")
            }
            id == Quest.ROPE && stage == Quest.DUG_MOUND -> player.sendMessage("It's too dark to see where to fix it.")
            else -> player.sendMessage("Nothing interesting happens.")
        }
    }

    fun rubble(player: Player, at: Position) {
        val destination = if (at == northRubble) Position(2888, 9283) else Position(2887, 9374)
        player.newDialogue().text("A narrow gap in the rubble leads into the darkness.")
            .options(WRIGGLE, {
                it.overlays.closeWindows()
                it.move(destination)
                it.sendMessage("You manage to wriggle through the rubble.")
            }, "No, I'll stay here.", { it.overlays.closeWindows() }).title("Wriggle through the rubble?").open()
    }

    fun plaque(player: Player, tool: Int, required: Int) {
        if (Quest.complete(player)) {
            player.sendMessage("You notice nothing significant about the stone.")
        } else if (player.crafting.level < required) {
            player.sendMessage("You need level " + required + " Crafting to cut the plaque with that tool.")
        } else if (player.inventory.contains(tool) &&
            Quest.find(player, Quest.PLAQUE, "You carefully separate the stone plaque from the rock.")) {
            player.animation(pickUp)
        }
    }

    fun searchBookcase(player: Player) {
        if (Quest.complete(player) || Quest.owns(player, Quest.TATTERED)) {
            player.sendMessage("You see only an empty bookcase behind the rocks.")
            return
        }
        player.newDialogue().text("You can see a bookcase beyond the loose rocks, but the ceiling looks unsafe.")
            .options(SEARCH_BOOKCASE, {
                if (!Skills.success(125, 250, it.agility.level)) {
                    it.overlays.closeWindows()
                    it.sendMessage("The ceiling shifts and some loose rocks fall on you.")
                    it.damage(it.skill(Skill.HITPOINTS).staticLevel / 10 + 1)
                } else if (Quest.find(it, Quest.TATTERED, "You recover a tattered scroll from the bookcase.")) {
                    it.agility.addExperience(1.5)
                }
            }, "No, I'll leave them alone.", { it.overlays.closeWindows() }).open()
    }

    fun searchGallows(player: Player) {
        if (Quest.complete(player) || listOf(Quest.ZADIMUS_REMAINS, Quest.SHARD, Quest.KEY).any { Quest.owns(player, it) }) {
            player.sendMessage("You search the gallows and find nothing else.")
            return
        }
        player.newDialogue().text("An old skeleton hangs from the noose. It looks as if it could be removed.")
            .options("I'll leave it alone.", { it.overlays.closeWindows() }, REMOVE_REMAINS, {
                Quest.find(it, Quest.ZADIMUS_REMAINS,
                    "You lift the remains from the gallows. Trufitus may know how to put the spirit to rest.")
            }).open()
    }

    fun readScroll(player: Player, tattered: Boolean) {
        val subject = if (tattered) "Bervirius" else "Rashiliyia"
        player.newDialogue().text("Would you like to read the scroll about " + subject + "?")
            .options("Yes please.", {
                if (tattered) {
                    Quest.record(it, Quest.Clue.TATTERED)
                    it.newDialogue().text("Bervirius, son of Rashiliyia, was buried on Cairn Isle.",
                        "His family crest was two palm trees crossed.").open()
                } else {
                    Quest.record(it, Quest.Clue.CRUMPLED)
                    it.newDialogue().text("Rashiliyia laid waste to the villages.",
                        "She spared only those who wore a necklace of ivory beads on bronze wire.").open()
                }
            }, "No thanks.", { it.overlays.closeWindows() }).open()
    }

    fun waterfall(player: Player, at: Position) {
        player.newDialogue().text("A slippery path leads behind the waterfall.")
            .options(FOLLOW_PATH, {
                it.overlays.closeWindows()
                val north = at.y >= 9351
                val success = Skills.success(125, 250, it.agility.level)
                Entrances.sequence(it, { it.sendMessage("You edge along the rocks beside the water.") }, null, {
                    it.move(Position(2929, if (north) 2950 else 2946))
                    if (success) {
                        it.agility.addExperience(0.5)
                    } else {
                        it.sendMessage("You slip. The current throws you against the rocks.")
                        it.damage(it.skill(Skill.HITPOINTS).staticLevel * 3 / 10 + 3)
                    }
                })
            }, "No, I'll look for another exit.", { it.overlays.closeWindows() }).title("Follow the path?").open()
    }

    fun raft(player: Player) {
        player.newDialogue().text("The smashed table looks as if it could be made into something.")
            .options("A ladder", ::tooLittleWood, MAKE_RAFT, {
                if (!Skills.success(125, 250, it.crafting.level)) {
                    tooLittleWood(it)
                } else {
                    it.overlays.closeWindows()
                    Entrances.sequence(it, { it.sendMessage("You put a makeshift raft on the water and push off.") },
                        { it.move(Position(2892, 9361)) }, { it.move(Position(2918, 9350)) },
                        { it.sendMessage("The current carries the raft over the waterfall.") }, {
                            it.move(Position(2932, 2952))
                            if (!Quest.hasClue(it, Quest.Clue.RAFT)) {
                                Quest.record(it, Quest.Clue.RAFT)
                                it.crafting.addExperience(3.0)
                            }
                        })
                }
            }, "A pole vault", ::tooLittleWood).open()
    }

    private fun tooLittleWood(player: Player) {
        player.newDialogue().text("There is too little wood in the table for that.").open()
    }
}
