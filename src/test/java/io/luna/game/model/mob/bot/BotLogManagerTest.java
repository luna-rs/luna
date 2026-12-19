package io.luna.game.model.mob.bot;

import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.bot.BotLogManager.BotLogEntry;
import io.luna.game.model.mob.bot.BotLogManager.BotMessage;
import io.luna.game.model.mob.bot.BotLogManager.CommunicationType;
import io.luna.util.logging.LoggingSettings.FileOutputType;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Tests the recent decision log and chat that {@link BotLogManager} keeps in memory.
 *
 * @author cbartram
 */
final class BotLogManagerTest {

    private static final Logger COMMUNICATION_LOGGER = FileOutputType.BOT_COMMUNICATION.getLogger();

    private Level loggerLevel;
    private BotLogManager logs;

    @BeforeEach
    void setUp() {
        Bot bot = mock(Bot.class);
        when(bot.getUsername()).thenReturn("tester");
        logs = new BotLogManager(bot);
        loggerLevel = COMMUNICATION_LOGGER.getLevel();
        Configurator.setLevel(COMMUNICATION_LOGGER, Level.OFF);
    }

    @AfterEach
    void restoreLogger() {
        Configurator.setLevel(COMMUNICATION_LOGGER, loggerLevel);
    }

    @Test
    void newBotHasNoRecentEntriesOrMessages() {
        assertEquals(List.of(), logs.recentEntries());
        assertEquals(List.of(), logs.recentMessages());
    }

    @Test
    void recentEntriesKeepTheLastHundredOldestFirst() {
        IntStream.range(0, 130).forEach(i -> logs.log("line " + i));

        assertEquals(IntStream.range(30, 130).mapToObj(i -> "line " + i).toList(),
                logs.recentEntries().stream().map(BotLogEntry::text).toList());
    }

    @Test
    void entriesAreNumberedFromOneAlsoPastTheCapacity() {
        logs.log("same");
        logs.log("same");
        assertEquals(List.of(1L, 2L), logs.recentEntries().stream().map(BotLogEntry::id).toList());

        IntStream.range(0, 248).forEach(i -> logs.log("same"));

        assertEquals(LongStream.rangeClosed(151, 250).boxed().toList(),
                logs.recentEntries().stream().map(BotLogEntry::id).toList());
    }

    @Test
    void numbersFollowTheOrderOfTheEntriesWhicheverThreadLogs() throws InterruptedException {
        var threads = IntStream.range(0, 8).mapToObj(t ->
                new Thread(() -> IntStream.range(0, 500).forEach(i -> logs.log(t + ":" + i)))).toList();
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }

        assertEquals(LongStream.rangeClosed(3_901, 4_000).boxed().toList(),
                logs.recentEntries().stream().map(BotLogEntry::id).toList());
    }

    @Test
    void recentMessagesKeepTheLastFiftyOldestFirst() {
        IntStream.range(0, 80).forEach(i -> logs.logCommunication(CommunicationType.CHAT, "hello " + i, null));

        assertEquals(IntStream.range(30, 80).mapToObj(i -> "hello " + i).toList(),
                logs.recentMessages().stream().map(BotMessage::text).toList());
    }

    @Test
    void messagesAreKeptWhileTheCommunicationFileIsDisabled() {
        var level = FileOutputType.BOT_COMMUNICATION.getLevel();
        assertTrue(level == null || !COMMUNICATION_LOGGER.isEnabled(level));
        Player friend = mock(Player.class);
        when(friend.getUsername()).thenReturn("friend");

        logs.logCommunication(CommunicationType.CHAT, "selling logs", null);
        logs.logCommunication(CommunicationType.PM, "hi", friend);

        var messages = logs.recentMessages();
        assertEquals(2, messages.size());
        assertEquals(CommunicationType.CHAT, messages.get(0).type());
        assertNull(messages.get(0).recipient());
        assertEquals(CommunicationType.PM, messages.get(1).type());
        assertEquals("hi", messages.get(1).text());
        assertEquals("friend", messages.get(1).recipient());
        assertNotNull(messages.get(1).timestamp());
    }

    @Test
    void copiesAreImmutableAndDoNotFollowTheBot() {
        logs.log("first");
        logs.logCommunication(CommunicationType.CHAT, "first", null);
        var entries = logs.recentEntries();
        var messages = logs.recentMessages();

        logs.log("second");
        logs.logCommunication(CommunicationType.CHAT, "second", null);

        assertEquals(1, entries.size());
        assertEquals(1, messages.size());
        assertThrows(UnsupportedOperationException.class, entries::clear);
        assertThrows(UnsupportedOperationException.class, messages::clear);
    }

    @Test
    void messagesFromManyThreadsStayWithinTheBound() throws InterruptedException {
        var threads = IntStream.range(0, 8).mapToObj(t -> new Thread(() -> IntStream.range(0, 500).forEach(i -> {
            logs.logCommunication(CommunicationType.CHAT, t + ":" + i, null);
            if (logs.recentMessages().size() > 50) {
                throw new IllegalStateException("The ring grew past its bound.");
            }
        }))).toList();
        var failures = new ConcurrentLinkedQueue<Throwable>();
        threads.forEach(thread -> thread.setUncaughtExceptionHandler((source, failure) -> failures.add(failure)));
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }

        assertTrue(failures.isEmpty(), failures::toString);
        assertEquals(50, logs.recentMessages().size());
    }
}
