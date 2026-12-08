// Adapted from Lost City Content, revision 44eab09081ef0f6c5f3eaabd1897a588ad7d9e50.
package game.content.legendsQuest

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.prayer
import api.predef.rand
import api.predef.ext.schedule
import api.predef.ext.scheduleOnce
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import io.luna.game.action.impl.NpcRetreatAction.RetreatPolicy
import io.luna.game.model.Direction
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.item.GroundItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.CombatRestriction
import io.luna.game.model.path.route.LineOfSight
import io.luna.game.model.`object`.GameObject

/**
 * Ungadulu, Echned Zekin and the three native Nezikchened fights.
 *
 * @author lare96
 */
object LegendsEncounters {
    const val UNGADULU = 929
    const val POSSESSED_UNGADULU = 930
    const val DEMON = 934
    const val VIYELDI = 935
    const val ECHNED = 940
    const val DARK_DAGGER = 746
    const val GLOWING_DAGGER = 747
    const val HOLY_FORCE = 748
    const val SEEDS = "May I have some Yommi tree seeds?"
    const val TAKE_DAGGER = "I'll do what I must to get the water."
    val hatTile = Position(2379, 4712)
    private val octagon = listOf(
        Area.of(2788, 9328, 2797, 9329, 0),
        Area.of(2792, 9324, 2793, 9333, 0),
        Area.of(2789, 9325, 2796, 9332, 0))
    private const val KILLED_VIYELDI = 1 shl 29
    private const val GAVE_DAGGER = 1 shl 30
    private var Player.questNpc by Attr.nullableObj(Guest::class)
    private var Player.questFight by Attr.nullableObj(Foe::class)

    fun fight(player: Player): Npc? = player.questFight?.takeIf { it.state == EntityState.ACTIVE && it.isAlive }

    private fun pendingFight(player: Player) = player.questFight?.state == EntityState.ACTIVE

    fun guest(player: Player, id: Int): Npc? = player.questNpc?.takeIf {
        it.state == EntityState.ACTIVE && it.id == id && player.position.isWithinDistance(it.position, 10)
    }

    fun inFlames(player: Player) = octagon.any { player.position in it }

    fun unbind(player: Player) {
        player.questNpc?.let { if (it.state == EntityState.ACTIVE) player.world.npcs.remove(it) }
        player.questNpc = null
    }

    fun logout(player: Player) {
        unbind(player)
        player.questFight?.let { if (it.state == EntityState.ACTIVE && it.isAlive) player.world.npcs.remove(it) }
        player.questFight = null
    }

    fun investigate(player: Player) {
        if (Quest.stage(player) == Quest.FOUND_CAVES) {
            player.newDialogue().npc(UNGADULU, "Please come no closer. These flames will incinerate you!")
                .npc(POSSESSED_UNGADULU, "Pure water from the world above will put them out.")
                .npc(UNGADULU, "Leave now, before he takes hold again!")
                .then { Quest.advance(it, Quest.FOUND_CAVES, Quest.SPOKE_TO_UNGADULU) }.open()
        } else player.sendMessage("The flames burn in an unnatural pattern around Ungadulu.")
    }

    fun crossFire(player: Player, wall: GameObject, withWater: Boolean) {
        val inside = inFlames(player)
        if (!inside && Quest.stage(player) < Quest.DEFEATED_FIRST_DEMON &&
            (!withWater || !LegendsWater.useDose(player))) {
            player.sendMessage("The intense heat forces you back from the wall.")
            if (!withWater) player.damage(4)
            return
        }
        val destination = if (inside) Position(2790, 9334) else Position(2792, 9328)
        if (withWater && !inside) Entrances.replace(wall, 83, 2)
        Entrances.travel(player, destination, "You step through the ring of flames.", delay = 1)
    }

    fun ungadulu(player: Player) {
        val stage = Quest.stage(player)
        when {
            stage == Quest.FOUND_CAVES -> investigate(player)
            stage < Quest.DEFEATED_FIRST_DEMON ->
                player.newDialogue().npc(UNGADULU, "Get away, before the demon takes hold of me again!").open()
            stage < Quest.REPLACED_TOTEM -> player.newDialogue().npc(UNGADULU, "Thank you for freeing me, Bwana.")
                .options(SEEDS, {
                    if (!Quest.owns(it, YommiTree.SEEDS) && !Quest.owns(it, YommiTree.GERMINATED) &&
                        Quest.give(it, YommiTree.SEEDS, 3)) {
                        it.newDialogue().npc(UNGADULU, "Germinate these seeds in a bowl of sacred water.").open()
                    }
                }, "Goodbye.", {}).open()
            else -> player.newDialogue().npc(UNGADULU, "My people will remember your bravery.").open()
        }
    }

    fun bind(player: Player) {
        if (!inFlames(player) || Quest.stage(player) !in Quest.FILLED_BOWL..Quest.SUMMONED_FIRST_DEMON ||
            !Quest.has(player, LegendsWater.BOOK) || pendingFight(player)) return
        player.sendMessage("The Book of Binding shines as a demon tears free of Ungadulu.")
        Quest.advance(player, Quest.FILLED_BOWL, Quest.SUMMONED_FIRST_DEMON)
        summon(player, DEMON, Quest.SUMMONED_FIRST_DEMON)
    }

    fun boulder(player: Player, npc: Npc) {
        if (npc.position !in ViyeldiCaves.lowerCave || !ViyeldiCaves.crystalPlaced(player)) return
        when (Quest.stage(player)) {
            in Quest.PLACED_CRYSTAL..Quest.RECEIVED_DAGGER -> {
                if (pendingFight(player)) return
                Quest.advance(player, Quest.PLACED_CRYSTAL, Quest.PUSHED_BOULDER)
                if (Quest.stage(player) == Quest.RECEIVED_DAGGER && Quest.flags(player) and GAVE_DAGGER != 0) {
                    summon(player, DEMON, Quest.RECEIVED_DAGGER)
                    return
                }
                val spirit = guest(player, ECHNED) ?: callGuest(player, ECHNED, nearby(player) ?: return)
                if (spirit != null) echned(player, spirit)
            }
            else -> ViyeldiCaves.revealSpring(player, npc)
        }
    }

    fun echned(player: Player, npc: Npc) {
        if (guest(player, ECHNED) !== npc || Quest.stage(player) !in Quest.PUSHED_BOULDER..Quest.RECEIVED_DAGGER) return
        player.newDialogue().npc(ECHNED, "The sound of the spring torments me. Viyeldi is the cause of it.",
            "Take this dagger and bring it back after you have dealt with him.")
            .options(TAKE_DAGGER, {
                if (!Quest.owns(it, DARK_DAGGER) && !Quest.owns(it, GLOWING_DAGGER) && !Quest.owns(it, HOLY_FORCE) &&
                    Quest.flags(it) and GAVE_DAGGER == 0 && Quest.give(it, DARK_DAGGER)) {
                    Quest.advance(it, Quest.PUSHED_BOULDER, Quest.RECEIVED_DAGGER)
                }
            }, "I'll think about it.", {}).open()
    }

    fun touchHat(player: Player, hat: GroundItem): Boolean {
        if (hat.id != ViyeldiCaves.BLUE_HAT || hat.position != hatTile || !hat.isGlobal) return false
        if (Quest.stage(player) in Quest.ENTERED_LOWER_CAVE..Quest.RECEIVED_DAGGER &&
            Quest.flags(player) and KILLED_VIYELDI == 0) {
            val npc = guest(player, VIYELDI) ?: callGuest(player, VIYELDI, nearby(player) ?: hatTile)
            if (npc != null) {
                player.sendMessage("Your hand passes through the hat. An ancient spirit takes shape.")
                viyeldi(player, npc)
            }
        } else player.sendMessage("Your hand passes through the hat.")
        return true
    }

    fun viyeldi(player: Player, npc: Npc) {
        if (guest(player, VIYELDI) !== npc) return
        player.newDialogue().npc(VIYELDI, "Tojalon, Senay and Devere will test your strength.",
            "Find their crystals and bring the heart to the dragon's eye.").open()
    }

    fun stabViyeldi(player: Player, npc: Npc) {
        if (guest(player, VIYELDI) !== npc || Quest.stage(player) != Quest.RECEIVED_DAGGER ||
            Quest.flags(player) and KILLED_VIYELDI != 0) return
        if (LegendsWater.replace(player, DARK_DAGGER, GLOWING_DAGGER)) {
            Quest.flags(player, Quest.flags(player) or KILLED_VIYELDI)
            player.sendMessage("Viyeldi's spirit passes into the dagger, and it glows brightly.")
            unbind(player)
        }
    }

    fun giveDagger(player: Player, id: Int) {
        if (Quest.stage(player) != Quest.RECEIVED_DAGGER || Quest.owns(player, HOLY_FORCE)) return
        if (LegendsWater.replace(player, id, HOLY_FORCE)) {
            player.newDialogue().npc(UNGADULU, "This spell will force the spirit to show its true form.").open()
        }
    }

    fun revealDemon(player: Player, npc: Npc, dagger: Boolean) {
        if (guest(player, ECHNED) !== npc || Quest.stage(player) != Quest.RECEIVED_DAGGER || pendingFight(player)) return
        if (dagger) {
            if (!player.inventory.remove(Item(GLOWING_DAGGER))) return
            Quest.flags(player, Quest.flags(player) or GAVE_DAGGER)
        } else if (!Quest.has(player, HOLY_FORCE)) return
        unbind(player)
        player.sendMessage("The spirit reveals itself as Nezikchened!")
        summon(player, DEMON, Quest.RECEIVED_DAGGER)
    }

    fun replaceTotem(player: Player) {
        val stage = Quest.stage(player)
        if (stage == Quest.DEFEATED_FINAL_DEMON && player.inventory.remove(Item(YommiTree.TOTEM))) {
            Quest.advance(player, Quest.DEFEATED_FINAL_DEMON, Quest.REPLACED_TOTEM)
            player.sendMessage("You replace the corrupted totem with the sacred Yommi totem.")
        } else if (stage in Quest.COLLECTED_TOTEM..Quest.SUMMONED_FINAL_DEMON && Quest.has(player, YommiTree.TOTEM)) {
            Quest.advance(player, Quest.COLLECTED_TOTEM, Quest.SUMMONED_FINAL_DEMON)
            summonFinal(player)
        }
    }

    private fun summonFinal(player: Player) {
        if (Quest.stage(player) != Quest.SUMMONED_FINAL_DEMON || pendingFight(player)) return
        val nextHero = if (Quest.flags(player) and KILLED_VIYELDI != 0) {
            ViyeldiCaves.pieces.keys.firstOrNull { Quest.flags(player) and (1 shl (it - 932)) == 0 }
        } else null
        summon(player, nextHero ?: DEMON, Quest.SUMMONED_FINAL_DEMON)
    }

    private fun summon(player: Player, id: Int, stage: Int) {
        if (!player.isAlive || pendingFight(player) || Quest.stage(player) != stage) return
        val target = nearby(player) ?: return
        val npc = Foe(player, target, id, stage)
        if (!player.world.npcs.add(npc)) return
        player.questFight = npc
        if (id == DEMON) {
            val prayer = player.prayer.level
            val drain = when (stage) {
                Quest.SUMMONED_FIRST_DEMON -> prayer * 9 / 10
                Quest.RECEIVED_DAGGER -> 18
                else -> prayer * 3 / 4
            }
            player.prayer.level = (prayer - drain).coerceAtLeast(0)
            npc.speak("Now I am revealed to you, Vacu. Prepare yourself!")
        } else npc.speak("We are bound to the demon's will.")
        npc.combat.attack(player)
    }

    fun defeated(victim: Npc, source: Mob?) {
        if (victim !is Foe) {
            (source as? Player)?.let { ViyeldiCaves.takePiece(it, victim) }
            return
        }
        val player = victim.owner
        if (source !== player || player.questFight !== victim || !player.isAlive ||
            !player.position.isWithinDistance(victim.basePosition, 14)) return
        player.questFight = null
        if (victim.id != DEMON) {
            Quest.flags(player, Quest.flags(player) or (1 shl (victim.id - 932)))
            player.sendMessage("The ancient warrior falls.")
            player.world.scheduleOnce(3) { summonFinal(player) }
            return
        }
        when (victim.stage) {
            Quest.SUMMONED_FIRST_DEMON -> {
                if (Quest.advance(player, victim.stage, Quest.DEFEATED_FIRST_DEMON)) {
                    player.sendMessage("The demon launches a final bolt before vanishing. Ungadulu is free.")
                    player.damage(rand(0, 16))
                }
            }
            Quest.RECEIVED_DAGGER -> Quest.advance(player, victim.stage, Quest.DEFEATED_SECOND_DEMON)
            Quest.SUMMONED_FINAL_DEMON -> Quest.advance(player, victim.stage, Quest.DEFEATED_FINAL_DEMON)
        }
    }

    private fun nearby(player: Player): Position? {
        val origin = player.position
        val collision = player.world.collisionManager
        return Direction.values().filter { it != Direction.NONE }.map { origin.translate(1, it) }.firstOrNull {
            !collision.isBlocked(it, false) && LineOfSight.hasLineOfWalk(
                collision.view(false), origin.z, origin.x, origin.y, it.x, it.y, 1, 1, 1, 1, 0)
        }
    }

    private fun callGuest(player: Player, id: Int, at: Position): Guest? {
        unbind(player)
        val npc = Guest(player, at, id)
        if (!player.world.npcs.add(npc)) return null
        player.questNpc = npc
        return npc
    }

    /**
     * A temporary conversational NPC with an owning player.
     *
     * @author lare96
     */
    private class Guest(val owner: Player, spawn: Position, id: Int) :
        Npc(owner.context, id, spawn), CombatRestriction {
        init {
            respawnTicks = -1
        }

        override fun canFight(opponent: Mob): Boolean = false

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE) task.cancel()
                else if (++age >= 500 || owner.state != EntityState.ACTIVE || !owner.isAlive ||
                    !owner.position.isWithinDistance(basePosition, 14)) {
                    if (owner.questNpc === this) owner.questNpc = null
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }
    }

    /**
     * An encounter NPC who can engage only the player who summoned it.
     *
     * @author lare96
     */
    private class Foe(val owner: Player, spawn: Position, id: Int, val stage: Int) :
        Npc(owner.context, id, spawn), CombatRestriction {
        init {
            respawnTicks = -1
            combat.retreatPolicy = RetreatPolicy.NONE
        }

        override fun getAggressionProfile(): NpcAggressionProfile? = null

        override fun canFight(opponent: Mob): Boolean =
            opponent === owner && owner.state == EntityState.ACTIVE && owner.isAlive &&
                Quest.stage(owner) == stage && owner.position.isWithinDistance(basePosition, 14)

        override fun onSpawn() {
            var age = 0
            world.schedule(1) { task ->
                if (state != EntityState.ACTIVE || !isAlive) task.cancel()
                else if (++age >= 500 || !canFight(owner)) {
                    if (owner.questFight === this) owner.questFight = null
                    world.npcs.remove(this)
                    task.cancel()
                }
            }
        }
    }
}
