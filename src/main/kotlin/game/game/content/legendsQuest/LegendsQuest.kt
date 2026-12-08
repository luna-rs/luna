package game.content.legendsQuest

import api.quest.QuestProgress
import game.player.QuestJournalInterface
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.net.msg.out.WidgetColourMessageWriter

/**
 * The saved Legends' Quest stages and the corresponding entries in the revision 377 journal.
 *
 * @author lare96
 */
object LegendsQuest {
    const val JOURNAL_BUTTON = 7366
    const val NOT_STARTED = 0
    const val STARTED = 1
    const val MAPPED_JUNGLE = 2
    const val RECEIVED_BULLROARER = 3
    const val SWUNG_BULLROARER = 4
    const val AGREED_TO_RESCUE = 5
    const val FOUND_CAVES = 6
    const val SPOKE_TO_UNGADULU = 7
    const val LEARNED_ABOUT_WATER = 8
    const val FILLED_BOWL = 10
    const val SUMMONED_FIRST_DEMON = 11
    const val DEFEATED_FIRST_DEMON = 12
    const val GERMINATED_SEEDS = 13
    const val FOUND_DRY_POOL = 14
    const val LEARNED_ABOUT_SOURCE = 15
    const val ENTERED_LOWER_CAVE = 16
    const val ASSEMBLED_CRYSTAL = 17
    const val PLACED_CRYSTAL = 18
    const val PUSHED_BOULDER = 19
    const val RECEIVED_DAGGER = 20
    const val DEFEATED_SECOND_DEMON = 22
    const val COLLECTED_SACRED_WATER = 25
    const val COLLECTED_TOTEM = 30
    const val SUMMONED_FINAL_DEMON = 32
    const val DEFEATED_FINAL_DEMON = 35
    const val REPLACED_TOTEM = 40
    const val RECEIVED_GILDED_TOTEM = 45
    const val RETURNED_TO_RADIMUS = 50
    const val COMPLETE = 75

    const val RADIMUS = 400
    const val NOTES = 714
    const val COMPLETED_MAP = 715
    const val BULLROARER = 716
    const val GILDED_TOTEM = 750

    private const val TITLE = "Legends' Quest"
    internal val progress = QuestProgress(PersistentVarp.LEGENDS_QUEST, COMPLETE, 4)
    internal val skillRequirements = mapOf(
        Skill.MAGIC to 56, Skill.MINING to 52, Skill.AGILITY to 50, Skill.CRAFTING to 50,
        Skill.SMITHING to 50, Skill.STRENGTH to 50, Skill.THIEVING to 50, Skill.WOODCUTTING to 50,
        Skill.HERBLORE to 45, Skill.PRAYER to 42)

    private val milestones = linkedMapOf(
        STARTED to "Radimus Erkle asked me to map Kharazi\nand bring back a gift.",
        MAPPED_JUNGLE to "I completed the map of the Kharazi Jungle.",
        RECEIVED_BULLROARER to "A Jungle Forester copied my map\nand gave me a bull roarer.",
        AGREED_TO_RESCUE to "Gujuo asked me to free Ungadulu\nand get the Yommi seeds.",
        FOUND_CAVES to "I found the crevice into the shaman caves.",
        LEARNED_ABOUT_WATER to "Sacred water can put out the flames around Ungadulu.",
        DEFEATED_FIRST_DEMON to "I freed Ungadulu from Nezikchened's possession.",
        GERMINATED_SEEDS to "I germinated the Yommi seeds in sacred water.",
        LEARNED_ABOUT_SOURCE to "Gujuo told me to look for the spring\nbelow the shaman caves.",
        ENTERED_LOWER_CAVE to "I descended the winch into the Viyeldi caves.",
        PLACED_CRYSTAL to "I placed the glowing heart crystal in the recess.",
        DEFEATED_SECOND_DEMON to "I defeated Nezikchened at the source of the spring.",
        COLLECTED_SACRED_WATER to "I collected fresh sacred water from the source.",
        COLLECTED_TOTEM to "I made a totem from the trunk of a sacred Yommi tree.",
        REPLACED_TOTEM to "I defeated Nezikchened\nand replaced the corrupted totem.",
        RECEIVED_GILDED_TOTEM to "Gujuo gave me a gilded totem for the Legends' Guild.",
        RETURNED_TO_RADIMUS to "I gave Radimus the completed map and the gilded totem."
    )

    fun stage(player: Player): Int = progress.stage(player)

    internal fun advance(player: Player, expected: Int, next: Int): Boolean {
        if (stage(player) != expected || !progress.advance(player, next)) return false
        if (expected == NOT_STARTED) refresh(player)
        return true
    }

    internal fun has(player: Player, id: Int): Boolean = id in player.inventory

    internal fun owns(player: Player, id: Int): Boolean =
        id in player.inventory || id in player.bank || id in player.equipment

    internal fun give(player: Player, id: Int, amount: Int = 1): Boolean {
        if (!player.isAlive) return false
        if (player.inventory.add(Item(id, amount))) return true
        player.sendMessage("You need more room in your inventory.")
        return false
    }

    internal fun flags(player: Player): Int = player.varpManager.getValue(PersistentVarp.LEGENDS_QUEST_FLAGS)

    internal fun flags(player: Player, value: Int) {
        player.varpManager.setValue(PersistentVarp.LEGENDS_QUEST_FLAGS, value)
    }

    internal fun refresh(player: Player) {
        val colour = when (stage(player)) {
            NOT_STARTED -> 0xff0000
            COMPLETE -> 0x00ff00
            else -> 0xffff00
        }
        player.queue(WidgetColourMessageWriter(JOURNAL_BUTTON, colour))
    }

    internal fun journal(player: Player) {
        val stage = stage(player)
        val journal = QuestJournalInterface(TITLE)
        if (stage == NOT_STARTED) {
            journal.addLine("@dbl@I can start by speaking to @dre@Radimus Erkle@dbl@ in the")
            journal.addLine("@dre@Legends' Guild@dbl@, north-east of @dre@Ardougne@dbl@.")
            journal.newLine()
            journal.addLine("@dbl@The guards outside can tell me about the quest.")
            journal.newLine()
            journal.addLine("@dbl@The assignment requires these quests.")
            LegendsGuild.requirements(player).forEach { (quest, done) ->
                journal.addLine("${if (done) "@str@" else "@dre@"}$quest")
            }
            journal.newLine()
            journal.addLine("@dbl@To complete this quest I'll need these skills.")
            skillRequirements.forEach { (skill, level) ->
                val colour = if (player.skill(skill).staticLevel >= level) "@str@" else "@dre@"
                journal.addLine("${colour}Level $level ${Skill.NAMES[skill]}")
            }
        } else {
            milestones.filterKeys { stage >= it }.values.forEach { line ->
                journal.addLine("@str@$line")
            }
            journal.newLine()
            journal.addLine(if (stage == COMPLETE) "@red@QUEST COMPLETE!" else "@dbl@${nextStep(stage)}")
        }
        player.overlays.open(journal)
    }

    private fun nextStep(stage: Int): String = when (stage) {
        STARTED -> "I should map all three regions with papyrus and charcoal."
        MAPPED_JUNGLE -> "I should show my completed map to a Jungle Forester."
        RECEIVED_BULLROARER, SWUNG_BULLROARER -> "I can swing the bull roarer in Kharazi to call Gujuo."
        AGREED_TO_RESCUE -> "I should search the three rocks at the north-west cliff."
        FOUND_CAVES -> "I should investigate the flames around Ungadulu."
        SPOKE_TO_UNGADULU -> "I should ask Gujuo how to put out the flames."
        LEARNED_ABOUT_WATER -> "I need a blessed gold bowl and a hollow reed to fill it."
        FILLED_BOWL -> "The Book of Binding can free Ungadulu from the demon."
        SUMMONED_FIRST_DEMON -> "I must defeat Nezikchened to free Ungadulu."
        DEFEATED_FIRST_DEMON -> "I should get Yommi seeds and soak them in sacred water."
        GERMINATED_SEEDS -> "The Yommi tree needs more sacred water from the pool."
        FOUND_DRY_POOL -> "I should tell Gujuo the pool has dried up."
        LEARNED_ABOUT_SOURCE -> "I need a bravery potion and a rope for the cave winch."
        ENTERED_LOWER_CAVE -> "The three ancient warriors hold parts of a heart crystal."
        ASSEMBLED_CRYSTAL -> "I should make the heart crystal glow and find the recess."
        PLACED_CRYSTAL -> "I should investigate the boulder blocking the spring."
        PUSHED_BOULDER, RECEIVED_DAGGER -> "The spirit is keeping me away from the sacred spring."
        DEFEATED_SECOND_DEMON -> "I should move the boulder and fill my blessed bowl."
        COLLECTED_SACRED_WATER -> "I must grow a Yommi tree and shape it into a totem."
        COLLECTED_TOTEM -> "I should use my new totem on the corrupted totem pole."
        SUMMONED_FINAL_DEMON -> "I need to fight Nezikchened\nto drive him out of the jungle."
        DEFEATED_FINAL_DEMON -> "I can now replace the corrupted totem pole."
        REPLACED_TOTEM -> "I should call Gujuo to tell him about the new totem."
        RECEIVED_GILDED_TOTEM -> "I should take the map and gilded totem to Radimus."
        else -> "Radimus is waiting in the main hall to discuss training."
    }
}
