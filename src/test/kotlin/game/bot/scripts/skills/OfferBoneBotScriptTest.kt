package game.bot.scripts.skills

import api.bot.script.InventoryProductionFixtures
import api.predef.*
import com.google.gson.JsonObject
import game.bot.scripts.skills.OfferBoneBotScript.OfferBoneData
import game.skill.prayer.Bone
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Verifies which bots take which bones to the Wilderness chaos altar.
 *
 * @author cbartram
 */
class OfferBoneBotScriptTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun fixtures() = InventoryProductionFixtures.initializeCombat()

        private const val RUNE_SCIMITAR = 1333
        private const val LOBSTER = 379
        private val ALL = Bone.entries
    }

    /**
     * A confident fighter with food, a weapon and [bones] in the bank.
     */
    private fun fighter(vararg bones: Item): Bot {
        val bot = InventoryProductionFixtures.bot()
        `when`(bot.preferences.isSkiller).thenReturn(false)
        `when`(bot.preferences.pk).thenReturn(mock(io.luna.game.model.mob.bot.brain.BotPkPreference::class.java,
            RETURNS_DEEP_STUBS))
        `when`(bot.preferences.pk!!.build().targetLevel(anyInt())).thenReturn(99)
        `when`(bot.personality.confidence).thenReturn(0.8)
        `when`(bot.personality.intelligence).thenReturn(0.5)
        `when`(bot.combatLevel).thenReturn(80)
        for (id in listOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE, SKILL_HITPOINTS, SKILL_PRAYER)) {
            `when`(bot.skill(id).staticLevel).thenReturn(70)
            `when`(bot.skill(id).level).thenReturn(70)
            val skill = bot.skill(id)
            `when`(bot.skills.getSkill(id)).thenReturn(skill)
        }
        InventoryProductionFixtures.bank(bot, Item(RUNE_SCIMITAR), Item(LOBSTER, 50), *bones)
        return bot
    }

    private fun select(bot: Bot, bones: Collection<Bone> = ALL) = OfferBoneBotScript.select(bot, 2.hours, bones)

    @Test
    fun fighterTakesItsBestBones() {
        val script = select(fighter(Item(Bone.BIG_BONES.id, 100), Item(Bone.DRAGON_BONES.id, 12)))
        assertEquals(Bone.DRAGON_BONES, script?.bone)
        assertEquals(12, script?.load)
        assertEquals(45.minutes, script?.duration)
    }

    @Test
    fun onlyTheOfferedChoicesCount() {
        val bot = fighter(Item(Bone.BIG_BONES.id, 100), Item(Bone.DRAGON_BONES.id, 12))
        val script = select(bot, listOf(Bone.BIG_BONES))
        assertEquals(Bone.BIG_BONES, script?.bone)
        assertEquals(OfferBoneBotScript.MAX_LOAD, script?.load)
    }

    @Test
    fun cheapOrFewBonesAreNotWorthTheWalk() {
        assertNull(select(fighter(Item(Bone.BONES.id, 500))))
        assertNull(select(fighter(Item(Bone.DRAGON_BONES.id, OfferBoneBotScript.MIN_LOAD - 1))))
    }

    @Test
    fun timidWeakAndSkillingBotsStayAway() {
        val bones = Item(Bone.DRAGON_BONES.id, 50)
        assertNotNull(select(fighter(bones)))
        assertNull(select(fighter(bones).also { `when`(it.personality.confidence).thenReturn(0.4) }))
        assertNull(select(fighter(bones).also { `when`(it.combatLevel).thenReturn(50) }))
        assertNull(select(fighter(bones).also { `when`(it.preferences.pk).thenReturn(null) }))
        assertNull(select(fighter(bones).also { `when`(it.preferences.isSkiller).thenReturn(true) }))
    }

    @Test
    fun loadShrinksToWhatTheBotCanAffordToLose() {
        val bones = Item(Bone.DRAGON_BONES.id, 20)
        val bot = fighter(bones)
        val economy = bot.world.economy
        try {
            doReturn(1_000L).`when`(economy).getPrice(Bone.DRAGON_BONES.id)
            // The bones are all the wealth, so losing even the smallest load is past any budget.
            assertNull(select(bot))
            InventoryProductionFixtures.bank(bot, Item(995, 40_000))
            val load = select(bot)?.load ?: 0
            assertEquals(true, load in OfferBoneBotScript.MIN_LOAD until OfferBoneBotScript.MAX_LOAD, "load=$load")
        } finally {
            doReturn(0L).`when`(economy).getPrice(Bone.DRAGON_BONES.id)
        }
    }

    @Test
    fun tripWithoutAnOfferingIsNotPlannedAgainSoon() = runBlocking<Unit> {
        val bot = fighter(Item(Bone.DRAGON_BONES.id, 50))
        val script = select(bot)
        assertNotNull(script)
        script!!.finish()
        assertNull(select(bot))
    }

    @Test
    fun reservedBonesAreNotTaken() = runBlocking<Unit> {
        val bot = fighter(Item(Bone.DRAGON_BONES.id, 50))
        PrayerBoneStock.retainPurchase(bot, Bone.DRAGON_BONES.id, 500)
        assertNull(select(bot))
        val script = OfferBoneBotScript(bot, Bone.DRAGON_BONES, 30.minutes, 14, LOBSTER)
        assertFalse(script.onInit(true))
        InventoryProductionFixtures.bank(bot, Item(Bone.DRAGON_BONES.id, 10))
        assertTrue(script.onInit(true))
    }

    @Test
    fun botThatReachedItsPrayerLevelStaysAway() {
        val bot = fighter(Item(Bone.DRAGON_BONES.id, 50))
        `when`(bot.preferences.pk!!.build().targetLevel(SKILL_PRAYER)).thenReturn(70)
        assertNull(select(bot))
    }

    @Test
    fun sessionSurvivesALogout() {
        val bot = fighter(Item(Bone.DRAGON_BONES.id, 50))
        val saved = JsonObject().also { OfferBoneBotScript(bot, Bone.DRAGON_BONES, 30.minutes, 14, LOBSTER).snapshot().save(it) }
        val restored = OfferBoneBotScript(bot, OfferBoneData().also { it.load(saved) })
        assertEquals(Bone.DRAGON_BONES, restored.bone)
        assertEquals(14, restored.load)
        assertEquals(LOBSTER, restored.food)
        assertEquals(30.minutes, restored.duration)
        assertEquals(listOf(OfferBoneBotScript.ZONE), restored.zones)
    }
}
