package api.bot.action

import api.bot.action.trading.BotPotionDemand
import api.predef.*
import api.bot.script.BotScript.ActionSafety
import game.player.item.consume.potion.Potion
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Mob
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType
import io.luna.game.model.mob.combat.Weapon
import java.util.EnumMap

/**
 * Decides when a bot drinks the potions it carries, one dose at a time.
 *
 * Needs are checked in order of danger: antipoison while poisoned, antifire near dragons once the last dose is gone, a
 * prayer potion once a whole dose fits, then combat boosts that have worn down. Personality and emotions shape the
 * habits:
 * - Dumb bots sometimes forget a potion they carry and only think of it again a while later.
 * - Fear keeps antipoison, antifire, and prayer potions in mind.
 * - Intelligent bots top up boosts once about half has worn off; dumb bots wait until a boost is nearly gone.
 * - Greedy bots stretch their boosts further to save doses.
 *
 * @author lare96
 */
class BotPotionActionHandler(private val bot: Bot, private val handler: BotActionHandler) {

    /**
     * Something a bot can drink a potion for.
     */
    enum class Need(val defensive: Boolean) {
        ANTIPOISON(true),
        ANTIFIRE(true),
        HEAL(true),
        RESTORE(true),
        PRAYER(true),
        ENERGY(false),
        BOOST(false)
    }

    companion object {

        /**
         * Fire-breathing NPCs from the chromatic, metal and King Black Dragon combat hooks.
         */
        val FIRE_BREATHERS = setOf(50, 53, 54, 55, 941, 1590, 1591, 1592)

        /**
         * Every antipoison dose, strongest potion first.
         */
        private val ANTIPOISONS = listOf(Potion.ANTIDOTE_PLUS_PLUS, Potion.ANTIDOTE_PLUS, Potion.SUPER_ANTIPOISON,
                                         Potion.ANTIPOISON_POTION)

        /**
         * Combat potions by the skill they boost, super potions first.
         */
        private val BOOSTS = mapOf(
            SKILL_ATTACK to listOf(Potion.SUPER_ATTACK to true, Potion.ATTACK_POTION to false),
            SKILL_STRENGTH to listOf(Potion.SUPER_STRENGTH to true, Potion.STRENGTH_POTION to false),
            SKILL_DEFENCE to listOf(Potion.SUPER_DEFENCE to true, Potion.DEFENCE_POTION to false),
            SKILL_RANGED to listOf(Potion.RANGING_POTION to false),
            SKILL_MAGIC to listOf(Potion.MAGIC_POTION to false)
        )

        /**
         * Native three-level boosts for gathering and obstacle work.
         */
        private val SKILL_BOOSTS = mapOf(SKILL_AGILITY to Potion.AGILITY_POTION,
                                        SKILL_FISHING to Potion.FISHING_POTION)

        /**
         * The three-tick potion delay, during which another drink would be ignored.
         */
        private const val DRINK_DELAY_MS = 1800L

        /**
         * Whether a whole prayer potion dose fits under [staticLevel] from [level].
         */
        fun prayerDoseFits(level: Int, staticLevel: Int) = staticLevel - level >= Potion.prayerRestore(staticLevel)

        /**
         * The share of a full boost left when a bot of [intelligence] drinks again; greedy bots wait longer.
         */
        fun boostRefreshShare(intelligence: Double, greedy: Boolean) =
            (intelligence * 0.5 - if (greedy) 0.25 else 0.0).coerceAtLeast(0.0)

        /**
         * Whether a boost of [fullBoost] above [staticLevel] has worn down to [refreshShare] of itself at [level].
         * At a share of zero the bot only drinks once the boost is gone.
         */
        fun boostWornDown(level: Int, staticLevel: Int, fullBoost: Int, refreshShare: Double) =
            level - staticLevel <= fullBoost * refreshShare && level < staticLevel + fullBoost

        /**
         * The chance a bot of [intelligence] forgets a potion it needs.
         */
        fun forgetChance(intelligence: Double) = (1.0 - intelligence) * (1.0 - intelligence) * 0.6

        /**
         * Whether [mob] breathes dragonfire.
         */
        fun breathesFire(mob: Mob?) = mob is Npc && mob.id in FIRE_BREATHERS

        /**
         * Whether a mob has verified native poison on ordinary strikes or King Black Dragon's custom attack.
         */
        fun inflictsPoison(mob: Mob?) = mob is Npc && (mob.id == 50 || mob.combatDef().poisonSeverity > 0)
    }

    /**
     * When a forgotten need comes back to mind, in milliseconds.
     */
    private val remindAt = EnumMap<Need, Long>(Need::class.java)

    /**
     * When the last dose was drunk, in milliseconds.
     */
    private var lastDrinkAt = 0L

    /**
     * The share of a full boost left when the bot drinks again, decided anew after each boost dose.
     */
    private var refreshShare: Double? = null

    private var recoveringFromBrew = false

    /**
     * Drinks at most one dose for the most pressing need.
     *
     * @param fighting Whether the bot is fighting, so combat boosts are worth a dose.
     * @param dragons Whether the bot faces dragonfire.
     * @param prayerBelow Prayer points under which the bot wants a prayer potion, or `null` if it isn't praying.
     * @return `true` if a dose was drunk.
     */
    fun drink(fighting: Boolean, dragons: Boolean, prayerBelow: Int? = null, planned: Set<Potion>? = null,
              preemptPoison: Boolean = false, respectStyle: Boolean = planned != null): Boolean {
        if (!canDrink()) return false
        val cures = if (planned == null) ANTIPOISONS else ANTIPOISONS.sortedBy { it !in planned }
        if ((bot.status.isPoisoned() || preemptPoison) && !bot.status.isAntiPoison() &&
            drinkFor(Need.ANTIPOISON, cures)) {
            return true
        }
        if (dragons && !bot.status.isAntiFire() && drinkFor(Need.ANTIFIRE, listOf(Potion.ANTI_FIRE_POTION))) {
            return true
        }
        val restorePotions = if (respectStyle) listOf(Potion.RESTORE_POTION, Potion.SUPER_RESTORE)
            else listOf(Potion.SUPER_RESTORE)
        val sapped = recoveringFromBrew && BotPotionSupport.drainedCombatStats(bot)
        recoveringFromBrew = sapped
        val emergency = bot.health <= bot.hitpoints.staticLevel / 3
        if (fighting && sapped && !emergency && drinkFor(Need.RESTORE, restorePotions)) {
            recoveringFromBrew = false
            return true
        }
        val heal = 2 + bot.hitpoints.staticLevel * 15 / 100
        if (fighting && bot.hitpoints.staticLevel - bot.health >= heal &&
            (emergency || !sapped && (planned == null || Potion.SARADOMIN_BREW in planned) &&
                restorePotions.any(::carries)) && drinkFor(Need.HEAL, listOf(Potion.SARADOMIN_BREW))) {
            recoveringFromBrew = true
            return true
        }
        val usefulSkills = if (respectStyle) currentCombatSkills() else BOOSTS.keys
        val minimumDrain = if (respectStyle) 2 else 1
        if (fighting && usefulSkills.any { id -> bot.skill(id).let { it.staticLevel - it.level >= minimumDrain } } &&
            drinkFor(Need.RESTORE, restorePotions)) return true
        val prayer = bot.prayer
        val nearlyEmpty = respectStyle && prayer.level <= 1 && prayer.level < prayer.staticLevel
        if (prayerBelow != null && prayer.level < prayerBelow &&
            (prayerDoseFits(prayer.level, prayer.staticLevel) || nearlyEmpty) &&
            drinkFor(Need.PRAYER, listOf(Potion.PRAYER_POTION))) {
            return true
        }
        if (prayerBelow != null && prayer.level < prayerBelow &&
            (prayer.staticLevel - prayer.level >= 8 + prayer.staticLevel / 4 || nearlyEmpty) &&
            drinkFor(Need.PRAYER, listOf(Potion.SUPER_RESTORE))) return true
        if (fighting) {
            val share = refreshShare ?: boostRefreshShare(bot.personality.intelligence,
                                                         bot.emotions.isFeeling(EmotionType.GREEDY))
            refreshShare = share
            for ((skillId, potions) in BOOSTS) {
                if (skillId !in usefulSkills) continue
                val skill = bot.skill(skillId)
                val worn = potions.filter { (potion, superPotion) ->
                    (planned == null || potion in planned) &&
                        boostWornDown(skill.level, skill.staticLevel, Potion.combatBoost(skill.staticLevel, superPotion),
                            share)
                }
                if (worn.isNotEmpty() && drinkFor(Need.BOOST, worn.map { it.first })) {
                    refreshShare = null
                    return true
                }
            }
            // A brew is a fallback melee boost. Its health and defence costs require a healthy bot and a restore.
            val melee = bot.combat.weapon.typeDef.type != Weapon.STAFF &&
                bot.combat.weapon.styleDef.exp.any { it == SKILL_ATTACK || it == SKILL_STRENGTH } &&
                !bot.combat.magic.isAutocasting && bot.combat.magic.selectedSpell == CombatSpellDefinition.NONE
            if (melee && !sapped && (planned == null || Potion.ZAMORAK_BREW in planned) &&
                bot.health >= bot.hitpoints.staticLevel * 0.8 &&
                bot.defence.level >= bot.defence.staticLevel && restorePotions.any(::carries) &&
                bot.attack.level <= bot.attack.staticLevel && bot.strength.level <= bot.strength.staticLevel &&
                drinkFor(Need.BOOST, listOf(Potion.ZAMORAK_BREW))) {
                recoveringFromBrew = true
                return true
            }
        }
        return false
    }

    /**
     * Uses carried support doses between ordinary actions, preserving native production, dialogue and strong actions.
     * Skilling boosts are restricted to the active skill; energy is useful only while an actual running path exists.
     * Supplies are never created or withdrawn by this opportunistic check.
     */
    fun drinkSupport(skillId: Int? = null): Boolean {
        if (!ActionSafety.NON_COMBAT.allows(bot) || bot.actions.size() > 0 || !canDrink()) return false
        if (bot.status.isPoisoned() && !bot.status.isAntiPoison() && drinkFor(Need.ANTIPOISON, ANTIPOISONS)) return true
        if (skillId != null) {
            val skill = bot.skill(skillId)
            if (skill.level < skill.staticLevel && drinkFor(Need.RESTORE, listOf(Potion.SUPER_RESTORE))) return true
            val potion = SKILL_BOOSTS[skillId]
            if (potion != null && boostWornDown(skill.level, skill.staticLevel, 3,
                    boostRefreshShare(bot.personality.intelligence, bot.emotions.isFeeling(EmotionType.GREEDY))) &&
                drinkFor(Need.BOOST, listOf(potion))) return true
        }
        return bot.walking.isRunning && !bot.walking.isEmpty && energyDose()
    }

    /**
     * Restores energy just before a known running leg, without interrupting combat or required actions.
     */
    fun drinkTravelEnergy(distance: Int): Boolean = distance >= 32 && ActionSafety.NON_COMBAT.allows(bot) &&
        bot.actions.size() == 0 && canDrink() && energyDose()

    /**
     * Uses carried run-energy doses between settled course obstacles, including when run toggled itself off.
     */
    fun drinkAgilityEnergy(): Boolean = bot.runEnergy <= 40.0 && ActionSafety.NON_COMBAT.allows(bot) &&
        bot.walking.isEmpty && bot.actions.size() == 0 && canDrink() && drinkFor(Need.ENERGY, energyPotions())

    private fun energyPotions(): List<Potion> =
        BotPotionDemand.energyFamilies(bot).asReversed().map { checkNotNull(it.potion) }

    private fun energyDose(): Boolean = bot.runEnergy <= 10 + bot.personality.intelligence * 30 &&
        drinkFor(Need.ENERGY, energyPotions())

    /**
     * Respects death, strong actions, interface ownership and the native shared three-tick drink throttle.
     */
    private fun canDrink(): Boolean = ActionSafety.COMBAT.allows(bot) && !bot.overlays.hasWindow() &&
        System.currentTimeMillis() - lastDrinkAt >= DRINK_DELAY_MS

    /**
     * Withdraws one antifire dose for a dragon trip, if the bot has none on it and one is banked.
     *
     * @return `true` if the bot carries antifire afterward.
     */
    suspend fun withdrawAntifire(): Boolean {
        val potion = Potion.ANTI_FIRE_POTION
        if (carries(potion)) return true
        val id = potion.doses.reversed().firstOrNull { bot.bank.contains(it) } ?: return false
        return handler.banking.withdraw(Item(id)) && carries(potion)
    }

    /**
     * Whether the bot has a dose of [potion] in its inventory.
     */
    private fun carries(potion: Potion) = potion.doses.any { bot.inventory.contains(it) }

    private fun currentCombatSkills(): Set<Int> = when {
        bot.combat.magic.isAutocasting -> setOf(SKILL_MAGIC, SKILL_DEFENCE)
        bot.combat.weapon.isRanged -> setOf(SKILL_RANGED, SKILL_DEFENCE)
        bot.combat.magic.selectedSpell != CombatSpellDefinition.NONE -> setOf(SKILL_MAGIC, SKILL_DEFENCE)
        else -> setOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE)
    }

    /**
     * Drinks a carried dose of [potions] for [need], unless the bot forgets about it.
     */
    private fun drinkFor(need: Need, potions: List<Potion>): Boolean {
        val carried = potions.filter(::carries)
        return carried.isNotEmpty() && remembers(need) && drinkAny(carried)
    }

    /**
     * Rolls whether the bot thinks of [need] now. A bot that forgets doesn't think of it again for a while, but fear
     * keeps antipoison, antifire, and prayer potions in mind.
     */
    private fun remembers(need: Need): Boolean {
        val now = System.currentTimeMillis()
        if (need.defensive && bot.emotions.isFeeling(EmotionType.SCARED)) return true
        if (now < (remindAt[need] ?: 0L)) return false
        if (rand(forgetChance(bot.personality.intelligence))) {
            remindAt[need] = now + rand(20, 60) * 1000L
            bot.log("Forgot about my ${need.name.lowercase()} potion.")
            return false
        }
        return true
    }

    /**
     * Drinks the first carried dose of [potions], preferring earlier potions and the fewest doses left.
     */
    private fun drinkAny(potions: List<Potion>): Boolean {
        for (potion in potions) {
            for (id in potion.doses) {
                val index = bot.inventory.computeIndexForId(id)
                if (index != -1 && handler.inventory.clickItem(1, id, index)) {
                    lastDrinkAt = System.currentTimeMillis()
                    return true
                }
            }
        }
        return false
    }
}
