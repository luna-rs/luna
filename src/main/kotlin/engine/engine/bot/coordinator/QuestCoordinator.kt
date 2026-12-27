package engine.bot.coordinator

import api.bot.script.BotScript
import game.bot.scripts.BigChompyBirdHuntingBotScript
import game.bot.scripts.BiohazardBotScript
import game.bot.scripts.BlackKnightsFortressBotScript
import game.bot.scripts.ClockTowerBotScript
import game.bot.scripts.CooksAssistantBotScript
import game.bot.scripts.DemonSlayerBotScript
import game.bot.scripts.DoricsQuestBotScript
import game.bot.scripts.DragonSlayerBotScript
import game.bot.scripts.DruidicRitualBotScript
import game.bot.scripts.DwarfCannonBotScript
import game.bot.scripts.ElementalWorkshopBotScript
import game.bot.scripts.ErnestTheChickenBotScript
import game.bot.scripts.FamilyCrestBotScript
import game.bot.scripts.FremennikTrialsBotScript
import game.bot.scripts.GertrudesCatBotScript
import game.bot.scripts.GoblinDiplomacyBotScript
import game.bot.scripts.GrandTreeBotScript
import game.bot.scripts.ImpCatcherBotScript
import game.bot.scripts.JunglePotionBotScript
import game.bot.scripts.KnightsSwordBotScript
import game.bot.scripts.LostTribeBotScript
import game.bot.scripts.LegendsQuestBotScript
import game.bot.scripts.MonksFriendBotScript
import game.bot.scripts.MurderMysteryBotScript
import game.bot.scripts.PiratesTreasureBotScript
import game.bot.scripts.PlagueCityBotScript
import game.bot.scripts.PrinceAliRescueBotScript
import game.bot.scripts.RestlessGhostBotScript
import game.bot.scripts.RomeoJulietBotScript
import game.bot.scripts.RuneMysteriesBotScript
import game.bot.scripts.SheepShearerBotScript
import game.bot.scripts.ShiloVillageBotScript
import game.bot.scripts.UndergroundPassBotScript
import game.bot.scripts.VampireSlayerBotScript
import game.bot.scripts.WaterfallQuestBotScript
import game.bot.scripts.WitchsHouseBotScript
import game.bot.scripts.WitchsPotionBotScript
import game.bot.scripts.quests.FishingContestBotScript
import game.bot.scripts.quests.RecruitmentDriveBotScript
import game.bot.scripts.quests.TearsQuestBotScript
import game.bot.scripts.quests.HeroesQuestBotScript
import game.bot.scripts.quests.MerlinsCrystalBotScript
import game.bot.scripts.quests.MonkeyMadnessBotScript
import game.bot.scripts.quests.HandInTheSandBotScript
import game.bot.scripts.quests.MyrequeBotScript
import game.bot.scripts.quests.FenkenstrainBotScript
import game.bot.scripts.quests.GardenOfTranquillityBotScript
import game.bot.scripts.quests.NatureSpiritBotScript
import game.bot.scripts.quests.PriestInPerilBotScript
import game.bot.scripts.quests.RovingElvesBotScript
import game.bot.scripts.quests.ShadesOfMorttonBotScript
import game.bot.scripts.quests.ShieldOfArravBotScript
import game.bot.scripts.quests.DesertTreasureBotScript
import game.bot.scripts.quests.FightArenaBotScript
import game.bot.scripts.quests.TempleOfIkovBotScript
import game.bot.scripts.quests.ThroneOfMiscellaniaBotScript
import game.bot.scripts.quests.RagAndBoneManBotScript
import game.bot.scripts.quests.TreeGnomeVillageBotScript
import game.bot.scripts.quests.ZogreFleshEatersBotScript
import io.luna.game.model.mob.bot.Bot

/**
 * Selects the quest a bot works on next.
 *
 * Quests are checked in a fixed order and the first eligible one is picked, so the order of the branches is the quest
 * priority. Each quest script decides its own eligibility. No quest after the picked one is checked, and only the
 * picked script is created.
 *
 * [GeneralActivityCoordinator] ranks other activities between [leading] and [remaining], and pushes the selected
 * script. To add a quest, add one branch at its priority.
 *
 * @author TheLining
 */
internal object QuestCoordinator {

    /**
     * Selects a quest that comes before the Family Crest gauntlets and Treasure Trails.
     *
     * @return A new quest script, or `null` if none of these quests is eligible.
     */
    fun leading(bot: Bot): BotScript? = when {
        DesertTreasureBotScript.eligible(bot) -> DesertTreasureBotScript(bot)
        MonkeyMadnessBotScript.eligible(bot) -> MonkeyMadnessBotScript(bot)
        LegendsQuestBotScript.eligible(bot) -> LegendsQuestBotScript(bot)
        else -> null
    }

    /**
     * Selects a quest that comes after the Family Crest gauntlets and Treasure Trails.
     *
     * @return A new quest script, or `null` if none of these quests is eligible.
     */
    fun remaining(bot: Bot): BotScript? = when {
        RecruitmentDriveBotScript.eligible(bot) -> RecruitmentDriveBotScript(bot)
        BlackKnightsFortressBotScript.eligible(bot) -> BlackKnightsFortressBotScript(bot)
        DemonSlayerBotScript.eligible(bot) -> DemonSlayerBotScript(bot)
        DragonSlayerBotScript.eligible(bot) -> DragonSlayerBotScript(bot)
        VampireSlayerBotScript.eligible(bot) -> VampireSlayerBotScript(bot)
        PrinceAliRescueBotScript.eligible(bot) -> PrinceAliRescueBotScript(bot)
        ImpCatcherBotScript.eligible(bot) -> ImpCatcherBotScript(bot)
        GoblinDiplomacyBotScript.eligible(bot) -> GoblinDiplomacyBotScript(bot)
        MurderMysteryBotScript.eligible(bot) -> MurderMysteryBotScript(bot)
        PriestInPerilBotScript.eligible(bot) -> PriestInPerilBotScript(bot)
        HandInTheSandBotScript.eligible(bot) -> HandInTheSandBotScript(bot)
        MyrequeBotScript.eligible(bot) -> MyrequeBotScript(bot)
        FenkenstrainBotScript.eligible(bot) -> FenkenstrainBotScript(bot)
        GardenOfTranquillityBotScript.eligible(bot) -> GardenOfTranquillityBotScript(bot)
        NatureSpiritBotScript.eligible(bot) -> NatureSpiritBotScript(bot)
        ShadesOfMorttonBotScript.eligible(bot) -> ShadesOfMorttonBotScript(bot)
        GertrudesCatBotScript.eligible(bot) -> GertrudesCatBotScript(bot)
        FightArenaBotScript.eligible(bot) -> FightArenaBotScript(bot)
        TempleOfIkovBotScript.eligible(bot) ->
            TempleOfIkovBotScript(bot, TempleOfIkovBotScript.Data(TempleOfIkovBotScript.helpsArmadyl(bot)))
        RomeoJulietBotScript.eligible(bot) -> RomeoJulietBotScript(bot)
        SheepShearerBotScript.eligible(bot) -> SheepShearerBotScript(bot)
        CooksAssistantBotScript.eligible(bot) -> CooksAssistantBotScript(bot)
        MonksFriendBotScript.eligible(bot) -> MonksFriendBotScript(bot)
        DoricsQuestBotScript.eligible(bot) -> DoricsQuestBotScript(bot)
        FishingContestBotScript.eligible(bot) -> FishingContestBotScript(bot)
        TearsQuestBotScript.eligible(bot) -> TearsQuestBotScript(bot)
        PiratesTreasureBotScript.eligible(bot) -> PiratesTreasureBotScript(bot)
        LostTribeBotScript.eligible(bot) -> LostTribeBotScript(bot)
        KnightsSwordBotScript.eligible(bot) -> KnightsSwordBotScript(bot)
        UndergroundPassBotScript.eligible(bot) -> UndergroundPassBotScript(bot)
        PlagueCityBotScript.eligible(bot) -> PlagueCityBotScript(bot)
        BiohazardBotScript.eligible(bot) -> BiohazardBotScript(bot)
        WitchsHouseBotScript.eligible(bot) -> WitchsHouseBotScript(bot)
        WitchsPotionBotScript.eligible(bot) -> WitchsPotionBotScript(bot)
        ZogreFleshEatersBotScript.eligible(bot) -> ZogreFleshEatersBotScript(bot)
        RagAndBoneManBotScript.eligible(bot) -> RagAndBoneManBotScript(bot)
        TreeGnomeVillageBotScript.eligible(bot) -> TreeGnomeVillageBotScript(bot)
        GrandTreeBotScript.eligible(bot) -> GrandTreeBotScript(bot)
        RuneMysteriesBotScript.eligible(bot) -> RuneMysteriesBotScript(bot)
        HeroesQuestBotScript.eligible(bot) -> HeroesQuestBotScript(bot)
        ThroneOfMiscellaniaBotScript.eligible(bot) -> ThroneOfMiscellaniaBotScript(bot)
        ShieldOfArravBotScript.eligible(bot) -> ShieldOfArravBotScript(bot)
        MerlinsCrystalBotScript.eligible(bot) -> MerlinsCrystalBotScript(bot)
        ErnestTheChickenBotScript.eligible(bot) -> ErnestTheChickenBotScript(bot)
        DruidicRitualBotScript.eligible(bot) -> DruidicRitualBotScript(bot)
        JunglePotionBotScript.eligible(bot) -> JunglePotionBotScript(bot)
        ShiloVillageBotScript.eligible(bot) -> ShiloVillageBotScript(bot)
        DwarfCannonBotScript.eligible(bot) -> DwarfCannonBotScript(bot)
        ClockTowerBotScript.eligible(bot) -> ClockTowerBotScript(bot)
        ElementalWorkshopBotScript.eligible(bot) -> ElementalWorkshopBotScript(bot)
        FamilyCrestBotScript.eligible(bot) -> FamilyCrestBotScript(bot)
        BigChompyBirdHuntingBotScript.eligible(bot) -> BigChompyBirdHuntingBotScript(bot)
        WaterfallQuestBotScript.eligible(bot) -> WaterfallQuestBotScript(bot)
        RovingElvesBotScript.eligible(bot) -> RovingElvesBotScript(bot)
        FremennikTrialsBotScript.eligible(bot) -> FremennikTrialsBotScript(bot)
        RestlessGhostBotScript.eligible(bot) -> RestlessGhostBotScript(bot)
        else -> null
    }
}
