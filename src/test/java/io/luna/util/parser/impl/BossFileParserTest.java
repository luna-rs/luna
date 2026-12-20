package io.luna.util.parser.impl;

import io.luna.game.model.mob.combat.state.NpcCombatContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests that the NPCs in the shipped boss file are bosses to the server.
 *
 * @author cbartram
 */
final class BossFileParserTest {

    @BeforeAll
    static void readShippedFile() {
        new BossFileParser().run();
    }

    /**
     * The other tests of this JVM start without bosses.
     */
    @AfterAll
    static void forgetBosses() {
        NpcCombatContext.setBosses(Set.of());
    }

    /**
     * King Black Dragon, the second form of the Kalphite Queen, Dharok, TzTok-Jad, Dagannoth Rex, Chaos Elemental and
     * Giant Mole.
     */
    @ParameterizedTest
    @ValueSource(ints = {50, 1160, 2026, 2745, 2883, 3200, 3340})
    void bossIsKnownByItsId(int id) {
        assertTrue(NpcCombatContext.isBoss(id));
    }

    @Test
    void ordinaryMonstersAreNoBosses() {
        assertFalse(NpcCombatContext.isBoss(1));
        assertFalse(NpcCombatContext.isBoss(3341), "The baby mole is not its mother.");
    }
}
