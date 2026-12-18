package io.luna.game.model.item.economy;

import engine.bot.coordinator.skill.ScriptFixtures;
import io.luna.game.model.World;
import io.luna.game.model.def.ItemDefinition;
import io.luna.game.model.def.NoteDefinition;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Tests reading guide prices without creating price data.
 *
 * @author cbartram
 */
class PeekPriceTest {

    private static final int COINS = 995;
    private static final int LOBSTER = 379;
    private static final int LOBSTER_NOTE = 380;
    private static final int FIRE_CAPE = 6570;

    private static NoteDefinition note;

    private WorldEconomy economy;

    @BeforeAll
    static void fixtures() {
        ScriptFixtures.INSTANCE.initialize();
        note = new NoteDefinition(LOBSTER_NOTE, LOBSTER);
    }

    @AfterAll
    static void removeNote() throws Exception {
        note.close();
    }

    @BeforeEach
    void setup() {
        economy = new WorldEconomy(mock(World.class, RETURNS_DEEP_STUBS));
    }

    @Test
    void itemWithPriceDataHasItsWholeGuidePrice() {
        economy.prices.put(LOBSTER, new ItemPriceData(LOBSTER, 150.9, 140.0, 10, 5));

        assertEquals(150, economy.peekPrice(LOBSTER));
        assertEquals(economy.getPrice(LOBSTER), economy.peekPrice(LOBSTER));
    }

    @Test
    void notedItemHasThePriceOfTheItemItself() {
        economy.prices.put(LOBSTER, new ItemPriceData(LOBSTER, 150.9, 140.0, 10, 5));

        assertEquals(150, economy.peekPrice(LOBSTER_NOTE));
    }

    @Test
    void itemWithoutPriceDataKeepsNone() {
        assertFalse(ItemDefinition.ALL.retrieve(FIRE_CAPE).isTradeable());
        long[] peeked = {economy.peekPrice(LOBSTER), economy.peekPrice(LOBSTER_NOTE), economy.peekPrice(FIRE_CAPE)};

        assertEquals(Map.of(), economy.getPrices());
        assertArrayEquals(new long[]{economy.getPrice(LOBSTER), economy.getPrice(LOBSTER_NOTE),
                economy.getPrice(FIRE_CAPE)}, peeked);
        assertTrue(economy.getPrices().containsKey(LOBSTER));
    }

    @Test
    void coinIsWorthOne() {
        assertEquals(1, economy.peekPrice(COINS));
    }
}
