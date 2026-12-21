package game.content.tearsOfGuthix

import api.predef.*
import game.content.biohazard.Biohazard
import game.content.blackKnightsFortress.BlackKnightsFortress
import game.content.clockTower.ClockTower
import game.content.cooksAssistant.CooksAssistant
import game.content.demonSlayer.DemonSlayer
import game.content.doricsQuest.DoricsQuest
import game.content.dragonSlayer.DragonSlayer
import game.content.druidicRitual.DruidicRitual
import game.content.dwarfCannon.DwarfCannon
import game.content.elementalWorkshop.ElementalWorkshop
import game.content.ernestTheChicken.ErnestTheChicken
import game.content.familyCrest.FamilyCrestQuest
import game.content.fremennikTrials.FremennikTrials
import game.content.goblinDiplomacy.GoblinDiplomacy
import game.content.grandTree.GrandTree
import game.content.treeGnomeVillage.TreeGnomeVillage
import game.content.heroesQuest.HeroesQuest
import game.content.impCatcher.ImpCatcher
import game.content.junglePotion.JunglePotion
import game.content.lostCity.LostCity
import game.content.merlinsCrystal.MerlinsCrystal
import game.content.murderMystery.MurderMystery
import game.content.plagueCity.PlagueCity
import game.content.princeAliRescue.PrinceAliRescue
import game.content.restlessGhost.RestlessGhost
import game.content.romeoJuliet.RomeoJuliet
import game.content.runeMysteries.RuneMysteries
import game.content.sheepShearer.SheepShearer
import game.content.shieldOfArrav.ShieldOfArrav
import game.content.shiloVillage.ShiloVillage
import game.content.vampireSlayer.VampireSlayer
import game.content.waterfallQuest.WaterfallQuest
import game.content.witchsHouse.WitchsHouse
import game.content.witchsPotion.WitchsPotion
import game.npc.spawn.rellekka.Fremennik
import io.luna.game.model.mob.Player

/**
 * The adventures a player can tell Juna about, one for each quest they have finished.
 *
 * @author TheLining
 */
object AdventureStories {

    /**
     * The end of one adventure, as the player tells it.
     *
     * @param finished Whether a player has had this adventure.
     * @param told How the player's story ends.
     * @param reply What Juna says to it, if anything.
     * @author TheLining
     */
    class Story(val finished: (Player) -> Boolean, val told: (Player) -> String, val reply: String? = null) {
        constructor(finished: (Player) -> Boolean, told: String, reply: String? = null) :
            this(finished, { told }, reply)
    }

    // TODO Add the story of each quest as it is built.
    private val STORIES = listOf(
        Story({ Biohazard.stage(it) >= Biohazard.COMPLETE },
            "... So it turned out there was no plague after all!",
            "Deception of the people by their rulers is a terrible thing."),
        Story({ BlackKnightsFortress.stage(it) >= BlackKnightsFortress.COMPLETE },
            "... So in the end the Black Knights were defeated by cabbage!",
            "One should never underestimate the uses of the vegetables of Guthix."),
        Story({ ClockTower.stage(it) >= ClockTower.COMPLETE },
            "... So it was I who repaired the clock tower."),
        Story({ CooksAssistant.stage(it) >= CooksAssistant.COMPLETE },
            "... and in the end I found all the ingredients, so the Duke of Lumbridge had a birthday cake after all.",
            "Ah, a happy ending. It would not be good for such an anniversary to go unmarked."),
        Story({ DemonSlayer.stage(it) >= DemonSlayer.COMPLETE },
            "... So I destroyed the demon Delrith and saved Varrock!",
            "I remember Delrith. A most unpleasant character; I am glad he has been dispatched."),
        Story({ DoricsQuest.stage(it) >= DoricsQuest.COMPLETE },
            "... So once I had got all the ores he wanted, Doric let me use his anvils.",
            "Such a small task hardly seems worthy of the term 'quest'."),
        Story({ DragonSlayer.stage(it) >= DragonSlayer.COMPLETE },
            "... So with Elvarg the dragon dead, the master of the Champions' Guild let me in, and I was able to " +
                "wear Rune Plate!"),
        Story({ DruidicRitual.stage(it) >= DruidicRitual.COMPLETE },
            "... So Kaqemeex taught me how to use the Herblore skill.",
            "A generous reward indeed."),
        Story({ DwarfCannon.stage(it) >= DwarfCannon.COMPLETE },
            "... and that was how I fixed the Dwarf multicannon.",
            "So war still rages in the world above? Will you never tire of creating machines of destruction?"),
        Story({ ElementalWorkshop.stage(it) >= ElementalWorkshop.COMPLETE },
            "... and once I had repaired the Elemental Workshop I was able to make an Elemental Shield."),
        Story({ ErnestTheChicken.stage(it) >= ErnestTheChicken.COMPLETE },
            "... So once I had found all the parts for the machine, poor Ernest could be himself once more.",
            "That was a good deed. It is a terrible thing to be locked out of one's natural form."),
        Story({ FamilyCrestQuest.stage(it) >= FamilyCrestQuest.COMPLETE },
            "... So all three parts of the family crest were reunited."),
        Story({ FremennikTrials.stage(it) >= FremennikTrials.COMPLETE }, { plr: Player ->
            "... and that was how I became an honourary member the Fremennik, and was given my Fremennik name, " +
                "${Fremennik.nameOf(plr)}."
        }),
        Story({ GoblinDiplomacy.stage(it) >= GoblinDiplomacy.COMPLETE },
            "... So the goblins ended up wearing the armour colour they had to start off with!",
            "Poor silly goblins! Their race had such potential, if only they could rise above their petty squabbles."),
        Story({ GrandTree.stage(it) >= GrandTree.COMPLETE },
            "... Glough fled like the coward he really is, and the Grand Tree was saved!"),
        Story({ HeroesQuest.stage(it) >= HeroesQuest.COMPLETE },
            "... So after I had retrieved all the items, I became a member of the Heroes' Guild!"),
        Story({ ImpCatcher.stage(it) >= ImpCatcher.COMPLETE },
            "... It took some time, but I finally got all four beads back, and Mizgog gave me my reward.",
            "Imps! I remember the age of great war, when armies of Zamorak's imps bloodied the ankles of the other " +
                "gods' creatures."),
        Story({ JunglePotion.stage(it) >= JunglePotion.COMPLETE },
            "... and once I had gathered all the herbs, Trufitus Shakaya was able to commune with his gods."),
        Story({ LostCity.stage(it) >= LostCity.COMPLETE },
            "... and when I entered the door carrying the Dramen Staff, I was transported to a whole new world -- a " +
                "world populated by magical fairies!"),
        Story({ MerlinsCrystal.stage(it) >= MerlinsCrystal.COMPLETE },
            "... and when I told King Arthur that I had single-handedly freed Merlin from his crystal prison, he " +
                "made me a Knight of the Round Table!"),
        Story({ MurderMystery.stage(it) >= MurderMystery.COMPLETE },
            "... and that's how I solved the murder of Lord Sinclair."),
        Story({ PlagueCity.stage(it) >= PlagueCity.COMPLETE },
            "... and that was how I rescued Elena from West Ardougne."),
        Story({ PrinceAliRescue.stage(it) >= PrinceAliRescue.COMPLETE },
            "... and I had to disguise Prince Ali in order to smuggle him out!"),
        Story({ RestlessGhost.stage(it) >= RestlessGhost.COMPLETE },
            "... and once I returned the skull, the ghost was able to rest.",
            "A strange attachment to an item that has no use after one's death."),
        Story({ RomeoJuliet.stage(it) >= RomeoJuliet.COMPLETE },
            "... I gave the message to Romeo, but he misunderstood, so they never were together.",
            "Never was a story of more woe That this of Juliet and her Romeo."),
        Story({ RuneMysteries.stage(it) >= RuneMysteries.COMPLETE },
            "... So I brought Aubury's notes to Sedridor, and from then on I was able to mine Rune Essence.",
            "So the Order of Wizards have discovered the Rune Essence Mine once more? Very interesting."),
        Story({ SheepShearer.stage(it) >= SheepShearer.COMPLETE },
            "... Shearing all those sheep was hard work, but the pay was good!",
            "Nature gave sheep their wool for a reason, you know. I hope they were not too cold."),
        Story({ ShieldOfArrav.completed(it) },
            "... So that's how I helped return the Shield of Arrav."),
        Story({ ShiloVillage.stage(it) >= ShiloVillage.COMPLETE },
            "... So what Rashiliyia wanted all along was to be reunited with her son in the afterlife."),
        Story({ TreeGnomeVillage.stage(it) == TreeGnomeVillage.COMPLETE },
            "... and that was how I helped the tree gnomes recover their three orbs of protection."),
        Story({ VampireSlayer.stage(it) >= VampireSlayer.COMPLETE },
            "... and once the vampire was dead, the people of Draynor no longer lived in fear."),
        Story({ WaterfallQuest.stage(it) >= WaterfallQuest.COMPLETE },
            "... and that was how I retrieved the treasure from the waterfall."),
        Story({ WitchsHouse.stage(it) >= WitchsHouse.COMPLETE },
            "... All that trouble just to get a ball out of someone's garden!",
            "It is often hard to know how long a task will take when we begin it."),
        Story({ WitchsPotion.stage(it) >= WitchsPotion.COMPLETE },
            "... and once I got her all the ingredients, Hetty's potion increased my magical power!",
            "I see you are on your way to becoming strong in the magical arts."))

    /**
     * One of [plr]'s adventures, picked at random, or `null` if they have none to tell yet.
     */
    fun pick(plr: Player): Story? = STORIES.filter { it.finished(plr) }.randomOrNull()

    /**
     * The player dialogue pages this character can use when Juna asks for an adventure.
     */
    fun availableLines(plr: Player): Set<String> = STORIES.filter { it.finished(plr) }.map { it.told(plr) }.toSet()
}
