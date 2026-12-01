package game.obj.entrances

import api.predef.*
import api.predef.ext.*
import game.content.shiloVillage.ShiloTombs
import game.skill.Skills
import io.luna.game.model.Direction
import io.luna.game.model.Position
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.`object`.GameObject

/**
 * Bending down to the floor.
 */
val BEND_DOWN = Animation(827)

object2(JungleCave.ENTRANCE) { JungleCave.enter(plr) }
object1(JungleCave.EXIT) { JungleCave.leave(plr) }

/**
 * [plr] tries to crawl through the crevice into the shaman caves (Legends' Quest).
 */
fun crawlIntoShamanCaves(plr: Player) {
    if (plr.agility.level < 50) {
        plr.newDialogue().text("You need an agility level of at least 50 to even attempt this feat.").open()
        return
    }
    if (!Skills.success(125, 250, plr.agility.level)) {
        Entrances.sequence(plr, { plr.sendMessage("You try to crawl through...") },
                 { plr.sendMessage("You contort your body to fit the crevice.") },
                 { plr.sendMessage("You get cramped in the tiny space and start to suffocate.") }, null,
                 { plr.sendMessage("You wriggle and wriggle but you cannot get out...") }, null,
                 { plr.sendMessage("Eventually you manage to break free.") }, null,
                 { plr.sendMessage("But you scrape yourself very badly as you force your way out.") }, null,
                 { plr.sendMessage("And you're totally exhausted from the ordeal.") }, null,
                 { plr.damage(5) })
        return
    }
    Entrances.sequence(plr, { plr.sendMessage("You try to crawl through...") },
             { plr.sendMessage("You contort your body to fit the crevice.") },
             { plr.sendMessage("You adroitely squeeze serpent like into the crevice.") }, null,
             {
                 plr.move(Position(2773, 9341))
                 plr.sendMessage("You find a small narrow tunnel that goes for some distance.")
             }, null,
             { plr.sendMessage("After some time, you find a small cave opening... and walk through.") }, null, null)
}

// The rocks into the shaman caves (Legends' Quest).
// TODO Once Legends' Quest is added, the rocks only show the crevice once the player has agreed to rescue Ungadulu
//  ("You search the rocks but you see nothing significant..."), and the first time they find it "...at first.".
for (rocks in 2900..2902) {
    object1(rocks) {
        plr.newDialogue()
            .text("You see that there is a small crevice that you may be able to crawl", "though. Would you like to " +
                "try to crawl through, it looks quite an", "enclosed area?")
            .options("Yes, I'll crawl through, I'm very athletic.", { crawlIntoShamanCaves(it) },
                     "No, I'm pretty scared of enclosed areas.", {
                         it.newDialogue()
                             .text("You decide against forcing yourself into the tiny crevice. And realise",
                                   "that you have much better things to do. Like visit inns and mine ore.")
                             .open()
                     })
            .title("Crawl into hole?")
            .open()
    }
}

// The way back out of the shaman caves.
for (exit in listOf(2903, 2904)) {
    object1(exit) {
        Entrances.sequence(plr, null, null, { plr.sendMessage("You crawl back out from the cavern...") }, null, null,
                 { plr.move(Position(2781, 2934)) })
    }
}

// The rocks into the Tomb of Bervirius (Shilo Village), and the climbing rocks back out.
object1(2234) { plr.newDialogue().text("These rocks look like they have been stacked uniformly.").open() }
object2(2234) {
    plr.newDialogue()
        .text("You investigate the rocks and find a dank, narrow crawl-way. Do",
              "you want to crawl into this dank, dark, narrow, possibly dangerous", "hole?")
        .options("Yes Please, I can think of nothing nicer!", { crawlIntoTomb(it) },
                 "No way could you get me to go in there!", {
                     it.overlays.closeWindows()
                     it.sendMessage("You decide that the surface is the place for you!")
                 })
        .title("Crawl into hole?")
        .open()
}

/**
 * [plr] squeezes into the Tomb of Bervirius.
 */
fun crawlIntoTomb(plr: Player) {
    if (plr.agility.level < 32) {
        plr.overlays.closeWindows()
        plr.sendMessage("You need an Agility level of at least 32 to squeeze in there.")
        return
    }
    plr.newDialogue()
        .text("You contort your body and prepare to squirm worm like into the", "hole.")
        .then {
            it.animation(BEND_DOWN)
            if (!Skills.success(125, 250, it.agility.level)) {
                Entrances.sequence(it, { it.sendMessage("You manage to get yourself stuck.") }, null,
                         { it.sendMessage("You have to wrench yourself free to get out.") }, null, null,
                         {
                             it.sendMessage("You manage to pull yourself out, but are hurt in the process.")
                             it.move(it.position.translate(0, -1))
                         }, null,
                         {
                             it.sendMessage("Maybe you'll have better luck next time?")
                             it.damage(3)
                         })
                return@then
            }
            it.newDialogue()
                .text("You struggle through the narrow crevice in the rocks.")
                .then { p ->
                    p.move(Position(2760, 9389))
                    ShiloTombs.enterBervirius(p)
                    p.newDialogue().text("And drop to your feet into a narrow underground corridor.").open()
                }
                .open()
        }
        .open()
}

object1(2236) {
    val rocks = gameObject
    plr.sendMessage("You attempt to climb the granite rock.")
    if (!Skills.success(125, 250, plr.agility.level)) {
        Entrances.sequence(plr, {
            plr.sendMessage("You fall!")
            plr.speak("Arrggghhhhhh!")
            plr.damage(rand(1, 10))
        })
        return@object1
    }
    Entrances.sequence(plr, { plr.sendMessage("You manage to climb back out again!") }, null,
             { plr.move(Position(2764, 2976)) }, null, { plr.walking.addStep(Direction.EAST) })
}
