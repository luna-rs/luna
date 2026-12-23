package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFetch
import api.bot.bank.BankFood
import api.bot.script.BotScript
import com.google.gson.JsonObject
import game.content.templeOfIkov.IkovDialogue
import game.content.templeOfIkov.IkovDungeon
import game.content.templeOfIkov.TempleOfIkov as Quest
import io.luna.game.model.Position
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.dialogue.DialogueInterface
import io.luna.game.model.mob.overlay.StandardInterface
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Completes Temple of Ikov through the normal dungeon, combat and dialogue interactions.
 *
 * @author lare96
 */
class TempleOfIkovBotScript(bot: Bot, private val data: Data = Data()) : BotScript(bot) {
    companion object {
        private val inn = Position(2573, 3321)
        private val house = Position(3176, 3476)
        private val winelda = Position(2656, 9875)
        private val guardian = Position(2638, 9901)
        private val bows = listOf(857, 855, 861, 859)
        private val ordinaryArrows = listOf(892, 890, 888, 886, 884, 882)
        private val food = BankFood.Budget(minimumBiteHealing = 5, requiredHealing = 60)
        private var Bot.ikovRetryAt by Attr.long().persist("ikov_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            val stage = Quest.stage(bot)
            return !Quest.completed(bot) && ActionSafety.NON_COMBAT.allows(bot) && !bot.overlays.hasWindow() &&
                System.currentTimeMillis() >= bot.ikovRetryAt &&
                (stage != Quest.NOT_STARTED ||
                    bot.position.isWithinDistance(inn, 35) && bot.skill(Skill.THIEVING).staticLevel >= Quest.THIEVING_LEVEL &&
                        bot.skill(Skill.RANGED).staticLevel >= Quest.RANGED_LEVEL && bows.any { IkovDialogue.owns(bot, it) } &&
                        (IkovDialogue.crossingPaid(bot) || bot.inventory.computeAmountForId(IkovDialogue.LIMPWURT_ROOTS) +
                            bot.bank.computeAmountForId(IkovDialogue.LIMPWURT_ROOTS) >= IkovDialogue.ROOT_FEE))
        }

        /**
         * Whether the bot helps the Guardians of Armadyl rather than Lucien. Its kindness decides, so every attempt
         * picks the same side. A bot that already has the staff keeps to Lucien, because the Guardians attack it.
         */
        fun helpsArmadyl(bot: Bot): Boolean = bot.personality.kindness >= 0.5 && !IkovDialogue.owns(bot, Quest.STAFF)
    }

    /**
     * Saves the route choice and deadline. The player varp determines the stage to resume.
     *
     * @author lare96
     */
    class Data(var helpArmadyl: Boolean = true) : QuestAttemptData(40 * 60_000L) {
        override fun load(data: JsonObject) {
            super.load(data)
            helpArmadyl = data.get("helpArmadyl").asBoolean
        }

        override fun save(data: JsonObject) {
            super.save(data)
            data.addProperty("helpArmadyl", helpArmadyl)
        }
    }

    private val actions = QuestBotActions(bot)
    private var objective = "start the quest"
    override val actionSafety = ActionSafety.COMBAT
    override val allowsCombatResponse = false
    var failure: String? = null
        private set

    override fun snapshot() = data

    override suspend fun run(): Boolean {
        if (Quest.completed(bot)) {
            rewardScroll()?.let { handler.widgets.clickCloseInterface(it) }
            return true
        }
        withTimeoutOrNull(data.deadline - System.currentTimeMillis()) {
            var stalls = 0
            while (!Quest.completed(bot) && actions.live() && awaitActionSafety()) {
                val before = Quest.stage(bot)
                if (step(before) || Quest.stage(bot) != before) stalls = 0
                else if (++stalls >= 3) break
                delay(600)
            }
        }
        if (Quest.completed(bot)) {
            rewardScroll()?.let { handler.widgets.clickCloseInterface(it) }
        } else {
            failure = "Could not $objective at ${bot.position}, quest stage ${Quest.stage(bot)}."
            bot.log("Temple of Ikov: $failure")
            bot.ikovRetryAt = System.currentTimeMillis() + 30 * 60_000L
        }
        return true
    }

    /**
     * This quest's reward scroll, if it is the open window. Most quests share the scroll's id, so it must also be the
     * window the Temple of Ikov content built.
     */
    private fun rewardScroll() = bot.overlays.getOverlay(StandardInterface::class.java)?.takeIf {
        it.id == 12140 && it.javaClass.enclosingClass == Quest::class.java
    }

    private suspend fun step(stage: Int): Boolean = when (stage) {
        Quest.NOT_STARTED -> {
            objective = "accept Lucien's commission"
            prepareSupplies() && actions.talk(Quest.LUCIEN_INN, inn, IkovDialogue.HERO, IkovDialogue.ACCEPT,
                playerSpeech = setOf("I am a mighty hero!")) {
                Quest.stage(bot) == Quest.STARTED
            }
        }
        Quest.STARTED -> {
            objective = "find and disarm the Chamber of Fear lever"
            pendantOfLucien() && enterTemple() && actions.click(IkovDungeon.TRAP_LEVER, IkovDungeon.trapLever, 2) &&
                actions.await { Quest.stage(bot) == Quest.TRAP_DISABLED }
        }
        Quest.TRAP_DISABLED -> {
            objective = "pull the disarmed lever"
            actions.click(IkovDungeon.TRAP_LEVER, IkovDungeon.trapLever) &&
                actions.await { Quest.stage(bot) == Quest.LEVER_PULLED }
        }
        Quest.LEVER_PULLED -> {
            objective = "defeat the Fire Warrior with ice arrows"
            fightWarrior()
        }
        Quest.WARRIOR_DEFEATED -> {
            objective = "ask Winelda about the lava"
            actions.talk(Quest.WINELDA, winelda, IkovDialogue.ASK_CROSSING) {
                Quest.stage(bot) == Quest.WINELDA_SPOKEN
            }
        }
        Quest.WINELDA_SPOKEN -> {
            objective = "bring Winelda her roots and cross the lava"
            (IkovDialogue.crossingPaid(bot) || supply(IkovDialogue.LIMPWURT_ROOTS, IkovDialogue.ROOT_FEE)) &&
                crossWithWinelda { Quest.stage(bot) == Quest.WINELDA_PAID }
        }
        Quest.WINELDA_PAID -> {
            if (IkovDialogue.owns(bot, Quest.STAFF)) data.helpArmadyl = false
            objective = if (data.helpArmadyl) "join the Guardians of Armadyl" else "take the staff to Lucien"
            if (data.helpArmadyl) joinArmadyl() else deliverStaff()
        }
        Quest.HELPING_ARMADYL -> {
            objective = "defeat Lucien while wearing the Armadyl pendant"
            armadylPendant() && exitTemple() && equipBow() && equipOrdinaryArrows() &&
                actions.fight(Quest.LUCIEN_HOUSE, house) { Quest.completed(bot) } &&
                actions.await { Quest.completed(bot) }
        }
        else -> false
    }

    private suspend fun prepareSupplies(): Boolean {
        if (!equipBow() || !IkovDialogue.crossingPaid(bot) &&
            !supply(IkovDialogue.LIMPWURT_ROOTS, IkovDialogue.ROOT_FEE)) return false
        return BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 1), allowed = actions::live) {
            healing(food)
        }.fetched
    }

    private suspend fun pendantOfLucien(): Boolean = ensurePendant(Quest.LUCIEN_PENDANT) {
        actions.talk(Quest.LUCIEN_INN, inn, IkovDialogue.LUCIEN_PENDANT) { actions.has(Quest.LUCIEN_PENDANT) }
    }

    private suspend fun armadylPendant(): Boolean = ensurePendant(Quest.ARMADYL_PENDANT) {
        enterGuardRoom() && talkGuardian(IkovDialogue.ARMADYL_PENDANT) { actions.has(Quest.ARMADYL_PENDANT) }
    }

    private suspend fun ensurePendant(id: Int, obtain: suspend () -> Boolean): Boolean {
        if (bot.equipment[Equipment.AMULET]?.id == id) return true
        return (supply(id) || obtain()) && handler.equipment.equip(id)
    }

    private suspend fun equipBow(): Boolean {
        if (bot.equipment[Equipment.WEAPON]?.id in bows) return true
        val bow = bows.firstOrNull { IkovDialogue.owns(bot, it) } ?: return false
        return supply(bow) && handler.equipment.equip(bow)
    }

    private fun arrowCount(): Int = bot.inventory.computeAmountForId(IkovDungeon.ICE_ARROW) +
        bot.equipment.computeAmountForId(IkovDungeon.ICE_ARROW)

    private suspend fun fightWarrior(): Boolean {
        if (!equipBow() || !gatherArrows(24) || !wearArrows()) return false
        if (Quest.stage(bot) != Quest.LEVER_PULLED) return true
        if (actions.npc(Quest.FIRE_WARRIOR, IkovDungeon.warriorSpawn) == null) {
            if (!actions.click(IkovDungeon.WARRIOR_DOOR, IkovDungeon.warriorDoor) ||
                !actions.await { actions.npc(Quest.FIRE_WARRIOR, IkovDungeon.warriorSpawn) != null }) return false
        }
        return actions.fight(Quest.FIRE_WARRIOR, IkovDungeon.warriorSpawn) {
            Quest.stage(bot) >= Quest.WARRIOR_DEFEATED || arrowCount() == 0
        } && actions.await(8_000) { Quest.stage(bot) >= Quest.WARRIOR_DEFEATED }
    }

    private suspend fun wearArrows(): Boolean {
        if (actions.has(IkovDungeon.ICE_ARROW)) handler.equipment.equip(IkovDungeon.ICE_ARROW)
        return bot.equipment.contains(IkovDungeon.ICE_ARROW)
    }

    private suspend fun equipOrdinaryArrows(): Boolean {
        if (bot.equipment[Equipment.AMMUNITION]?.id in ordinaryArrows) return true
        val arrows = ordinaryArrows.firstOrNull { actions.has(it) }
        return if (arrows == null) bot.equipment.contains(IkovDungeon.ICE_ARROW) else handler.equipment.equip(arrows)
    }

    private suspend fun gatherArrows(target: Int): Boolean {
        if (arrowCount() >= target) return true
        repeat(12) {
            for (chest in IkovDungeon.arrowChests) {
                if (Quest.stage(bot) != Quest.LEVER_PULLED) return false
                if (arrowCount() >= target) return true
                if (actions.objectAt(IkovDungeon.OPEN_CHEST, chest) == null) {
                    if (!actions.click(IkovDungeon.CLOSED_CHEST, chest) ||
                        !actions.await(5_000) { actions.objectAt(IkovDungeon.OPEN_CHEST, chest) != null }) return false
                }
                if (!actions.click(IkovDungeon.OPEN_CHEST, chest)) return false
                delay(1250)
                if (bot.overlays.has(DialogueInterface::class.java)) bot.output.sendContinueDialogue()
            }
        }
        return arrowCount() >= target
    }

    private suspend fun crossWithWinelda(done: () -> Boolean): Boolean = actions.talk(Quest.WINELDA, winelda,
        if (IkovDialogue.crossingPaid(bot)) IkovDialogue.CROSS_LAVA else IkovDialogue.PAY_ROOTS, done = done)

    private fun insideTemple() = bot.x in 2610..2760 && bot.y in 9730..9940 && bot.z == 0

    private suspend fun enterTemple(): Boolean =
        insideTemple() || actions.click(1754, IkovDungeon.eastLadder) && actions.await { insideTemple() }

    private suspend fun enterInnerTemple(): Boolean = actions.walk(IkovDialogue.wineldaLanding, 2) ||
        crossWithWinelda { bot.position.isWithinDistance(IkovDialogue.wineldaLanding, 1) }

    private fun inGuardRoom() = bot.z == 0 && bot.x in 2633..2652 && bot.y in 9893..9914

    private suspend fun enterGuardRoom(): Boolean = inGuardRoom() || enterInnerTemple() &&
        actions.click(IkovDungeon.SECRET_WALL, IkovDungeon.secretWall) && actions.await { inGuardRoom() }

    private suspend fun exitTemple(): Boolean =
        !insideTemple() || leaveGuardRoom() &&
            actions.click(1755, IkovDungeon.backLadder) && actions.await { bot.y < 6400 }

    private suspend fun leaveGuardRoom(): Boolean = !inGuardRoom() ||
        actions.click(IkovDungeon.SECRET_WALL, IkovDungeon.secretWall) && actions.await { !inGuardRoom() }

    private suspend fun talkGuardian(vararg options: String, done: () -> Boolean): Boolean =
        listOf(Quest.GUARDIAN_MALE, Quest.GUARDIAN_FEMALE).any {
            actions.talk(it, guardian, *options, textPages = setOf("The Guardian splashes holy water over you."), done = done)
        }

    private suspend fun joinArmadyl(): Boolean {
        if (!enterGuardRoom()) return false
        if (bot.equipment[Equipment.AMULET]?.id == Quest.LUCIEN_PENDANT &&
            !handler.equipment.unequip(Equipment.AMULET)) return false
        return talkGuardian(IkovDialogue.SEEK_STAFF, IkovDialogue.EXPLAIN_LUCIEN, IkovDialogue.BATH,
            IkovDialogue.HELP) { Quest.stage(bot) == Quest.HELPING_ARMADYL }
    }

    private suspend fun deliverStaff(): Boolean {
        if (!supply(Quest.STAFF) && (!enterGuardRoom() || !takeStaff())) return false
        return exitTemple() && actions.talk(Quest.LUCIEN_HOUSE, house, IkovDialogue.GIVE_STAFF) { Quest.completed(bot) }
    }

    private suspend fun takeStaff(): Boolean {
        val tile = IkovDungeon.staffSpawn
        if (!equipBow() || !equipOrdinaryArrows()) return false
        repeat(5) {
            val guard = bot.world.locator.findNpcs(tile, 5) {
                it.isAlive && (it.id == Quest.GUARDIAN_MALE || it.id == Quest.GUARDIAN_FEMALE) &&
                    bot.world.collisionManager.reachedLineOfSight(tile, it.position, 1, it.size(), 5)
            }.firstOrNull()
            if (guard == null) return actions.loot(Quest.STAFF, tile, wait = 12_000)
            if (!actions.fight(guard) { !guard.isAlive || bot.equipment[Equipment.AMMUNITION] == null }) {
                return false
            }
        }
        return actions.loot(Quest.STAFF, tile, wait = 12_000)
    }

    private suspend fun supply(id: Int, count: Int = 1): Boolean {
        val missing = count - bot.inventory.computeAmountForId(id)
        if (missing <= 0) return true
        if (bot.bank.computeAmountForId(id) < missing) return false
        return BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 1), allowed = actions::live) {
            take(id, count)
        }.fetched
    }

}
