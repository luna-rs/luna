package game.player.item.consume.potion

import api.predef.*
import api.predef.ext.*
import engine.combat.status.PotionStatusEffect
import engine.combat.status.StatusEffectType
import io.luna.game.model.mob.Player
import kotlin.time.Duration.Companion.minutes

/**
 * An enum representing potions that can be consumed.
 *
 * @author lare96
 */
enum class Potion(val fourDose: Int,
                  val threeDose: Int,
                  val twoDose: Int,
                  val oneDose: Int) {
    ZAMORAK_BREW(fourDose = 2450,
                 threeDose = 189,
                 twoDose = 191,
                 oneDose = 193) {
        override fun effect(plr: Player) {
            plr.onZamorakBrew()
        }
    },
    SARADOMIN_BREW(fourDose = 6685,
                   threeDose = 6687,
                   twoDose = 6689,
                   oneDose = 6691) {
        override fun effect(plr: Player) {
            plr.onSaradominBrew()
        }
    },
    AGILITY_POTION(fourDose = 3032,
                   threeDose = 3034,
                   twoDose = 3036,
                   oneDose = 3038) {
        override fun effect(plr: Player) {
            plr.onSkillPotion(SKILL_AGILITY)
        }
    },
    FISHING_POTION(fourDose = 2438,
                   threeDose = 151,
                   twoDose = 153,
                   oneDose = 155) {
        override fun effect(plr: Player) {
            plr.onSkillPotion(SKILL_FISHING)
        }
    },
    RANGING_POTION(fourDose = 2444,
                   threeDose = 169,
                   twoDose = 171,
                   oneDose = 173) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_RANGED)
        }
    },
    MAGIC_POTION(fourDose = 3040,
                 threeDose = 3042,
                 twoDose = 3044,
                 oneDose = 3046) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_MAGIC)
        }
    },
    DEFENCE_POTION(fourDose = 2432,
                   threeDose = 133,
                   twoDose = 135,
                   oneDose = 137) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_DEFENCE)
        }
    },
    STRENGTH_POTION(fourDose = 113,
                    threeDose = 115,
                    twoDose = 117,
                    oneDose = 119) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_STRENGTH)
        }
    },

    ATTACK_POTION(fourDose = 2428,
                  threeDose = 121,
                  twoDose = 123,
                  oneDose = 125) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_ATTACK)
        }
    },
    SUPER_DEFENCE(fourDose = 2442,
                  threeDose = 163,
                  twoDose = 165,
                  oneDose = 167) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_DEFENCE, true)
        }
    },
    SUPER_ATTACK(fourDose = 2436,
                 threeDose = 145,
                 twoDose = 147,
                 oneDose = 149) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_ATTACK, true)
        }
    },
    SUPER_STRENGTH(fourDose = 2440,
                   threeDose = 157,
                   twoDose = 159,
                   oneDose = 161) {
        override fun effect(plr: Player) {
            plr.onCombatPotion(SKILL_STRENGTH, true)
        }
    },
    ENERGY_POTION(fourDose = 3008,
                  threeDose = 3010,
                  twoDose = 3012,
                  oneDose = 3014) {
        override fun effect(plr: Player) {
            plr.onEnergyPotion(false)
        }
    },
    SUPER_ENERGY(fourDose = 3016,
                 threeDose = 3018,
                 twoDose = 3020,
                 oneDose = 3022) {
        override fun effect(plr: Player) {
            plr.onEnergyPotion(true)
        }
    },
    RELICYMS_BALM(fourDose = 4842,
                  threeDose = 4844,
                  twoDose = 4846,
                  oneDose = 4848) {
        override fun effect(plr: Player) {
            plr.status.remove(StatusEffectType.DISEASED)
            plr.sendMessage("You feel the disease leave your body.")
        }
    },
    ANTIPOISON_POTION(fourDose = 2446,
                      threeDose = 175,
                      twoDose = 177,
                      oneDose = 179) {
        override fun effect(plr: Player) {
            plr.onAntipoison(ANTIPOISON_POTION, 150)
        }
    },
    SUPER_ANTIPOISON(fourDose = 2448,
                     threeDose = 181,
                     twoDose = 183,
                     oneDose = 185) {
        override fun effect(plr: Player) {
            plr.onAntipoison(SUPER_ANTIPOISON, 600)
        }
    },
    ANTIDOTE_PLUS(fourDose = 5943,
                  threeDose = 5945,
                  twoDose = 5947,
                  oneDose = 5949) {
        override fun effect(plr: Player) {
            plr.onAntipoison(ANTIDOTE_PLUS, 1000)
        }
    },
    ANTIDOTE_PLUS_PLUS(fourDose = 5952,
                       threeDose = 5954,
                       twoDose = 5956,
                       oneDose = 5958) {
        override fun effect(plr: Player) {
            plr.onAntipoison(ANTIDOTE_PLUS_PLUS, 1200)
        }
    },
    PRAYER_POTION(fourDose = 2434,
                  threeDose = 139,
                  twoDose = 141,
                  oneDose = 143) {
        override fun effect(plr: Player) {
            plr.onPrayerPotion()
        }
    },
    ANTI_FIRE_POTION(fourDose = 2452,
                     threeDose = 2454,
                     twoDose = 2456,
                     oneDose = 2458) {
        override fun effect(plr: Player) {
            plr.onAntifirePotion(this)
        }
    },
    SUPER_RESTORE(fourDose = 3024,
                  threeDose = 3026,
                  twoDose = 3028,
                  oneDose = 3030) {
        override fun effect(plr: Player) {
            plr.onRestorePotion(true)
        }
    },
    RESTORE_POTION(fourDose = 2430,
                   threeDose = 127,
                   twoDose = 129,
                   oneDose = 131) {
        override fun effect(plr: Player) {
            plr.onRestorePotion(false)
        }
    };

    companion object {

        /**
         * Mappings of dose identifiers to [Potion] instances.
         */
        val DOSE_TO_POTION = HashMap<Int, Potion>().apply {
            for (potion in Potion.values()) {
                this[potion.fourDose] = potion
                this[potion.threeDose] = potion
                this[potion.twoDose] = potion
                this[potion.oneDose] = potion
            }
        }

        /**
         * Applies a Zamorak brew's boosts, current-level penalties, and capped prayer restoration.
         * Each dose drains defence by two plus ten percent of its current level and damages twelve percent of
         * current hitpoints, rounded down. Prayer is restored by ten percent of its base level without boosting it.
         */
        private fun Player.onZamorakBrew() {
            if (!isAlive) return
            val removeHp = hitpoints.level * 12 / 100
            attack.boost(2 + (0.20 * attack.staticLevel).toInt())
            strength.boost(2 + (0.12 * strength.staticLevel).toInt())
            defence.adjustLevel(-(2 + defence.level / 10))
            damage(removeHp)
            prayer.adjustLevel(prayer.staticLevel / 10)
        }

        /**
         * Heals each dose by two plus fifteen percent of base hitpoints, capped at base plus that amount.
         * Existing higher overheals are preserved, and dead players cannot be revived by a queued dose.
         * Each offensive stat loses two plus ten percent of its current level on every dose, rounded down.
         */
        private fun Player.onSaradominBrew() {
            if (!isAlive) return
            val heal = 2 + hitpoints.staticLevel * 15 / 100
            val maximumHp = hitpoints.staticLevel + heal
            defence.boost(2 + (0.20 * defence.staticLevel).toInt())
            if (hitpoints.level < maximumHp) {
                hitpoints.level = minOf(hitpoints.level + heal, maximumHp)
            }
            attack.adjustLevel(-(2 + attack.level / 10))
            strength.adjustLevel(-(2 + strength.level / 10))
            magic.adjustLevel(-(2 + magic.level / 10))
            ranged.adjustLevel(-(2 + ranged.level / 10))
        }

        /**
         * Invoked when a potion with anti-poisoning properties is sipped.
         */
        private fun Player.onAntipoison(potion: Potion, immunityDuration: Int) {
            status.add(PotionStatusEffect(this, StatusEffectType.ANTIPOISON, immunityDuration.ticks, potion))
        }

        /**
         * Invoked when a prayer potion is sipped.
         */
        private fun Player.onPrayerPotion() {
            val prayer = skill(SKILL_PRAYER)
            prayer.adjustLevel(prayerRestore(prayer.staticLevel))
        }

        /**
         * The Prayer points one dose of prayer potion restores at [staticLevel].
         */
        fun prayerRestore(staticLevel: Int) = 7 + (staticLevel / 4)

        /**
         * The levels a combat potion boosts above [staticLevel].
         */
        fun combatBoost(staticLevel: Int, superPotion: Boolean) =
            (if (superPotion) 5 + (0.15 * staticLevel) else 3 + (0.10 * staticLevel)).toInt()

        /**
         * Invoked when a non-combat skill potion is sipped.
         */
        private fun Player.onSkillPotion(skillId: Int) {
            val skill = skill(skillId)
            skill.boost(3)
        }

        /**
         * Invoked when a energy or super energy potion is sipped.
         */
        private fun Player.onEnergyPotion(superPotion: Boolean) {
            val amount = if (superPotion) 20.0 else 10.0
            increaseRunEnergy(amount)
        }

        /**
         * Invoked when a restore or super restore potion is sipped.
         */
        private fun Player.onRestorePotion(superPotion: Boolean) {
            fun calculateBoost(level: Int): Int {
                val amount = if (superPotion) 8 + (0.25 * level)
                else 10 + (0.30 * level)
                return amount.toInt()
            }

            skills.stream()
                .filter { if (superPotion) it.id != SKILL_PRAYER && it.id != SKILL_HITPOINTS else
                    it.id == SKILL_ATTACK || it.id == SKILL_DEFENCE || it.id == SKILL_STRENGTH ||
                        it.id == SKILL_RANGED || it.id == SKILL_MAGIC }
                .forEach { it.adjustLevel(calculateBoost(it.staticLevel)) }

            if (superPotion) {
                // If super restore is being sipped, restore prayer as well.
                prayer.adjustLevel(8 + (prayer.staticLevel / 4))
            }
        }

        /**
         * Invoked when an anti-fire potion is sipped.
         */
        private fun Player.onAntifirePotion(potion: Potion) {
            status.add(PotionStatusEffect(this, StatusEffectType.ANTIFIRE, 6.minutes, potion))
        }

        /**
         * Invoked when a combat skill potion is sipped.
         */
        private fun Player.onCombatPotion(skillId: Int, superPotion: Boolean = false) {
            val skill = skill(skillId)
            skill.boost(combatBoost(skill.staticLevel, superPotion))
        }
    }

    /**
     * The formatted name.
     */
    val formattedName = itemName(fourDose).dropLast(3)

    /**
     * All the doses as an immutable list.
     */
    val doses = listOf(oneDose, twoDose, threeDose, fourDose)

    /**
     * Invoked when [plr] takes a sip of the underlying potion.
     */
    open fun effect(plr: Player) {

    }

    /**
     * Computes and returns the next potion dose identifier.
     */
    fun getNextDose(current: Int) =
        when (current) {
            fourDose -> threeDose
            threeDose -> twoDose
            twoDose -> oneDose
            else -> null
        }

    /**
     * Computes and returns the remaining dose amount.
     */
    fun getDosesLeft(current: Int) =
        when (current) {
            fourDose -> 3
            threeDose -> 2
            twoDose -> 1
            oneDose -> 0
            else -> throw IllegalArgumentException("Invalid dose identifier <$current>.")
        }
}
