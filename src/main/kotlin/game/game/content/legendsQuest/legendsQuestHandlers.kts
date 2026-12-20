package game.content.legendsQuest

import api.combat.death.DeathHookHandler
import api.predef.*
import api.predef.ext.*
import game.content.legendsQuest.LegendsQuest as Quest
import game.obj.entrances.Entrances
import game.skill.magic.chargeOrb.ChargeOrbType
import game.skill.woodcutting.cutTree.Axe
import game.skill.woodcutting.jungle.KharaziJungle
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.LogoutEvent
import io.luna.game.event.impl.UseSpellEvent.MagicOnObjectEvent
import io.luna.game.model.mob.interact.InteractionPolicy
import io.luna.game.model.Position
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(LoginEvent::class) { LegendsGuild.restore(plr) }
on(LogoutEvent::class) {
    Gujuo.dismiss(plr)
    YommiTree.logout(plr)
    LegendsEncounters.logout(plr)
}
on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }

for (guard in 398..399) npc1(guard) { LegendsGuild.guard(plr, guard) }
npc1(Quest.RADIMUS) { LegendsGuild.talk(plr, targetNpc) }
for (id in listOf(Quest.COMPLETED_MAP, Quest.GILDED_TOTEM)) {
    useItem(id).onNpc(Quest.RADIMUS) { if (!LegendsGuild.isHall(targetNpc)) LegendsGuild.handIn(plr) }
}
object1(2885) { Entrances.replace(gameObject, 2886) }
object2(2886) {
    if (!KharaziJungle.MACHETES.any { Quest.owns(plr, it) } && Quest.give(plr, 975)) {
        plr.sendMessage("You find a machete in the cupboard.")
    } else plr.sendMessage("You already have a machete, or have no room for one.")
}
object3(2886) { Entrances.replace(gameObject, 2885) }

item1(Quest.NOTES) { KharaziSurvey.read(plr, finished = false) }
item2(Quest.NOTES) { KharaziSurvey.map(plr) }
item1(Quest.COMPLETED_MAP) { KharaziSurvey.read(plr, finished = true) }
for (id in KharaziSurvey.foresters) {
    npc1(id) { KharaziSurvey.forester(plr, id) }
    useItem(Quest.COMPLETED_MAP).onNpc(id) { KharaziSurvey.showMap(plr, id) }
}
item1(Quest.BULLROARER) { Gujuo.swing(plr) }
npc1(Gujuo.NPC) { Gujuo.talk(plr, targetNpc) }
for (id in LegendsWater.unblessed.keys) useItem(id).onNpc(Gujuo.NPC) { Gujuo.offerBlessing(plr, targetNpc, id) }
item1(LegendsWater.SKETCH) {
    plr.newDialogue().text("A round bowl made of two gold bars. It needs blessing before it can hold sacred water.").open()
}

for (id in listOf(LegendsCaves.FLAME_STRAIGHT, LegendsCaves.FLAME_DIAGONAL)) {
    object1(id) { LegendsEncounters.crossFire(plr, gameObject, withWater = false) }
    object2(id) { LegendsEncounters.investigate(plr) }
    useItem(LegendsWater.PURE).onObject(id) { LegendsEncounters.crossFire(plr, gameObject, withWater = true) }
}
npc1(LegendsEncounters.UNGADULU) { LegendsEncounters.ungadulu(plr) }
useItem(LegendsWater.BOOK).onNpc(LegendsEncounters.UNGADULU) { LegendsEncounters.bind(plr) }
for (id in listOf(LegendsEncounters.DARK_DAGGER, LegendsEncounters.GLOWING_DAGGER)) {
    useItem(id).onNpc(LegendsEncounters.UNGADULU) { LegendsEncounters.giveDagger(plr, id) }
}

for ((obj, id) in mapOf(2905 to 717, 2906 to 718, 2907 to 719, 2910 to 729)) {
    object2(obj) {
        if (!Quest.owns(plr, id) && Quest.give(plr, id)) plr.sendMessage("You find a clue about the shaman and the caves.")
    }
}
item1(717) { plr.newDialogue().text("The sacred water douses the flames without losing its power.").open() }
item1(718) { plr.newDialogue().text("Ungadulu's notes warn of a demon trapped in a ring of fire.").open() }
item1(719) { plr.newDialogue().text("A hurried note describes the Book of Binding.").open() }
item1(729) { plr.newDialogue().text("The tome describes binding a demon with an octagram of fire.").open() }
object2(2911) {
    plr.newDialogue().text("There is a secret passage behind the books.")
        .options("Yes please!", {
            Entrances.travel(it, Position(2799, 9340), "You squeeze through the gap behind the bookcase.", delay = 1)
        }, "No thanks.", {}).open()
}
object2(2918) {
    plr.newDialogue().text("The crevice looks just wide enough to squeeze through.")
        .options("Yes please!", {
            Entrances.travel(it, Position(2795, 9338), "You squeeze back through to the shaman's cave.", delay = 1)
        }, "No thanks.", {}).open()
}
for (id in 2912..2913) {
    object2(id) { plr.sendMessage("An ancient lock is set into the gate.") }
    useItem(LegendsCaves.LOCKPICK).onObject(id) { LegendsCaves.pickGate(plr, gameObject) }
}
for (id in 2919..2921) object1(id) { LegendsCaves.mineBoulder(plr, gameObject) }
object2(LegendsCaves.WALL) { LegendsCaves.jumpWall(plr) }
object1(LegendsCaves.MARKED_WALL) { LegendsCaves.useWall(plr, gameObject) }
object2(LegendsCaves.MARKED_WALL) {
    plr.newDialogue().text("Five magical stones spell SMELL. First the spirit, then the mind,",
        "then the earth. The last two are the laws all people should know.").open()
}
for (id in LegendsCaves.runes.distinct()) useItem(id).onObject(LegendsCaves.MARKED_WALL) {
    LegendsCaves.rune(plr, gameObject, id)
}
object2(LegendsCaves.GEM_ROCK) { LegendsCaves.searchGem(plr) }
for (id in LegendsCaves.gems.values) useItem(id).onObject(LegendsCaves.GEM_ROCK) { LegendsCaves.placeGem(plr, gameObject, id) }
object1(2929) {
    if (!Quest.owns(plr, 1265) && Quest.give(plr, 1265)) plr.sendMessage("You retrieve the dwarf's bronze pickaxe.")
}
object1(LegendsCaves.ORB_GATE) {
    if (plr.position.y >= 9318) Entrances.travel(plr, Position(2762, 9312), "The gate pulls you through.", delay = 2)
    else plr.sendMessage("The gate is fused with rock.")
}
object2(LegendsCaves.ORB_GATE) { plr.sendMessage("The markings show the four elements, each contained within an orb.") }
for (type in ChargeOrbType.VALUES) {
    on(MagicOnObjectEvent::class, InteractionPolicy.STANDARD_LINE_OF_SIGHT_BIF).filter { targetObject.id == LegendsCaves.ORB_GATE && spellId == type.spellId }
        .then { LegendsCaves.castOrb(plr, targetObject, type) }
}

item1(LegendsWater.BOOK) { LegendsCaves.readBook(plr) }
item2(LegendsWater.BOOK) { LegendsWater.enchantVials(plr) }
for (id in 723..726) item4(id) { LegendsWater.empty(plr, id) }
useItem(LegendsWater.ENCHANTED).onItem(LegendsWater.PURE) {
    if (LegendsWater.replace(plr, LegendsWater.ENCHANTED, LegendsWater.HOLY_WATER)) LegendsWater.useDose(plr)
}
useItem(LegendsWater.VIAL).onItem(LegendsWater.PURE) {
    if (LegendsWater.replace(plr, LegendsWater.VIAL, LegendsWater.WATER_VIAL)) LegendsWater.useDose(plr)
}
for (id in KharaziJungle.MACHETES + 946) useItem(id).onObject(LegendsWater.REEDS) { LegendsWater.cutReed(plr) }
object2(LegendsWater.REEDS) { plr.sendMessage("The hollow stems reach down into the pool.") }
object1(LegendsWater.POOL) { plr.sendMessage("The sacred pool bubbles with a strange effervescence.") }
object2(LegendsWater.POOL) { plr.sendMessage("The gap between the rocks is too narrow for a container.") }
useItem(LegendsWater.REED).onObject(LegendsWater.POOL) { LegendsWater.fillFromPool(plr) }
for (holder in listOf(LegendsWater.BLESSED, LegendsWater.BOWL, LegendsWater.ENCHANTED, LegendsWater.VIAL, 1925, 1935, 1923)) {
    useItem(holder).onObject(LegendsWater.SPRING) { LegendsWater.fill(plr, holder, withReed = false) }
}

useItem(ViyeldiCaves.SNAKE_WEED).onItem(LegendsWater.WATER_VIAL) {
    ViyeldiCaves.mix(plr, ViyeldiCaves.SNAKE_WEED, LegendsWater.WATER_VIAL, ViyeldiCaves.SNAKEWEED_MIXTURE)
}
useItem(ViyeldiCaves.ARDRIGAL).onItem(LegendsWater.WATER_VIAL) {
    ViyeldiCaves.mix(plr, ViyeldiCaves.ARDRIGAL, LegendsWater.WATER_VIAL, ViyeldiCaves.ARDRIGAL_MIXTURE)
}
useItem(ViyeldiCaves.SNAKE_WEED).onItem(ViyeldiCaves.ARDRIGAL_MIXTURE) {
    ViyeldiCaves.mix(plr, ViyeldiCaves.SNAKE_WEED, ViyeldiCaves.ARDRIGAL_MIXTURE, ViyeldiCaves.BRAVERY_POTION)
}
useItem(ViyeldiCaves.ARDRIGAL).onItem(ViyeldiCaves.SNAKEWEED_MIXTURE) {
    ViyeldiCaves.mix(plr, ViyeldiCaves.ARDRIGAL, ViyeldiCaves.SNAKEWEED_MIXTURE, ViyeldiCaves.BRAVERY_POTION)
}
item1(ViyeldiCaves.BRAVERY_POTION) { ViyeldiCaves.drink(plr) }
object1(ViyeldiCaves.WINCH) { ViyeldiCaves.searchWinch(plr, gameObject) }
object1(ViyeldiCaves.WINCH_ROPE) { ViyeldiCaves.descend(plr) }
for (id in listOf(ViyeldiCaves.WINCH, ViyeldiCaves.WINCH_ROPE)) {
    useItem(ViyeldiCaves.ROPE).onObject(id) { ViyeldiCaves.tieRope(plr, gameObject) }
}
for (id in 2959..2964) object1(id) { ViyeldiCaves.climb(plr, gameObject) }
for (id in ViyeldiCaves.pieces.values) useItem(id).onObject(ViyeldiCaves.FURNACE) { ViyeldiCaves.placePiece(plr, id) }
object2(ViyeldiCaves.FURNACE) { plr.sendMessage("The furnace has three compartments for pieces of a crystal.") }
useItem(ViyeldiCaves.HEART).onObject(ViyeldiCaves.MOSSY_ROCK) { ViyeldiCaves.glow(plr) }
item1(ViyeldiCaves.HEART) { plr.newDialogue().text("A voice whispers, 'Bring life to the dragon's eye.'").open() }
item1(ViyeldiCaves.GLOWING_HEART) { plr.sendMessage("The heart-shaped crystal glows with a mysterious light.") }
object1(ViyeldiCaves.RECESS) { plr.sendMessage("Place your full true heart within, and proceed.") }
useItem(ViyeldiCaves.GLOWING_HEART).onObject(ViyeldiCaves.RECESS) { ViyeldiCaves.recess(plr, gameObject) }
object1(ViyeldiCaves.BARRIER) { ViyeldiCaves.passBarrier(plr, gameObject) }

npc1(ViyeldiCaves.BOULDER, false) { LegendsEncounters.boulder(plr, targetNpc) }
npc1(LegendsEncounters.ECHNED) { LegendsEncounters.echned(plr, targetNpc) }
npc1(LegendsEncounters.VIYELDI) { LegendsEncounters.viyeldi(plr, targetNpc) }
useItem(LegendsEncounters.DARK_DAGGER).onNpc(LegendsEncounters.VIYELDI) {
    LegendsEncounters.stabViyeldi(plr, targetNpc)
}
useItem(LegendsEncounters.GLOWING_DAGGER).onNpc(LegendsEncounters.ECHNED) {
    LegendsEncounters.revealDemon(plr, targetNpc, dagger = true)
}
useItem(LegendsEncounters.HOLY_FORCE).onNpc(LegendsEncounters.ECHNED) {
    LegendsEncounters.revealDemon(plr, targetNpc, dagger = false)
}
item1(LegendsEncounters.HOLY_FORCE) {
    val spirit = LegendsEncounters.guest(plr, LegendsEncounters.ECHNED)
    if (spirit != null && plr.position.isWithinDistance(spirit.position, 5)) {
        LegendsEncounters.revealDemon(plr, spirit, dagger = false)
    } else plr.sendMessage("There is no suitable spirit to cast the spell on.")
}

useItem(YommiTree.SEEDS).onItem(LegendsWater.PURE) { YommiTree.germinate(plr) }
useItem(YommiTree.GERMINATED).onObject(YommiTree.SOIL) { YommiTree.plant(plr, gameObject) }
useItem(LegendsWater.PURE).onObject(YommiTree.SAPLING) { YommiTree.water(plr, gameObject) }
for (id in listOf(YommiTree.ADULT, YommiTree.FELLED, YommiTree.TRIMMED)) {
    for (axe in Axe.entries) useItem(axe.id).onObject(id) { YommiTree.cut(plr, gameObject, axe.id) }
}
object1(YommiTree.CARVED) { YommiTree.lift(plr, gameObject) }
object1(YommiTree.CORRUPTED_TOTEM) { plr.sendMessage("A dark stain covers the carvings on the old totem.") }
useItem(YommiTree.TOTEM).onObject(YommiTree.CORRUPTED_TOTEM) { LegendsEncounters.replaceTotem(plr) }

for (id in ViyeldiCaves.pieces.keys + LegendsEncounters.DEMON) {
    DeathHookHandler.addNpcHook(id) {
        death { LegendsEncounters.defeated(victim, source) }
        DeathHookHandler.defaultNpcHook?.invoke(this)
    }
}
