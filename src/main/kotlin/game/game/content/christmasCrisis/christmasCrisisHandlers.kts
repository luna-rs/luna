package game.content.christmasCrisis

import api.combat.death.DeathHookHandler
import api.combat.npc.NpcCombatHandler.combat
import api.predef.*
import api.predef.ext.animation
import api.predef.ext.schedule
import game.player.Animations
import io.luna.game.model.mob.movement.wandering.WanderingFrequency
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.NpcClickEvent.NpcFirstClickEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerReadyEvent
import io.luna.game.model.Position
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.NpcAggressionProfile
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Animation.AnimationPriority
import io.luna.game.model.mob.varp.Varp
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

pipelines.get(NpcFirstClickEvent::class.java).wrapInteractions(ChristmasCrisisLocals::wrapTalkTo)

val QUEST_MARKER_VARP = 726

fun sendQuestMarker(player: Player, available: Boolean) {
    player.sendVarp(Varp(QUEST_MARKER_VARP, if (available) 1 else 0))
}

on(LoginEvent::class) {
    if (!ChristmasCrisis.isAvailable()) return@on
    if (!plr.isBot) {
        sendQuestMarker(plr, ChristmasCrisis.isChristmasSeason())
    }
    ChristmasFactory.resume(plr)
}

on(ServerReadyEvent::class) {
    if (!ChristmasCrisis.isAvailable()) return@on
    val helpers = listOf(
        3857 to Position(3722, 4446),
        3858 to Position(3725, 4449),
        3857 to Position(3727, 4446),
        3858 to Position(3729, 4449),
        3857 to Position(3731, 4444),
        3858 to Position(3725, 4441)
    )
    for ((id, tile) in helpers) {
        world.npcs.add(object : Npc(ctx, id, tile) {
            override fun getAggressionProfile(): NpcAggressionProfile? = null

            override fun onSpawn() = startWandering(2, WanderingFrequency.NORMAL)
        })
    }
    world.npcs.add(PublicAntiSanta(ctx))

    var markerVisible = ChristmasCrisis.isChristmasSeason()
    var santa: ChristmasSanta? = null
    world.schedule(1.seconds, instant = true) {
        val available = ChristmasCrisis.isChristmasSeason()
        if (available != markerVisible) {
            markerVisible = available
            for (player in world.players) {
                if (!player.isBot) sendQuestMarker(player, available)
            }
        }

        val current = santa?.takeIf { world.npcs.contains(it) }
        santa = if (available) {
            current ?: ChristmasSanta(ctx).takeIf { world.npcs.add(it) }?.also { it.startRoaming() }
        } else {
            current?.let { world.npcs.remove(it) }
            null
        }
    }

    world.schedule(5.seconds) {
        if (Random.nextInt(6) == 0) santa?.playIdleEmote()
    }
}

npc1(ChristmasSanta.ID) {
    if (targetNpc is ChristmasSanta) ChristmasCrisis.talk(plr)
}

button(ChristmasCrisis.JOURNAL_BUTTON) { ChristmasCrisis.openJournal(plr) }

item1(BatteredJournal.ITEM) { BatteredJournal.read(plr) }

npc1(ChristmasConfrontation.SPEAKER) { ChristmasConfrontation.talk(plr, targetNpc) }

combat(PublicAntiSanta.ID) {
    attack { (npc as? PublicAntiSanta)?.attackFor(other) ?: default() }
}

DeathHookHandler.addNpcHook(PublicAntiSanta.ID) {
    death { (victim as? PublicAntiSanta)?.clearSummons() }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}

for (id in listOf(3857, 3858)) {
    DeathHookHandler.addNpcHook(id) {
        if (victim is PublicAntiSanta.SummonedHelper) {
            preDeath { victim.animation(Animation(victim.combatDef().deathAnimation, AnimationPriority.IMMUTABLE)) }
            postDeath {}
        } else {
            DeathHookHandler.defaultNpcHook?.invoke(this)
        }
    }
}

DeathHookHandler.addNpcHook(ChristmasConfrontation.FIGHTER) {
    preDeath { victim.animation(Animations.DEATH, AnimationPriority.IMMUTABLE) }
    death { ChristmasConfrontation.defeated(victim, source) }
    postDeath {}
}

DeathHookHandler.addPlayerHook(ChristmasFactory.FactoryController::class.java) {
    val controller = victim.controllers.primary as ChristmasFactory.FactoryController
    if (controller.isSafeFightDeath(source)) {
        preDeath { controller.beginSafeFightDeath() }
        postDeath { ChristmasFactory.respawnAfterFight(victim) }
    } else {
        DeathHookHandler.defaultPlayerHook?.invoke(this)
    }
}

item1(ChristmasEnding.SECRET) { ChristmasEnding.read(plr) }
item1(ChristmasEnding.FORGERY) { ChristmasEnding.read(plr) }
