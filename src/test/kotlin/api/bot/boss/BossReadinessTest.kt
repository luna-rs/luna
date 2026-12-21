package api.bot.boss

import api.bot.action.CombatLoadout
import api.bot.script.InventoryProductionFixtures
import api.bot.zone.SubZone
import api.predef.*
import engine.bot.gear.BotGearPurpose
import io.luna.game.model.World
import io.luna.game.model.WorldYell
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.game.model.item.Equipment
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.combat.CombatSpell
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

/**
 * Checks which levels and outfits take a bot to a boss, and what a host yells about it.
 *
 * @author cbartram
 */
class BossReadinessTest {
    companion object {
        @JvmStatic @BeforeAll fun fixtures() = InventoryProductionFixtures.initializeCombat()

        const val RUNE_SCIMITAR = 1333
        const val RUNE_TWO_HANDED = 1319
        const val DRAGON_LONGSWORD = 1305
        const val WHIP = 4151
        const val MAGIC_SHORTBOW = 861
        const val IRON_ARROW = 884
        const val ADAMANT_ARROW = 890
        val ADAMANT = mapOf(Equipment.CHEST to 1123, Equipment.LEGS to 1073, Equipment.HEAD to 1161)
        val DRAGONHIDE = mapOf(Equipment.CHEST to 1135, Equipment.LEGS to 1099)
    }

    private fun bot(level: Int, prayer: Int = 43, combat: Int = 90, defence: Int = level): Bot {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.preferences.isSkiller).thenReturn(false)
        `when`(bot.combatLevel).thenReturn(combat)
        for (id in listOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE, SKILL_HITPOINTS, SKILL_RANGED, SKILL_MAGIC,
            SKILL_PRAYER)) {
            val wanted = when (id) { SKILL_PRAYER -> prayer; SKILL_DEFENCE -> defence; else -> level }
            `when`(bot.skill(id).staticLevel).thenReturn(wanted)
            `when`(bot.skill(id).level).thenReturn(wanted)
            val skill = bot.skill(id)
            `when`(bot.skills.getSkill(id)).thenReturn(skill)
        }
        return bot
    }

    private fun outfit(weapon: Int, armour: Map<Int, Int>, ammo: Int? = null, spell: CombatSpell? = null) =
        CombatLoadout(Array<Int?>(14) { armour[it] }.also {
            it[Equipment.WEAPON] = weapon
            it[Equipment.AMMUNITION] = ammo
        }, spell?.let { CombatSpellDefinition.getSpells()[it] })

    @Test
    fun aPartyAtTheMoleNeedsEveryLevel() {
        val mole = BossTarget.MOLE
        assertTrue(BossReadiness.levelsReady(bot(65), mole, true))
        assertFalse(BossReadiness.levelsReady(bot(64), mole, true))
        assertFalse(BossReadiness.levelsReady(bot(65, prayer = 42), mole, true))
        assertFalse(BossReadiness.levelsReady(bot(65, defence = 59), mole, true))
        assertFalse(BossReadiness.levelsReady(bot(65, combat = 64), mole, true))
    }

    @Test
    fun magicTakesTenLevelsMore() {
        assertTrue(BossReadiness.levelsReady(bot(65), BossTarget.MOLE, true, BotGearPurpose.RANGED))
        assertFalse(BossReadiness.levelsReady(bot(74), BossTarget.MOLE, true, BotGearPurpose.MAGIC))
        assertTrue(BossReadiness.levelsReady(bot(75), BossTarget.MOLE, true, BotGearPurpose.MAGIC))
    }

    @Test
    fun onlyTheMoleIsFoughtAlone() {
        val strongest = bot(99, prayer = 99, combat = 126)
        for (target in BossTarget.entries) {
            assertEquals(target == BossTarget.MOLE, BossReadiness.levelsReady(strongest, target, false)) { "$target" }
            assertTrue(BossReadiness.levelsReady(strongest, target, true)) { "$target" }
        }
    }

    @Test
    fun weakOrSlowWeaponsAndThinArmourStayAtHome() {
        val bot = bot(80)
        fun ready(target: BossTarget, weapon: Int, armour: Map<Int, Int> = ADAMANT, group: Boolean = true) =
            BossReadiness.gearReady(bot, target, group, BotGearPurpose.MELEE, outfit(weapon, armour))
        assertTrue(ready(BossTarget.MOLE, RUNE_SCIMITAR))
        assertFalse(ready(BossTarget.MOLE, RUNE_TWO_HANDED))
        assertFalse(ready(BossTarget.MOLE, RUNE_SCIMITAR, ADAMANT - Equipment.HEAD))
        assertFalse(ready(BossTarget.CHAOS_ELEMENTAL, RUNE_SCIMITAR))
        assertTrue(ready(BossTarget.CHAOS_ELEMENTAL, DRAGON_LONGSWORD))
        assertFalse(ready(BossTarget.MOLE, DRAGON_LONGSWORD, group = false))
        assertTrue(ready(BossTarget.MOLE, WHIP, group = false))
    }

    @Test
    fun highLevelsAloneDoNotMakeABotFightTheMoleWithoutCompany() {
        val bot = bot(99, prayer = 99, combat = 126)
        fun alone(weapon: Int) = BossReadiness.readyAlone(bot, BossTarget.MOLE, BotGearPurpose.MELEE,
            outfit(weapon, ADAMANT))
        assertTrue(alone(WHIP))
        assertFalse(alone(RUNE_SCIMITAR))
        assertFalse(BossReadiness.readyAlone(bot, BossTarget.MOLE, BotGearPurpose.MELEE, null))
    }

    @Test
    fun aBowIsJudgedWithItsArrows() {
        val bot = bot(80)
        fun ready(ammo: Int) = BossReadiness.gearReady(bot, BossTarget.MOLE, true, BotGearPurpose.RANGED,
            outfit(MAGIC_SHORTBOW, DRAGONHIDE, ammo))
        assertTrue(ready(ADAMANT_ARROW))
        assertTrue(BossReadiness.weaponPower(bot, MAGIC_SHORTBOW, BotGearPurpose.RANGED, IRON_ARROW) <
            BossReadiness.weaponPower(bot, MAGIC_SHORTBOW, BotGearPurpose.RANGED, ADAMANT_ARROW))
    }

    @Test
    fun magicNeedsAWaveSpell() {
        val bot = bot(80)
        fun ready(spell: CombatSpell) = BossReadiness.gearReady(bot, BossTarget.MOLE, true, BotGearPurpose.MAGIC,
            outfit(1381, emptyMap(), spell = spell))
        assertFalse(ready(CombatSpell.FIRE_BLAST))
        assertTrue(ready(CombatSpell.FIRE_WAVE))
    }

    @Test
    fun everyYellFitsTheChannelAndNamesTheBossAndTheBank() {
        BossOutingSpeechPool.load()
        val bot = bot(80)
        val phrases = generateSequence { BossOutingSpeechPool.take(bot, BossOutingSpeechPool.Speech.YELL) }
            .take(100).toSet()
        assertTrue(phrases.size > 1)
        val banks = listOf(SubZone.FALADOR_EAST_BANK, SubZone.EDGEVILLE_MAIN, SubZone.VARROCK_MARKETPLACE,
            SubZone.AL_KHARID_BANK)
        for (phrase in phrases) for (target in BossTarget.entries) for (bank in banks) {
            val text = BossOutingSpeechPool.yellText(phrase, target, bank)
            assertTrue(WorldYell.isValid(text)) { text }
            assertFalse('{' in text) { text }
            assertTrue("bank" in text) { text }
        }
    }
}
