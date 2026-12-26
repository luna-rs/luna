package game.content.quests

import game.content.dragonSlayer.DragonSlayer
import game.content.druidicRitual.DruidicRitual
import game.content.fremennikTrials.FremennikTrials
import game.content.handInTheSand.HandInTheSand
import game.content.lostCity.LostCity
import game.content.monkeyMadness.MonkeyMadness
import game.content.recruitmentDrive.RecruitmentDrive
import game.content.rovingElves.RovingElves
import game.content.runeMysteries.RuneMysteries
import game.content.tearsOfGuthix.TearsQuest
import io.luna.game.model.mob.Player

/**
 * Quests that gate content elsewhere in the game, and how each one's completion is read.
 *
 * @author TheLining
 */
enum class Quest(private val completion: ((Player) -> Boolean)?) {
    CREATURE_OF_FENKENSTRAIN({ game.content.fenkenstrain.Fenkenstrain.stage(it) == game.content.fenkenstrain.Fenkenstrain.COMPLETE }),
    DRAGON_SLAYER({ DragonSlayer.stage(it) == DragonSlayer.COMPLETE }),
    LOST_CITY({ LostCity.stage(it) == LostCity.COMPLETE }),
    THE_HAND_IN_THE_SAND({ HandInTheSand.stage(it) == HandInTheSand.COMPLETE }),
    DRUIDIC_RITUAL({ DruidicRitual.stage(it) == DruidicRitual.COMPLETE }),

    // TODO Cabin Fever: read its completion once the quest exists.
    CABIN_FEVER(null),

    // TODO Desert Treasure: read its completion once the quest exists. Keep its optional gate closed until then.
    DESERT_TREASURE({ false }),

    // TODO Horror from the Deep: read its completion once the quest exists.
    HORROR_FROM_THE_DEEP(null),

    // TODO In Aid of the Myreque: read its completion once the quest exists.
    IN_AID_OF_THE_MYREQUE(null),

    // TODO Mourning's End Part I: read whether it has been started once the quest exists.
    MOURNINGS_END_PART_I(null),

    // TODO Recipe for Disaster: read its completion once the quest exists. Each subquest opens more of the
    // Culinaromancer's chest, and the whole quest opens all of it.
    RECIPE_FOR_DISASTER(null),

    RECRUITMENT_DRIVE({ RecruitmentDrive.stage(it) == RecruitmentDrive.COMPLETE }),

    // TODO Regicide: read its completion once the quest exists.
    REGICIDE(null),

    ROVING_ELVES({ RovingElves.stage(it) == RovingElves.COMPLETE }),

    FREMENNIK_TRIALS({ FremennikTrials.stage(it) == FremennikTrials.COMPLETE }),

    // TODO Icthlarin's Little Helper: read its completion once the quest exists.
    ICTHLARINS_LITTLE_HELPER(null),

    RUNE_MYSTERIES({ RuneMysteries.stage(it) == RuneMysteries.COMPLETE }),

    MONKEY_MADNESS({ MonkeyMadness.finished(it) }),

    TEARS_OF_GUTHIX({ TearsQuest.finished(it) }),

    // TODO The Feud: read its completion once the quest exists.
    THE_FEUD(null),

    // TODO Replace the ring recovery at Draynor when Creature of Fenkenstrain is available.
    GARDEN_OF_TRANQUILLITY({ game.content.gardenOfTranquillity.Garden.stage(it) == 63 });

    /**
     * Whether [player] has finished this quest. A quest that Luna does not have yet counts as finished.
     */
    fun completed(player: Player): Boolean = completion?.invoke(player) ?: true
}
