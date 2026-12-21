package game.content.treeGnomeVillage

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import game.content.treeGnomeVillage.TreeGnomeVillage as Quest
import game.obj.entrances.Entrances
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.LocalGraphic
import io.luna.game.model.LocalProjectile
import io.luna.game.model.Position
import io.luna.game.model.chunk.ChunkUpdatableView
import kotlin.random.Random
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.interact.InteractionType
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL) { Quest.journal(plr) }
npc1(Quest.MONTAI) { TreeGnomeDialogue.montai(plr) }
npc1(481) { TreeGnomeDialogue.tracker(plr, 481) }
npc1(482, { _, _ -> InteractionPolicy(InteractionType.DISTANCE, 2) }) { TreeGnomeDialogue.tracker(plr, 482) }
npc1(483) { TreeGnomeDialogue.tracker(plr, 483) }
npc1(Quest.WARLORD) {
    plr.newDialogue().npc(Quest.WARLORD, if (Quest.stage(plr) == Quest.RETURNED)
        "You are out of your depth, traveller. I'll crush you!" else "Die in the name of Khazard!")
        .then { if (targetNpc.isAlive && targetNpc.position.isWithinDistance(it.position, 4)) targetNpc.combat.attack(it) }.open()
}
object2(Quest.BALLISTA) { TreeGnomeDialogue.fire(plr, gameObject) }
object1(Quest.WALL) {
    val fromSouth = plr.y <= gameObject.position.y
    val destination = gameObject.position.translate(0, if (fromSouth) 1 else -1)
    Entrances.travel(plr, destination, delay = 2, animation = 840) { player ->
        if (fromSouth && Quest.stage(player) == Quest.FIRED) {
            player.sendMessage("The ballista has reduced the wall to rubble.")
            challengeCommander(player, "What? How did you manage to get in here?")
        }
    }
}
object1(Quest.CLOSED_CHEST) {
    if (Entrances.replace(gameObject, Quest.OPEN_CHEST, 30)) {
        challengeCommander(plr, "Oi! You! Get out of there.")
    }
}
object1(Quest.OPEN_CHEST) {
    Quest.recoverOrb(plr)
    if (Quest.stage(plr) == Quest.RECOVERED) challengeCommander(plr, "Hands off the property of General Khazard!")
}

fun challengeCommander(player: Player, speech: String) {
    val commander = player.world.locator.findNpcs(player.position, 5) {
        it.id == Quest.COMMANDER && it.z == player.z && it.isAlive
    }.firstOrNull() ?: return
    commander.speak(speech)
    commander.combat.attack(player)
}
object2(Quest.OPEN_CHEST) { Entrances.replace(gameObject, Quest.CLOSED_CHEST) }

DeathHookHandler.addNpcHook(Quest.WARLORD) {
    DeathHookHandler.defaultNpcHook?.invoke(this)
    val player = source as? Player
    death { if (player != null) Quest.defeatedWarlord(player) }
}

// Montai's crew fires over the battlefield independently of individual quest progress.
on(ServerLaunchEvent::class) {
    val catapult = Position(2526, 3204)
    val source = Position(2527, 3205)
    val target = Position(2524, 3238)
    world.schedule(20) {
        if (world.locator.findPlayers(target, 40) { it.z == 0 && it.isAlive }.isEmpty()) return@schedule
        val launcher = world.locator.findObjectsOnTile(catapult) { it.id == 2180 }.firstOrNull() ?: return@schedule
        val impact = (0 until 25).map { target.translate(Random.nextInt(-5, 6), Random.nextInt(-5, 6)) }
            .firstOrNull { !world.collisionManager.isBlocked(it, false) } ?: return@schedule
        launcher.animate(443)
        LocalProjectile.followPath(world.context).setSourcePosition(source).setTargetPosition(impact)
            .setId(70).setStartHeight(50).setEndHeight(2).setTiming(0, 110).setInitialSlope(25).build().display()
        world.scheduleOnce((source.computeLongestDistance(impact) / 2).toInt().coerceAtLeast(1)) {
            LocalGraphic(world.context, 71, 0, 0, impact, ChunkUpdatableView.globalView()).display()
            world.locator.findPlayers(impact, 1) { it.z == 0 && it.isAlive }.firstOrNull()?.damage(Random.nextInt(4))
            world.locator.findNpcs(impact, 1) { it.z == 0 && it.isAlive }.forEach { it.damage(Random.nextInt(4)) }
        }
    }
}