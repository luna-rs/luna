package game.bot.scripts.skills

import api.bot.script.InventoryBotScript
import api.bot.action.BotFarmingActionHandler
import api.bot.script.InventoryBotScript.Companion.InventoryScriptData
import api.bot.webwalk.plan.BankAccess
import api.bot.zone.SubZone
import api.predef.*
import api.predef.ext.*
import com.google.gson.JsonObject
import com.google.gson.JsonArray
import engine.bot.gear.BotGearLocator
import game.content.sailing.Entrana
import game.skill.farming.Farming
import game.skill.farming.allotment.AllotmentPatchLocation
import game.skill.farming.allotment.AllotmentSeed
import game.skill.farming.bush.BushPatch
import game.skill.farming.bush.BushPatchLocation
import game.skill.farming.flower.FlowerPatch
import game.skill.farming.flower.FlowerPatchLocation
import game.skill.farming.flower.FlowerSeed
import game.skill.farming.flower.FlowerProtection
import game.skill.farming.herb.HerbPatchLocation
import game.skill.farming.hops.HopsPatchLocation
import game.skill.farming.patch.CompostType
import game.skill.farming.patch.Crop
import game.skill.farming.patch.FarmingPatch
import game.skill.farming.patch.HealthCheckPatch
import game.skill.farming.patch.PatchLocation
import game.skill.farming.patch.PickablePatch
import game.skill.farming.special.BelladonnaPatch
import game.skill.farming.special.SpecialPatchLocation
import game.skill.farming.tree.AbstractTreePatch
import game.skill.farming.tree.ChopPatchTreeAction
import game.skill.farming.tree.TreePatchLocation
import game.skill.farming.tree.TreeSapling
import game.skill.farming.fruitTree.FruitTreePatch
import game.skill.farming.fruitTree.FruitTreePatchLocation
import game.skill.woodcutting.cutTree.Axe
import io.luna.game.model.EntityState
import io.luna.game.model.item.Equipment
import io.luna.game.model.item.Item
import io.luna.game.model.mob.bot.Bot
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * Visits native farming plots through normal player packets, sharing the same inventory and travel lifecycle.
 * Dead crops are cleared, weeds raked, disease cured and mature crops harvested before replanting owned seeds.
 * Owned compost and charged watering cans are optional. Native handlers alone consume supplies, change patch
 * state and award experience. The visit ends when no useful work remains; it never waits for crops to grow.
 *
 * The inherited lifecycle supplies travel, verified banking and persistent failure budgets. When a harvest needs
 * more room, a nearby leprechaun can note carried crops before the script falls back to banking. Saved visits retain
 * a patch key and seed choice, then re-read native patch state
 * and stock. Owned scarecrows are placed for growing sweetcorn, preserved while needed and recovered afterwards.
 * Flowers protecting a growing allotment are preserved. Entrana visits require the
 * native equipment restriction. Trees use native pruning, one-time health checks, chopping and stump digging.
 * Fruit is picked before considering replacement; profit visits preserve healthy trees for produce regrowth.
 * Training can replace mature trees only with an owned, plantable sapling and usable tools. Raw seeds must first
 * become saplings through native pot preparation, which is a separate activity. Bushes and cactus have health checked
 * once, then are picked and left standing for native produce regrowth. Mushrooms and belladonna use normal finite
 * harvests. Belladonna visits preserve existing hand gear or equip suitable owned hand gear through the equipment API.
 * Stored tools and fertilizer are retrieved through native leprechaun exchanges before the usual banking lifecycle.
 * Nearby plots sharing one mapped farm can be visited in one session with one carried tool set. Completed runs can
 * put carried farming tools away with a nearby leprechaun; seeds and harvests stay carried.
 *
 * @param bot The farmer.
 * @param location First native patch identity, independent of its changing appearance.
 * @param seedId Optional seed selected for replanting; zero means tend or harvest only.
 * @param duration Maximum visit duration, including travel and banking.
 * @property replantTrees Whether to rotate mature trees when another owned sapling can be planted.
 * @param nearbyVisits Additional plots at the same mapped farm, sharing preparation, banking and retry budgets.
 * @author lare96
 */
class FarmingBotScript(
    bot: Bot,
    location: PatchLocation,
    seedId: Int,
    duration: Duration,
    val replantTrees: Boolean = false,
    nearbyVisits: List<Visit> = emptyList()
) : InventoryBotScript(bot, duration, mutableListOf(SITES.getValue(location))) {
    override val trainingSkill = SKILL_FARMING
    override val verifiedProductionWithdrawals = true

    /**
     * One intended native plot and its optional planting recipe, without copying crop state.
     *
     * @author lare96
     */
    data class Visit(val location: PatchLocation, val seedId: Int)

    private val visits = (listOf(Visit(location, seedId)) + nearbyVisits.filter {
        SITES[it.location] == SITES.getValue(location)
    }).distinctBy { it.location }
    private var visitIndex = 0
    private var portableSuppliesOnly = false
    private var purchaseMaximumCoins: Long? = null
    private var purchaseSpentCoins = 0L
    private var purchaseUnitPrices = emptyMap<Int, Long>()

    /**
     * Captures one finite visit's purchase allowance and input ceilings before the activity starts.
     * Actual shop payments debit this same allowance before suspending, including partial preparations.
     */
    fun limitPurchases(maximumCoins: Long, maximumUnitPrices: Map<Int, Long>): FarmingBotScript {
        require(maximumCoins >= 0L && maximumUnitPrices.size <= 32)
        require(maximumUnitPrices.all { (id, price) -> id >= 0 && price > 0L })
        check(purchaseMaximumCoins == null) { "This farming visit already has a purchase allowance." }
        purchaseMaximumCoins = maximumCoins
        purchaseUnitPrices = maximumUnitPrices.toMap()
        return this
    }

    /**
     * Native patch currently being attended in this bounded run.
     */
    val location: PatchLocation get() = visits[visitIndex].location

    /**
     * Optional planting recipe for the current plot.
     */
    val seedId: Int get() = visits[visitIndex].seedId

    companion object {
        /**
         * Native farming plots and their shared activity areas, using each area's parent travel and banking hub.
         */
        val SITES: Map<PatchLocation, SubZone> = linkedMapOf(
            AllotmentPatchLocation.FALADOR_NW to SubZone.FALADOR_FARM,
            AllotmentPatchLocation.FALADOR_SE to SubZone.FALADOR_FARM,
            HerbPatchLocation.FALADOR to SubZone.FALADOR_FARM,
            FlowerPatchLocation.FALADOR to SubZone.FALADOR_FARM,
            AllotmentPatchLocation.CATHERBY_NORTH to SubZone.CATHERBY_FARM,
            AllotmentPatchLocation.CATHERBY_SOUTH to SubZone.CATHERBY_FARM,
            HerbPatchLocation.CATHERBY to SubZone.CATHERBY_FARM,
            FlowerPatchLocation.CATHERBY to SubZone.CATHERBY_FARM,
            AllotmentPatchLocation.ARDOUGNE_NORTH to SubZone.ARDOUGNE_FARM,
            AllotmentPatchLocation.ARDOUGNE_SOUTH to SubZone.ARDOUGNE_FARM,
            HerbPatchLocation.ARDOUGNE to SubZone.ARDOUGNE_FARM,
            FlowerPatchLocation.ARDOUGNE to SubZone.ARDOUGNE_FARM,
            AllotmentPatchLocation.PORT_PHASMATYS_NORTH to SubZone.PORT_PHASMATYS_FARM,
            AllotmentPatchLocation.PORT_PHASMATYS_SOUTH to SubZone.PORT_PHASMATYS_FARM,
            HerbPatchLocation.PORT_PHATASMYS to SubZone.PORT_PHASMATYS_FARM,
            FlowerPatchLocation.PORT_PHASMATYS to SubZone.PORT_PHASMATYS_FARM,
            HopsPatchLocation.YANILLE to SubZone.YANILLE_HOPS,
            HopsPatchLocation.ENTRANA to SubZone.ENTRANA_HOPS,
            HopsPatchLocation.LUMBRIDGE to SubZone.LUMBRIDGE_HOPS,
            HopsPatchLocation.MCGRUBORS_WOOD to SubZone.MCGRUBORS_HOPS,
            TreePatchLocation.TAVERLEY to SubZone.TAVERLEY_TREE_PATCH,
            TreePatchLocation.FALADOR to SubZone.FALADOR_TREE_PATCH,
            TreePatchLocation.VARROCK to SubZone.VARROCK_TREE_PATCH,
            TreePatchLocation.LUMBRIDGE to SubZone.LUMBRIDGE_TREE_PATCH,
            FruitTreePatchLocation.GNOME_STRONGHOLD to SubZone.GNOME_STRONGHOLD_FRUIT_PATCH,
            FruitTreePatchLocation.GNOME_VILLAGE to SubZone.GNOME_VILLAGE_FRUIT_PATCH,
            FruitTreePatchLocation.BRIMHAVEN to SubZone.BRIMHAVEN_FRUIT_PATCH,
            FruitTreePatchLocation.CATHERBY to SubZone.CATHERBY_FRUIT_PATCH,
            BushPatchLocation.CHAMPIONS_GUILD to SubZone.CHAMPIONS_GUILD_BUSH_PATCH,
            BushPatchLocation.RIMMINGTON to SubZone.RIMMINGTON_BUSH_PATCH,
            BushPatchLocation.ARDOUGNE to SubZone.ARDOUGNE_BUSH_PATCH,
            BushPatchLocation.ETCETERIA to SubZone.ETCETERIA_BUSH_PATCH,
            SpecialPatchLocation.CACTUS to SubZone.AL_KHARID_CACTUS_PATCH,
            SpecialPatchLocation.MUSHROOM to SubZone.CANIFIS_MUSHROOM_PATCH,
            SpecialPatchLocation.BELLADONNA to SubZone.DRAYNOR_BELLADONNA_PATCH
        )

        /**
         * Saves the native patch key, optional seed and inherited duration and retry counters.
         * Crop state and growth timestamps remain in the player's existing Farming attributes.
         *
         * @author lare96
         */
        class FarmingData : InventoryScriptData() {
            /**
             * Native location key used by Farming's own persistence.
             */
            var patchKey = AllotmentPatchLocation.FALADOR_NW.key
            /**
             * Seed chosen for this visit, or zero for tending an existing crop only.
             */
            var seedId = 0
            /**
             * Preserves the factory's training/profit replacement policy across saved visits.
             */
            var replantTrees = false
            var visits: List<Visit> = emptyList()
            var visitIndex = 0
            var purchaseMaximumCoins: Long? = null
            var purchaseSpentCoins = 0L
            var purchaseUnitPrices = emptyMap<Int, Long>()
            override fun load(data: JsonObject) {
                super.load(data)
                patchKey = data.get("patchKey").asString
                seedId = data.get("seedId")?.asInt ?: 0
                replantTrees = data.get("replantTrees")?.asBoolean ?: false
                visits = data.getAsJsonArray("visits")?.map { entry ->
                    val visit = entry.asJsonObject
                    Visit(SITES.keys.first { it.key == visit.get("patchKey").asString }, visit.get("seedId").asInt)
                } ?: emptyList()
                visitIndex = data.get("visitIndex")?.asInt ?: 0
                purchaseMaximumCoins = data.get("purchaseMaximumCoins")?.asLong
                purchaseSpentCoins = data.get("purchaseSpentCoins")?.asLong ?: 0L
                val unitPrices = data.getAsJsonObject("purchaseUnitPrices")
                require(unitPrices == null || unitPrices.size() <= 32)
                purchaseUnitPrices = unitPrices?.entrySet()?.associate { it.key.toInt() to it.value.asLong }
                    ?: emptyMap()
                require(purchaseMaximumCoins?.let { it >= 0L } != false && purchaseSpentCoins >= 0L)
                require(purchaseUnitPrices.all { (id, price) -> id >= 0 && price > 0L })
                require(purchaseMaximumCoins != null || purchaseUnitPrices.isEmpty())
            }
            override fun save(data: JsonObject) {
                super.save(data)
                data.addProperty("patchKey", patchKey)
                data.addProperty("seedId", seedId)
                data.addProperty("replantTrees", replantTrees)
                data.add("visits", JsonArray().also { array -> visits.forEach { entry ->
                    array.add(JsonObject().also {
                        it.addProperty("patchKey", entry.location.key)
                        it.addProperty("seedId", entry.seedId)
                    })
                } })
                data.addProperty("visitIndex", visitIndex)
                purchaseMaximumCoins?.let { data.addProperty("purchaseMaximumCoins", it) }
                data.addProperty("purchaseSpentCoins", purchaseSpentCoins)
                data.add("purchaseUnitPrices", JsonObject().also { prices ->
                    purchaseUnitPrices.forEach { (id, price) -> prices.addProperty(id.toString(), price) }
                })
            }
        }
    }

    /**
     * One player interaction and its exact inventory prerequisites. A null input selects the first object option.
     * State-only operations verify their native result; long-running tree chopping can acknowledge its native action.
     *
     * @author lare96
     */
    private data class Work(val input: Item?, val tool: Int? = null, val output: Item? = null,
                            val progressCondition: () -> Boolean = { false }) {
        /**
         * Minimum carried quantities for the native handler's tool and material checks.
         */
        val supplies: List<Item> get() = listOfNotNull(input, tool?.let { Item(it) })
    }

    /**
     * Reads the native per-player plot; no script snapshot duplicates or overwrites this state.
     */
    val patch: FarmingPatch get() = Farming.patches(bot).getValue(location)

    /**
     * Restores a visit without replenishing retry budgets or advancing crop timers.
     */
    constructor(bot: Bot, data: FarmingData) : this(bot,
        data.visits.firstOrNull()?.location ?: SITES.keys.first { it.key == data.patchKey },
        data.visits.firstOrNull()?.seedId ?: data.seedId, data.duration, data.replantTrees, data.visits.drop(1)) {
        visitIndex = data.visitIndex.coerceIn(0, visits.lastIndex)
        data.purchaseMaximumCoins?.let { limitPurchases(it, data.purchaseUnitPrices) }
        purchaseSpentCoins = data.purchaseSpentCoins
        restoreInventoryState(data)
    }

    /**
     * Counts portable unnoted stock and exact native leprechaun storage, excluding worn equipment.
     */
    private fun owns(item: Item): Boolean = (if (portableSuppliesOnly)
        BotFarmingActionHandler.portableStock(bot, item.id) else BotFarmingActionHandler.stock(bot, item.id)) >= item.amount

    /**
     * Chooses executable alternatives after preparation without letting inaccessible native storage hide them.
     * Factory and preparation queries still include genuine stored ownership.
     */
    private inline fun <T> withPortableSupplies(block: () -> T): T {
        val previous = portableSuppliesOnly
        portableSuppliesOnly = true
        return try { block() } finally { portableSuppliesOnly = previous }
    }

    private fun selectedCrop(): Crop? = patch.findCrop(seedId)?.takeIf { bot.farming.level >= it.level }

    private fun replantAfterWork(crop: Crop?): Boolean = crop != null && (patch.dead || !patch.isOccupied() ||
        patch.harvestReady() && if (patch is AbstractTreePatch) replantTrees &&
            ((patch.crop as? TreeSapling)?.let { bot.woodcutting.level >= it.tree.level } ?: true)
        else patch !is HealthCheckPatch)

    /**
     * Replanting is optional and requires the native seed count, current level and planting tool.
     */
    private fun plantingCrop(): Crop? = selectedCrop()?.takeIf {
        owns(Item(it.seedId, patch.seedsRequired(it))) && owns(Item(patch.plantTool))
    }

    private inline fun <T> atVisit(index: Int, block: () -> T): T {
        val previous = visitIndex
        visitIndex = index
        return try { block() } finally { visitIndex = previous }
    }

    /**
     * Retains useful native work even when its mandatory tools, cure or explicitly selected seed are missing.
     * Healthy protected flowers and checked standing trees still do not create work merely to justify shopping.
     */
    private fun preparationForCurrent(): List<Item>? {
        if (location == HopsPatchLocation.ENTRANA && Entrana.isCarryingForbidden(bot)) return null
        val patch = patch
        val crop = selectedCrop()
        val supplies = when {
            patch is FlowerPatch && patch.scarecrow -> if (needsScarecrow()) null else listOf(Item(Farming.SPADE))
            patch.dead -> listOf(Item(Farming.SPADE))
            patch.diseased -> listOf(Item(if (patch is AbstractTreePatch || patch is BushPatch)
                listOf(Farming.MAGIC_SECATEURS, Farming.SECATEURS).firstOrNull { owns(Item(it)) }
                    ?: Farming.SECATEURS else Farming.PLANT_CURE))
            patch is AbstractTreePatch && patch.harvestReady() -> when {
                patch.canCheckHealth() || patch is FruitTreePatch && patch.canPick() -> emptyList()
                !replantTrees || crop == null -> null
                patch.stump -> listOf(Item(Farming.SPADE))
                patch.canChop() -> {
                    val planted = patch.crop as? TreeSapling
                    if (planted != null && bot.woodcutting.level < planted.tree.level) null
                    else treeAxe()?.let { axe ->
                        if (bot.equipment[Equipment.WEAPON]?.id == axe.id) emptyList() else listOf(Item(axe.id))
                    } ?: Axe.entries.filter { bot.woodcutting.level >= it.level }
                        .minByOrNull { it.level }?.let { listOf(Item(it.id)) }
                }
                else -> null
            }
            patch is HealthCheckPatch && patch.harvestReady() ->
                if (patch.canCheckHealth() || patch is PickablePatch && patch.canPick()) emptyList() else null
            patch.harvestReady() -> if (protectsAllotment()) null else listOfNotNull(patch.harvestTool?.let { Item(it) })
            patch.needsRaking() -> if (crop != null || needsScarecrow() && owns(Item(Farming.SCARECROW)))
                listOf(Item(Farming.RAKE)) else null
            !patch.isOccupied() && needsScarecrow() && owns(Item(Farming.SCARECROW)) -> listOf(Item(Farming.SCARECROW))
            !patch.isOccupied() && crop != null -> listOf(Item(crop.seedId, patch.seedsRequired(crop)), Item(patch.plantTool))
            else -> nextWork()?.supplies
        } ?: return null
        return buildList {
            addAll(supplies)
            if (crop != null && replantAfterWork(crop)) {
                add(Item(crop.seedId, patch.seedsRequired(crop)))
                add(Item(patch.plantTool))
                if (patch.needsRaking() || patch.dead) add(Item(Farming.RAKE))
                if (patch is AbstractTreePatch && patch.harvestReady()) {
                    val axe = treeAxe() ?: Axe.entries.filter { bot.woodcutting.level >= it.level }.minByOrNull { it.level }
                    axe?.takeIf { bot.equipment[Equipment.WEAPON]?.id != it.id }?.let { add(Item(it.id)) }
                }
            }
            if (needsGloves() && bot.equipment[Equipment.HANDS] == null) add(Item(harvestGloves() ?: 1059))
        }.groupBy { it.id }.map { (id, entries) -> Item(id, entries.maxOf { it.amount }) }
    }

    /**
     * Whether some remaining plot has meaningful native work that supply preparation can make possible.
     */
    fun canPrepare(): Boolean = (visitIndex..visits.lastIndex).any { atVisit(it) { preparationForCurrent() != null } }

    /**
     * Combines remaining plot recipes, sharing reusable tools while reserving each plot's consumed inputs.
     * Optional fertilizer is limited to owned stock and spare carrying space so harvests retain room.
     */
    fun preparationSupplies(): List<Item> = runSupplies(preparing = true)

    private fun runSupplies(preparing: Boolean): List<Item> {
        val supplied = (visitIndex..visits.lastIndex).flatMap { index -> atVisit(index) {
            if (preparing) preparationForCurrent().orEmpty() else withPortableSupplies {
                if (isEligible()) singleVisitSupplies() else emptyList()
            }
        } }
        val consumed = visits.mapTo(HashSet()) { it.seedId } + setOf(
            Farming.PLANT_CURE, Farming.SCARECROW, CompostType.COMPOST.itemId, CompostType.SUPERCOMPOST.itemId)
        val required = supplied.groupBy { it.id }.map { (id, entries) ->
            val amount = if (id in consumed) entries.sumOf { it.amount } else entries.maxOf { it.amount }
            Item(id, if (!preparing && id in consumed) minOf(amount,
                BotFarmingActionHandler.portableStock(bot, id).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) else amount)
        }.sortedBy { if (it.id in consumed) 1 else 0 }.toMutableList()
        val optional = (visitIndex..visits.lastIndex).flatMap { index -> atVisit(index) {
            if ((if (preparing) preparationForCurrent() == null else !isPortablyEligible()) || protectsAllotment()) emptyList() else buildList {
                if (patch.canApplyCompost() || replantAfterWork(selectedCrop()))
                    listOf(CompostType.SUPERCOMPOST.itemId, CompostType.COMPOST.itemId)
                    .firstOrNull { if (preparing) owns(Item(it)) else BotFarmingActionHandler.portableStock(bot, it) > 0 }
                    ?.let { add(Item(it)) }
                if (patch.canBeWatered) Farming.WATERING_CANS.asReversed()
                    .firstOrNull { if (preparing) owns(Item(it)) else BotFarmingActionHandler.portableStock(bot, it) > 0 }
                    ?.let { add(Item(it)) }
            }
        } }.groupBy { it.id }.map { (id, entries) ->
            Item(id, if (id in consumed) minOf(entries.sumOf { it.amount },
                (if (preparing) BotFarmingActionHandler.stock(bot, id) else BotFarmingActionHandler.portableStock(bot, id))
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) else 1)
        }
        var slots = required.sumOf { if (it.itemDef.isStackable) 1 else it.amount }
        for (item in optional) {
            val existing = required.indexOfFirst { it.id == item.id }
            val carried = if (existing == -1) 0 else required[existing].amount
            val additional = (item.amount - carried).coerceAtLeast(0)
            val free = (bot.inventory.capacity() - 10 - slots).coerceAtLeast(0)
            val amount = if (item.itemDef.isStackable) additional.takeIf { existing != -1 || free > 0 } ?: 0
                else minOf(additional, free)
            if (amount == 0) continue
            if (existing == -1) required.add(Item(item.id, amount)) else required[existing] = Item(item.id, carried + amount)
            slots += if (item.itemDef.isStackable) if (existing == -1) 1 else 0 else amount
        }
        return required
    }

    /**
     * Moves to another plot only after current carried stock offers no usable action. No banking or storage occurs.
     */
    internal fun advanceVisit(): Boolean {
        if (isPortablyEligible() || visitIndex == visits.lastIndex) return false
        visitIndex++
        return true
    }

    private fun selectSuppliedVisit(): Boolean {
        while (!isPortablyEligible()) if (!advanceVisit()) return false
        return true
    }

    private fun isPortablyEligible(): Boolean = withPortableSupplies { isEligible() }

    /**
     * Keeps a mature protective flower while any linked, matching allotment still needs disease protection.
     */
    private fun protectsAllotment(): Boolean {
        val flower = patch as? FlowerPatch ?: return false
        val protection = flower.protection() ?: return false
        return AllotmentPatchLocation.entries.filter { it.flowerPatch == location }.any {
            val allotment = Farming.patches(bot).getValue(it)
            allotment.isGrowing() && protection in ((allotment.crop as? AllotmentSeed)?.flowerProtection ?: emptySet())
        }
    }

    /**
     * Uses the native protection table to find growing allotments that benefit from a scarecrow at this flower plot.
     * Existing flowers are never cleared early merely to install one.
     */
    private fun needsScarecrow(): Boolean = patch is FlowerPatch &&
        AllotmentPatchLocation.entries.filter { it.flowerPatch == location }.any {
            val allotment = Farming.patches(bot).getValue(it)
            allotment.isGrowing() && FlowerProtection.SCARECROW in
                ((allotment.crop as? AllotmentSeed)?.flowerProtection ?: emptySet())
        }

    /**
     * Chooses the next useful action. Healthy growing crops need only optional compost or water; unavailable
     * cures leave living crops intact. Empty plots without plantable stock are not raked just for weed experience.
     */
    private fun nextWork(): Work? {
        val patch = patch
        val crop = plantingCrop()
        val placeScarecrow = needsScarecrow() && owns(Item(Farming.SCARECROW))
        return when {
            patch is FlowerPatch && patch.scarecrow -> if (needsScarecrow()) null else
                Work(Item(Farming.SPADE), output = Item(Farming.SCARECROW),
                    progressCondition = { !patch.scarecrow })
            patch.dead -> Work(Item(Farming.SPADE), progressCondition = { !patch.dead && !patch.isOccupied() })
            patch.diseased -> if (patch is AbstractTreePatch || patch is BushPatch) {
                listOf(Farming.MAGIC_SECATEURS, Farming.SECATEURS).firstOrNull { owns(Item(it)) }
                    ?.let { Work(Item(it), progressCondition = { !patch.diseased }) }
            } else if (owns(Item(Farming.PLANT_CURE))) Work(Item(Farming.PLANT_CURE)) else null
            patch is AbstractTreePatch && patch.harvestReady() -> treeWork(patch, crop)
            patch is HealthCheckPatch && patch.harvestReady() -> when {
                patch.canCheckHealth() -> Work(null, progressCondition = { !patch.canCheckHealth() })
                patch is PickablePatch && patch.canPick() -> Work(null, output = patch.crop?.produce)
                else -> null
            }
            patch.harvestReady() -> if (protectsAllotment()) null else {
                val planted = patch.crop ?: return null
                val amount = (planted as? FlowerSeed)?.amount(bot.farming.level) ?: planted.produce.amount
                Work(null, patch.harvestTool, Item(planted.produce.id, amount))
            }
            patch.needsRaking() -> if (crop != null || placeScarecrow)
                Work(Item(Farming.RAKE), output = Item(Farming.WEEDS)) else null
            !patch.isOccupied() && placeScarecrow -> Work(Item(Farming.SCARECROW),
                progressCondition = { (patch as FlowerPatch).scarecrow })
            patch.canApplyCompost() && (patch.hasPlant() || crop != null) -> {
                val compost = listOf(CompostType.SUPERCOMPOST, CompostType.COMPOST).firstOrNull { owns(Item(it.itemId)) }
                if (compost != null) Work(Item(compost.itemId)) else plantingOrWatering(crop)
            }
            else -> plantingOrWatering(crop)
        }
    }

    /**
     * Uses owned axes at the native Woodcutting requirement. Worn axes are left alone; inventory tools survive banking.
     */
    private fun treeAxe(): Axe? = Axe.entries.filter {
        bot.woodcutting.level >= it.level && (owns(Item(it.id)) || bot.equipment[Equipment.WEAPON]?.id == it.id)
    }
        .maxByOrNull { it.level }

    /**
     * Checks health once, picks available fruit, then optionally removes a tree for a supplied replacement.
     * Ordinary trees require their own Woodcutting level; fruit-tree removal follows the native axe-only rule.
     * Native chopping may take many unsuccessful swings, so a live native action counts as an accepted start while
     * InventoryBotScript defers further clicks until that action finishes. No tree state is changed here.
     */
    private fun treeWork(tree: AbstractTreePatch, replacement: Crop?): Work? = when {
        tree.canCheckHealth() -> Work(null, progressCondition = { tree.healthChecked })
        tree is FruitTreePatch && tree.canPick() -> Work(null, output = tree.crop?.produce)
        !replantTrees || replacement == null -> null
        tree.stump -> Work(Item(Farming.SPADE), output = (tree.crop as? TreeSapling)?.let { Item(it.roots) },
            progressCondition = { !tree.isOccupied() })
        tree.canChop() -> {
            val planted = tree.crop as? TreeSapling
            if (planted != null && bot.woodcutting.level < planted.tree.level) null else treeAxe()?.let {
                Work(null, it.id.takeIf { id -> owns(Item(id)) }, planted?.produce, progressCondition = {
                    tree.stump || bot.actions.first(ChopPatchTreeAction::class.java) != null
                })
            }
        }
        else -> null
    }

    /**
     * Uses a charged owned can after planting; a reduced-dose can remains usable on a later native growth stage.
     */
    private fun plantingOrWatering(crop: Crop?): Work? = when {
        !patch.isOccupied() && crop != null -> Work(Item(crop.seedId, patch.seedsRequired(crop)), patch.plantTool)
        patch.canWater() -> Farming.WATERING_CANS.asReversed().firstOrNull { owns(Item(it)) }?.let { Work(Item(it)) }
        else -> null
    }

    /**
     * Requires useful work and owned mandatory supplies before selecting or resuming this visit.
     */
    fun isEligible(): Boolean = (location != HopsPatchLocation.ENTRANA || !Entrana.isCarryingForbidden(bot)) &&
        (!needsGloves() || bot.equipment[Equipment.HANDS] != null || harvestGloves() != null) &&
        nextWork()?.supplies?.all(::owns) == true

    /**
     * Only picking mature, healthy belladonna needs worn hand gear; raking, planting and treatment do not.
     */
    private fun needsGloves(): Boolean = patch is BelladonnaPatch && patch.harvestReady() && !patch.diseased

    /**
     * Selects a carried or banked hand-slot item the bot meets the native equipment requirements to wear.
     * This follows belladonna's actual hand-slot rule rather than inventing a separate glove whitelist.
     */
    private fun harvestGloves(): Int? = sequenceOf(bot.inventory, bot.bank).flatMap { it.asSequence() }
        .filterNotNull().firstOrNull { item ->
            item.equipDef?.let { it.index == Equipment.HANDS && it.meetsAllRequirements(bot) } == true
        }?.id

    /**
     * Packs the next action plus an optional replant and care supplies, leaving ample room for native harvests.
     * Rebuilt after every deposit so depleted stock and crops changed during travel cannot cause repeated bank trips.
     */
    private fun singleVisitSupplies(): List<Item> {
        val work = nextWork() ?: return emptyList()
        return buildList {
            addAll(work.supplies)
            plantingCrop()?.let {
                if (replantAfterWork(it)) {
                    add(Item(it.seedId, patch.seedsRequired(it)))
                    add(Item(patch.plantTool))
                    if (patch.needsRaking()) add(Item(Farming.RAKE))
                    if (patch is AbstractTreePatch && patch.harvestReady()) treeAxe()?.let { axe ->
                        if (owns(Item(axe.id))) add(Item(axe.id))
                    }
                }
            }
            if (needsGloves() && bot.equipment[Equipment.HANDS] == null) harvestGloves()?.let { add(Item(it)) }
        }.groupBy { it.id }.map { (id, items) -> Item(id, items.maxOf { it.amount }) }
    }

    /**
     * Packs currently owned supplies for every remaining nearby plot with one reusable tool set.
     */
    fun visitSupplies(): List<Item> = runSupplies(preparing = false)

    override suspend fun equipment(): BotGearLocator? = null
    override suspend fun beforeInventoryInit(): Boolean {
        FarmingReturnBotScript.arm(bot, profit = !replantTrees)
        Farming.update(bot)
        if (!canPrepare()) return false
        FarmingSupplyPreparation.prepare(bot, handler, preparationSupplies(), SITES.getValue(location),
            { isActionSafe() }, remainingDuration(),
            maximumPurchaseCoins = purchaseMaximumCoins?.let { (it - purchaseSpentCoins).coerceAtLeast(0L) }
                ?: Long.MAX_VALUE,
            maximumUnitPrices = purchaseUnitPrices.takeIf { purchaseMaximumCoins != null },
            recordSpending = { coins ->
                purchaseSpentCoins = if (coins.toLong() > Long.MAX_VALUE - purchaseSpentCoins) Long.MAX_VALUE
                    else purchaseSpentCoins + coins
            })
        if (isPaused()) return false
        Farming.update(bot)
        return selectSuppliedVisit()
    }
    override suspend fun travelToWorkZone(zone: SubZone, bank: BankAccess): Boolean =
        (location != HopsPatchLocation.ENTRANA || !Entrana.isCarryingForbidden(bot)) && super.travelToWorkZone(zone, bank)

    override fun withdraw(): List<Item> = productionWithdraw(visitSupplies(), requestMissing = false)
    override fun bankWithdraw(): List<Item> = if (selectSuppliedVisit()) visitSupplies() else emptyList<Item>().also { stop() }

    override suspend fun withdrawBankItems(items: List<Item>): Boolean {
        if (!super.withdrawBankItems(items)) return false
        if (!needsGloves() || bot.equipment[Equipment.HANDS] != null) return true
        val gloves = harvestGloves()?.takeIf { bot.inventory.contains(it) } ?: return false
        return withTimeoutOrNull(15_000) {
            handler.widgets.clickCloseInterface() && isActionSafe() && handler.equipment.equip(gloves) &&
                bot.equipment[Equipment.HANDS] != null
        } == true
    }

    /**
     * Tests capacity for the whole flower yield, not only its first item; other native harvests produce one at a time.
     */
    private fun canWork(work: Work): Boolean =
        hasWorkSupplies(work) && (work.output == null || bot.inventory.hasSpaceFor(work.output))

    private fun hasWorkSupplies(work: Work): Boolean =
        bot.inventory.containsAll(work.supplies) && (!needsGloves() || bot.equipment[Equipment.HANDS] != null)

    override suspend fun onInventoryBankRequested(): Boolean {
        val work = withPortableSupplies { nextWork() } ?: return false
        val output = work.output
        if (output != null && hasWorkSupplies(work) && !bot.inventory.hasSpaceFor(output) &&
            handler.farming.noteProduce(SITES.getValue(location), output) {
                isActionSafe() && !isPaused() && !isTerminated()
            }) {
            forceBanking = false
        }
        val next = withPortableSupplies { nextWork() } ?: return false
        return !isPaused() && !isTerminated() && requestProductionBank(canWork(next))
    }

    override suspend fun onExecuteInZone(): Boolean {
        Farming.update(bot)
        if (!selectSuppliedVisit()) {
            handler.farming.store(SITES.getValue(location)) { isActionSafe() }
            return false
        }
        val work = withPortableSupplies { nextWork() } ?: return true
        if (!productionReady(canWork(work))) return true
        val zone = SITES.getValue(location)
        val target = world.locator.findObjects(zone.area.centerPosition, zone.area.tileRadius) {
            it.id == location.objectId && it.state == EntityState.ACTIVE && it.position.z == 0 && it in zone.area
        }.minByOrNull { bot.position.computeLongestDistance(it.position) }
        attemptProduction(work.input?.id ?: work.output?.id ?: Farming.SPADE,
            available = target != null, outputId = work.output?.id, progressCondition = work.progressCondition) {
            target != null && if (work.input == null) handler.interactions.interact(1, target)
            else handler.inventory.useItem(work.input.id).onObject(target)
        }
        return true
    }

    override fun snapshot() = FarmingData().also {
        saveInventoryState(it)
        it.patchKey = location.key
        it.seedId = seedId
        it.replantTrees = replantTrees
        it.visits = visits
        it.visitIndex = visitIndex
        it.purchaseMaximumCoins = purchaseMaximumCoins
        it.purchaseSpentCoins = purchaseSpentCoins
        it.purchaseUnitPrices = purchaseUnitPrices
    }
}
