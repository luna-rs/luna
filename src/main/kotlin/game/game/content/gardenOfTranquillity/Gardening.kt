package game.content.gardenOfTranquillity

import api.predef.*
import api.predef.ext.*
import io.luna.game.model.item.Item
import io.luna.game.model.mob.Player
import game.content.gardenOfTranquillity.Garden as Q
import game.skill.farming.Farming
import game.skill.farming.patch.Crop
import io.luna.game.model.mob.Npc

/**
 * Gardeners check crops grown in the assigned local plots. Normal gardener services stay available.
 *
 * @author lare96
 */
object Gardening {
    const val TROWEL = Farming.GARDENING_TROWEL
    const val CHARM = "Charm: Could you help with the palace garden?"
    const val SERVICE = "I need help with my patch."

    /**
 * The farming favour, its local crop and the seeds the gardener supplies.
 *
 * @author lare96
 */
    enum class Favour(val npc: Int, val bit: Int, val patches: IntRange, val cropId: Int, val request: String,
                     vararg val beds: Bed) {
        ELSTAN(2323, 967, 7847..7847, 5096, "Grow marigolds in my flower patch and bring me one.", Bed.DELPHINIUM),
        LYRA(2326, 968, 8556..8557, 5319, "Grow onions in one of my allotments. Leave them for me to see.",
            Bed.PINK_ORCHID, Bed.YELLOW_ORCHID),
        KRAGEN(2325, 971, 8554..8555, 5324, "Grow cabbages in either allotment and show me before you harvest.",
            Bed.SNOWDROP);

        fun state(p: Player) = Q.value(p, bit)
        fun grown(p: Player) = patches.any {
            val patch = Farming.findPatch(it, p)
            patch != null && patch.crop?.seedId == cropId && patch.harvestReady() && !patch.dead && !patch.diseased
        }
    }

    fun planted(p: Player, obj: Int, crop: Crop) {
        if (Q.stage(p) != 40) return
        val job = Favour.entries.firstOrNull { obj in it.patches && crop.seedId == it.cropId } ?: return
        if (job.state(p) !in 1..2) return
        Q.set(p, job.bit, 2)
        if (job != Favour.ELSTAN) Q.set(p, (if (job == Favour.LYRA) 969 else 974) + obj - job.patches.first, 1)
    }

    fun picked(p: Player, obj: Int, crop: Crop) {
        if (obj == 7847 && crop.seedId == 5096 && Q.value(p, 967) == 2) Q.set(p, 967, 3)
    }

    fun talk(p: Player, npc: Npc, normal: () -> Unit) {
        val job = Favour.entries.firstOrNull { it.npc == npc.id }
        if (Q.stage(p) != 40 || Q.RING !in p.equipment || (job == null && npc.id !in listOf(2324, 2339))) {
            normal()
            return
        }
        p.newDialogue().npc(npc.id, "Have you come about the royal garden?")
            .options(CHARM, { visitor -> persuade(visitor, npc.id, job) }, SERVICE, { normal() }).open()
    }

    private fun persuade(p: Player, id: Int, job: Favour?) {
        if (Q.stage(p) != 40 || Q.RING !in p.equipment) return
        Farming.update(p)
        val reply = when {
            id == 2324 -> {
                if (Q.value(p, 976) == 0) Q.set(p, 976, 1)
                "Take secateurs to the last White Tree atop Ice Mountain. Pot a cutting and water it."
            }
            id == 2339 && Q.value(p, 988) >= 2 -> {
                Q.set(p, 978, 1)
                "Break rune essence with a hammer. Grind the shards and stir the dust into plant cure."
            }
            id == 2339 -> "Bernald tends a remarkable vine by the inn in Burthorpe."
            job == null -> return
            job.state(p) == 0 -> {
                Q.set(p, job.bit, 1)
                job.request
            }
            job.state(p) < 3 && job == Favour.ELSTAN -> job.request
            job.state(p) < 3 && (job.state(p) != 2 || !job.grown(p)) -> job.request
            job == Favour.ELSTAN && job.state(p) == 3 && 6010 !in p.inventory -> "Bring me the marigolds you picked."
            else -> {
                val missing = job.beds.filter { !it.finished(p) && it.state(p) < 4 && !Q.owns(p, it.seed) }
                val cost = if (job == Favour.ELSTAN && job.state(p) == 3) listOf(Item(6010)) else emptyList()
                val seeds = missing.map { Item(it.seed, if (it.pot) 3 else 4) }
                if (!Q.exchange(p, cost, *seeds.toTypedArray())) return
                Q.set(p, job.bit, if (job == Favour.ELSTAN) 4 else 3)
                if (missing.isEmpty()) "How are your plants doing?" else "These should brighten up the palace garden. Take good care of them."
            }
        }
        p.newDialogue().npc(id, reply).open()
    }

    fun bernald(p: Player) {
        val reply = when {
            Q.stage(p) != 40 || Q.RING !in p.equipment -> "My family has tended these vines for generations."
            Q.value(p, 988) == 0 -> {
                Q.set(p, 988, 1)
                "Save my vines and I'll share the seeds. Try some plant cure."
            }
            Q.value(p, 988) == 1 -> "Use the cure on my diseased vines."
            Q.value(p, 988) in 2..3 -> {
                Q.set(p, 988, 3)
                "Perhaps Alain in Taverley knows of a stronger cure."
            }
            else -> {
                if (Bed.VINE.state(p) < 4 && Q.give(p, 6456, 4)) Q.set(p, 972, 1)
                "The vines are healthy again! You have earned a share of the crop."
            }
        }
        p.newDialogue().npc(2580, reply).open()
    }

    fun cure(p: Player, item: Int) {
        if (Q.stage(p) != 40) return
        val state = Q.value(p, 988)
        if (item == 6036 && state == 1 && Q.exchange(p, listOf(Item(item)), Item(229))) {
            Q.set(p, 988, 2)
            p.sendMessage("The leaves curl up again. Tell Bernald the cure failed.")
        } else if (item == 6468 && state == 3 && Q.exchange(p, listOf(Item(item)), Item(229))) {
            Q.set(p, 988, 4)
            p.sendMessage("The vines are recovering. Tell Bernald.")
        }
    }

    fun cut(p: Player) {
        if (Q.stage(p) != 40 || Q.value(p, 976) == 0 || Bed.TREE.state(p) >= 4 ||
            (6461..6464).any { Q.owns(p, it) }) return
        if (Q.give(p, 6461)) {
            Q.set(p, 976, 2)
            p.sendMessage("You take a cutting. Put it in a filled plant pot and water it.")
        }
    }

    fun water(p: Player, can: Int) {
        if (Q.stage(p) == 40 && Q.exchange(p, listOf(Item(6462), Item(can)), Item(6463), Item(Farming.lowerWateringCan(can)))) {
            Q.grow(p, 6463, 300)
            p.sendMessage("You water the shoot. Give it a few minutes to take root.")
        }
    }
}
