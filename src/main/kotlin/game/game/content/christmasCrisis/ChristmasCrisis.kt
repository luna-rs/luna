package game.content.christmasCrisis

import api.quest.QuestProgress
import game.obj.doors.AntiSantaGates
import game.player.QuestJournalInterface
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.def.VarBitDefinition
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.dialogue.Expression.*
import io.luna.game.model.mob.varp.PersistentVarp
import java.time.LocalDate
import java.time.Month

/**
 * Starts Christmas Crisis and records the player's progress in the quest journal.
 *
 * @author lare96
 */
object ChristmasCrisis {
    const val JOURNAL_BUTTON = 30000
    const val DIANGO = 970
    internal const val COMPLETION_POINTS = 1
    private const val TITLE = "Christmas Crisis"
    private val stageVarp = PersistentVarp.CHRISTMAS_CRISIS
    private val santaProgress = QuestProgress(stageVarp, Stage.SIDED_WITH_SANTA.value, COMPLETION_POINTS)
    private val antiSantaProgress = QuestProgress(stageVarp, Stage.SIDED_WITH_ANTI_SANTA.value, COMPLETION_POINTS)

    /**
     * Whether the loaded cache contains the factory and its quest-specific definitions.
     */
    fun isAvailable(): Boolean = GameObjectDefinition.ALL[14978].filter { "Crawl-under" in it.actions }.isPresent &&
        GameObjectDefinition.ALL[14990].filter { "Toggle-power" in it.actions }.isPresent &&
        VarBitDefinition.ALL[2113].filter { it.parentVarpId == 725 }.isPresent &&
        (ChristmasConfrontation.SPEAKER..PublicAntiSanta.ID).all { NpcDefinition.ALL[it].isPresent } &&
        (7981..7988).all { ItemDefinition.ALL[it].isPresent }

    /**
     * The saved stages, including which side the player helped at the end of the quest.
     *
     * @author lare96
     */
    internal enum class Stage(val value: Int) {
        NOT_STARTED(0),
        INVESTIGATE_LUMBRIDGE(1),
        INVESTIGATE_CELLAR(2),
        EXPLORE_FACTORY(3),
        CONFRONT_ANTI_SANTA(4),
        FIGHT_ANTI_SANTA(5),
        DEFEATED_ANTI_SANTA(6),
        ALLIED_WITH_ANTI_SANTA(7),
        FORGERY_DELIVERED(8),
        RETURN_SECRET_AFTER_ESCAPE(9),
        SIDED_WITH_SANTA(100),
        SIDED_WITH_ANTI_SANTA(101);

        val isFactoryQuest: Boolean get() = value in INVESTIGATE_CELLAR.value..FORGERY_DELIVERED.value

        companion object {
            private val byValue = entries.associateBy(Stage::value)

            fun fromSaved(value: Int): Stage = byValue[value] ?: NOT_STARTED
        }
    }

    /**
     * Uses the server's local calendar, as the seasonal events do.
     */
    internal fun isChristmasSeason(date: LocalDate = LocalDate.now()): Boolean = date.month == Month.DECEMBER ||
        (date.month == Month.JANUARY && date.dayOfMonth <= 7)

    internal fun stage(player: Player): Stage = Stage.fromSaved(player.varpManager.getValue(stageVarp))

    fun talk(player: Player, sponsor: Int = ChristmasSanta.ID) {
        if (!isAvailable()) return
        val currentSponsor = if (isChristmasSeason()) ChristmasSanta.ID else DIANGO
        if (sponsor != currentSponsor || ChristmasEnding.offerHandIn(player, sponsor)) return
        when (stage(player)) {
            Stage.NOT_STARTED -> player.newDialogue()
                .player(QUIZZICAL, "Hi Santa! Why are you crying?")
                .npc(sponsor, SAD, "Oh hello ${player.username}, don't worry about it. I'm sorry you have to see me like this...")
                .npc(sponsor, SAD, "I'm usually so jolly but not even Ms. Claus can cheer me up right now.")
                .player(CONFUSED, "(He calls her that too..?)")
                .player(NEUTRAL, "Tell me what happened. I'd love to help. I'm a big fan of yours!")
                .npc(sponsor, WORRIED, "Are you sure you want to know?")
                .player(NEUTRAL, "Yes! Tell me already!")
                .npc(sponsor, WORRIED, "An evil imposter named Anti-Santa is trying to ruin Christmas. He's stolen my Christmas secret.")
                .npc(sponsor, SAD, "Without it, I can't deliver any presents!")
                .player(SHOCKED, "What?! No presents? What can we do?")
                .npc(sponsor, WORRIED, "We need to get my Christmas secret back before he takes all the presents.")
                .npc(sponsor, WORRIED, "I need you to go to his anti-factory and find it.")
                .player(QUIZZICAL, "Where is his anti-factory?")
                .npc(sponsor, NEUTRAL, "Last I heard, it's somewhere under Lumbridge.")
                .npc(sponsor, NEUTRAL, "Go to Lumbridge and talk to the locals. Someone there must know something!")
                .player(NEUTRAL, "Okay, I'll let you know if I hear anything.")
                .then(::start).open()
            Stage.INVESTIGATE_LUMBRIDGE -> player.newDialogue()
                .npc(sponsor, WORRIED, "Have you spoken to the locals in Lumbridge? Someone must know where Anti-Santa's factory is.")
                .open()
            Stage.INVESTIGATE_CELLAR -> {
                val greeting = if (player.appearance.isFemale) "Good girl." else "Good boy."
                player.newDialogue()
                    .npc(sponsor, WORRIED, "Do you have any news for me?")
                    .player(NEUTRAL, "Yes, I think I found his factory. Donie told me it could be under a table in the Lumbridge Castle cellar.")
                    .npc(sponsor, NEUTRAL, "$greeting You'd better go take a look and get my Christmas secret back.")
                    .npc(sponsor, WORRIED, "We don't have all day.")
                    .open()
            }
            Stage.EXPLORE_FACTORY, Stage.CONFRONT_ANTI_SANTA, Stage.FIGHT_ANTI_SANTA,
            Stage.DEFEATED_ANTI_SANTA, Stage.ALLIED_WITH_ANTI_SANTA, Stage.RETURN_SECRET_AFTER_ESCAPE -> player.newDialogue()
                .npc(sponsor, WORRIED, "Have you found my Christmas secret in Anti-Santa's factory?")
                .open()
            Stage.FORGERY_DELIVERED -> player.newDialogue()
                .npc(sponsor, HAPPY, "Thank you again for saving Christmas!").open()
            Stage.SIDED_WITH_SANTA -> player.newDialogue()
                .npc(sponsor, HAPPY, "Merry Christmas, ${player.username}!", "Thanks again for the help!").open()
            Stage.SIDED_WITH_ANTI_SANTA -> player.newDialogue()
                .npc(sponsor, ANGRY, "I have nothing to say to you.").open()
        }
    }

    fun openJournal(player: Player) {
        if (!isAvailable()) return
        val journal = QuestJournalInterface(TITLE)
        val currentStage = stage(player)
        val inSeason = isChristmasSeason()
        val sponsor = if (inSeason) "Santa" else "Diango"
        val location = if (inSeason) "Varrock square" else "Draynor Village"
        when (currentStage) {
            Stage.NOT_STARTED -> {
                journal.addLine("@dbl@I can start by speaking to @dre@${sponsor}@dbl@")
                journal.addLine("@dbl@in @dre@${location}@dbl@.")
            }
            Stage.INVESTIGATE_LUMBRIDGE -> {
                journal.addLine("@str@I spoke to $sponsor in $location.")
                journal.newLine()
                journal.addLine("@dbl@Anti-Santa stole ${sponsor}'s Christmas secret.")
                journal.addLine("@dbl@I should speak to the locals in @dre@Lumbridge@dbl@")
                journal.addLine("@dbl@to find out where Anti-Santa's factory is.")
            }
            Stage.INVESTIGATE_CELLAR -> {
                journal.addLine("@str@I asked the locals in Lumbridge about Anti-Santa.")
                journal.newLine()
                journal.addLine("@dre@Donie@dbl@ saw Anti-Santa crawl under a table in")
                journal.addLine("@dbl@the @dre@Lumbridge Castle cellar@dbl@. I should investigate.")
                if (!ChristmasFactory.isRetrying(player)) {
                    journal.addLine("@dbl@I need to empty my inventory before I go in.")
                }
            }
            Stage.EXPLORE_FACTORY -> {
                journal.addLine("@str@Donie showed me where to look for Anti-Santa's factory.")
                journal.addLine("@str@I found the entrance under a table in")
                journal.addLine("@str@Lumbridge Castle cellar.")
                journal.newLine()
                if (ChristmasFactory.isFactoryKeyFound(player)) {
                    journal.addLine("@str@I found the key to the factory gate.")
                    journal.addLine("@dbl@I should look for ${sponsor}'s Christmas secret.")
                } else {
                    journal.addLine("@dbl@I need to find the factory key before")
                    journal.addLine("@dbl@Anti-Santa gets back.")
                }
            }
            Stage.CONFRONT_ANTI_SANTA -> journal.addLine("@dbl@Anti-Santa caught me in his factory.")
            Stage.FIGHT_ANTI_SANTA -> journal.addLine("@dbl@I need to defeat Anti-Santa.")
            Stage.DEFEATED_ANTI_SANTA -> {
                journal.addLine("@str@I defeated Anti-Santa.")
                if (ChristmasEnding.hasDiscoveredSecret(player)) {
                    journal.addLine("@dbl@I should return the Christmas secret to @dre@${sponsor}@dbl@.")
                } else {
                    if (!player.inventory.contains(AntiSantaGates.FACTORY_KEY)) {
                        journal.addLine("@dbl@I should search the first room for the factory key.")
                    }
                    journal.addLine("@dbl@I need to shut down the tree and find the secret.")
                }
            }
            Stage.ALLIED_WITH_ANTI_SANTA -> {
                journal.addLine("@str@I agreed to hear Anti-Santa out.")
                if (ChristmasEnding.hasGivenOriginalToAggie(player)) {
                    journal.addLine("@str@Aggie kept the original and gave me a forgery.")
                    journal.addLine("@dbl@I should give the forgery to @dre@${sponsor}@dbl@.")
                } else {
                    journal.addLine("@dbl@Aggie can copy the Christmas secret if I")
                    journal.addLine("@dbl@bring her the original and six pieces of silk.")
                    journal.addLine("@dbl@I can betray Anti-santa by bringing the")
                    journal.addLine("@dbl@Christmas secret straight to @dre@${sponsor}@dbl@.")
                }
            }
            Stage.FORGERY_DELIVERED -> {
                journal.addLine("@str@I gave the forgery to $sponsor.")
                journal.addLine("@dbl@I should return to @dre@Anti-Santa@dbl@ in his factory.")
            }
            Stage.RETURN_SECRET_AFTER_ESCAPE -> {
                journal.addLine("@str@I escaped from Anti-Santa's factory.")
                journal.addLine("@dbl@I should bring the Christmas secret to @dre@${sponsor}@dbl@.")
            }
            Stage.SIDED_WITH_SANTA, Stage.SIDED_WITH_ANTI_SANTA -> {
                val ally = if (currentStage == Stage.SIDED_WITH_SANTA) sponsor else "Anti-Santa"
                journal.addLine("@str@I sided with $ally.")
                journal.addLine("@dre@QUEST COMPLETE!")
                journal.addLine("@dbl@$COMPLETION_POINTS Quest Point")
            }
        }
        player.overlays.open(journal)
    }

    internal fun advance(player: Player, stage: Stage) {
        player.varpManager.setAndSendValue(stageVarp, stage.value)
    }

    internal fun complete(player: Player, ending: Stage): Boolean {
        val current = stage(player)
        return when (ending) {
            Stage.SIDED_WITH_SANTA ->
                (current == Stage.DEFEATED_ANTI_SANTA || current == Stage.ALLIED_WITH_ANTI_SANTA ||
                    current == Stage.RETURN_SECRET_AFTER_ESCAPE) &&
                    santaProgress.complete(player, current.value)
            Stage.SIDED_WITH_ANTI_SANTA -> antiSantaProgress.complete(player, Stage.FORGERY_DELIVERED.value)
            else -> false
        }
    }

    internal fun enteredFactory(player: Player) {
        if (stage(player) == Stage.INVESTIGATE_CELLAR) {
            player.varpManager.setAndSendValue(stageVarp, Stage.EXPLORE_FACTORY.value)
        }
    }

    internal fun learnAboutCellar(player: Player) {
        if (player.isAlive && stage(player) == Stage.INVESTIGATE_LUMBRIDGE) {
            player.varpManager.setAndSendValue(stageVarp, Stage.INVESTIGATE_CELLAR.value)
        }
    }

    private fun start(player: Player) {
        if (player.isAlive && stage(player) == Stage.NOT_STARTED) {
            player.varpManager.setAndSendValue(stageVarp, Stage.INVESTIGATE_LUMBRIDGE.value)
        }
    }
}
