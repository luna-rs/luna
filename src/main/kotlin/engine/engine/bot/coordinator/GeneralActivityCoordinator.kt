package engine.bot.coordinator

import api.bot.script.BotScript
import api.predef.*
import engine.bot.coordinator.skill.MiningScriptFactory
import engine.bot.coordinator.skill.SlayerScriptFactory
import game.bot.scripts.BuyCannonBotScript
import game.bot.scripts.BuyInitiateArmourBotScript
import game.bot.scripts.ChampionsChallengeBotScript
import game.bot.scripts.CooksAssistantBotScript
import game.bot.scripts.BlackKnightsFortressBotScript
import game.bot.scripts.DemonSlayerBotScript
import game.bot.scripts.DoricsQuestBotScript
import game.bot.scripts.quests.FishingContestBotScript
import game.bot.scripts.PiratesTreasureBotScript
import game.bot.scripts.GertrudesCatBotScript
import game.bot.scripts.quests.TempleOfIkovBotScript
import game.bot.scripts.quests.ChristmasCrisisBotScript
import game.bot.scripts.quests.NatureSpiritBotScript
import game.bot.scripts.quests.ShadesOfMorttonBotScript
import game.bot.scripts.quests.PriestInPerilBotScript
import game.bot.scripts.KnightsSwordBotScript
import game.bot.scripts.LegendsQuestBotScript
import game.bot.scripts.DragonSlayerBotScript
import game.bot.scripts.DwarfCannonBotScript
import game.bot.scripts.ClockTowerBotScript
import game.bot.scripts.ElementalWorkshopBotScript
import game.bot.scripts.BiohazardBotScript
import game.bot.scripts.UndergroundPassBotScript
import game.bot.scripts.PlagueCityBotScript
import game.bot.scripts.GrandTreeBotScript
import game.bot.scripts.quests.MonkeyMadnessBotScript
import game.bot.scripts.RestlessGhostBotScript
import game.bot.scripts.WitchsHouseBotScript
import game.bot.scripts.WitchsPotionBotScript
import game.bot.scripts.FamilyCrestBotScript
import game.bot.scripts.FitzharmonGauntletsBotScript
import game.bot.scripts.WaterfallQuestBotScript
import game.bot.scripts.FremennikTrialsBotScript
import game.bot.scripts.DruidicRitualBotScript
import game.bot.scripts.DruidPouchBotScript
import game.bot.scripts.VampireSlayerBotScript
import game.bot.scripts.PrinceAliRescueBotScript
import game.bot.scripts.RomeoJulietBotScript
import game.bot.scripts.SheepShearerBotScript
import game.bot.scripts.RuneMysteriesBotScript
import game.bot.scripts.quests.HeroesQuestBotScript
import game.bot.scripts.quests.ThroneOfMiscellaniaBotScript
import game.bot.scripts.quests.MerlinsCrystalBotScript
import game.bot.scripts.quests.ShieldOfArravBotScript
import game.bot.scripts.ErnestTheChickenBotScript
import game.bot.scripts.ImpCatcherBotScript
import game.bot.scripts.JunglePotionBotScript
import game.bot.scripts.ShiloVillageBotScript
import game.bot.scripts.GoblinDiplomacyBotScript
import game.bot.scripts.MurderMysteryBotScript
import game.bot.scripts.TempleTrekkingBotScript
import game.bot.scripts.GodBookBotScript
import game.bot.scripts.TreasureTrailBotScript
import game.bot.scripts.UseLampBotScript
import game.bot.scripts.FillWaterBotScript
import game.bot.scripts.RechargeGloryBotScript
import game.bot.scripts.RechargeTeleportSuppliesBotScript
import api.bot.webwalk.model.SpecialTeleport
import game.bot.scripts.FillWaterBotScript.Source
import game.bot.scripts.MakeCrystalKeyBotScript
import game.bot.scripts.OpenCrystalChestBotScript
import game.bot.scripts.OpenContainerBotScript
import game.bot.scripts.ToggleLightBotScript
import game.bot.scripts.RepairGatheringToolBotScript
import game.skill.firemaking.lightSource.LightSource
import game.bot.scripts.SearchNestBotScript
import game.bot.scripts.TradeMolePartsBotScript
import game.bot.scripts.skills.DecantPotionBotScript
import game.bot.scripts.skills.ShearSheepBotScript
import game.skill.woodcutting.searchNest.Nest
import io.luna.game.model.Position
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotActivity
import io.luna.game.model.mob.bot.brain.BotBrain.BotCoordinator
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Selects useful general activities from supplies the bot already owns.
 *
 * Owned crystal keys are used at a loaded chest, matched halves can be assembled, and empty water containers
 * are filled toward their wanted-stock target by early-game bots, who can also mine essence or shear sheep.
 * Wanted buckets of milk and sand use the same native filling task.
 * Owned unsearched bird nests can also be opened and their contents banked. Owned experience lamps are redeemed
 * in the highest eligible skill below 99. Depleted glories can be recharged at the native Fountain of Heroes.
 * Owned mole claws and skins can be exchanged with Wyson before the resulting nests enter ordinary nest searching.
 * Owned oysters and fishing caskets share a native container-opening activity; oysters also require an owned chisel.
 * Explicit wanted lit or unlit stock can light or extinguish owned sources without assembling or buying new lights.
 * Detached axe parts are rejoined and owned broken axes are repaired by Bob when the native fee is affordable.
 * Herblore supply runs bank secondaries toward the bot's wanted stock.
 * These tasks do not depend on a Crafting or combat preference.
 * Owned clue scrolls and caskets across all three tiers enable bounded Treasure Trails with an owned spade.
 * Low-combat accounts can occasionally deliver essence to a funded skiller Runecrafter for rune payments.
 * Supply-ready Slayer is available after the existing general activities.
 * Minigames retain their separate category. No work is queued when supplies or applicable content are absent.
 *
 * @author lare96
 */
object GeneralActivityCoordinator : BotCoordinator {
    /**
     * Default total water stock per container type when no wanted-item definition supplies a target.
     * Other resources are prepared only when the bot has an explicit wanted-stock target.
     */
    private const val DEFAULT_WATER_TARGET = 1_000
    /**
     * Loaded chest positions, discovered once rather than scanning all world objects on every decision.
     */
    private val chestPositions by lazy {
        world.objects.filter { it.id == OpenCrystalChestBotScript.CHEST }.map { it.position }
    }

    override fun accept(bot: Bot) {
        getScript(bot)?.let { bot.scriptStack.push(it) }
    }

    /**
     * Counts unnoted stock across bank and inventory using widened arithmetic.
     */
    private fun owned(bot: Bot, id: Int) = bot.bank.computeAmountForId(id).toLong() +
        bot.inventory.computeAmountForId(id)

    /**
     * Chooses a supported activity with owned inputs and a bounded session duration.
     * Filling targets preserve the bot's configured quantity, while available empties limit each task.
     * Ready sources share selection so a water deficit cannot permanently suppress milk or sand requests.
     *
     * @param bot The bot whose supplies determine readiness.
     * @return A ready general activity, or null when none can currently run.
     */
    internal fun getScript(bot: Bot): BotScript? {
        val duration = if (bot.preferences.likesActivity(BotActivity.GENERAL_ACTIVITIES))
            rand(100, 350).minutes else rand(45, 120).minutes
        if (owned(bot, UseLampBotScript.LAMP) > 0) {
            val skill = UseLampBotScript.selectSkill(bot)
            if (skill != null) return UseLampBotScript(bot, skill, duration)
        }
        if (PkingCoordinator.activityWeight(bot) > 0.0 &&
            bot.preferences.pk?.styles()?.uses(SKILL_MAGIC) == true && rand(0.25)) {
            EquipmentDropJobs.ancientStaffCandidate(bot)?.let { return it }
        }
        bot.actionHandler.prayerRestoration.preparation()?.let { return it }
        if (ChristmasCrisisBotScript.seasonalPriority(bot)) return ChristmasCrisisBotScript(bot)
        if (MonkeyMadnessBotScript.eligible(bot)) return MonkeyMadnessBotScript(bot)
        if (LegendsQuestBotScript.eligible(bot)) return LegendsQuestBotScript(bot)
        FitzharmonGauntletsBotScript.select(bot)?.let { return it }
        if (TreasureTrailBotScript.eligible(bot)) return TreasureTrailBotScript(bot)
        if (BlackKnightsFortressBotScript.eligible(bot)) return BlackKnightsFortressBotScript(bot)
        if (DemonSlayerBotScript.eligible(bot)) return DemonSlayerBotScript(bot)
        if (DragonSlayerBotScript.eligible(bot)) return DragonSlayerBotScript(bot)
        if (VampireSlayerBotScript.eligible(bot)) return VampireSlayerBotScript(bot)
        if (PrinceAliRescueBotScript.eligible(bot)) return PrinceAliRescueBotScript(bot)
        if (ImpCatcherBotScript.eligible(bot)) return ImpCatcherBotScript(bot)
        if (GoblinDiplomacyBotScript.eligible(bot)) return GoblinDiplomacyBotScript(bot)
        if (MurderMysteryBotScript.eligible(bot)) return MurderMysteryBotScript(bot)
        if (ChristmasCrisisBotScript.eligible(bot)) return ChristmasCrisisBotScript(bot)
        if (PriestInPerilBotScript.eligible(bot)) return PriestInPerilBotScript(bot)
        if (NatureSpiritBotScript.eligible(bot)) return NatureSpiritBotScript(bot)
        if (ShadesOfMorttonBotScript.eligible(bot)) return ShadesOfMorttonBotScript(bot)
        if (GertrudesCatBotScript.eligible(bot)) return GertrudesCatBotScript(bot)
        if (TempleOfIkovBotScript.eligible(bot)) return TempleOfIkovBotScript(bot,
            TempleOfIkovBotScript.Data(rand().nextBoolean()))
        if (RomeoJulietBotScript.eligible(bot)) return RomeoJulietBotScript(bot)
        if (SheepShearerBotScript.eligible(bot)) return SheepShearerBotScript(bot)
        if (CooksAssistantBotScript.eligible(bot)) return CooksAssistantBotScript(bot)
        if (DoricsQuestBotScript.eligible(bot)) return DoricsQuestBotScript(bot)
        if (FishingContestBotScript.eligible(bot)) return FishingContestBotScript(bot)
        if (PiratesTreasureBotScript.eligible(bot)) return PiratesTreasureBotScript(bot)
        if (KnightsSwordBotScript.eligible(bot)) return KnightsSwordBotScript(bot)
        if (UndergroundPassBotScript.eligible(bot)) return UndergroundPassBotScript(bot)
        if (PlagueCityBotScript.eligible(bot)) return PlagueCityBotScript(bot)
        if (BiohazardBotScript.eligible(bot)) return BiohazardBotScript(bot)
        if (WitchsHouseBotScript.eligible(bot)) return WitchsHouseBotScript(bot)
        if (WitchsPotionBotScript.eligible(bot)) return WitchsPotionBotScript(bot)
        if (GrandTreeBotScript.eligible(bot)) return GrandTreeBotScript(bot)
        if (RuneMysteriesBotScript.eligible(bot)) return RuneMysteriesBotScript(bot)
        if (HeroesQuestBotScript.eligible(bot)) return HeroesQuestBotScript(bot)
        if (ThroneOfMiscellaniaBotScript.eligible(bot)) return ThroneOfMiscellaniaBotScript(bot)
        if (ShieldOfArravBotScript.eligible(bot)) return ShieldOfArravBotScript(bot)
        if (MerlinsCrystalBotScript.eligible(bot)) return MerlinsCrystalBotScript(bot)
        if (ErnestTheChickenBotScript.eligible(bot)) return ErnestTheChickenBotScript(bot)
        if (DruidicRitualBotScript.eligible(bot)) return DruidicRitualBotScript(bot)
        if (JunglePotionBotScript.eligible(bot)) return JunglePotionBotScript(bot)
        if (ShiloVillageBotScript.eligible(bot)) return ShiloVillageBotScript(bot)
        if (DwarfCannonBotScript.eligible(bot)) return DwarfCannonBotScript(bot)
        if (ClockTowerBotScript.eligible(bot)) return ClockTowerBotScript(bot)
        if (ElementalWorkshopBotScript.eligible(bot)) return ElementalWorkshopBotScript(bot)
        if (FamilyCrestBotScript.eligible(bot)) return FamilyCrestBotScript(bot)
        if (WaterfallQuestBotScript.eligible(bot)) return WaterfallQuestBotScript(bot)
        if (FremennikTrialsBotScript.eligible(bot)) return FremennikTrialsBotScript(bot)
        if (RestlessGhostBotScript.eligible(bot)) return RestlessGhostBotScript(bot)
        ChampionsChallengeBotScript.select(bot)?.let { return it }
        TempleTrekkingBotScript.select(bot)?.let { return it }
        DruidPouchBotScript.select(bot)?.let { return it }
        if (owned(bot, OpenCrystalChestBotScript.KEY) > 0) {
            chestPositions.minByOrNull { it.computeLongestDistance(bot.position) }?.let {
                return OpenCrystalChestBotScript(bot, it, duration)
            }
        }
        MakeCrystalKeyBotScript(bot, duration).let { if (it.isEligible()) return it }
        TradeMolePartsBotScript(bot, duration).let { if (it.isEligible()) return it }
        OpenContainerBotScript.Container.entries.map { OpenContainerBotScript(bot, it, duration) }
            .filter { it.isEligible() }.randomOrNull()?.let { return it }
        Nest.VALUES.filter { owned(bot, it.id) > 0 }.randomOrNull()?.let {
            return SearchNestBotScript(bot, it, duration)
        }
        RechargeGloryBotScript(bot, duration).let { if (it.isEligible()) return it }
        SpecialTeleport.entries.map { RechargeTeleportSuppliesBotScript(bot, it, duration) }
            .filter { it.isEligible() }.randomOrNull()?.let { return it }
        val lightPreparation = LightSource.entries.flatMap { source ->
            listOf(true, false).mapNotNull { lighting ->
                val output = if (lighting) source.lit else source.unlit
                val desired = bot.preferences.getWantedItem(output)?.target()?.takeIf { it > 0 }?.coerceAtMost(1_000)
                    ?: return@mapNotNull null
                ToggleLightBotScript(bot, source, lighting, desired, duration).takeIf { it.isEligible() }
            }
        }
        lightPreparation.randomOrNull()?.let { return it }
        RepairGatheringToolBotScript.TOOLS.flatMap { tool ->
            listOf(false, true).map { RepairGatheringToolBotScript(bot, tool, it, duration) }
        }.filter { it.isEligible() }.randomOrNull()?.let { return it }
        GodBookBotScript.select(bot)?.let { return it }
        BuyCannonBotScript.select(bot)?.let { return it }
        BuyInitiateArmourBotScript.select(bot)?.let { return it }
        return WorldSpawnActivities.select(bot, duration) ?: HerbloreSecondaryActivities.general(bot, duration)
            ?: DecantPotionBotScript.select(bot, duration, forProfit = false)
            ?: starterScript(bot, duration)
            ?: SlayerScriptFactory.generalOuting(bot, duration)
    }

    internal fun starterScript(bot: Bot, duration: Duration): BotScript? {
        if (!bot.isEarlyGame()) return null
        val candidates = buildList<BotScript> {
            add(MiningScriptFactory.starterEssence(bot, rand(30, 45).minutes))
            if (ShearSheepBotScript.eligible(bot)) add(ShearSheepBotScript(bot, minOf(duration, 20.minutes)))
            for (source in Source.entries) {
                for (empty in source.emptyIds) {
                    val filled = requireNotNull(source.resource.getFilled(empty))
                    val desired = bot.preferences.getWantedItem(filled)?.target()
                        ?: if (source == Source.WATER) DEFAULT_WATER_TARGET else continue
                    val emptyStock = owned(bot, empty)
                    val filledStock = owned(bot, filled)
                    if (emptyStock > 0 && filledStock < desired) {
                        val reachable = minOf(desired.toLong(), filledStock + emptyStock).toInt()
                        add(FillWaterBotScript(bot, empty, reachable, duration, source))
                    }
                }
            }
        }
        return candidates.randomOrNull()
    }
}
