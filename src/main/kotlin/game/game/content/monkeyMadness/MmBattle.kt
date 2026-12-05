package game.content.monkeyMadness

import api.predef.*
import api.predef.ext.*
import engine.obj.LadderDestination
import game.content.monkeyMadness.MonkeyMadness as Mm
import game.player.Jingles
import game.player.Sound
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.CombatAttack
import io.luna.game.model.mob.combat.attack.MagicCombatAttack
import io.luna.game.model.mob.dialogue.Expression
import io.luna.net.msg.out.CameraShakeMessageWriter
import io.luna.net.msg.out.CameraTargetMessageWriter
import io.luna.net.msg.out.ClearHintMessageWriter
import io.luna.net.msg.out.MobHintMessageWriter
import io.luna.net.msg.out.ResetCameraMessageWriter
import kotlin.random.Random

/**
 * The final battle. The sigil drags its wearer into the trap with the rest of the 10th squad, who chip away at
 * Glough's Jungle Demon beside them but never land the killing blow.
 *
 * @author TheLining
 */
object MmBattle {
    private const val SHOWDOWN = 311
    private const val TELEPORT_CAST = 714
    private const val TELEPORT_FLASH = 111
    private const val BIG_SMOKE = 188
    private const val DEMON_APPEAR = 1418
    private const val DEMON_BLOCK = 65
    private const val SWORD = 192
    private const val ASSASSIN = 1413
    private const val CAST = 1415
    private const val VIAL_BURST = 176
    private const val ASHES = 592
    private val corners = listOf(Position(2702, 9173, 1), Position(2729, 9200, 1), Position(2700, 9202, 1),
        Position(2729, 9173, 1))
    private val escape = Position(2712, 2784)
    private val squad = listOf(Mm.GARKOR_BATTLE, Mm.LUMO_BATTLE, Mm.BUNKDO_BATTLE, Mm.CARADO_BATTLE, Mm.LUMDO,
        Mm.KARAM_BATTLE, Mm.BUNKWICKET, Mm.WAYMOTTIN, Mm.ZOOKNOCK_BATTLE)
    private val casters = setOf(Mm.BUNKWICKET, Mm.WAYMOTTIN, Mm.ZOOKNOCK_BATTLE)
    private val waves = listOf(CombatSpell.WIND_WAVE, CombatSpell.WATER_WAVE, CombatSpell.EARTH_WAVE,
        CombatSpell.FIRE_WAVE)

    /**
     * One player's fight: the gnomes summoned with them and their demon.
     *
     * @author TheLining
     */
    private class Battle(val owner: Player) {
        val gnomes = ArrayList<Npc>()
        var demon: Npc? = null
        var started = false
    }

    private val battles = HashMap<Player, Battle>()
    private val demons = HashMap<Npc, Player>()

    fun inArena(position: Position) = position.x in 2688..2751 && position.y in 9152..9215

    private fun inWilderness(position: Position) = position.x in 2944..3391 && position.y in 3520..3967

    /**
     * Whether [attacker] may fight [npc]. A Jungle Demon is only ever its own summoner's enemy.
     */
    fun mayAttack(attacker: Mob, npc: Npc): Boolean = demons[npc]?.let { it === attacker } ?: true

    internal fun demonFor(player: Player): Npc? =
        battles[player]?.demon?.takeIf { it.isAlive && it.state == EntityState.ACTIVE }

    /**
     * Recreates a disappeared encounter for a participant whose saved position is inside the arena.
     */
    internal fun resume(player: Player) {
        if (!inArena(player.position) || battles.containsKey(player)) return
        val stage = Mm.stage(player)
        if (stage !in Mm.CHAPTER_3_DONE..Mm.DEMON_DEFEATED) return
        val battle = Battle(player)
        battles[player] = battle
        if (stage == Mm.CHAPTER_3_DONE) {
            begin(player, battle)
        } else {
            battle.started = true
            point(player, battle, if (Mm.garkor[player] < Mm.GARKOR_FINISHED) Mm.GARKOR_BATTLE else Mm.ZOOKNOCK_BATTLE)
        }
    }

    private fun around(centre: Position, near: Int, far: Int): Position =
        (0 until 40).asSequence()
            .map { centre.translate(Random.nextInt(-far, far + 1), Random.nextInt(-far, far + 1)) }
            .firstOrNull { it.computeLongestDistance(centre) >= near && LadderDestination.canLand(it) } ?: centre

    /**
     * Ten ticks after the sigil is put on, its spell takes hold.
     */
    fun wearSigil(player: Player) {
        world.scheduleOnce(10) { stir(player) }
    }

    private fun stir(player: Player) {
        if (player.state != EntityState.ACTIVE || !player.isAlive || !Mm.wearsSigil(player)) return
        val stage = Mm.stage(player)
        when {
            stage >= Mm.DEMON_DEFEATED -> {
                player.sendMessage("The sigil doesn't activate as you have already helped the")
                player.sendMessage("10th squad defeat the demon.")
            }
            inArena(player.position) -> player.sendMessage("You are already helping the 10th squad defeat the demon!")
            stage != Mm.CHAPTER_3_DONE || battles.containsKey(player) -> return
            inWilderness(player.position) -> {
                player.sendMessage("You cannot teleport out of the wilderness using the sigil.")
                wearSigil(player)
            }
            player.isLocked || player.dynamicMap != null -> wearSigil(player)
            else -> summon(player)
        }
    }

    private fun summon(player: Player) {
        val corner = corners.minByOrNull { world.locator.findPlayers(it, 9) { true }.size } ?: corners.first()
        val battle = Battle(player)
        battles[player] = battle
        Mm.awaitingBattle.mark(player)
        player.sendMessage("The 10th squad sigil begins to shake violently!")
        player.playSound(Sound.RUMBLING)
        player.queue(CameraShakeMessageWriter(0, 10, 0, 0))
        MmScenes.timeline(player, null,
            0 to { it: Player -> it.overlays.closeWindows() },
            6 to { it: Player ->
                MmScenes.fade(it, MmScenes.FADE_OUT)
                it.music.unlock(SHOWDOWN)
                it.music.play(SHOWDOWN)
                it.queue(ResetCameraMessageWriter())
                it.playSound(Sound.TELEPORT_ALL)
                it.animation(Animation(TELEPORT_CAST))
                it.graphic(Graphic(TELEPORT_FLASH, 92))
            },
            9 to { it: Player ->
                it.move(corner)
                it.animation(Animation.CANCEL)
                MmScenes.fade(it, MmScenes.FADE_IN)
                it.playSound(Sound.RUMBLING_LOOP)
                it.queue(CameraShakeMessageWriter(0, 10, 0, 0))
                it.queue(CameraTargetMessageWriter(Position(2715, 9183, 1), 300, 232, 232, false))
                it.queue(CameraTargetMessageWriter(Position(2715, 9186, 1), 150, 10, 10, true))
                it.queue(CameraTargetMessageWriter(Position(2715, 9177, 1), 1000, 2, 0, false))
            },
            24 to { it: Player ->
                MmScenes.clearFade(it)
                it.queue(ResetCameraMessageWriter())
                begin(it, battle)
            })
    }

    private fun begin(player: Player, battle: Battle) {
        if (battles[player] !== battle || !inArena(player.position)) {
            end(battle)
            return
        }
        for (id in squad) {
            val gnome = Npc(player.context, id, around(player.position, 1, 5))
            gnome.respawnTicks = -1
            world.addNpc(gnome)
            gnome.graphic(Graphic(BIG_SMOKE, 50))
            battle.gnomes += gnome
        }
        val again = Mm.seenBattle.on(player)
        Mm.seenBattle.mark(player)
        Mm.awaitingBattle.clear(player)
        battle.started = true
        player.talk {
            npc(Mm.GARKOR_BATTLE, if (again) "Ready yourself, human: the final battle begins... again!"
            else "Ready yourself, human: the final battle begins!")
        }
        val demon = Npc(player.context, Mm.JUNGLE_DEMON, around(player.position, 5, 10))
        demon.respawnTicks = -1
        world.addNpc(demon)
        demon.animation(Animation(DEMON_APPEAR))
        battle.demon = demon
        demons[demon] = player
        player.queue(MobHintMessageWriter(demon))
        demon.combat.attack(player)
        world.scheduleOnce(2000 + Random.nextInt(200)) { if (battles[player] === battle) end(battle) }
    }

    private fun end(battle: Battle) {
        battles.remove(battle.owner, battle)
        battle.demon?.let {
            demons.remove(it)
            if (it.state == EntityState.ACTIVE) world.removeNpc(it)
        }
        battle.gnomes.filter { it.state == EntityState.ACTIVE }.forEach { world.removeNpc(it) }
        Mm.awaitingBattle.clear(battle.owner)
        if (battle.owner.state == EntityState.ACTIVE) battle.owner.queue(ClearHintMessageWriter())
    }

    /**
     * One tick of every fight under way.
     */
    fun tick(now: Long) {
        if (battles.isEmpty()) return
        for (battle in battles.values.toList()) {
            val owner = battle.owner
            if (!battle.started) {
                if (owner.state != EntityState.ACTIVE) end(battle)
                continue
            }
            if (owner.state != EntityState.ACTIVE || !owner.isAlive || !inArena(owner.position)) {
                end(battle)
                continue
            }
            val demon = battle.demon?.takeIf { it.state == EntityState.ACTIVE && it.isAlive } ?: continue
            battle.gnomes.forEachIndexed { index, gnome ->
                if (gnome.state == EntityState.ACTIVE) help(gnome, demon, (now + index) % 4 == 0L)
            }
        }
    }

    private fun reach(gnome: Npc, demon: Npc): Int {
        val size = demon.size()
        val dx = maxOf(demon.position.x - gnome.position.x, 0, gnome.position.x - (demon.position.x + size - 1))
        val dy = maxOf(demon.position.y - gnome.position.y, 0, gnome.position.y - (demon.position.y + size - 1))
        return maxOf(dx, dy)
    }

    private fun help(gnome: Npc, demon: Npc, swing: Boolean) {
        val caster = gnome.id in casters
        val distance = reach(gnome, demon)
        if (distance > (if (caster) 5 else 1)) {
            if (!gnome.navigator.isActive) gnome.navigator.navigate(demon, false)
            return
        }
        if (!swing) return
        gnome.face(demon.position.translate(1, 1))
        gnome.animation(Animation(when {
            caster -> CAST
            gnome.id == Mm.KARAM_BATTLE -> ASSASSIN
            else -> SWORD
        }))
        if (caster) demon.graphic(Graphic(VIAL_BURST, 200))
        // The squad wears the demon down but leaves the kill to the human.
        if (Random.nextBoolean() && demon.health > 1) demon.damage(1)
        if (!demon.combat.inCombat()) demon.animation(Animation(DEMON_BLOCK))
    }

    /**
     * The demon's attack: a wave spell from range, and either that or its claws up close.
     */
    fun demonAttack(demon: Npc, victim: Mob, claws: () -> CombatAttack<out Npc>): CombatAttack<out Npc> {
        val close = demon.position.isWithinDistance(victim.position, 3)
        return if (close && Random.nextBoolean()) claws()
        else MagicCombatAttack(demon, victim, waves.random(), demon.combatDef().attackSpeed)
    }

    fun demonDied(demon: Npc, killer: Mob?) {
        val owner = demons.remove(demon) ?: return
        val battle = battles[owner]
        world.addItem(ASHES, 1, demon.position, owner)
        if (owner.state != EntityState.ACTIVE) return
        owner.queue(ClearHintMessageWriter())
        if (killer !== owner || Mm.stage(owner) != Mm.CHAPTER_3_DONE) return
        owner.playJingle(Jingles.MISSION_OVER)
        Mm.advance(owner, Mm.DEMON_DEFEATED)
        point(owner, battle, Mm.GARKOR_BATTLE)
    }

    /**
     * Marks one of the squad for the player, bringing him back if he has gone.
     */
    private fun point(player: Player, battle: Battle?, id: Int) {
        val gnome = battle?.gnomes?.firstOrNull {
            it.id == id && it.state == EntityState.ACTIVE && it.position.isWithinDistance(player.position, 15)
        } ?: Npc(player.context, id, around(player.position, 1, 5)).also {
            it.respawnTicks = -1
            world.addNpc(it)
            battle?.gnomes?.add(it)
        }
        player.queue(MobHintMessageWriter(gnome))
    }

    fun garkor(player: Player) {
        val id = Mm.GARKOR_BATTLE
        if (Mm.stage(player) < Mm.DEMON_DEFEATED) {
            player.talk { npc(id, Expression.ANGRY, "Stop talking and start fighting!") }
            return
        }
        player.talk {
            if (Mm.garkor[player] < Mm.GARKOR_FINISHED) {
                npc(id, Expression.HAPPY, "Well done, human! That was a most impressive display of skill.")
                player("Thank you.")
            }
            npc(id, "Report to King Narnode at once. Tell him the 10th squad still lives and has lost no one.")
            player("Rest assured, I will.")
            player("How do I leave this place?")
            mark {
                Mm.garkor.raise(it, Mm.GARKOR_FINISHED)
                point(it, battles[it], Mm.ZOOKNOCK_BATTLE)
            }
            npc(id, "Speak to Zooknock. He will see to it.")
        }
    }

    fun zooknock(player: Player) {
        val id = Mm.ZOOKNOCK_BATTLE
        when {
            Mm.stage(player) < Mm.DEMON_DEFEATED -> player.talk {
                npc(id, Expression.ANGRY, "Stop talking and start fighting!")
            }
            Mm.garkor[player] < Mm.GARKOR_FINISHED -> player.talk { npc(id, "You should speak to the Sergeant.") }
            else -> player.talk {
                npc(id, "Well done, human. Bear with me now.")
                then(::leave)
            }
        }
    }

    private fun leave(player: Player) {
        player.queue(ClearHintMessageWriter())
        val landing = around(escape, 0, 7)
        MmScenes.fadeTravel(player, landing, out = 3, back = 2,
            start = {
                it.playSound(Sound.TELEPORT_ALL)
                it.animation(Animation(TELEPORT_CAST))
                it.graphic(Graphic(TELEPORT_FLASH, 92))
            },
            arrive = { it.animation(Animation.CANCEL) })
    }

    fun bonzara(player: Player) {
        val id = Mm.BONZARA
        player.talk {
            npc(id, "It looks like you're trying to escape. Would you like some help?")
            choose(option("Yes") {
                it.talk {
                    player("I... uh... yes.")
                    npc(id, "Right you are.")
                    then(::leave)
                }
            }, option("No") {
                it.talk {
                    player("No thank you. Who are you, by the way?")
                    npc(id, "Never mind that, child. Worry more about who you are, and what forces have driven you " +
                        "here.")
                    player("I'll... keep that in mind, thanks.")
                    npc(id, "We WILL meet again, ${it.username}.")
                    player("Ok...")
                }
            })
        }
    }
}
