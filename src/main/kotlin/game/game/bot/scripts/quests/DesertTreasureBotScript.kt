package game.bot.scripts.quests

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import api.bot.bank.BankFetch
import io.luna.game.model.mob.Skill
import engine.combat.prayer.CombatPrayer
import game.player.item.consume.potion.Potion
import engine.bot.gear.BotGearPurpose
import engine.bot.gear.BotGearSelector
import api.bot.script.QuestBotScript
import com.google.gson.JsonObject
import api.predef.*
import api.predef.ext.*
import game.content.desertTreasure.*
import game.content.desertTreasure.DesertTreasure as Quest
import game.content.desertTreasure.Introduction as Intro
import game.content.questRewards.QuestRewards
import game.content.sailing.Entrana
import io.luna.game.model.item.Equipment
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.controller.PlayerController
import io.luna.game.model.mob.dialogue.DialogueInterface
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.minutes

/**
 * Resumes the hunt from player progress, inventory and location. All steps use native interactions.
 *
 * @author lare96
 */
class DesertTreasureBotScript(bot: Bot, private val data: Data = Data()) : QuestBotScript(bot) {
    companion object {
        private val camp = Position(3178, 3043)
        private val expert = Position(3355, 3333)
        private val village = Position(3185, 2983)
        private val mirrors = Position(3213, 2956)
        private val malak = Position(3497, 3478)
        private val child = Position(2836, 3740)
        private val rasolo = Position(2535, 3432)
        private var Bot.desertTreasureRetryAt by Attr.long().persist("desert_treasure_bot_retry_at")

        fun eligible(bot: Bot): Boolean {
            if (Quest.completed(bot) || bot.state != EntityState.ACTIVE || !ActionSafety.NON_COMBAT.allows(bot) ||
                bot.controllers.primary.javaClass != PlayerController::class.java || bot.overlays.hasWindow() ||
                bot.overlays.has(DialogueInterface::class.java) || System.currentTimeMillis() < bot.desertTreasureRetryAt) return false
            if (Quest.stage(bot) > 0) return true
            return Quest.qualifies(bot) && bot.attack.staticLevel >= 70 &&
                bot.strength.staticLevel >= 70 && bot.hitpoints.staticLevel >= 70 &&
                bot.bank.computeAmountForId(995) + bot.inventory.computeAmountForId(995) >= 650 &&
                Intro.materials.all { (id, material) ->
                    bot.bank.computeAmountForId(id) + bot.inventory.computeAmountForId(id) >= material.count
                } && listOf(1854, 590, 4164, 1580, 1897, 1523, 2355, 233, 1550, 2007).all { QuestRewards.owns(bot, it) } &&
                (QuestRewards.owns(bot, 3107) || QuestRewards.owns(bot, 3105) && QuestRewards.owns(bot, 2351))
        }
    }

    /**
     * Holds the deadline across pauses and script restores.
     *
     * @author lare96
     */
    class Data : QuestAttemptData(150 * 60_000L) {
        var weapon = -1

        override fun load(data: JsonObject) {
            super.load(data)
            weapon = data.get("weapon")?.asInt ?: -1
        }

        override fun save(data: JsonObject) {
            super.save(data)
            data.addProperty("weapon", weapon)
        }
    }

    private val actions = QuestBotActions(bot)
    override val questName = "Desert Treasure"
    override val attemptDeadline get() = data.deadline
    override val retryCooldown = 30.minutes
    override fun questStage() = Quest.stage(bot)
    override fun questComplete() = Quest.completed(bot)
    override fun setRetryAt(timestamp: Long) {
        bot.desertTreasureRetryAt = timestamp
    }

    override fun snapshot() = data

    override suspend fun executeQuest(): Boolean {
        val previous = bot.reflex.isDisableCombatReflex
        bot.reflex.isDisableCombatReflex = true
        try {
            var stalls = 0
            while (actions.live() && !questComplete() && stalls < 3) {
                val start = bot.position
                val stage = questStage()
                val progress = step(stage)
                if (progress || stage != questStage() || start != bot.position) stalls = 0 else stalls++
                delay(600)
            }
            return questComplete()
        } finally {
            bot.reflex.isDisableCombatReflex = previous
        }
    }

    private suspend fun talk(id: Int, at: Position, option: String? = null, done: () -> Boolean): Boolean {
        if (!bot.position.isWithinDistance(at, 8)) {
            val route = handler.webWalk(at, 6, attempts = 2, fallback = false)
            if (!route.success) {
                objective = "reach NPC $id at $at: ${route.message}"
                return false
            }
        }
        val responses = listOfNotNull(option).toTypedArray()
        return actions.talk(id, at, *responses, portrait = when (id) {
            1922 -> 1923
            1932 -> 1933
            1970 -> 1971
            else -> id
        }, done = done)
    }

    private suspend fun supplies(vararg supplies: Pair<Int, Int>, food: Int = 0): Boolean {
        val wanted = supplies.toMap().toMutableMap()
        // Include the weapon in the same bank transaction as the ingredients after Entrana.
        val gear = mutableListOf<Int>()
        if (food > 0) {
            val melee = BotGearSelector.find(bot, setOf(BotGearPurpose.MELEE)).equipment
            if (bot.equipment[Equipment.WEAPON] == null) {
                gear += data.weapon.takeIf { it >= 0 && QuestRewards.owns(bot, it) }
                    ?: melee[Equipment.WEAPON] ?: return false
            }
            for (slot in listOf(Equipment.HEAD, Equipment.CHEST, Equipment.LEGS, Equipment.SHIELD, Equipment.AMULET)) {
                if (bot.equipment[slot] == null) melee[slot]?.let { gear += it }
            }
            for (item in gear) wanted[item] = 1
            if (bot.skill(Skill.PRAYER).staticLevel >= CombatPrayer.PROTECT_FROM_MELEE.level) {
                Potion.PRAYER_POTION.doses.firstOrNull { QuestRewards.owns(bot, it) }?.let { wanted[it] = 1 }
            }
        }
        if (food == 0 && wanted.all { (id, amount) -> actions.has(id, amount) }) return true
        val result = BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 2), allowed = actions::live) {
            bankRest()
            for ((id, amount) in wanted) take(id, amount)
            if (food > 0) this.food(food, minimumHeal = 10, least = 2)
        }
        return result.fetched && gear.all { wear(it) }
    }

    private suspend fun wear(id: Int): Boolean {
        if (bot.equipment.contains(id)) return true
        if (!actions.has(id) && !supplies(id to 1)) return false
        return handler.equipment.equip(id) && actions.await { bot.equipment.contains(id) }
    }

    private suspend fun use(id: Int, loc: Int, at: Position, done: () -> Boolean): Boolean {
        val obj = actions.objectAt(loc, at) ?: return false
        return handler.inventory.useItem(id).onObject(obj, actions::live) && actions.await(done = done)
    }

    private suspend fun give(item: Int, npc: Int, at: Position, done: () -> Boolean): Boolean {
        if (!actions.walk(at, 5)) return false
        val target = actions.npc(npc, at) ?: return false
        return handler.inventory.useItem(item).onNpc(target, actions::live) && actions.await(done = done)
    }

    private suspend fun click(id: Int, at: Position, done: () -> Boolean): Boolean =
        actions.click(id, at) && actions.await(done = done)

    private suspend fun step(stage: Int): Boolean {
        objective = "follow the expedition, stage $stage"
        return when (stage) {
            0 -> talk(1918, camp, Intro.ACCEPT) { questStage() > 0 }
            1 -> (actions.has(4654) || if (QuestRewards.owns(bot, 4654)) supplies(4654 to 1)
                else talk(1918, camp) { actions.has(4654) }) && talk(619, expert) { questStage() > 1 }
            2 -> talk(619, expert) { questStage() > 2 }
            3 -> {
                if (!QuestRewards.owns(bot, 4655)) return talk(619, expert) { actions.has(4655) }
                // The outward journey through Shantay Pass is free. The return trip needs a ticket.
                val kit = mutableListOf(4655 to 1, 995 to 650)
                if (bot.position.y >= 3117) kit += 1854 to 1
                supplies(*kit.toTypedArray()) && talk(1918, camp) { questStage() > 3 }
            }
            4 -> talk(1918, camp, Intro.SHARE) { questStage() > 4 }
            5 -> supplies(995 to 650) && talk(1921, Position(3159, 2981), Intro.BREW) { questStage() > 5 }
            6 -> talk(1922, village, Intro.HELP) { questStage() > 6 }
            7 -> materials()
            8, 9 -> talk(1922, village) { questStage() >= 10 }
            10 -> talk(1925, mirrors) { questStage() >= Quest.HUNT }
            Quest.HUNT -> hunt()
            Quest.PYRAMID -> pyramid()
            else -> false
        }
    }

    private suspend fun materials(): Boolean {
        val missing = Intro.materials.mapValues { (_, m) -> m.count - m.paid(bot) }.filterValues { it > 0 }
        // Twenty-eight unnoted supplies leave no room for another Shantay pass.
        val ticket = bot.y >= 3117
        if (!BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 2), allowed = actions::live) {
                bankRest()
                if (ticket) take(1854)
                for ((id, quantity) in missing) {
                    if (id == 565) take(id, quantity) else notes(id, quantity)
                }
            }.fetched) return false
        for ((id, amount) in missing) {
            val material = Intro.materials.getValue(id)
            objective = "deliver $amount ${material.name}"
            val carried = if (actions.has(id, amount)) id else id + 1
            if (!give(carried, 1922, village) { material.paid(bot) == material.count }) return false
        }
        return questStage() > 7
    }

    private suspend fun hunt(): Boolean {
        val gem = listOf(Diamond.BLOOD, Diamond.SHADOW, Diamond.ICE, Diamond.SMOKE).first { !it.placed(bot) }
        objective = "recover the ${gem.title} diamond"
        if (bot.defeated and gem.bit != 0 && !QuestRewards.owns(bot, gem.item)) {
            return talk(1925, mirrors) { actions.has(gem.item) }
        }
        if (QuestRewards.owns(bot, gem.item)) {
            // The smoke gate is a quest door. The bank planner cannot open it from the arena.
            if (gem == Diamond.SMOKE && bot.y in 9344..9407 && bot.x > 3305) {
                return click(6451, Position(3305, 9375)) { bot.x <= 3305 }
            }
            val at = when (gem) {
                Diamond.BLOOD -> Position(3220, 2909)
                Diamond.SMOKE -> Position(3244, 2909)
                Diamond.ICE -> Position(3244, 2885)
                Diamond.SHADOW -> Position(3220, 2885)
            }
            return desertSupplies(gem.item) && use(gem.item, gem.column, at) { gem.placed(bot) }
        }
        return when (gem) {
            Diamond.BLOOD -> blood()
            Diamond.SHADOW -> shadow()
            Diamond.ICE -> ice()
            Diamond.SMOKE -> smoke()
        }
    }

    private suspend fun fight(id: Int, at: Position, done: () -> Boolean): Boolean {
        if (done()) return true
        if (!bot.position.isWithinDistance(at, 8) && !actions.walk(at, 5)) return false
        var target: Guardian? = null
        if (!actions.await {
                target = bot.world.locator.findNpcs(at, 10) { it is Guardian && it.owner === bot && it.id == id && it.isAlive }
                    .firstOrNull() as? Guardian
                target != null || done()
            }) return false
        return done() || protectedFight { actions.fight(target ?: return@protectedFight false, done) } &&
            actions.await(done = done)
    }

    private suspend fun entrana(): Boolean {
        if (Entrana.isCarryingForbidden(bot)) {
            bot.equipment[Equipment.WEAPON]?.let { data.weapon = it.id }
            if (!BankFetch.fetch(bot, BankFetch.Route.Nearest(attempts = 2), allowed = actions::live) {
                    takeOffAll()
                    bankRest()
                    take(4658)
                }.fetched || Entrana.isCarryingForbidden(bot)) return false
        }
        return talk(216, Position(2851, 3349)) { actions.has(4659) }
    }

    private suspend fun blood(): Boolean = when (bot.blood) {
        0 -> talk(1920, malak, Intro.DEAL) { bot.blood == 1 }
        5 -> talk(1920, malak) { actions.has(4670) }
        else -> when {
            actions.npc(1914, Guardians.dessous) is Guardian && bot.position.isWithinDistance(Guardians.dessous, 12) ->
                fight(1914, Guardians.dessous) { bot.blood == 5 }
            actions.has(4667) -> use(4667, 6437, Position(3568, 3401)) { !actions.has(4667) } &&
                fight(1914, Guardians.dessous) { bot.blood == 5 }
            actions.has(4661) || actions.has(4663) || actions.has(4665) -> season()
            actions.has(4659) -> talk(1920, malak) { actions.has(4661) }
            actions.has(4658) -> entrana()
            (4658..4667).any { bot.bank.contains(it) } -> supplies((4658..4667).first { bot.bank.contains(it) } to 1)
            else -> supplies(2355 to 1) && talk(1916, Position(3112, 9690)) { actions.has(4658) }
        }
    }

    private suspend fun season(): Boolean {
        // Giving blood inflicts a hit and can leave a dialogue open for the next tick.
        if (!actions.await { !bot.isLocked && !bot.overlays.has(DialogueInterface::class.java) }) return false
        val pot = listOf(4661, 4663, 4665).first { actions.has(it) }
        val ingredients = mutableListOf(pot to 1)
        if (pot != 4663) {
            if (QuestRewards.owns(bot, 4668)) ingredients += 4668 to 1
            else ingredients += listOf(233 to 1, 1550 to 1)
        }
        if (pot != 4665) ingredients += 2007 to 1
        if (!supplies(*ingredients.toTypedArray(), food = 22)) return false
        if (pot != 4663 && !actions.has(4668) && (!handler.inventory.useItem(233).onItem(1550) ||
                !actions.await { actions.has(4668) })) return false
        val ingredient = if (pot == 4663) 2007 else 4668
        return handler.inventory.useItem(ingredient).onItem(pot) && actions.await { !actions.has(pot) }
    }

    private suspend fun desertSupplies(item: Int, food: Int = 0): Boolean {
        val kit = mutableListOf(item to 1)
        if (bot.y >= 3117) kit += 1854 to 1
        return supplies(*kit.toTypedArray(), food = food)
    }

    private suspend fun shadow(): Boolean {
        return when (bot.shadow) {
            0 -> talk(1972, rasolo, Intro.RING) { bot.shadow == 1 }
            1 -> {
                val before = bot.locks
                val count = minOf(8, bot.bank.computeAmountForId(1523) + bot.inventory.computeAmountForId(1523))
                count > 0 && (actions.has(1523) || supplies(1523 to count, 1854 to 1)) && use(1523, 6448, Position(3169, 2967)) {
                    bot.locks != before || bot.shadow == 2 || !actions.has(1523, count)
                }
            }
            2 -> if (QuestRewards.owns(bot, 4674)) {
                supplies(4674 to 1) && talk(1972, rasolo) { actions.has(4657) }
            } else click(6448, Position(3169, 2967)) { actions.has(4674) }
            else -> {
                if (!QuestRewards.owns(bot, 4657) && !talk(1972, rasolo) { actions.has(4657) }) return false
                if (!wear(4657)) return false
                if (bot.y !in 5056..5119) {
                    if (!supplies(food = 25)) return false
                    if (!click(6560, Position(2547, 3421)) { bot.y in 5056..5119 }) return false
                }
                fun second() = bot.world.locator.findNpcs(Guardians.damis, 12) {
                    it is Guardian && it.owner === bot && it.id == 1975 && it.isAlive
                }.firstOrNull()
                (second() != null || fight(1974, Guardians.damis) { second() != null }) &&
                    fight(1975, Guardians.damis) { actions.has(4673) }
            }
        }
    }

    private suspend fun protectedFight(fight: suspend () -> Boolean): Boolean {
        val prayer = bot.skill(Skill.PRAYER)
        if (prayer.level < prayer.staticLevel / 2 && Potion.PRAYER_POTION.doses.any { actions.has(it) }) {
            val before = prayer.level
            if (handler.potions.drink(fighting = false, dragons = false, prayerBelow = prayer.staticLevel / 2,
                    planned = setOf(Potion.PRAYER_POTION))) {
                actions.await(3_000L) { prayer.level > before }
            }
        }
        val protect = CombatPrayer.PROTECT_FROM_MELEE
        val useProtection = prayer.staticLevel >= protect.level &&
            prayer.level > 0 && !bot.combat.prayers.isActive(protect) && bot.output.clickButton(protect.button)
        return try {
            fight()
        } finally {
            if (useProtection) bot.combat.prayers.deactivate(protect, false)
        }
    }

    private suspend fun ice(): Boolean {
        if (bot.parents == 3) return talk(1932, child) { actions.has(4671) }
        if (!QuestRewards.owns(bot, 3107)) {
            return supplies(3105 to 1, 2351 to 1) && talk(1082, Position(2919, 3574)) { actions.has(3107) }
        }
        if (bot.ice == 0) return supplies(1897 to 1, 3107 to 1, food = 24) &&
            give(1897, 1932, child) { bot.ice == 1 }
        if (bot.ice == 1) return talk(1932, child, Intro.FREE) { bot.ice == 2 }
        if (!wear(3107)) return false
        if (bot.y < 3700 && !supplies(food = 24)) return false
        if (bot.z == 0 && (bot.x !in 2839..2879 || bot.y !in 3712..3839)) {
            return click(5043, Position(2838, 3739)) { bot.x > 2838 }
        }
        if (bot.trolls < 5) {
            val area = Position(2857, 3729)
            if (!bot.position.isWithinDistance(area, 8) && !actions.walk(area, 8)) return false
            val troll = bot.world.locator.findNpcs(area, 14) { it.id in 1936..1942 && it.isAlive }
                .minByOrNull { it.position.computeLongestDistance(bot.position) } ?: return false
            val before = bot.trolls
            return protectedFight { actions.fight(troll) { bot.trolls > before } }
        }
        if (bot.z == 0 && bot.y < 3740 && bot.x < 2872) {
            // Leave the aggressive trolls before opening the cave. An interrupted trip is retried from the new tile.
            val approach = Position(2867, 3720)
            if (!bot.position.isWithinDistance(approach, 1)) return actions.walk(approach, 1)
            return click(6440, Position(2868, 3718)) { bot.x >= 2872 }
        }
        if (bot.kamil == 0) return fight(1913, Guardians.kamil) { bot.kamil == 1 }
        if (bot.z == 0) return click(6455, Position(2838, 3804)) { bot.z == 1 }
        if (bot.z == 1) return click(6462, Position(2853, 3810, 1)) { bot.z == 2 }
        val id = if (bot.parents and 1 == 0) 1943 else 1945
        val npc = actions.npc(id, Position(2825, 3809, 2)) ?: return false
        return actions.clickNpc(npc, 2, io.luna.game.model.mob.interact.InteractionPolicy.STANDARD_SIZE) &&
            actions.await { bot.parents and (if (id == 1943) 1 else 2) != 0 }
    }

    private suspend fun smoke(): Boolean {
        if (!wear(4164) || !wear(1580)) return false
        if (bot.y !in 9344..9407) {
            val key = if (bot.gate == 0 && QuestRewards.owns(bot, 4656)) 4656 else 590
            if (!desertSupplies(key, food = 20) ||
                !click(6279, Position(3310, 2962)) { bot.y in 9344..9407 }) return false
        }
        if (bot.gate == 0 && !actions.has(4656)) {
            val route = mapOf(6411 to Position(3207, 9395), 6405 to Position(3323, 9398),
                6407 to Position(3321, 9355), 6409 to Position(3204, 9350))
            for ((id, at) in route) {
                val bit = Trials.torches.getValue(id)
                if (bot.torches and bit == 0 && !use(590, id, at) { bot.torches and bit != 0 }) return false
            }
            return click(6420, Position(3248, 9364)) { actions.has(4656) }
        }
        if (bot.gate == 0 && !use(4656, 6451, Position(3305, 9375)) { bot.gate == 1 }) return false
        if (bot.x <= 3305 && !actions.walk(Guardians.fareed, 4)) return false
        return fight(1977, Guardians.fareed) { actions.has(4672) }
    }

    private suspend fun pyramid(): Boolean {
        objective = "reach Azzanadra in the pyramid"
        if (bot.z == 0 && bot.y in 3117..3900 && !actions.has(1854) && !supplies(1854 to 1)) return false
        val at = bot.position
        return when {
            at.x in 2880..2943 && at.z == 3 -> click(6498, Position(2909, 4964, 3)) { bot.z != 3 }
            at.x in 2816..2879 && at.z == 2 -> click(6499, Position(2846, 4973, 2)) { bot.z != 2 }
            at.x in 2752..2815 && at.z == 1 -> click(6500, Position(2784, 4941, 1)) { bot.z != 1 }
            at.y in 9280..9343 && at.x in 3200..3263 -> {
                // The last ladder lands south of the sealed room. Circle it to reach the north door.
                if (at.x !in 3228..3237 || at.y !in 9310..9323) {
                    return click(6555, Position(3233, 9324)) { bot.y == 9323 }
                }
                talk(1970, Position(3233, 9317)) { questComplete() }
            }
            at.x in 3228..3238 && at.y in 2893..2899 -> click(6497, Position(3233, 2897)) { bot.z == 3 }
            else -> click(6545, Position(3233, 2899)) { bot.y <= 2898 }
        }
    }
}
