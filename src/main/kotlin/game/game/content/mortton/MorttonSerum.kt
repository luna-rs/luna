package game.content.mortton

import api.attr.Attr
import api.predef.*
import api.predef.ext.scheduleOnce
import game.content.mortton.ShadesOfMortton as Quest
import io.luna.game.model.EntityState
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player

/**
 * Dose handling and player-specific cures in Mort'ton.
 *
 * @author lare96
 */
object MorttonSerum {
    const val ASHES = 592
    const val WATER = 227
    const val ASHES_VIAL = 3406
    const val VIAL = 229
    const val LEVEL = 15
    const val OLIVE_OIL = 3424

    val temporary = listOf(3408, 3410, 3412, 3414)
    val permanent = listOf(3416, 3417, 3418, 3419)
    private const val RAZMIRE_CURED = 1 shl 6
    private const val ULSQUIRE_CURED = 1 shl 5
    private var Npc.curedAppearanceUntil by Attr.long { 0L }
    private var Player.razmireUntil by Attr.long { 0L }
    private var Player.ulsquireUntil by Attr.long { 0L }

    val locals = mapOf(1257 to 1255, 1258 to 1256, 1261 to 1259, 1262 to 1260)

    fun treatLocal(player: Player, npc: Npc, slot: Int, id: Int) {
        val face = locals[npc.id] ?: return
        if (player.inventory[slot]?.id != id || npc.state != EntityState.ACTIVE || !npc.isAlive) return
        consumeDose(player, slot, id)
        showCured(npc, face, 50)
        val reward = when (rand(255)) {
            in 0..58 -> Item(ShadeRewards.COINS, rand(10, 20))
            in 59..84 -> Item(ShadeRewards.SWAMP_PASTE, rand(1, 20))
            in 85..104 -> Item(3428, rand(1, 3))
            in 105..119 -> Item(3426, rand(1, 3))
            in 120..127 -> Item(3424)
            in 128..138 -> Item(3422)
            in 139..168 -> Item(WATER, rand(1, 3))
            in 169..208 -> Item(1511, rand(1, 5))
            in 209..242 -> Item(203, rand(1, 3))
            in 243..245 -> Item(FlamtaerTemple.HAMMER)
            else -> Item(VIAL, rand(1, 3))
        }
        player.giveItem(reward)
        player.newDialogue().npc(face, "I feel better already. Please take this for helping me.").open()
    }

    fun cured(player: Player, razmire: Boolean): Boolean =
        Quest.hasFlag(player, if (razmire) RAZMIRE_CURED else ULSQUIRE_CURED) ||
            player.world.currentTick < if (razmire) player.razmireUntil else player.ulsquireUntil

    fun treat(player: Player, npc: Npc, slot: Int, id: Int) {
        if (player.inventory[slot]?.id != id || npc.state != EntityState.ACTIVE) return
        val razmire = npc.baseId == Quest.RAZMIRE_AFFLICTED || npc.baseId == Quest.RAZMIRE
        val permanentDose = id in permanent
        val flag = if (razmire) RAZMIRE_CURED else ULSQUIRE_CURED
        val speaker = if (razmire) Quest.RAZMIRE else Quest.ULSQUIRE
        if (Quest.hasFlag(player, flag)) {
            player.newDialogue().npc(speaker, "You've already cured me. Keep that dose for someone else.").open()
            return
        }
        consumeDose(player, slot, id)
        if (permanentDose) {
            Quest.setFlag(player, flag)
            val coins = rand(180, 220)
            player.giveItem(Item(995, coins))
            player.sendMessage("The villager thanks you for the permanent cure and gives you $coins coins.")
        } else {
            val until = player.world.currentTick + if (Quest.stage(player) >= Quest.MADE_SERUM) 200 else 1
            if (razmire) player.razmireUntil = until else player.ulsquireUntil = until
        }
        if (!permanentDose && Quest.stage(player) < Quest.MADE_SERUM) {
            showCured(npc, speaker, 1)
            player.newDialogue().npc(speaker, "I can think clearly for a moment. A freshly brewed serum might last longer.").open()
        } else {
            MorttonDialogue.talk(player, npc, razmire)
        }
    }

    fun showCured(npc: Npc, speaker: Int, ticks: Int = 200) {
        val until = npc.world.currentTick + ticks
        if (until <= npc.curedAppearanceUntil) return
        npc.curedAppearanceUntil = until
        if (npc.id != speaker) npc.transformKeepingLevels(speaker)
        npc.world.scheduleOnce(ticks) {
            if (npc.curedAppearanceUntil == until && npc.state == EntityState.ACTIVE && npc.id == speaker) {
                npc.resetTransform()
            }
        }
    }

    private fun consumeDose(player: Player, slot: Int, id: Int) {
        val family = if (id in permanent) permanent else temporary
        player.inventory[slot] = Item(family.getOrNull(family.indexOf(id) + 1) ?: VIAL)
    }
}
