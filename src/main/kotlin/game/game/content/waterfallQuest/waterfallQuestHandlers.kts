package game.content.waterfallQuest

import api.predef.*
import game.content.waterfallQuest.WaterfallQuest as Quest
import game.obj.entrances.Entrances
import game.obj.entrances.WaterfallApproach
import io.luna.game.event.impl.DefaultTabOpenedEvent
import io.luna.game.model.mob.overlay.GameTabSet.TabIndex

on(DefaultTabOpenedEvent::class).filter { tab == TabIndex.QUEST }.then { Quest.refresh(plr) }
button(Quest.JOURNAL_BUTTON) { Quest.journal(plr) }
button(BaxtorianBook.PREVIOUS) { plr.overlays.getOverlay(BaxtorianBook::class.java)?.turn(plr, -1) }
button(BaxtorianBook.NEXT) { plr.overlays.getOverlay(BaxtorianBook::class.java)?.turn(plr, 1) }
button(BaxtorianBook.CLOSE) {
    if (plr.overlays.getOverlay(BaxtorianBook::class.java) != null) plr.overlays.closeWindows()
}

npc1(Quest.ALMERA) { Quest.talkAlmera(plr, targetNpc) }
npc1(Quest.HUDON) { Quest.talkHudon(plr, targetNpc) }
npc1(Quest.GOLRIE) { Quest.talkGolrie(plr, targetNpc) }
npc1(Quest.GERALD) {
    val started = Quest.stage(plr)
    plr.newDialogue()
        .npc(Quest.GERALD, when (started) {
            0 -> "Good day, traveller. Are you here to fish or just looking around?"
            Quest.STARTED -> "A small boy? No, but I've seen plenty of small fish."
            else -> "Adventurers come through here every week looking for treasure. They never find anything, though."
        }).open()
}
npc1(Quest.HADLEY) {
    plr.newDialogue().npc(Quest.HADLEY, "Welcome to the Baxtorian Falls tourist centre.")
        .options("Who was Baxtorian?", {
            it.newDialogue().npc(Quest.HADLEY, "An elven king who lived here with his wife, Glarial.",
                "You can read about him in the books upstairs.").open()
        }, "Is there treasure here?", {
            it.newDialogue().npc(Quest.HADLEY, "So the stories say. The king returned to his home under the falls",
                "after he lost Glarial. No one knows what became of him.").open()
        }, "I'll look around.", {}).open()
}

object1(Quest.BOOKCASE) { if (gameObject.position == Quest.bookcase) Quest.searchBookcase(plr) }
item1(Quest.BOOK) { Quest.readBook(plr) }
object1(Quest.GOLRIE_CRATE) { if (gameObject.position == Quest.golrieCrate) Quest.searchGolrieCrate(plr) }
useItem(Quest.GOLRIE_KEY).onObject(Quest.GOLRIE_DOOR) {
    Quest.unlockGolrieDoor(plr, gameObject)
}

object1(Quest.TOMBSTONE) { if (gameObject.position == Quest.tombstone) GlarialsTomb.read(plr) }
useItem(Quest.PEBBLE).onObject(Quest.TOMBSTONE) {
    if (gameObject.position == Quest.tombstone) GlarialsTomb.enter(plr, usedPebble = true)
}
object1(Quest.COFFIN) { if (gameObject.position == Quest.coffin) Quest.searchCoffin(plr) }
object1(Quest.CLOSED_CHEST) {
    if (gameObject.position == Quest.chest) Entrances.replace(gameObject, Quest.OPEN_CHEST)
}
object1(Quest.OPEN_CHEST) { if (gameObject.position == Quest.chest) Quest.searchChest(plr) }
object2(Quest.OPEN_CHEST) {
    if (gameObject.position == Quest.chest) Entrances.replace(gameObject, Quest.CLOSED_CHEST)
}

for (ledge in 2010..2012) {
    object1(ledge) {
        val position = gameObject.position
        if (position.y == 3464 && position.x in 2510..2512 && position.z == 0) {
            plr.sendMessage("You enter the waterfall.")
            plr.move(WaterfallApproach.DUNGEON)
            Quest.enteredDungeon(plr)
        }
    }
}
object1(Quest.DUNGEON_CRATE) { if (gameObject.position == Quest.dungeonCrate) Quest.searchDungeonCrate(plr) }
object1(Quest.PUZZLE_DOOR) { Quest.crossPuzzleDoor(plr, gameObject, keyed = false) }
useItem(Quest.DUNGEON_KEY).onObject(Quest.PUZZLE_DOOR) { Quest.crossPuzzleDoor(plr, gameObject, keyed = true) }

for (rune in Quest.runes) {
    useItem(rune).onObject(Quest.PILLAR) { Quest.placeRune(plr, gameObject, rune, usedItemIndex) }
}
useItem(Quest.AMULET).onObject(Quest.GLARIAL) { Quest.placeAmulet(plr, gameObject, usedItemIndex) }
for (chalice in listOf(Quest.CHALICE, Quest.ASH_CHALICE)) {
    object1(chalice) { Quest.takeTreasure(plr, gameObject) }
    useItem(Quest.ASHES).onObject(chalice) { Quest.pourAshes(plr, gameObject, usedItemIndex) }
}
