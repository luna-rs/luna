package engine.bot.dashboard

import api.bot.action.trading.BotTradeIntentions
import api.bot.script.BotScript
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import engine.bot.BotItemAcquisitionLog
import engine.item.developerItem.DeveloperInspection
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.SkillSet
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.bot.memory.BotDiaryMemory
import io.luna.game.model.mob.bot.memory.BotGoalsMemory
import io.luna.game.model.mob.bot.memory.BotKnowHowMemory
import io.luna.game.model.mob.bot.memory.BotMemory
import io.luna.game.model.mob.bot.memory.BotOutlookMemory
import io.luna.game.model.mob.bot.memory.BotPeopleMemory
import io.luna.game.model.mob.bot.memory.BotPlacesMemory
import io.luna.game.model.mob.bot.memory.BotSelfMemory
import java.time.Instant

/**
 * What one bot is doing now.
 *
 * @property activity What the bot chose to do, or `null` between activities.
 * @property scripts The script stack from the top: the script the bot is running, then the ones that wait for it.
 * @property production The lines that the developer item shows above its script queue: what the bot last decided to
 * produce and how far its current recipe is. Empty when it has neither.
 * @author cbartram
 */
data class BotDoingSnapshot(val activity: ActivitySnapshot?,
                            val scripts: List<ScriptSnapshot>,
                            val production: List<String>) {
    companion object {

        /**
         * Copies what [bot] is doing. Game thread only.
         */
        fun of(bot: Bot): BotDoingSnapshot {
            val scripts = bot.scriptStack.scripts
            return BotDoingSnapshot(
                activity = bot.memory.diary.current().orElse(null)?.let {
                    ActivitySnapshot(it.activity, skillName(it.skill), it.elapsedMillis)
                },
                scripts = ImmutableList.copyOf(scripts.map { ScriptSnapshot.of(it) }),
                production = ImmutableList.copyOf(DeveloperInspection.productionLines(bot, scripts)))
        }
    }
}

/**
 * The activity a bot chose.
 *
 * @property skill The skill it is about, or `null` when it is about none.
 * @property elapsedMillis How long the bot has been at it. The time it spent logged out meanwhile does not count.
 * @author cbartram
 */
data class ActivitySnapshot(val name: String, val skill: String?, val elapsedMillis: Long)

/**
 * One script on a bot's stack.
 *
 * @property name The simple class name, or that of the class that declares the script when it is anonymous.
 * @property started When it last started or resumed, or `null` before its first start.
 * @author cbartram
 */
data class ScriptSnapshot(val name: String, val status: ScriptStatus, val started: Instant?) {
    companion object {

        /**
         * Reads only where [script] is in its life. Its saved state is left alone, because some scripts update their
         * budgets when they are asked for it.
         */
        internal fun of(script: BotScript) = ScriptSnapshot(scriptName(script), status(script), script.lastStartedAt)

        private fun status(script: BotScript) = when {
            script.isIdle() -> ScriptStatus.IDLE
            script.isRunning() -> ScriptStatus.RUNNING
            script.isPaused() -> ScriptStatus.PAUSED
            script.isTerminated() -> ScriptStatus.TERMINATED
            else -> ScriptStatus.FINISHED
        }
    }
}

/**
 * Where a script is in its life.
 *
 * @author cbartram
 */
enum class ScriptStatus {

    /**
     * It has not started yet.
     */
    IDLE,

    /**
     * It is running now.
     */
    RUNNING,

    /**
     * It was interrupted, and carries on when it is at the top of the stack again.
     */
    PAUSED,

    /**
     * It was stopped for good, and leaves the stack when it is at the top.
     */
    TERMINATED,

    /**
     * It is done, and leaves the stack when it is at the top.
     */
    FINISHED
}

/**
 * The items one bot is trying to get, by the kind of want. An item can be wanted in more than one way. The lists are
 * ordered by item id, [supplies] by skill first.
 *
 * @property explicit Saved targets that the bot restocks forever.
 * @property temporary Wants that end as soon as the bot owns enough.
 * @property activity Stock that an activity needs. The bot drops it when it expires.
 * @property toolUpgrades Better tools the bot wants to buy. It drops them when they expire.
 * @property supplies What the bot keeps in stock for the skills it trains. It drops them when they expire.
 * @author cbartram
 */
data class BotWantsSnapshot(val explicit: List<WantedItemSnapshot>,
                            val temporary: List<WantedItemSnapshot>,
                            val activity: List<StockTargetSnapshot>,
                            val toolUpgrades: List<ToolUpgradeSnapshot>,
                            val supplies: List<StockTargetSnapshot>) {
    companion object {

        /**
         * Copies what [bot] wants. Game thread only.
         */
        fun of(bot: Bot): BotWantsSnapshot {
            val preferences = bot.preferences
            return BotWantsSnapshot(
                explicit = ImmutableList.copyOf(preferences.explicitWantedItemTargets.map { (id, target) ->
                    WantedItemSnapshot(id, itemName(id), target)
                }.sortedBy { it.id }),
                temporary = ImmutableList.copyOf(preferences.temporaryWantedItems.asSequence().map {
                    WantedItemSnapshot(it.id, itemName(it.id), it.target)
                }.sortedBy { it.id }.iterator()),
                activity = ImmutableList.copyOf(BotTradeIntentions.recordedSupplyPlans(bot).map {
                    StockTargetSnapshot(it.itemId, itemName(it.itemId), it.minimum, it.target,
                        Instant.ofEpochMilli(it.expires))
                }),
                toolUpgrades = ImmutableList.copyOf(BotTradeIntentions.recordedToolUpgrades(bot).map { plan ->
                    ToolUpgradeSnapshot(plan.itemId, itemName(plan.itemId),
                        ImmutableList.copyOf(plan.satisfying.map { itemName(it) }), plan.fallback?.let { itemName(it) },
                        Instant.ofEpochMilli(plan.expires))
                }),
                supplies = ImmutableList.copyOf(bot.memory.supplies.plans().flatMap { plan ->
                    plan.items.entries.sortedBy { it.key }.map { (id, stock) ->
                        StockTargetSnapshot(id, itemName(id), stock.minimum, stock.target,
                            Instant.ofEpochMilli(plan.expiresAt), skillName(plan.skill))
                    }
                }))
        }
    }
}

/**
 * An item a bot wants until it owns enough.
 *
 * @property target How many it wants to own.
 * @author cbartram
 */
data class WantedItemSnapshot(val id: Int, val name: String, val target: Int)

/**
 * An item a bot wants in stock for a while.
 *
 * @property minimum The least it needs to own to start working.
 * @property target How many it wants to own.
 * @property expires When it drops the want.
 * @property skill The skill the stock is for, or `null` for the stock of an activity.
 * @author cbartram
 */
data class StockTargetSnapshot(val id: Int,
                               val name: String,
                               val minimum: Int,
                               val target: Int,
                               val expires: Instant,
                               val skill: String? = null)

/**
 * A better tool a bot wants.
 *
 * @property satisfying The tools that end the search, best first. The wanted one is the last.
 * @property fallback The owned tool the bot keeps until then, or `null` when it has none.
 * @property expires When it drops the want.
 * @author cbartram
 */
data class ToolUpgradeSnapshot(val id: Int,
                               val name: String,
                               val satisfying: List<String>,
                               val fallback: String?,
                               val expires: Instant)

/**
 * What one bot is working toward.
 *
 * @property ambition What the account is for, or `null` when it has none.
 * @property aim The next level it is going for, or `null` when it has none.
 * @author cbartram
 */
data class BotGoalsSnapshot(val ambition: AmbitionSnapshot?, val aim: AimSnapshot?) {
    companion object {

        /**
         * Copies the goals of [bot]. Game thread only.
         */
        fun of(bot: Bot): BotGoalsSnapshot = of(bot.memory.goals, bot.skills, bot.combatLevel)

        /**
         * Copies the goals of a bot with these skills.
         */
        internal fun of(goals: BotGoalsMemory, skills: SkillSet, combatLevel: Int): BotGoalsSnapshot {
            return BotGoalsSnapshot(
                ambition = goals.ambitionKind()?.let { kind ->
                    AmbitionSnapshot(kind.name, skillName(goals.ambitionSkill()), when (kind) {
                        BotGoalsMemory.Kind.SKILL -> skills.getSkill(goals.ambitionSkill()).staticLevel
                        BotGoalsMemory.Kind.COMBAT -> combatLevel
                        BotGoalsMemory.Kind.TOTAL -> totalLevel(skills)
                        BotGoalsMemory.Kind.BUILD -> null
                    }, goals.ambitionTarget().takeIf { it > 0 })
                },
                aim = if (goals.hasAim()) {
                    AimSnapshot(Skill.getName(goals.aimSkill()), skills.getSkill(goals.aimSkill()).staticLevel,
                        goals.aimTarget(), goals.aimReason(), goals.progress())
                } else null)
        }
    }
}

/**
 * The long goal of a bot.
 *
 * @property kind `SKILL` for a level in one skill, `BUILD` for a finished PK build, `COMBAT` for a combat level or
 * `TOTAL` for a total level.
 * @property skill The skill of a `SKILL` ambition, otherwise `null`.
 * @property level How far the bot is now, as the same kind of level as [target]. `null` for a build.
 * @property target The level it is going for. `null` for a build.
 * @author cbartram
 */
data class AmbitionSnapshot(val kind: String, val skill: String?, val level: Int?, val target: Int?)

/**
 * The near goal of a bot.
 *
 * @property level The level it has now, without boosts or drains.
 * @property target The level it is going for.
 * @property reason What that level unlocks, or `null` when the bot has no reason.
 * @property progress How much of the experience it has gained since it set the aim, from 0.0 to 1.0.
 * @author cbartram
 */
data class AimSnapshot(val skill: String, val level: Int, val target: Int, val reason: String?, val progress: Double)

/**
 * What one bot remembers and feels. The lists hold at most as much as the dashboard shows, and the numbers are rounded
 * like those of the developer item.
 *
 * @property memory The lines that the developer item shows under "View memory", without the last one. That one is the
 * mood, which is in [emotions]. `null` in the live stream, see [BotDetailSnapshot.forStream].
 * @property emotions How likely the bot is to feel each emotion, by its name. 0.0 or less is never and 1.0 or more
 * always. Empty for a bot that is offline.
 * @property diary The finished sessions, oldest first. The one the bot is in is the [BotDoingSnapshot.activity].
 * @property outlook How things have been going lately.
 * @property people Who the bot knows, starting with the one it feels most about.
 * @property peopleKnown How many people it knows, also those that [people] has no room for.
 * @property monsters The monsters it has fought, starting with those that killed it most often.
 * @property monstersKnown How many kinds of monsters it knows.
 * @property places The places it knows, starting with the one it remembers best.
 * @property placesKnown How many places it knows.
 * @property self What it knows of its own past.
 * @property hours When it usually plays, or `null` while it has no hours.
 * @author cbartram
 */
data class BotMindSnapshot(val memory: List<String>?,
                           val emotions: Map<String, Double>,
                           val diary: List<DiarySessionSnapshot>,
                           val outlook: OutlookSnapshot,
                           val people: List<PersonSnapshot>,
                           val peopleKnown: Int,
                           val monsters: List<MonsterSnapshot>,
                           val monstersKnown: Int,
                           val places: List<PlaceSnapshot>,
                           val placesKnown: Int,
                           val self: SelfSnapshot,
                           val hours: HoursSnapshot?) {
    companion object {

        /**
         * The most sessions in a snapshot, which is as many as the most intelligent bot remembers.
         */
        const val MOST_SESSIONS = 32

        /**
         * The most people in a snapshot.
         */
        const val MOST_PEOPLE = 20

        /**
         * The most kinds of monsters in a snapshot.
         */
        const val MOST_MONSTERS = 20

        /**
         * The most bosses in a snapshot.
         */
        const val MOST_BOSSES = 20

        /**
         * The most places in a snapshot.
         */
        const val MOST_PLACES = 12

        /**
         * Copies the mind of [bot]. Game thread only.
         */
        fun of(bot: Bot): BotMindSnapshot {
            val emotions = ImmutableMap.builder<String, Double>()
            EmotionType.entries.forEach { emotions.put(it.name, bot.emotions.score(it)) }
            return of(bot.memory, emotions.build())
        }

        /**
         * Copies a memory.
         *
         * @param emotions The scores of the emotions, which are not a part of it. Empty for a bot that is offline.
         */
        internal fun of(memory: BotMemory, emotions: Map<String, Double>): BotMindSnapshot {
            val people = memory.people.known()
            val monsters = memory.knowHow.monsters()
            val places = memory.places.known()
            return BotMindSnapshot(
                memory = ImmutableList.copyOf(memory.describe()),
                emotions = emotions,
                diary = ImmutableList.copyOf(memory.diary.sessions().takeLast(MOST_SESSIONS).map {
                    DiarySessionSnapshot.of(it)
                }),
                outlook = OutlookSnapshot.of(memory.outlook),
                people = ImmutableList.copyOf(people.take(MOST_PEOPLE).map { PersonSnapshot.of(it) }),
                peopleKnown = people.size,
                monsters = ImmutableList.copyOf(monsters.sortedByDescending { it.deaths }.take(MOST_MONSTERS).map {
                    MonsterSnapshot.of(it, memory.knowHow.respect(it.kind))
                }),
                monstersKnown = monsters.size,
                places = ImmutableList.copyOf(places.take(MOST_PLACES).map { PlaceSnapshot.of(it) }),
                placesKnown = places.size,
                self = SelfSnapshot.of(memory.self),
                hours = memory.hours.hours()?.let {
                    HoursSnapshot(it.from, it.until, it.weekendFrom, it.weekendUntil)
                })
        }
    }
}

/**
 * One finished session in a bot's diary.
 *
 * @property activity What the bot chose to do. Most are a `BotActivity`, but errands such as `FOOD_BULK` have sessions
 * of their own.
 * @property skill The skill it was about, or `null` when it was about none.
 * @property ended When it ended.
 * @property minutes How many minutes the bot spent online in it.
 * @property experience The experience it gained in all skills together.
 * @property levels The levels it gained in all skills together.
 * @property coins How much its wealth changed.
 * @property kills The players it killed.
 * @property deaths The times it died.
 * @property went How it went for the bot, from -1.0 to 1.0.
 * @author cbartram
 */
data class DiarySessionSnapshot(val activity: String,
                                val skill: String?,
                                val ended: Instant,
                                val minutes: Int,
                                val experience: Long,
                                val levels: Int,
                                val coins: Long,
                                val kills: Int,
                                val deaths: Int,
                                val went: Double) {
    companion object {
        internal fun of(session: BotDiaryMemory.Finished) = DiarySessionSnapshot(session.activity,
            skillName(session.skill), Instant.ofEpochMilli(session.endedReal), session.minutes, session.experience,
            session.levels, session.coins, session.kills, session.deaths, rounded(session.went))
    }
}

/**
 * How things have been going for a bot, which is the part of its emotions that lasts about a day.
 *
 * @property leans How far each emotion leans, by its name, from -1.0 (far less of it than usual) to 1.0 (far more). The
 * scores in [BotMindSnapshot.emotions] already include it.
 * @property run `BAD`, `FAIR` or `GOOD`.
 * @property events What happened to it in the last two days that it can still name, oldest first.
 * @author cbartram
 */
data class OutlookSnapshot(val leans: Map<String, Double>, val run: String, val events: List<OutlookEventSnapshot>) {
    companion object {
        internal fun of(outlook: BotOutlookMemory): OutlookSnapshot {
            val leans = ImmutableMap.builder<String, Double>()
            EmotionType.entries.forEach { leans.put(it.name, rounded(outlook.of(it))) }
            return OutlookSnapshot(leans.build(), outlook.run().name, ImmutableList.copyOf(outlook.lately().map {
                OutlookEventSnapshot(it.what.name, Instant.ofEpochMilli(it.atReal))
            }))
        }
    }
}

/**
 * Something that happened to a bot and stays with it.
 *
 * @property event A `BotOutlookMemory.Event`.
 * @author cbartram
 */
data class OutlookEventSnapshot(val event: String, val time: Instant)

/**
 * How a bot feels about one person, who can be a bot or a real player.
 *
 * @property name Their username.
 * @property feeling From 0.0 (strong dislike) over 0.5 (neutral) to 1.0 (strong approval).
 * @property grudge The grudge it bears them, from 0.0 to 1.0.
 * @property deep Whether that grudge lasts for months instead of a week.
 * @property liking How much it likes them, from 0.0 to 1.0.
 * @property last The last thing that happened between them, as a `BotPeopleMemory.Event`, or `null`.
 * @property playedSinceMillis How much time **the bot has spent online** since then, or `null` without a [last] event.
 * This clock stands still while the bot is logged out.
 * @author cbartram
 */
data class PersonSnapshot(val name: String,
                          val feeling: Double,
                          val grudge: Double,
                          val deep: Boolean,
                          val liking: Double,
                          val last: String?,
                          val playedSinceMillis: Long?) {
    companion object {
        internal fun of(person: BotPeopleMemory.Known) = PersonSnapshot(person.name, rounded(person.feeling),
            rounded(person.grudge), person.deep, rounded(person.liking), person.last?.name,
            person.sinceLast.takeIf { it >= 0 })
    }
}

/**
 * What a bot knows about one kind of monster.
 *
 * @property level Its combat level.
 * @property biggestHit The biggest hit one has dealt the bot, or 0 if none has hurt it.
 * @property style How it usually attacks, `MELEE`, `MAGIC` or `RANGED`, or `null` while the bot cannot tell.
 * @property kills How many the bot has killed.
 * @property deaths How many times one has killed the bot.
 * @property respect How wary the bot is of it since it died to one, from 0.0 to 1.0.
 * @author cbartram
 */
data class MonsterSnapshot(val name: String,
                           val level: Int,
                           val biggestHit: Int,
                           val style: String?,
                           val kills: Int,
                           val deaths: Int,
                           val respect: Double) {
    companion object {
        internal fun of(seen: BotKnowHowMemory.Seen, respect: Double) = MonsterSnapshot(seen.kind.name, seen.kind.level,
            seen.biggestHit, seen.style?.name, seen.kills, seen.deaths, rounded(respect))
    }
}

/**
 * What a bot remembers of one place.
 *
 * @property name The name of the zone or subzone.
 * @property familiarity How well it knows the place, from 0.0 to 1.0.
 * @property danger How dangerous it finds the place, from 0.0 to 1.0.
 * @property avoided Whether it stays away because of that.
 * @property crowding How crowded it last found each `BotPlacesMemory.Resource` there, from 0.0 to 1.0. One that it did
 * not find crowded lately is left out.
 * @author cbartram
 */
data class PlaceSnapshot(val name: String,
                         val familiarity: Double,
                         val danger: Double,
                         val avoided: Boolean,
                         val crowding: Map<String, Double>) {
    companion object {
        internal fun of(place: BotPlacesMemory.Known): PlaceSnapshot {
            val crowding = ImmutableMap.builder<String, Double>()
            place.crowding.forEach { (resource, crowded) -> crowding.put(resource.name, rounded(crowded)) }
            return PlaceSnapshot(place.name, rounded(place.familiarity), rounded(place.danger), place.avoided,
                crowding.build())
        }
    }
}

/**
 * What a bot knows of its own past.
 *
 * @property counts Its lifetime counts, by the name of the `BotSelfMemory.Count`. One that is 0 is left out.
 * @property bossKills How often it has killed each boss, by the name of the boss, with the most killed first.
 * @property bossesKnown How many bosses it has killed.
 * @property richest The most it has been seen to be worth, or `null` before anybody looked.
 * @property moments The moments it would tell somebody about, oldest first.
 * @property bestDrop Its best drop ever, which can have left the [moments], or `null` when it never had one.
 * @author cbartram
 */
data class SelfSnapshot(val counts: Map<String, Long>,
                        val bossKills: Map<String, Long>,
                        val bossesKnown: Int,
                        val richest: Long?,
                        val moments: List<MomentSnapshot>,
                        val bestDrop: MomentSnapshot?) {
    companion object {
        internal fun of(self: BotSelfMemory): SelfSnapshot {
            val counts = ImmutableMap.builder<String, Long>()
            BotSelfMemory.Count.entries.forEach { count ->
                self.count(count).takeIf { it > 0 }?.let { counts.put(count.name, it) }
            }
            // The map is ordered, which keeps the order on the way to the browser.
            val bossKills = ImmutableMap.builder<String, Long>()
            self.bossKills().entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }
                .thenBy { it.key }).take(BotMindSnapshot.MOST_BOSSES).forEach { (boss, kills) ->
                bossKills.put(boss, kills)
            }
            return SelfSnapshot(counts.build(), bossKills.build(), self.bossKills().size,
                self.richest().takeIf { it > 0 },
                ImmutableList.copyOf(self.moments().map { MomentSnapshot.of(it) }),
                self.best(BotSelfMemory.Moment.DROP)?.let { MomentSnapshot.of(it) })
        }
    }
}

/**
 * One moment a bot remembers.
 *
 * @property kind A `BotSelfMemory.Moment`.
 * @property name The player or monster it was about, or `null`.
 * @property id The item of a drop, otherwise `null`.
 * @property item The name of that item.
 * @property size What a drop was worth, or the round number that was reached, or `null`.
 * @author cbartram
 */
data class MomentSnapshot(val kind: String,
                          val time: Instant,
                          val name: String?,
                          val id: Int?,
                          val item: String?,
                          val size: Long?) {
    companion object {
        internal fun of(moment: BotSelfMemory.Milestone): MomentSnapshot {
            val id = moment.item.takeIf { it > 0 }
            return MomentSnapshot(moment.what.name, Instant.ofEpochMilli(moment.atReal), moment.name, id,
                id?.let { savedItemName(it) }, moment.size.takeIf { it > 0 })
        }
    }
}

/**
 * When a bot usually plays, in minutes after midnight in the server's time zone. A time can be below 0 or above 1440,
 * which is on the day before or after.
 *
 * @property from When it starts on a weekday.
 * @property until When it stops on a night from Sunday to Thursday.
 * @property weekendFrom When it starts on a Saturday or a Sunday.
 * @property weekendUntil When it stops on a Friday or a Saturday night.
 * @author cbartram
 */
data class HoursSnapshot(val from: Int, val until: Int, val weekendFrom: Int, val weekendUntil: Int)

/**
 * What one bot did lately. Every list starts with the oldest.
 *
 * @property log The last lines of its decision log.
 * @property chat The last messages it sent. The ones it receives are not recorded.
 * @property acquisitions The last notable items it got.
 * @author cbartram
 */
data class BotRecentSnapshot(val log: List<LogLineSnapshot>,
                             val chat: List<ChatMessageSnapshot>,
                             val acquisitions: List<AcquisitionSnapshot>) {
    companion object {

        /**
         * Copies what [bot] did lately. Game thread only.
         */
        fun of(bot: Bot) = BotRecentSnapshot(
            log = ImmutableList.copyOf(bot.logManager.recentEntries().map {
                LogLineSnapshot(it.id, it.timestamp, it.text)
            }),
            chat = ImmutableList.copyOf(bot.logManager.recentMessages().map {
                ChatMessageSnapshot(it.timestamp, it.type.name, it.text, it.recipient)
            }),
            acquisitions = ImmutableList.copyOf(BotItemAcquisitionLog.recent(bot).map {
                AcquisitionSnapshot(it.timestamp, it.itemId, itemName(it.itemId), it.amount, it.source)
            }))
    }
}

/**
 * One line of a bot's decision log.
 *
 * @property id The line's number, which goes up by one with every line the bot logs. It starts again at 1 when the bot
 * logs in, and lines that are missing between two numbers were dropped before anybody read them.
 * @author cbartram
 */
data class LogLineSnapshot(val id: Long, val time: Instant, val text: String)

/**
 * One message a bot sent.
 *
 * @property channel `CHAT` for public chat, `PM` for a private message or `GENERIC` for a notice to one player.
 * @property recipient Who it was sent to, or `null` when it was not sent to one player.
 * @author cbartram
 */
data class ChatMessageSnapshot(val time: Instant, val channel: String, val text: String, val recipient: String?)

/**
 * One notable item a bot got.
 *
 * @property id The item as it arrived, so a bank note has the note's id.
 * @property source Where it came from, such as `TRADE partner=bob`.
 * @author cbartram
 */
data class AcquisitionSnapshot(val time: Instant, val id: Int, val name: String, val amount: Int, val source: String)

/**
 * The script's class name. An anonymous script has none, so it goes by the class that declares it, such as
 * `MinigameCoordinator`.
 */
internal fun scriptName(script: BotScript): String =
    scriptName(script.javaClass.name)

/**
 * The same for the full name of a script's class.
 */
internal fun scriptName(className: String): String {
    val name = className.substringAfterLast('.')
    // The compiler numbers anonymous classes.
    return name.substringAfterLast('$').takeUnless { it.isEmpty() || it[0].isDigit() } ?: name.substringBefore('$')
}

/**
 * The levels in all skills together, without boosts or drains.
 */
internal fun totalLevel(skills: SkillSet): Int = skills.sumOf { it.staticLevel }

internal fun skillName(skill: Int): String? = Skill.NAMES.getOrNull(skill)

private fun itemName(id: Int): String = ItemDefinition.ALL.retrieve(id).name

/**
 * The name of an item from a bot's save, which can be older than the item definitions.
 */
private fun savedItemName(id: Int): String =
    if (ItemDefinition.isIdValid(id)) ItemDefinition.ALL.get(id).map { it.name }.orElse("Item $id") else "Item $id"

/**
 * Rounds to three decimals, as the lines of `BotMemory.describe()` do.
 */
internal fun rounded(value: Double): Double = Math.round(value * 1_000.0) / 1_000.0
