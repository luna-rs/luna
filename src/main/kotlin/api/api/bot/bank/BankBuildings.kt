package api.bot.bank

import api.bot.webwalk.model.BankDefinition
import api.bot.webwalk.walk.WebWalker
import api.bot.zone.Zone

/**
 * One bank as a player sees it: the booths and bankers of the web that stand together, such as the six booths of Varrock
 * West. Varrock East, which is listed in the same zone, is a building of its own.
 *
 * How bot banking fits together: see [BankTrip].
 *
 * @property id The id of its first bank, in the order of the ids.
 * @property banks Its booths and bankers.
 * @property zones The zones that list its banks.
 */
class BankBuilding(val id: String, val banks: List<BankDefinition>, val zones: Set<Zone>) {
    override fun toString() = id
}

/**
 * Groups the banks of the web into [BankBuilding]s, once, the first time they are asked for.
 *
 * @author TheLining
 */
object BankBuildings {

    /**
     * How far apart, in tiles, two stands on the same plane can be and still be in the same building. The booths of one
     * bank are two tiles apart, and different banks are tens of tiles apart.
     */
    private const val SPACING = 8

    /**
     * The banks that [byBank] was made from, so that it is made again if the web is.
     */
    @Volatile
    private var source: List<BankDefinition>? = null

    /**
     * The building of each bank, keyed by the bank's id.
     */
    @Volatile
    private var byBank: Map<String, BankBuilding> = emptyMap()

    /**
     * Finds the building that a bank of the web is in.
     */
    fun of(bank: BankDefinition): BankBuilding = index()[bank.id] ?: BankBuilding(bank.id, listOf(bank), zonesOf(bank))

    private fun index(): Map<String, BankBuilding> {
        val banks = WebWalker.banks()
        if (source === banks) {
            return byBank
        }
        synchronized(this) {
            if (source !== banks) {
                byBank = group(banks)
                source = banks
            }
            return byBank
        }
    }

    /**
     * Puts stands that are within [SPACING] of each other, or of another stand of the group, in one building.
     */
    private fun group(banks: List<BankDefinition>): Map<String, BankBuilding> {
        val parent = IntArray(banks.size) { it }
        fun root(index: Int): Int {
            var at = index
            while (parent[at] != at) {
                parent[at] = parent[parent[at]]
                at = parent[at]
            }
            return at
        }
        for (a in banks.indices) {
            for (b in a + 1 until banks.size) {
                val first = banks[a].stand
                val second = banks[b].stand
                if (first.z == second.z && first.computeLongestDistance(second) <= SPACING) {
                    parent[root(a)] = root(b)
                }
            }
        }
        val result = HashMap<String, BankBuilding>()
        for (members in banks.indices.groupBy(::root).values) {
            val inside = members.map { banks[it] }.sortedBy { it.id }
            val building = BankBuilding(inside.first().id, inside, inside.flatMap(::zonesOf).toSet())
            inside.forEach { result[it.id] = building }
        }
        return result
    }

    /**
     * The zone that lists a bank, from its id, which the generator makes of the zone's name and the index of its anchor.
     */
    private fun zonesOf(bank: BankDefinition): Set<Zone> {
        val name = bank.id.substringBeforeLast('_')
        return Zone.entries.filter { it.name.equals(name, ignoreCase = true) }.toSet()
    }
}
