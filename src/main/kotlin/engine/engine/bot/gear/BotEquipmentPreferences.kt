package engine.bot.gear

import api.attr.Attr
import api.bot.action.BotCombatActionHandler
import api.predef.*
import api.bot.action.trading.BotGearDemand
import com.google.common.cache.CacheBuilder
import engine.bot.gear.BotItemTracker.Companion.itemOwnershipRevision
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import game.bot.scripts.NpcCombatScript
import game.bot.scripts.combat.PkBotScript
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.ItemDefinition
import io.luna.game.model.item.Equipment.AMMUNITION
import io.luna.game.model.item.Equipment.AMULET
import io.luna.game.model.item.Equipment.BOOTS
import io.luna.game.model.item.Equipment.CAPE
import io.luna.game.model.item.Equipment.HANDS
import io.luna.game.model.item.Equipment.RING
import io.luna.game.model.item.Equipment.CHEST
import io.luna.game.model.item.Equipment.EquipmentBonus
import io.luna.game.model.item.Equipment.HEAD
import io.luna.game.model.item.Equipment.LEGS
import io.luna.game.model.item.Equipment.SHIELD
import io.luna.game.model.item.Equipment.WEAPON
import io.luna.game.model.item.shop.Currency
import io.luna.game.model.mob.bot.Bot
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Stable equipment tastes shared by shopping and the equipment selector.
 *
 * Ordinary metal progression remains desirable to every bot. Black and white equipment, decorated armour,
 * costumes and unusual combat sets can additionally become personal favourites. Family membership is derived
 * from the account name rather than the current login, so a bot keeps its tastes without a save migration.
 * Sociability increases the performance a bot will sacrifice for appearance; intelligence keeps that sacrifice small.
 *
 * @author lare96
 */
object BotEquipmentPreferences {

    private val combatPurposes = setOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED,
        BotGearPurpose.MAGIC, BotGearPurpose.PKING)
    private val ordinaryMetals = setOf("BRONZE", "IRON", "STEEL", "MITHRIL", "ADAMANT", "RUNE", "DRAGON")
    private val ordinarySets = BotGearSet.entries.filter { set ->
        ordinaryMetals.any { set.name == "${it}_FULL_LEGS" || set.name == "${it}_FULL_SKIRT" }
    }
    private val ordinaryItems = (ordinarySets.flatMap { it.equipment } +
        WeaponBotGear.entries.filter { it.name.removeSuffix("_WEAPONS") in ordinaryMetals }.flatMap { it.ids } +
        ShieldBotGear.entries.filter { it.name in ordinaryMetals }.flatMap { it.ids } +
        GlovesBotGear.entries.filter { it.name in ordinaryMetals }.flatMap { it.ids }).toSet()
    private val groups: List<BotGearType> = HeadBotGear.entries + AmuletBotGear.entries + BootsBotGear.entries +
        CapeBotGear.entries + GlovesBotGear.entries + RingBotGear.entries + ShieldBotGear.entries + WeaponBotGear.entries
    private val completionItems = (AmuletBotGear.entries + BootsBotGear.entries + CapeBotGear.entries +
        GlovesBotGear.entries).flatMapTo(hashSetOf()) { it.ids() }
    private val functionalWeapons = WeaponBotGear.entries.filter {
        it !in setOf(WeaponBotGear.FUN_WEAPONS, WeaponBotGear.DECORATIVE_MELEE_WEAPONS)
    }.flatMapTo(hashSetOf()) { it.ids }
    private val blackAndWhite = (BotGearSet.BLACK_FULL_LEGS.equipment + BotGearSet.BLACK_FULL_SKIRT.equipment +
        BotGearSet.WHITE_FULL_LEGS.equipment + BotGearSet.WHITE_FULL_SKIRT.equipment +
        WeaponBotGear.BLACK_WEAPONS.ids + WeaponBotGear.WHITE_WEAPONS.ids +
        ShieldBotGear.BLACK.ids + ShieldBotGear.WHITE.ids + GlovesBotGear.BLACK.ids).toSet()
    private val starterCombatItems = BotGearSet.MONK_ROBES.equipment
    private val cosmeticItems = run {
        val costumeSets = BotGearSet.entries.filter { BotGearPurpose.SHOW_OFF in it.purposes }
            .flatMap { it.equipment }
        val costumeGroups = groups.filter { group ->
            BotGearPurpose.SHOW_OFF in group.purposes() && group.purposes().none { it in combatPurposes }
        }.flatMap { it.ids() }
        ((costumeSets + costumeGroups + CapeBotGear.REGULAR.ids + CapeBotGear.FREMENNIK_CLOAK.ids).toSet() -
            ordinaryItems - starterCombatItems - functionalWeapons - RingBotGear.entries.flatMap { it.ids() }.toSet() -
            BotGearSet.SPINED.equipment -
            setOf(552, 4250, 4021, 6208, 6707) - AmuletBotGear.GAMES.ids) + blackAndWhite
    }
    private val families: Map<String, Set<Int>> = run {
        val result = sortedMapOf<String, MutableSet<Int>>()
        for (set in BotGearSet.entries) {
            if (set in ordinarySets || set.name.contains("HYBRID") || set.name.contains("TRIBRID") ||
                set.name.startsWith("F2P_") || set.name.contains("SWITCHER")) continue
            val ids = set.equipment.filter { it !in ordinaryItems && (it !in functionalWeapons || it in blackAndWhite ||
                set.name in setOf("DHAROKS", "VERACS", "TORAGS", "GUTHANS", "AHRIMS", "KARILS")) }
            if (ids.isNotEmpty()) result.getOrPut(familyName(set)) { linkedSetOf() }.addAll(ids)
        }
        for (group in groups) {
            val groupName = (group as Enum<*>).name
            val ids = group.ids().filter { it in cosmeticItems }
            val key = when (groupName) {
                "BLACK", "BLACK_WEAPONS", "BLACK_BOOTS" -> "BLACK"
                "WHITE", "WHITE_WEAPONS" -> "WHITE"
                "GOD_KITESHIELDS" -> "GOD_RUNE"
                else -> "FASHION_$groupName"
            }
            if (ids.isNotEmpty()) result.getOrPut(key) { linkedSetOf() }.addAll(ids)
            val functional = group.ids().filter { it !in ordinaryItems && it !in cosmeticItems }
            if (functional.isNotEmpty()) result.getOrPut("EQUIPMENT_$groupName") { linkedSetOf() }.addAll(functional)
        }
        result.mapValues { it.value.toSet() }
    }
    private val declaredPurposes: Map<Int, Set<BotGearPurpose>> = run {
        val result = hashMapOf<Int, MutableSet<BotGearPurpose>>()
        for (set in BotGearSet.entries) {
            // A mixed outfit's purposes do not describe each individual switch weapon or armour piece.
            if (mixedLayout(set)) continue
            for (id in set.equipment) result.getOrPut(id) { hashSetOf() }.addAll(setPurposes(set))
        }
        for (group in groups) {
            for (id in group.ids()) result.getOrPut(id) { hashSetOf() }.addAll(group.purposes())
        }
        for (id in blackAndWhite) result.getOrPut(id) { hashSetOf() }.add(BotGearPurpose.SHOW_OFF)
        result
    }
    private val armourSlots = setOf(HEAD, CHEST, LEGS, SHIELD)
    private val progressionSlots = armourSlots + setOf(AMULET, WEAPON, BOOTS, CAPE, HANDS, RING)
    private val combatStyles = listOf(BotGearPurpose.MELEE, BotGearPurpose.RANGED, BotGearPurpose.MAGIC)
    private val progressionCatalogue by lazy(LazyThreadSafetyMode.NONE) {
        combatStyles.associateWith { style ->
            BotGearSelector.ALL_GEAR_IDS.value.values.filter { it.index in progressionSlots &&
                (it.id in declaredPurposes || it.id in ordinaryItems) && supports(it, setOf(style)) }
        }
    }
    private val ammunitionByWeapon by lazy(LazyThreadSafetyMode.NONE) {
        AmmoDefinition.ALL.values.flatMap { ammo -> ammo.weapons.flatMap { weapon ->
            ammo.ammo.map { weapon to it }
        } }.groupBy({ it.first }, { it.second })
    }

    /**
     * Reuses a bot's gear review within one tick while checking new holdings and activity immediately.
     *
     * @author lare96
     */
    private data class ProgressionReview(val tick: Long, val revision: Long, val style: BotGearPurpose,
                                         val levels: List<Int>, val selected: List<Int>)

    private val review = Attr.nullableObj(ProgressionReview::class)
    private val progressionSkills = listOf(SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE, SKILL_RANGED, SKILL_MAGIC,
        SKILL_HITPOINTS, SKILL_PRAYER, SKILL_SLAYER, SKILL_AGILITY)

    private val favouriteItems = CacheBuilder.newBuilder().maximumSize(20_000).build<String, Set<Int>>()

    /**
     * Returns semantic fashion items, including black and white equipment but excluding ordinary functional staffs.
     */
    fun cosmeticIds(): Set<Int> = cosmeticItems.filterTo(hashSetOf(), ::isCosmetic)

    /**
     * Identifies fashion items independently of the broad historical wanted-item tags.
     */
    fun isCosmetic(id: Int): Boolean {
        val normalized = unnoted(id)
        if (normalized !in cosmeticItems) return false
        val definition = EquipmentDefinition.ALL.get(normalized).orElse(null) ?: return true
        val functional = declaredPurposes[normalized].orEmpty().any { it in combatPurposes } &&
            EquipmentBonus.values().any { definition.getBonus(it.index) > 0 }
        return !functional
    }

    /**
     * Keeps ordinary progression universally liked while recognising personal favourites and general cosmetic appeal.
     */
    fun likes(bot: Bot, id: Int): Boolean {
        val normalized = unnoted(id)
        return normalized in ordinaryItems || normalized in cosmeticItems || prefers(bot, normalized)
    }

    /**
     * Checks the bot's stable family tastes, including every member of a selected family.
     */
    fun prefers(bot: Bot, id: Int): Boolean {
        val normalized = unnoted(id)
        val name = bot.username.orEmpty().lowercase(Locale.ROOT).replace('_', ' ').trim()
        return normalized in favouriteItems.get(name) {
            favouriteFamilies(name).flatMapTo(hashSetOf()) { families.getValue(it) }
        }
    }

    /**
     * Chooses a small stable collection of complete gear families, with both fashion and combat tastes represented.
     */
    internal fun favouriteFamilies(username: String): Set<String> {
        val name = username.lowercase(Locale.ROOT).replace('_', ' ').trim()
        val ordered = families.keys.sortedBy { stableWeight(name, it) }
        val selected = linkedSetOf<String>()
        ordered.firstOrNull { key -> families.getValue(key).any { it in cosmeticItems } }?.let(selected::add)
        ordered.firstOrNull { key -> families.getValue(key).any { it !in cosmeticItems } }?.let(selected::add)
        selected.addAll(ordered.take(2 + Math.floorMod(name.hashCode(), 3)))
        return selected
    }

    /**
     * Combines usable progression, affordable empty-slot equipment and one personal fashion goal.
     * Shopping applies its own cash reserve and quantity limits; this method never creates ownership targets.
     */
    fun purchaseCandidates(bot: Bot): List<Int> {
        val completion = completionCandidates(bot)
        val slots = completion.associateBy { equipDef(it).index }
        val progression = progressionCandidates(bot).filter { id ->
            val fallback = slots[equipDef(id).index]
            fallback == null || fallback == id
        }
        return (progression + completion + fashionCandidates(bot)).distinct()
    }

    /**
     * Fills useful accessory gaps without turning every favourite or expensive requirement-free item into a need.
     * Intelligent bots always notice; other accounts have a smaller, stable chance based on intelligence.
     * Each slot may spend at most five percent of owned coins, preferring available shop stock before market goals.
     * A usable owned copy, including a noted copy, satisfies the slot even when it is currently banked.
     */
    fun completionCandidates(bot: Bot): List<Int> {
        if (bot.preferences.isSkiller || !fillsEquipmentGaps(bot.username.orEmpty(), bot.personality.intelligence)) {
            return emptyList()
        }
        val allowance = bot.itemTracker.count(Currency.COINS.id) / 20
        if (allowance < 1) return emptyList()
        val purpose = setOf(planningPurpose(bot))
        val eligible = completionItems.mapNotNull { BotGearSelector.ALL_GEAR_IDS.value[it] }.filter {
            supports(it, purpose) && it.def.value.meetsAllRequirements(bot)
        }.groupBy { it.index }.values.filter { choices -> choices.none { owns(bot, it.id) } }
        val ids = eligible.flatten().mapTo(hashSetOf()) { it.id }
        if (ids.isEmpty()) return emptyList()

        val shopPrices = hashMapOf<Int, Int>()
        for (shop in world.shops.values()) {
            if (shop.currency != Currency.COINS || shop.npcSellers.isEmpty()) continue
            for (stock in shop.items.filterNotNull()) {
                if (stock.id !in ids || stock.amount < 1) continue
                val quote = shop.computeBuyValue(stock.id, 1)
                if (quote.isPresent && quote.asInt in 1..allowance) {
                    shopPrices.merge(stock.id, quote.asInt, ::minOf)
                }
            }
        }
        return eligible.mapNotNull { choices ->
            val tradeable = choices.filter { ItemDefinition.ALL.get(it.id).map { it.isTradeable }.orElse(false) }
            val stocked = tradeable.filter { it.id in shopPrices }
            val affordable = stocked.ifEmpty {
                tradeable.filter {
                    val price = world.economy.getRealPrice(it.id)
                    price.isFinite() && price > 0 && price <= allowance
                }
            }
            select(bot, affordable, purpose)?.id
        }
    }

    /**
     * Keeps gap-filling decisions consistent across shopping checks and logins instead of rerolling every quote.
     */
    internal fun fillsEquipmentGaps(username: String, intelligence: Double): Boolean {
        val chance = intelligence.coerceIn(0.0, 1.0)
        val name = username.lowercase(Locale.ROOT).replace('_', ' ').trim()
        return chance >= 0.7 || Math.floorMod(stableWeight(name, "complete-equipment"), 1_000L) <
            (chance * chance * 1_000).toLong()
    }

    /**
     * Plans one improvement per slot for the current loadout, keeping the owned replacement until it can be worn.
     */
    fun progressionCandidates(bot: Bot): List<Int> {
        if (bot.preferences.isSkiller) return emptyList()
        val style = planningPurpose(bot)
        val tick = bot.world.currentTick
        val revision = bot.itemOwnershipRevision
        val levels = progressionSkills.map { bot.skill(it).staticLevel }
        val previous = bot.attributes()[review.attr]
        if (previous?.tick == tick && previous.revision == revision && previous.style == style &&
            previous.levels == levels) return previous.selected

        val selected = progressionForStyle(bot, style, progressionSlots) +
            if (style != BotGearPurpose.RANGED && BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED) &&
                (SKILL_RANGED in bot.preferences.skills ||
                    bot.ranged.staticLevel + 5 <= maxOf(bot.attack.staticLevel, bot.strength.staticLevel, bot.magic.staticLevel)))
                progressionForStyle(bot, BotGearPurpose.RANGED, listOf(WEAPON)) else emptyList()
        val distinct = selected.distinct()
        bot.attributes()[review.attr] = ProgressionReview(tick, revision, style, levels, distinct)
        return distinct
    }

    private fun progressionForStyle(bot: Bot, style: BotGearPurpose, slots: Collection<Int>): List<Int> {
        val purposes = setOf(style)
        val heldIds = bot.itemTracker.elementSet().mapTo(hashSetOf(), ::unnoted)
        val owned = heldIds.mapNotNull { BotGearSelector.ALL_GEAR_IDS.value[it] }
            .filter { supports(it, purposes) && it.def.value.meetsAllRequirements(bot) }.groupBy { it.index }
        val candidates = progressionCatalogue.getValue(style).filter { item ->
            (!isCosmetic(item.id) || prefers(bot, item.id)) && item.def.value.meetsAllRequirements(bot) &&
                ItemDefinition.ALL.get(item.id).map { it.isTradeable }.orElse(false) &&
                (style != BotGearPurpose.RANGED || item.index != WEAPON ||
                    item.id in AmmoDefinition.NO_AMMO_WEAPONS || ammunitionByWeapon[item.id].orEmpty().any {
                        EquipmentDefinition.ALL.get(it).map { ammo -> ammo.meetsAllRequirements(bot) }.orElse(false)
                    })
        }.groupBy { it.index }

        val budget = BotGearDemand.equipmentAllowance(bot)
        val scores = HashMap<Int, Int>()
        fun value(item: BotGearItem) = scores.getOrPut(item.id) { score(bot, item, style) }
        return slots.mapNotNull { slot ->
            val key = "gear:${style.name}:$slot"
            val holdings = owned[slot].orEmpty()
            val existing = holdings.maxByOrNull(::value)
            val ownedScore = existing?.let(::value)
            val improvements = candidates[slot].orEmpty().filter { item ->
                val candidateScore = value(item)
                item.id !in heldIds && candidateScore > 0 && (ownedScore == null || candidateScore > ownedScore)
            }
            val aspiration = select(bot, improvements, purposes, scoreOverride = ::value)
            if (aspiration == null) {
                BotGearDemand.clear(bot, key)
                return@mapNotNull null
            }
            val ordered = improvements.sortedWith(compareByDescending<BotGearItem> { it == aspiration }
                .thenByDescending(::value).thenBy { it.id })
            val limit = BotGearDemand.equipmentSlotLimit(bot, slot)
            BotGearDemand.record(bot, key, aspiration.id, ordered.map { it.id }, existing?.id,
                spendingLimit = limit, equipmentBudget = budget)?.selected?.takeIf { it >= 0 }
        }
    }

    /**
     * Returns whether this item belongs to the current functional gear review.
     */
    internal fun reviews(bot: Bot, id: Int): Boolean {
        if (bot.preferences.isSkiller) return false
        val item = BotGearSelector.ALL_GEAR_IDS.value[id] ?: return false
        return item.index in progressionSlots && item.id in declaredPurposes &&
            (supports(item, setOf(planningPurpose(bot))) ||
                item.index == WEAPON && BotCombatActionHandler.wantsToTrain(bot, SKILL_RANGED) &&
                supports(item, setOf(BotGearPurpose.RANGED))) && (!isCosmetic(id) || prefers(bot, id))
    }

    /**
     * Chooses one favourite fashion family to complete, rather than shopping for every colour of every favourite.
     * Owning a family member already satisfies that slot, including an owned noted copy.
     */
    fun fashionCandidates(bot: Bot): List<Int> {
        val name = bot.username.orEmpty()
        val tastes = favouriteFamilies(name).sortedBy { stableWeight(name, it) }
        for (family in tastes) {
            val pieces = families.getValue(family).filter { id -> id in cosmeticItems &&
                EquipmentDefinition.ALL.get(id).map { it.meetsAllRequirements(bot) }.orElse(false) }
                .mapNotNull { BotGearSelector.ALL_GEAR_IDS.value[it] }
            val missing = pieces.groupBy { it.index }.values.mapNotNull { choices ->
                if (choices.any { owns(bot, it.id) }) null
                else select(bot, choices, setOf(BotGearPurpose.SHOW_OFF))?.id
            }
            if (missing.isNotEmpty()) return missing
        }
        return emptyList()
    }

    /**
     * Resolves suitable ammunition for the planned ranged weapon. Callers choose an activity-sized quantity.
     */
    fun suitableAmmo(bot: Bot): Int? {
        if (planningPurpose(bot) != BotGearPurpose.RANGED || bot.preferences.isSkiller) return null
        val planned = progressionCandidates(bot).firstOrNull { BotGearSelector.ALL_GEAR_IDS.value[it]?.index == WEAPON }
        val weapon = planned ?: BotGearSelector.find(bot, setOf(BotGearPurpose.RANGED)).equipment[WEAPON] ?: return null
        return AmmoDefinition.ALL.values.filter { weapon in it.weapons }
            .sortedByDescending { it.strength }.firstNotNullOfOrNull { definition ->
                definition.ammo.sorted().firstOrNull { id ->
                    EquipmentDefinition.ALL.get(id).map { it.meetsAllRequirements(bot) }.orElse(false)
                }
            }
    }

    /**
     * Uses original gear declarations rather than the generic melee fallback when a known item has a specific role.
     */
    internal fun supports(item: BotGearItem, purposes: Set<BotGearPurpose>): Boolean {
        val declared = declaredPurposes[item.id] ?: item.purposes
        val required = purposes - BotGearPurpose.PKING
        if (required.isNotEmpty()) return declared.containsAll(required)
        return BotGearPurpose.PKING in declared || declared.any { it in combatPurposes }
    }

    /**
     * Resolves a slot using usefulness first, then a bounded preference for favourite families.
     * Dedicated PKers use their strongest candidates during PK outings instead of trading performance for taste.
     */
    internal fun select(bot: Bot, candidates: Collection<BotGearItem>, purposes: Set<BotGearPurpose>,
                        current: Int? = null, scoreOverride: ((BotGearItem) -> Int)? = null): BotGearItem? {
        if (candidates.isEmpty()) return null
        val purpose = purposes.firstOrNull { it in combatStyles }
        val scores = candidates.associateWith { scoreOverride?.invoke(it) ?: score(bot, it, purpose) }
        val eligible = candidates.filter { purpose == null || scores.getValue(it) >= 0 &&
            (it.index != WEAPON || scores.getValue(it) > 0) }
        val best = eligible.maxByOrNull { scores.getValue(it) } ?: return null
        val cosmeticLayout = BotGearPurpose.SHOW_OFF in purposes && purposes.none { it in combatPurposes }
        val tolerance = bot.personality.social.coerceIn(0.0, 1.0) *
            (0.03 + 0.07 * (1.0 - bot.personality.intelligence.coerceIn(0.0, 1.0)))
        val favourites = if (bot.preferences.isPker && BotGearPurpose.PKING in purposes ||
            purpose != null && best.index == AMULET) emptyList() else eligible.filter {
            (purpose == null || it.id !in starterCombatItems || it == best) && prefers(bot, it.id) &&
                (cosmeticLayout || purpose == null && it.def.value.highestRequirement >=
                    best.def.value.highestRequirement - favouriteLevelGap(bot.personality.intelligence, bot.personality.social) ||
                    purpose != null && scores.getValue(it) >= scores.getValue(best) * (1.0 - tolerance))
        }
        return favourites.ifEmpty { eligible }.maxWithOrNull(compareBy<BotGearItem> { scores.getValue(it) }
            .thenBy { it.id == current }.thenBy { stableWeight(bot.username.orEmpty(), it.id.toString()) })
    }

    /**
     * Uses the same role-specific score for outfitting, upgrade targets and trade eligibility.
     */
    internal fun score(bot: Bot, item: BotGearItem, purpose: BotGearPurpose?): Int {
        if (purpose == null || purpose !in combatStyles) return item.calculateScore()
        if (item.index == WEAPON) return BotCombatGearScore.weapon(bot, item.id, purpose)
        if (item.index == io.luna.game.model.item.Equipment.AMMUNITION)
            return if (purpose == BotGearPurpose.RANGED)
                AmmoDefinition.AMMO_REQUIRING_WEAPONS[item.id]?.strength ?: 0 else -1
        return BotCombatGearScore.armour(item.def.value, purpose)
    }

    /**
     * Prevents a favourite low-tier item from taking the place of a substantially stronger usable upgrade.
     */
    internal fun favouriteLevelGap(intelligence: Double, social: Double): Int =
        (social.coerceIn(0.0, 1.0) * (10 + 25 * (1 - intelligence.coerceIn(0.0, 1.0)))).roundToInt()

    /**
     * Uses the nearest active or queued combat commitment, including a paused parent beneath a trading script.
     */
    fun planningPurpose(bot: Bot): BotGearPurpose {
        val planned = bot.scriptStack?.scripts.orEmpty().firstNotNullOfOrNull { script ->
            if (script.isFinished() || script.isTerminated()) return@firstNotNullOfOrNull null
            (script as? NpcCombatScript)?.purpose?.takeIf { it in combatStyles } ?: when (script.trainingGoal) {
                SKILL_ATTACK, SKILL_STRENGTH, SKILL_DEFENCE -> BotGearPurpose.MELEE
                SKILL_RANGED -> BotGearPurpose.RANGED
                SKILL_MAGIC -> BotGearPurpose.MAGIC
                else -> null
            }
        }
        if (planned != null) return planned
        val melee = maxOf(bot.skill(SKILL_ATTACK).staticLevel, bot.skill(SKILL_STRENGTH).staticLevel)
        val ranged = bot.skill(SKILL_RANGED).staticLevel
        val magic = bot.skill(SKILL_MAGIC).staticLevel
        val profile = bot.preferences.pk
        val pkCommitment = bot.preferences.isPker || bot.scriptStack?.scripts.orEmpty().any {
            it is PkBotScript && !it.isFinished() && !it.isTerminated()
        }
        val purposes = listOf(BotGearPurpose.MELEE to SKILL_ATTACK, BotGearPurpose.RANGED to SKILL_RANGED,
            BotGearPurpose.MAGIC to SKILL_MAGIC).filter { !pkCommitment || profile == null || profile.styles().uses(it.second) }
        return purposes.maxByOrNull { (purpose, _) ->
            when (purpose) {
                BotGearPurpose.MELEE -> melee
                BotGearPurpose.RANGED -> ranged
                else -> magic
            }
        }?.first ?: BotGearPurpose.MELEE
    }

    private fun owns(bot: Bot, id: Int): Boolean {
        if (bot.itemTracker.contains(id)) return true
        val note = ItemDefinition.ALL.get(id).map { it.notedId.orElse(-1) }.orElse(-1)
        return note >= 0 && bot.itemTracker.contains(note)
    }

    private fun familyName(set: BotGearSet): String = when {
        set.name.startsWith("RUNE_SARADOMIN") || set.name.startsWith("RUNE_GUTHIX") ||
            set.name.startsWith("RUNE_ZAMORAK") -> "GOD_RUNE"
        set.name.startsWith("BLACK_FULL") -> "BLACK"
        set.name.startsWith("WHITE_FULL") -> "WHITE"
        set.name.startsWith("PIRATE_") -> "PIRATE"
        else -> set.name.removeSuffix("_LEGS").removeSuffix("_SKIRT")
    }

    private fun setPurposes(set: BotGearSet): Set<BotGearPurpose> {
        val metalFashion = set.name.startsWith("BLACK_") && !set.name.contains("DHIDE") && !set.name.contains("HYBRID") ||
            set.name.startsWith("WHITE_") || set.name.startsWith("ADAMANT_") || set.name.startsWith("RUNE_") ||
            set.name.startsWith("GILDED_RUNE")
        return if (metalFashion) set.purposes + BotGearPurpose.MELEE + BotGearPurpose.PKING else set.purposes
    }

    private fun mixedLayout(set: BotGearSet): Boolean = set.name.contains("HYBRID") ||
        set.name.contains("TRIBRID") || set.name.startsWith("F2P_") || set.name.contains("SWITCHER")

    private fun unnoted(id: Int): Int = ItemDefinition.ALL.get(id).map { it.unnotedId.orElse(id) }.orElse(id)

    private fun stableWeight(username: String, key: String): Long {
        var value = -3750763034362895579L
        for (character in "$username:$key") value = (value xor character.code.toLong()) * 1099511628211L
        return value xor (value ushr 32)
    }
}
