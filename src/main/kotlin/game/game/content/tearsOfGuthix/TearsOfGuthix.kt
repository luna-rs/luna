package game.content.tearsOfGuthix

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.predef.*
import api.predef.ext.*
import game.content.darkness.DarkArea
import game.content.darkness.DarknessController
import game.content.quests.Quest
import game.content.quests.QuestGates
import game.content.tearsOfGuthix.TearStreams.Stream
import game.player.Sound
import game.skill.agility.AgilityAction
import game.skill.agility.AgilityApproach
import game.skill.agility.AgilityStep
import game.skill.agility.AgilityWalk
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.PlayerModelAnimation
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.overlay.WalkableInterface
import io.luna.game.model.mob.varp.PersistentVarp
import io.luna.game.model.mob.varp.Varbit
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The Tears of Guthix: once a week Juna lets a player with new adventures to tell into her cave, for a tick per quest
 * point. Blue tears fill the bowl and green tears empty it, and drinking what is left gives experience in the
 * player's weakest skill.
 *
 * @author TheLining
 */
object TearsOfGuthix {

    /**
     * Juna, lying across the way into the cave, and the NPC whose chathead she talks with.
     */
    const val JUNA = 6657
    const val JUNA_HEAD = 2023
    val JUNA_POSITION = Position(3252, 9516, 2)

    /**
     * A weeping wall.
     */
    const val WEEPING_WALL = 6660

    /**
     * The stone bowl Juna keeps for the player.
     */
    const val BOWL = 4704

    /**
     * The tile west of Juna's tail, and the tile east of it inside the cave.
     */
    val OUTSIDE = Position(3251, 9517, 2)
    val INSIDE = Position(3253, 9517, 2)
    private val CAVE = Area.of(3253, 9514, 3261, 9520, 2)

    /**
     * The days between two visits.
     */
    const val DAYS_BETWEEN_VISITS = 7

    /**
     * The experience, over all skills, that counts as new adventures when no quest point was gained.
     */
    const val EXPERIENCE_BETWEEN_VISITS = 100_000

    /**
     * The fewest quest points a player can hold after the Tears of Guthix quest: 43 to start it and 1 for finishing.
     */
    // TODO Tears of Guthix: drop this floor once the quest exists and every player in the cave has earned it.
    const val FEWEST_QUEST_POINTS = 44

    /**
     * The most tears the bowl's counter can show.
     */
    private const val MOST_TEARS = 511

    /**
     * The time bar and tear count on the cave's overlay.
     */
    private const val OVERLAY = 3279
    private const val TIME_VARBIT = 454
    private const val TEARS_VARBIT = 455
    private const val TIME_BAR_STEPS = 10

    /**
     * Standing, walking and running with the bowl, holding it to a wall, and drinking from it.
     */
    private val BOWL_STANCE = PlayerModelAnimation.Builder()
        .setStandingId(2040)
        .setWalkingId(2041)
        .setRunningId(2042)
        .build()
    private const val HOLD_TO_WALL = 2043
    private const val DRINK = 2045

    /**
     * Juna lifting her tail out of the way and laying it back.
     */
    private const val JUNA_LIFTS_TAIL = 2055

    /**
     * The skill that gets the experience when several are level, in order.
     */
    private val TIE_ORDER = listOf(Skill.COOKING, Skill.CRAFTING, Skill.FIREMAKING, Skill.FISHING, Skill.MAGIC,
        Skill.MINING, Skill.PRAYER, Skill.RANGED, Skill.RUNECRAFTING, Skill.SMITHING, Skill.WOODCUTTING, Skill.AGILITY,
        Skill.HERBLORE, Skill.FLETCHING, Skill.THIEVING, Skill.SLAYER, Skill.ATTACK, Skill.DEFENCE, Skill.STRENGTH,
        Skill.HITPOINTS, Skill.FARMING)

    /**
     * What a player feels when the tears strengthen each skill.
     */
    private val FEELINGS = mapOf(
        Skill.ATTACK to "You feel a brief surge of aggression!",
        Skill.STRENGTH to "Your muscles bulge!",
        Skill.DEFENCE to "You feel very defensive!",
        Skill.RANGED to "Your aim improves.",
        Skill.PRAYER to "You suddenly feel very close to the gods.",
        Skill.MAGIC to "You feel magical power coursing through your body.",
        Skill.HITPOINTS to "You feel more healthy.",
        Skill.AGILITY to "You feel very nimble.",
        Skill.HERBLORE to "You gain a deep understanding of all kinds of strange plants.",
        Skill.THIEVING to "You feel your respect for others' property slipping away.",
        Skill.CRAFTING to "Your fingers feel nimble and suited to delicate work.",
        Skill.FLETCHING to "You gain a deep understanding of wooden sticks.",
        Skill.MINING to "You gain a deep understanding of the stones of the earth.",
        Skill.SMITHING to "You gain a deep understanding of metal.",
        Skill.FISHING to "You gain a deep understanding of the creatures of the sea.",
        Skill.COOKING to "You have a brief urge to cook some food.",
        Skill.FIREMAKING to "You have a brief urge to set light to something!",
        Skill.WOODCUTTING to "You gain a deep understanding of the trees in the forest.",
        Skill.RUNECRAFTING to "You gain a deep understanding of runes.",
        Skill.SLAYER to "You gain a deep understanding of many strange creatures.",
        Skill.FARMING to "You gain a deep understanding of the cycles of nature.")

    /**
     * When the player last drank the tears, in milliseconds since the epoch, or 0 if they never have.
     */
    var Player.tearsLastDrunk by Attr.long().persist("tog_last_drunk")

    /**
     * The player's experience over all skills, and their quest points, when they last drank the tears.
     */
    var Player.tearsExperienceThen by Attr.double().persist("tog_experience_then")
    var Player.tearsQuestPointsThen by Attr.int().persist("tog_quest_points_then")

    /**
     * How many of her own stories Juna has told the player.
     */
    var Player.junaStoriesHeard by Attr.int().persist("tog_juna_stories")

    /**
     * Registers the saved visit attributes before any player profile is loaded.
     */
    fun initialize() = Unit

    /**
     * The players collecting tears. The streams only move while someone is in the cave.
     */
    private val collectors = HashSet<Player>()

    /**
     * The overlay with the time bar and the bowl.
     *
     * @author TheLining
     */
    class TearsOverlay : WalkableInterface(OVERLAY)

    /**
     * [plr]'s time in the cave, or `null` when they aren't collecting tears.
     */
    fun session(plr: Player): TearsController? = plr.controllers.primary as? TearsController

    /**
     * Whether Juna guards the tears from [plr] under the world's quest settings.
     */
    fun mayPlay(plr: Player): Boolean = QuestGates.passes(plr, Quest.TEARS_OF_GUTHIX)

    /**
     * Whether [plr] is holding something. The bowl takes both hands.
     */
    fun handsFull(plr: Player): Boolean =
        plr.equipment.occupied(Equipment.WEAPON) || plr.equipment.occupied(Equipment.SHIELD)

    /**
     * The whole days [plr] still has to wait before Juna lets them in again.
     */
    fun daysToWait(plr: Player): Int {
        if (plr.tearsLastDrunk == 0L) return 0
        val wait = TimeUnit.DAYS.toMillis(DAYS_BETWEEN_VISITS.toLong()) - (System.currentTimeMillis() - plr.tearsLastDrunk)
        return if (wait <= 0) 0 else ceil(wait / TimeUnit.DAYS.toMillis(1).toDouble()).toInt()
    }

    /**
     * The experience [plr] still has to gain before they have new adventures to tell, when no quest point does it.
     */
    fun experienceToGain(plr: Player): Long =
        max(0L, ceil(plr.tearsExperienceThen + EXPERIENCE_BETWEEN_VISITS - totalExperience(plr)).toLong())

    /**
     * Whether [plr] has gained a quest point or enough experience since they last drank the tears.
     */
    fun hasNewAdventures(plr: Player): Boolean =
        plr.tearsLastDrunk == 0L || questPoints(plr) > plr.tearsQuestPointsThen || experienceToGain(plr) == 0L

    /**
     * Checks that a fresh visit can start, including after the conversation or walk to Juna.
     */
    fun eligible(plr: Player): Boolean {
        val controller = plr.controllers.primary
        return plr.state == EntityState.ACTIVE && plr.isAlive &&
            (controller is DarknessController || controller.javaClass == PlayerController::class.java) &&
            mayPlay(plr) && daysToWait(plr) == 0 && hasNewAdventures(plr)
    }

    private fun questPoints(plr: Player): Int = plr.varpManager.getValue(PersistentVarp.QUEST_POINTS)

    private fun totalExperience(plr: Player): Double = plr.skills.sumOf { it.experience }

    private fun juna() = world.objects.findAll(JUNA_POSITION).filter { it.id == JUNA }.findFirst().orElse(null)

    /**
     * Hands [plr] the bowl and walks them under Juna's tail into the cave.
     */
    fun enter(plr: Player) {
        val pass = pass@{
            if (plr.isLocked || plr.position != OUTSIDE || !eligible(plr) || handsFull(plr)) return@pass
            val session = TearsController(plr, max(questPoints(plr), FEWEST_QUEST_POINTS))
            val walk = BowlWalk(plr, session, listOf(AgilityStep(INSIDE, 2, walkingAnimation = AgilityWalk.NORMAL)),
                start = {
                    plr.controllers.register(session)
                    plr.equipment.set(Equipment.WEAPON, Item(BOWL))
                    plr.model = BOWL_STANCE
                    juna()?.animate(JUNA_LIFTS_TAIL)
                }) { begin(plr, session) }
            walk.onCancel = { abandon(plr, session) }
            plr.submitAction(walk)
        }
        if (plr.position == OUTSIDE) pass() else plr.submitAction(AgilityApproach(plr, OUTSIDE) { pass() })
    }

    /**
     * Starts [plr]'s time in the cave: a tick for every quest point.
     */
    private fun begin(plr: Player, session: TearsController) {
        if (session(plr) !== session || plr.position != INSIDE) return
        session.entering = false
        plr.model = BOWL_STANCE
        plr.overlays.open(TearsOverlay())
        collectors += plr
        show(plr, session)
    }

    /**
     * Holds [plr]'s bowl to the weeping wall on [position].
     */
    fun collect(plr: Player, position: Position) {
        val session = session(plr) ?: return
        val wall = TearStreams.wallAt(position) ?: return
        val hold = hold@{
            if (session(plr) !== session || session.entering || session.leaving ||
                plr.position != wall.stand) return@hold
            session.wall = wall
            session.heldSince = world.currentTick
            plr.face(wall.position)
            plr.animation(Animation(HOLD_TO_WALL))
        }
        if (session.entering || session.leaving) return
        if (plr.position == wall.stand) hold() else plr.submitAction(AgilityApproach(plr, wall.stand) { hold() })
    }

    /**
     * Takes [plr]'s bowl away from the wall.
     */
    fun stopCollecting(plr: Player, session: TearsController) {
        session.wall = null
        plr.animation(Animation(-1))
    }

    /**
     * A tick of [plr]'s time in the cave.
     */
    fun process(plr: Player, session: TearsController) {
        if (session.ended) return
        if (!plr.isAlive) {
            depart(plr, session)
            return
        }
        if (session.entering) return
        if (session.leaving) {
            // The walk out was cut short, so start it again from where the player stands.
            if (!plr.isLocked) {
                session.leaving = false
                leave(plr, session)
            }
            return
        }
        if (plr.model != BOWL_STANCE) plr.model = BOWL_STANCE
        val wall = session.wall
        if (wall != null) {
            if (plr.position != wall.stand) {
                session.wall = null
            } else if (world.currentTick > session.heldSince) when (wall.stream) {
                Stream.BLUE -> {
                    session.tears = min(session.tears + 1, MOST_TEARS)
                    plr.playSound(Sound.COLLECT_GOOD_TEAR)
                }
                Stream.GREEN -> {
                    session.tears = max(session.tears - 1, 0)
                    plr.playSound(Sound.COLLECT_BAD_TEAR)
                }
                Stream.NONE -> Unit
            }
        }
        if (session.left > 0 && --session.left == 0) plr.sendMessage("Your time in the cave is up.")
        show(plr, session)
        if (session.left <= 0) leave(plr, session)
    }

    /**
     * Sends [plr] the time bar and tear count when either has changed.
     */
    private fun show(plr: Player, session: TearsController) {
        val time = ceil(TIME_BAR_STEPS * max(session.left, 0) / session.total.toDouble()).toInt()
        if (time != session.shownTime) {
            session.shownTime = time
            plr.sendVarbit(Varbit(TIME_VARBIT, time))
        }
        if (session.tears != session.shownTears) {
            session.shownTears = session.tears
            plr.sendVarbit(Varbit(TEARS_VARBIT, session.tears))
        }
    }

    /**
     * Walks [plr] back out past Juna, where they drink what is in the bowl.
     */
    fun leave(plr: Player, session: TearsController) {
        if (session.entering || session.leaving || session.ended || plr.isLocked) return
        session.leaving = true
        session.wall = null
        plr.overlays.closeWindows()
        val here = plr.position
        val steps = ArrayList<AgilityStep>()
        if (here != OUTSIDE) {
            if (here.y != INSIDE.y) {
                steps += AgilityStep(Position(here.x, INSIDE.y, 2), abs(here.y - INSIDE.y),
                    walkingAnimation = AgilityWalk.NORMAL)
            }
            if (here.x != INSIDE.x) {
                steps += AgilityStep(INSIDE, abs(here.x - INSIDE.x), walkingAnimation = AgilityWalk.NORMAL)
            }
            steps += AgilityStep(OUTSIDE, 2, walkingAnimation = AgilityWalk.NORMAL,
                begin = { juna()?.animate(JUNA_LIFTS_TAIL) })
        }
        steps += AgilityStep(OUTSIDE, 3, animation = DRINK, jump = true)
        plr.submitAction(BowlWalk(plr, session, steps) { drink(plr, session) })
    }

    /**
     * A walk under Juna's tail. Finishing after unlock lets the session set or remove its stance last.
     *
     * @author lare96
     */
    private class BowlWalk(private val plr: Player, private val session: TearsController, steps: List<AgilityStep>,
                           start: () -> Unit = {}, private val after: () -> Unit) :
        AgilityAction(plr, steps, null, start = start, valid = { !session.ended && plr.isAlive }) {

        private var arrived = false

        init {
            onSuccess = { arrived = true }
        }

        override fun onUnlock() {
            super.onUnlock()
            if (session.ended) takeBowl(plr)
            else if (arrived && plr.isAlive && TearsOfGuthix.session(plr) === session) after()
        }
    }

    /**
     * Gives [plr] the experience for the tears they brought out, and starts their week's wait.
     */
    private fun drink(plr: Player, session: TearsController) {
        if (session.ended || plr.position != OUTSIDE) return
        depart(plr, session)
        if (session.tears > 0) {
            val skill = TIE_ORDER.filter { trainable(plr, it) }.map { plr.skills.getSkill(it) }.minBy { it.experience }
            skill.addExperience(session.tears * experiencePerTear(skill.experience))
            FEELINGS[skill.id]?.let(plr::sendMessage)
        }
        plr.tearsLastDrunk = System.currentTimeMillis()
        plr.tearsExperienceThen = totalExperience(plr)
        plr.tearsQuestPointsThen = questPoints(plr)
    }

    /**
     * The experience one tear gives a skill that holds [experience], from 10 to 60.
     */
    fun experiencePerTear(experience: Double): Double = min(60.0, 10 + floor(experience / 27) / 10)

    /**
     * Whether [plr] has been taught [skill]. The tears don't strengthen a skill the player can't yet train.
     */
    private fun trainable(plr: Player, skill: Int): Boolean = when (skill) {
        Skill.HERBLORE -> QuestGates.passes(plr, Quest.DRUIDIC_RITUAL)
        Skill.RUNECRAFTING -> QuestGates.passes(plr, Quest.RUNE_MYSTERIES)
        else -> true
    }

    /**
     * Puts [plr] back outside the cave when a login session or entry walk is cut short.
     */
    fun abandon(plr: Player, session: TearsController) {
        if (session.ended) return
        end(plr, session)
        if (plr.isAlive) plr.move(OUTSIDE)
        restoreController(plr, session)
    }

    /**
     * Discards a visit after death or actual movement out of the cave.
     */
    fun depart(plr: Player, session: TearsController) {
        end(plr, session)
        restoreController(plr, session)
    }

    /**
     * The session owns the cave and, during a locked crossing, the passage under Juna's tail.
     */
    fun contains(position: Position, crossing: Boolean): Boolean =
        CAVE.contains(position) || crossing && position.z == OUTSIDE.z && position.y == OUTSIDE.y &&
            position.x in OUTSIDE.x..INSIDE.x

    /**
     * Takes back the bowl, the overlay and [plr]'s stance.
     */
    fun end(plr: Player, session: TearsController) {
        if (session.ended) return
        session.ended = true
        session.wall = null
        collectors -= plr
        takeBowl(plr)
        if (plr.overlays.getOverlay(TearsOverlay::class.java) != null) plr.overlays.closeWalkable()
        plr.sendVarbit(Varbit(TIME_VARBIT, 0))
        plr.sendVarbit(Varbit(TEARS_VARBIT, 0))
    }

    private fun takeBowl(plr: Player) {
        if (plr.equipment[Equipment.WEAPON]?.id == BOWL) plr.equipment.set(Equipment.WEAPON, null)
        if (plr.model == BOWL_STANCE) plr.model = PlayerModelAnimation.DEFAULT
    }

    /**
     * Hands [plr] back to the darkness of the chasm once [session] is over.
     */
    private fun restoreController(plr: Player, session: TearsController) {
        if (plr.controllers.primary !== session) return
        if (DarkArea.forPosition(plr.position) != null) {
            plr.controllers.register(DarknessController(plr))
        } else {
            plr.controllers.unregister()
        }
    }

    /**
     * Takes back a bowl that was saved in [plr]'s hand when the server stopped with them in the cave.
     */
    fun login(plr: Player) = takeBowl(plr)

    /**
     * Moves the streams while anyone is collecting tears.
     */
    fun tick() {
        collectors.removeIf { it.state != EntityState.ACTIVE || session(it) == null }
        if (collectors.isNotEmpty()) TearStreams.process()
    }
}
