package game.content.desertTreasure

import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.questRewards.QuestRewards
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import game.content.desertTreasure.DesertTreasure as Quest
import game.obj.doors.QuestDoors
import io.luna.game.model.mob.Npc
import io.luna.game.model.`object`.GameObject

/**
 * Independent routes to the four diamonds. A lost quest item can be collected again from its source.
 *
 * @author lare96
 */
object Trials {
    val torches = mapOf(6405 to 1, 6407 to 2, 6409 to 4, 6411 to 8)
    val recipes = mapOf(
        4660 to 4668 to 4662, 4660 to 2007 to 4664,
        4661 to 4668 to 4663, 4661 to 2007 to 4665,
        4662 to 2007 to 4666, 4663 to 2007 to 4667,
        4664 to 4668 to 4666, 4665 to 4668 to 4667
    )

    fun malak(p: Player, npc: Npc) {
        if (!Quest.hunting(p)) return p.sendMessage("Malak regards you hungrily.")
        when (p.blood) {
            0 -> Introduction.offer(p, npc, "Dessous guards a tomb south of here. Kill him and the blood diamond is yours.", Introduction.DEAL) {
                if (Quest.hunting(it) && it.blood == 0) it.blood = 1
            }
            5 -> Diamond.BLOOD.award(p)
            else -> when {
                p.inventory.contains(4659) && p.hitpoints.level > 5 -> {
                    if (p.inventory.replace(4659, 4661)) {
                        p.blood = 4
                        p.damage(5)
                        p.sendMessage("Malak draws your blood. Add crushed garlic and spice to the pot.")
                    }
                }
                p.inventory.contains(4659) -> p.sendMessage("You are too weak to give blood.")
                p.inventory.contains(4658) -> p.sendMessage("Have the High Priest on Entrana bless the pot.")
                else -> p.sendMessage("Ruantun in the Draynor sewers can make a silver pot. Bring it to Entrana.")
            }
        }
    }

    fun smith(p: Player) {
        if (!Quest.hunting(p) || p.blood !in 1..4) return
        if ((4658..4667).any { QuestRewards.owns(p, it) }) {
            p.sendMessage("You already have a pot.")
        } else if (p.inventory.replace(2355, 4658)) {
            p.blood = 2
            p.sendMessage("Ruantun hammers the silver bar into a pot.")
        } else p.sendMessage("Ruantun needs a silver bar.")
    }

    fun bless(p: Player) {
        if (Quest.hunting(p) && p.blood in 2..4 && p.inventory.replace(4658, 4659)) {
            p.blood = 3
            p.sendMessage("The High Priest blesses the silver pot.")
        } else p.sendMessage("May Saradomin guide you.")
    }

    fun mix(p: Player, pot: Int, ingredient: Int, result: Int) {
        if (!Quest.hunting(p) || p.blood != 4 || recipes[pot to ingredient] != result ||
            !p.inventory.contains(pot) || !p.inventory.remove(ingredient)) return
        if (!p.inventory.replace(pot, result)) {
            p.inventory.add(ingredient)
            return
        }
        p.sendMessage("You stir the ingredients into the blood.")
    }

    fun tomb(p: Player) {
        if (!Quest.hunting(p) || p.blood != 4 || !p.inventory.contains(4667)) return
        if (Guardians.summon(p, 1914, Guardians.dessous)) {
            p.inventory.remove(4667)
            p.sendMessage("Blood runs into the stone. Dessous rises from the tomb!")
        }
    }

    fun pick(p: Player) {
        if (!Quest.hunting(p) || p.shadow !in 1..2 || QuestRewards.owns(p, 4674)) return
        if (p.shadow == 2) {
            QuestRewards.give(p, 4674)
            return
        }
        if (!p.inventory.contains(1523)) return p.sendMessage("You need a lockpick.")
        if (p.locks < 3) {
            if (rand(1, 5) == 1) {
                p.locks = 0
                p.inventory.remove(1523)
                p.damage(3)
                p.sendMessage("A spring snaps your pick and resets the three locks.")
                return
            }
            p.locks++
            p.sendMessage("You have picked ${p.locks} of the three locks.")
        }
        if (p.locks == 3 && QuestRewards.give(p, 4674)) {
            p.locks = 0
            p.shadow = 2
        }
    }

    fun light(p: Player, bit: Int) {
        if (!Quest.hunting(p) || p.gate == 1 || !p.inventory.contains(590) || p.inventory.contains(4656)) return
        val now = System.currentTimeMillis()
        if (p.torchDeadline <= now) {
            p.torches = 0
            p.torchDeadline = now + 150_000L
        }
        p.torches = p.torches or bit
        p.sendMessage(if (p.torches == 15) "All four torches burn. Hurry to the chest!" else "The torch flares up.")
    }

    fun key(p: Player) {
        if (!Quest.hunting(p) || p.gate == 1 || QuestRewards.owns(p, 4656)) return
        if (p.torches != 15 || System.currentTimeMillis() >= p.torchDeadline) {
            p.sendMessage("Light all four torches before the first goes out.")
        } else if (QuestRewards.give(p, 4656)) p.sendMessage("The chest holds a warm key.")
    }

    fun gate(p: Player, door: GameObject) {
        if (p.position.x <= 3305 && p.gate == 0) {
            if (!Quest.hunting(p) || !p.inventory.remove(4656)) return p.sendMessage("You need a warm key.")
            p.gate = 1
        }
        QuestDoors.cross(p, door)
    }

    fun boots(p: Player) {
        if (!Quest.hunting(p)) return
        when {
            !p.inventory.contains(3105) -> p.sendMessage("Dunstan can fit spikes to climbing boots.")
            !p.inventory.remove(2351) -> p.sendMessage("Dunstan needs an iron bar to make the spikes.")
            p.inventory.replace(3105, 3107) -> p.sendMessage("Dunstan fits iron spikes to your climbing boots.")
            else -> p.inventory.add(2351)
        }
    }

    fun child(p: Player, npc: Npc) {
        if (!Quest.hunting(p)) return
        when {
            p.parents == 3 -> if (Diamond.ICE.award(p)) p.ice = 5
            p.ice == 0 -> p.sendMessage("The child is too upset to speak. A chocolate cake might help.")
            p.ice == 1 -> Introduction.offer(p, npc, "They froze Mum and Dad! Can you get past the five trolls?", Introduction.FREE) {
                if (Quest.hunting(it) && it.ice == 1) {
                    it.ice = 2
                    it.sendMessage("Kill five ice trolls guarding the cave.")
                }
            }
            else -> p.sendMessage("Please rescue my parents at the end of the ice path.")
        }
    }

    fun climb(p: Player, id: Int) {
        if (!Quest.hunting(p) || p.kamil == 0) return p.sendMessage("Kamil bars your way.")
        if (!p.equipment.contains(3107)) return p.sendMessage("You need spiked boots for the ice.")
        when (id) {
            6455 -> p.move(if (p.z == 0) Position(2838, 3803, 1) else Position(2838, 3803))
            6461, 6462 -> p.move(if (p.z == 1) Position(2852, 3810, 2) else Position(2854, 3809, 1))
        }
    }

    fun smash(p: Player, bit: Int) {
        if (!Quest.hunting(p) || p.kamil == 0 || p.z != 2 || p.parents and bit != 0) return
        if (!p.equipment.contains(3107)) return p.sendMessage("You need spiked boots to stand on the ice.")
        p.parents = p.parents or bit
        p.sendMessage("The ice gives way and the troll breaks free!")
        if (p.parents == 3) {
            p.ice = 4
            p.move(Position(2836, 3739))
            p.sendMessage("The family is together again. Talk to the child.")
        }
    }
}
