package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.memory.BotSelfMemory.Count;
import io.luna.game.model.mob.bot.memory.BotSelfMemory.Moment;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests how often a bot remembers to have killed each boss.
 *
 * @author cbartram
 */
final class BotSelfMemoryBossKillsTest {

    private final BotSelfMemory self = memory();

    private static BotSelfMemory memory() {
        return new BotMemory(() -> 0L, () -> 1_000_000_000L, () -> BotPersonality.DEFAULT).getSelf();
    }

    private static BotSelfMemory loaded(String json) {
        BotSelfMemory self = memory();
        self.load(JsonParser.parseString(json));
        return self;
    }

    @Test
    void everyBossHasItsOwnCount() {
        assertNotNull(self.killedMonster("Giant Mole", true), "The first kill is a moment.");
        assertNull(self.killedMonster("Giant Mole", true));
        self.killedMonster("Kalphite Queen", true);
        self.killedMonster("Goblin", false);

        assertEquals(Map.of("Giant Mole", 2L, "Kalphite Queen", 1L), self.bossKills());
        assertEquals(2, self.bossKills("Giant Mole"));
        assertEquals(0, self.bossKills("Goblin"));
        assertEquals(0, self.bossKills(null));
        assertEquals(4, self.count(Count.MONSTER_KILLS));
    }

    @Test
    void killWithoutANameCountsForNoBoss() {
        assertNull(self.killedMonster(null, true));
        assertEquals(Map.of(), self.bossKills());
        assertEquals(1, self.count(Count.MONSTER_KILLS));
    }

    /**
     * Drops push the first kills out of the moments, and the counts have to survive that.
     */
    @Test
    void countsOutliveTheMoments() {
        for (int boss = 0; boss < 2 * BotSelfMemory.MOST_MOMENTS; boss++) {
            self.killedMonster("Boss " + boss, true);
        }
        assertNull(self.killedMonster("Boss 0", true), "The first kill is long past, also when its moment is gone.");
        assertEquals(BotSelfMemory.MOST_MOMENTS, self.moments().size());
        assertEquals(2 * BotSelfMemory.MOST_MOMENTS, self.bossKills().size());
        assertEquals(2, self.bossKills("Boss 0"));
    }

    @Test
    void countsAreSaved() {
        for (int kill = 0; kill < 3; kill++) {
            self.killedMonster("King black dragon", true);
        }
        JsonObject saved = self.save().getAsJsonObject();
        assertEquals(3, saved.getAsJsonObject("boss_kills").get("King black dragon").getAsInt());

        BotSelfMemory restored = loaded(saved.toString());
        assertEquals(self.bossKills(), restored.bossKills());
        restored.killedMonster("King black dragon", true);
        assertEquals(4, restored.bossKills("King black dragon"));
    }

    @Test
    void botWithoutKillsSavesNone() {
        assertFalse(self.save().getAsJsonObject().has("boss_kills"));
    }

    @Test
    void olderSaveCountsTheFirstKillOfEachBoss() {
        BotSelfMemory old = loaded("""
                {"moments": [{"what": "FIRST_BOSS_KILL", "name": "Giant Mole", "at_real": 5},
                             {"what": "FIRST_PLAYER_KILL", "name": "bob", "at_real": 6}]}""");
        assertEquals(Map.of("Giant Mole", 1L), old.bossKills());

        BotSelfMemory newer = loaded("""
                {"boss_kills": {"Giant Mole": 7},
                 "moments": [{"what": "FIRST_BOSS_KILL", "name": "Giant Mole", "at_real": 5}]}""");
        assertEquals(Map.of("Giant Mole", 7L), newer.bossKills());
    }

    @Test
    void brokenCountsAreLeftOut() {
        assertEquals(Map.of("Giant Mole", 2L), loaded("""
                {"boss_kills": {"Giant Mole": 2, "Dad": -1, "Elvarg": "many", "": 4, "Jad": null}}""").bossKills());
        assertEquals(Map.of(), loaded("{\"boss_kills\": [1, 2]}").bossKills());
    }

    @Test
    void clearForgetsTheCounts() {
        self.killedMonster("Giant Mole", true);
        self.clear();
        assertEquals(Map.of(), self.bossKills());
        assertNull(self.best(Moment.FIRST_BOSS_KILL));
    }

    @Test
    void countsAreReadOnly() {
        assertThrows(UnsupportedOperationException.class, () -> self.bossKills().put("Giant Mole", 99L));
    }
}
