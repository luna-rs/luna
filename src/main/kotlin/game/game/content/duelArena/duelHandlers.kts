package game.content.duelArena

import api.predef.*
import api.predef.ext.*
import api.combat.player.PlayerCombatHandler.playerStopAttack
import api.combat.player.PlayerCombatHandler.playerDefence
import game.player.Sound
import io.luna.game.event.impl.*
import io.luna.game.event.impl.PlayerClickEvent.PlayerFirstClickEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.mob.overlay.NumberInput
import io.luna.game.model.`object`.GameObject

/**
 * The bank chests by the arena entrance. Opening one shows its open form, with Bank and Shut, for 300 ticks.
 */
val CLOSED_CHEST = 3193
val OPEN_CHEST = 3194

on(ServerLaunchEvent::class) { DuelArena.launch() }
on(LoginEvent::class) { DuelArena.login(plr) }
on(LogoutEvent::class) { DuelArena.leave(plr) }
on(PlayerFirstClickEvent::class, interaction = { _, _ -> InteractionPolicy.STANDARD_SIZE })
    .filter { DuelArena.inside(plr.position) && !DuelArena.arena(plr.position) }
    .then { DuelArena.challenge(plr, targetPlr) }

for (rule in DuelRules.entries) button(rule.button) { DuelArena.session(plr)?.toggle(plr, rule) }
for (id in listOf(6674, 6520)) button(id) {
    val duel = DuelArena.session(plr)
    if (duel != null && duel.confirmation == (id == 6520)) duel.accept(plr)
}
for (id in listOf(6676, 6558)) button(id) {
    DuelArena.session(plr)?.takeIf { !it.started }?.finish(null)
}
for (id in listOf(3111, 3112, 3113, 3114, 3203)) object1(id) { DuelArena.session(plr)?.forfeit(plr) }
npc1(957) {
    DuelArena.claim(plr)
    plr.sendMessage("Challenge another player in the grounds to arrange a duel. Here are your recent results.")
    DuelArena.scoreboard(plr)
}
object1(3192) { DuelArena.scoreboard(plr) }
object1(CLOSED_CHEST) { openChest(plr, gameObject) }
object2(OPEN_CHEST) { plr.bank.open() }
object3(OPEN_CHEST) { shutChest(plr, gameObject) }
for (id in 959..962) npc2(id) {
    if (DuelArena.session(plr) == null && DuelArena.inside(plr.position) && plr.isAlive && !plr.combat.inCombat()) {
        plr.hitpoints.adjustLevel(12)
        plr.sendMessage("You feel a little better.")
    }
}

for (type in listOf(WidgetItemClickEvent.WidgetItemFirstClickEvent::class,
    WidgetItemClickEvent.WidgetItemSecondClickEvent::class, WidgetItemClickEvent.WidgetItemThirdClickEvent::class,
    WidgetItemClickEvent.WidgetItemFourthClickEvent::class, WidgetItemClickEvent.WidgetItemFifthClickEvent::class))
on(type).filter { widgetId == 6574 || widgetId == 6669 }.then {
    val duel = DuelArena.session(plr) ?: return@then
    val event = this
    val revision = duel.revision
    val amount = when (event) {
        is WidgetItemClickEvent.WidgetItemFirstClickEvent -> 1
        is WidgetItemClickEvent.WidgetItemSecondClickEvent -> 5
        is WidgetItemClickEvent.WidgetItemThirdClickEvent -> 10
        is WidgetItemClickEvent.WidgetItemFourthClickEvent -> -1
        else -> 0
    }
    if (amount != 0) duel.stake(plr, index, itemId, amount, widgetId == 6669)
    else plr.overlays.open(object : NumberInput() {
        override fun input(player: Player, value: Int) {
            if (DuelArena.session(player) === duel && duel.revision == revision && value > 0)
                duel.stake(player, event.index, event.itemId, value, event.widgetId == 6669)
        }
    })
}

playerStopAttack { attack -> DuelArena.stopAttack(this, attack) }
playerDefence { DuelArena.blockImpact(player, other, source) }.then { damage = null }

/**
 * Opens a closed bank chest for 300 ticks.
 */
fun openChest(plr: Player, closed: GameObject) {
    if (!world.removeObject(closed)) return
    plr.animation(Animation(536))
    plr.playSound(Sound.CHEST_OPEN, 1)
    val opened = world.addObject(OPEN_CHEST, closed.position, closed.objectType, closed.direction)
    world.scheduleOnce(300) {
        // A map object that was removed stays hidden if it is added back, so a new closed chest is placed.
        if (opened.state == EntityState.ACTIVE && world.removeObject(opened)) {
            world.addObject(CLOSED_CHEST, closed.position, closed.objectType, closed.direction)
        }
    }
}

/**
 * Shuts an open bank chest.
 */
fun shutChest(plr: Player, opened: GameObject) {
    if (!world.removeObject(opened)) return
    plr.animation(Animation(535))
    plr.playSound(Sound.CHEST_CLOSE, 1)
    world.addObject(CLOSED_CHEST, opened.position, opened.objectType, opened.direction)
}
