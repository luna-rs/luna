package io.luna.net.dashboard

import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import engine.bot.dashboard.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * Tests the JSON of a bot's detail snapshot, which the dashboard's pages are written against.
 *
 * @author cbartram
 */
class BotDetailJsonTest {
    private val time = Instant.ofEpochMilli(1_797_612_479_645)

    private val detail = BotDetailSnapshot(
        tick = 1042,
        time = time,
        bot = BotFleetRow("brad_nomad", 3, 30, "NO_LIFE", null, null, null, null, DashboardPosition(3182, 3376, 0), false),
        items = BotItemsSnapshot(
            InventorySnapshot(ImmutableList.of(ItemSnapshot(0, 380, "Lobster", 20, true, 150, 3_000)), 3_000),
            EquipmentSnapshot(ImmutableMap.of("WEAPON", ItemSnapshot(3, 1333, "Rune scimitar", 1, false, 25_000, 25_000)),
                25_000),
            BankSnapshot(ImmutableList.of(2), ImmutableList.of(
                BankEntrySnapshot(0, 1, BankEntryKind.ITEM, 995, "Coins", 900, 1, 900),
                BankEntrySnapshot(1, 1, BankEntryKind.PLACEHOLDER, 379, "Lobster"),
                BankEntrySnapshot(2, 0, BankEntryKind.FILLER)), 900), 28_900),
        stats = BotStatsSnapshot(3, 10, 10, 1, 1, 76, 100, false, 0,
            ImmutableList.of(SkillSnapshot("Attack", 60, 65, 273_742))),
        doing = BotDoingSnapshot(ActivitySnapshot("TRAINING_SKILLS", "Mining", 340_000), ImmutableList.of(
            ScriptSnapshot("MineBotScript", ScriptStatus.RUNNING, time),
            ScriptSnapshot("SkillCoordinator", ScriptStatus.IDLE, null)), ImmutableList.of()),
        wants = BotWantsSnapshot(ImmutableList.of(WantedItemSnapshot(1359, "Rune axe", 1)), ImmutableList.of(),
            ImmutableList.of(StockTargetSnapshot(453, "Coal", 10, 40, time)),
            ImmutableList.of(ToolUpgradeSnapshot(1275, "Rune pickaxe", ImmutableList.of("Rune pickaxe"), null, time)),
            ImmutableList.of(StockTargetSnapshot(314, "Feather", 50, 500, time, "Fishing"))),
        goals = BotGoalsSnapshot(AmbitionSnapshot("BUILD", null, null, null), AimSnapshot("Mining", 12, 15, "iron", 0.31)),
        mind = BotMindSnapshot(ImmutableList.of("Aim: 15 Mining (iron)"), ImmutableMap.of("HAPPY", 0.4)),
        recent = BotRecentSnapshot(ImmutableList.of(LogLineSnapshot(time, "Pushed {a.b}.")),
            ImmutableList.of(ChatMessageSnapshot(time, "CHAT", "it's <b>", null)),
            ImmutableList.of(AcquisitionSnapshot(time, 1333, "Rune scimitar", 1, "TRADE partner=bob"))))

    private fun json(): JsonObject =
        JsonParser.parseString(String(DashboardJson.encode(detail), Charsets.UTF_8)).asJsonObject

    private fun expect(expected: String, actual: Any) = assertEquals(JsonParser.parseString(expected), actual)

    @Test fun snapshotHasOnePartForEachPanel() {
        val json = json()
        assertEquals(setOf("tick", "time", "bot", "items", "stats", "doing", "wants", "goals", "mind", "recent"),
            json.keySet())
        assertEquals(1_797_612_479_645, json["time"].asLong)
        expect("""{"username": "brad_nomad", "combatLevel": 3, "totalLevel": 30, "personality": "NO_LIFE",
            "position": {"x": 3182, "y": 3376, "plane": 0}, "automation": false}""", json["bot"])
    }

    @Test fun itemsKeepTheirSlotsAndMarks() = expect("""{
        "inventory": {"items": [{"slot": 0, "id": 380, "name": "Lobster", "amount": 20, "noted": true, "price": 150,
            "value": 3000}], "value": 3000},
        "equipment": {"items": {"WEAPON": {"slot": 3, "id": 1333, "name": "Rune scimitar", "amount": 1, "noted": false,
            "price": 25000, "value": 25000}}, "value": 25000},
        "bank": {"tabs": [2], "entries": [
            {"slot": 0, "tab": 1, "kind": "ITEM", "id": 995, "name": "Coins", "amount": 900, "price": 1, "value": 900},
            {"slot": 1, "tab": 1, "kind": "PLACEHOLDER", "id": 379, "name": "Lobster", "amount": 0, "value": 0},
            {"slot": 2, "tab": 0, "kind": "FILLER", "amount": 0, "value": 0}], "value": 900},
        "wealth": 28900}""", json()["items"])

    @Test fun statsListTheSkills() = expect("""{"combatLevel": 3, "hitpoints": 10, "maximumHitpoints": 10,
        "prayerPoints": 1, "maximumPrayerPoints": 1, "runEnergy": 76, "specialEnergy": 100, "poisoned": false,
        "poisonDamage": 0, "skills": [{"name": "Attack", "level": 60, "currentLevel": 65, "experience": 273742}]}""",
        json()["stats"])

    @Test fun behaviorLeavesOutWhatTheBotLacks() {
        val json = json()
        expect("""{"activity": {"name": "TRAINING_SKILLS", "skill": "Mining", "elapsedMillis": 340000},
            "scripts": [{"name": "MineBotScript", "status": "RUNNING", "started": 1797612479645},
                {"name": "SkillCoordinator", "status": "IDLE"}], "production": []}""", json["doing"])
        expect("""{"explicit": [{"id": 1359, "name": "Rune axe", "target": 1}], "temporary": [],
            "activity": [{"id": 453, "name": "Coal", "minimum": 10, "target": 40, "expires": 1797612479645}],
            "toolUpgrades": [{"id": 1275, "name": "Rune pickaxe", "satisfying": ["Rune pickaxe"],
                "expires": 1797612479645}],
            "supplies": [{"id": 314, "name": "Feather", "minimum": 50, "target": 500, "expires": 1797612479645,
                "skill": "Fishing"}]}""", json["wants"])
        expect("""{"ambition": {"kind": "BUILD"},
            "aim": {"skill": "Mining", "level": 12, "target": 15, "reason": "iron", "progress": 0.31}}""", json["goals"])
        expect("""{"memory": ["Aim: 15 Mining (iron)"], "emotions": {"HAPPY": 0.4}}""", json["mind"])
        expect("""{"log": [{"time": 1797612479645, "text": "Pushed {a.b}."}],
            "chat": [{"time": 1797612479645, "channel": "CHAT", "text": "it's <b>"}],
            "acquisitions": [{"time": 1797612479645, "id": 1333, "name": "Rune scimitar", "amount": 1,
                "source": "TRADE partner=bob"}]}""", json["recent"])
    }
}
