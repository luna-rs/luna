package game.content.templeOfIkov

import api.combat.death.DeathHookHandler
import api.combat.npc.NpcCombatHandler.combat
import api.predef.*
import api.predef.ext.*
import game.obj.doors.QuestDoors
import game.obj.entrances.Entrances
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.combat.AmmoType
import io.luna.game.model.mob.combat.CombatSpell
import io.luna.game.model.mob.combat.attack.MagicCombatAttack
import io.luna.game.model.mob.combat.attack.PlayerRangedCombatAttack
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { TempleOfIkov.refresh(plr) }
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { TempleOfIkov.refresh(plr) }
button(TempleOfIkov.JOURNAL) { TempleOfIkov.journal(plr) }
npc1(TempleOfIkov.LUCIEN_INN) { IkovDialogue.inn(plr, targetNpc) }
npc1(TempleOfIkov.LUCIEN_HOUSE) { IkovDialogue.house(plr, targetNpc) }
npc1(TempleOfIkov.WINELDA) { IkovDialogue.winelda(plr, targetNpc) }
for (id in listOf(TempleOfIkov.GUARDIAN_MALE, TempleOfIkov.GUARDIAN_FEMALE)) {
    npc1(id) { IkovDialogue.guardian(plr, targetNpc) }
}

object1(IkovDungeon.CLOSED_CHEST) {
    if (gameObject.position in IkovDungeon.arrowChests) Entrances.replace(gameObject, IkovDungeon.OPEN_CHEST)
}
object1(IkovDungeon.OPEN_CHEST) { IkovDungeon.searchChest(plr, gameObject) }
object2(IkovDungeon.OPEN_CHEST) {
    if (gameObject.position in IkovDungeon.arrowChests) Entrances.replace(gameObject, IkovDungeon.CLOSED_CHEST)
}

useItem(IkovDungeon.LEVER).onObject(IkovDungeon.BRACKET) {
    IkovDungeon.fitLever(plr, gameObject, usedItemIndex)
}
object1(IkovDungeon.REPAIRED_LEVER) {
    if (gameObject.position == IkovDungeon.bracket) IkovDungeon.pullRepairedLever(plr)
}
object2(IkovDungeon.TRAP_LEVER) {
    if (gameObject.position == IkovDungeon.trapLever) IkovDungeon.searchTrap(plr)
}
object1(IkovDungeon.TRAP_LEVER) {
    if (gameObject.position == IkovDungeon.trapLever) IkovDungeon.pullTrapLever(plr, gameObject)
}
useItem(IkovDungeon.SHINY_KEY).onObject(IkovDungeon.SHINY_KEY_DOOR) {
    if (gameObject.position == IkovDungeon.shinyKeyDoor && plr.inventory.contains(usedItemIndex, IkovDungeon.SHINY_KEY)) {
        QuestDoors.cross(plr, gameObject)
    }
}
object1(IkovDungeon.SECRET_WALL) {
    if (gameObject.position == IkovDungeon.secretWall) QuestDoors.cross(plr, gameObject)
}

npc1(TempleOfIkov.FIRE_WARRIOR) {
    val warrior = targetNpc
    plr.newDialogue().npc(warrior.id, "Who dares to enter the Temple of Ikov?")
        .options("A mighty hero!", { warrior.combat.attack(it) }, "A humble pilgrim.", {
            it.newDialogue().npc(warrior.id, "I haven't seen a pilgrim for thousands of years!")
                .npc(warrior.id, "Temple is closed!").open()
        }).open()
}

combat(TempleOfIkov.FIRE_WARRIOR) {
    attack {
        val caster = npc
        val target = other
        object : MagicCombatAttack<Npc>(caster, target, CombatSpell.FIRE_BLAST, 4) {
            override fun spellMaxHit() = 8
        }
    }
    defend {
        val arrow = (source as? PlayerRangedCombatAttack)?.launchedAmmo
        if (arrow?.type != AmmoType.ICE_ARROW) {
            damage = null
            (other as? Player)?.sendMessage("Your attack seems to have no effect.")
        }
    }
}

DeathHookHandler.addNpcHook(TempleOfIkov.FIRE_WARRIOR) {
    death {
        (source as? Player)?.let { TempleOfIkov.advance(it, TempleOfIkov.LEVER_PULLED, TempleOfIkov.WARRIOR_DEFEATED) }
    }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}

combat(TempleOfIkov.LUCIEN_HOUSE) {
    defend {
        val player = other as? Player
        if (player != null && TempleOfIkov.stage(player) == TempleOfIkov.HELPING_ARMADYL &&
            !player.equipment.contains(TempleOfIkov.ARMADYL_PENDANT)) {
            damage = null
            player.sendMessage("You need to wear the Armadyl pendant to defeat Lucien.")
        }
    }
}

DeathHookHandler.addNpcHook(TempleOfIkov.LUCIEN_HOUSE) {
    death {
        val player = source as? Player
        if (player != null && TempleOfIkov.stage(player) == TempleOfIkov.HELPING_ARMADYL &&
            player.equipment.contains(TempleOfIkov.ARMADYL_PENDANT)) {
            victim.speak("You have defeated me for now! I shall reappear in the North!")
            TempleOfIkov.completeForArmadyl(player)
        }
    }
    DeathHookHandler.defaultNpcHook?.invoke(this)
}
