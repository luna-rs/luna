package io.luna.game.model.mob.bot.schedule;

import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.brain.BotEmotion.EmotionType;
import io.luna.game.model.mob.bot.memory.BotOutlookMemory;
import io.luna.game.model.mob.bot.memory.BotSelfMemory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Owns the population lifecycle of ordinary saved bots. All state transitions are serialized by this instance.
 * Account and memory data remain owned by the game thread.
 *
 * @author lare96
 */
final class BotLifecycle {

    /**
     * The possible states of an ordinary bot account, independent of its current online status.
     *
     * @author lare96
     */
    enum State { ACTIVE, DORMANT, RETIRED }

    /**
     * A durable lifecycle record. For inactive accounts, next is the end of the break or the next review.
     *
     * @author lare96
     */
    record Entry(State state, Instant since, Instant next, String reason) {

        boolean valid() {
            return state != null && since != null && reason != null &&
                    (state == State.ACTIVE ? next == null : next != null && next.isAfter(since));
        }
    }

    /**
     * The latest evaluated probabilities and their factors, for private inspection.
     *
     * @author lare96
     */
    record Decision(double hours, double sessionHours, int totalLevel, double personality,
                    double progression, double positive, double negative, double stagnation,
                    double dormantPressure, double retiredPressure, double dormantChance, double retiredChance) {}

    /**
     * The persisted lifecycle state and cumulative transitions.
     *
     * @author lare96
     */
    record Snapshot(Map<String, Entry> entries, Map<String, Long> transitions, Map<String, Double> playedHours) {}

    /**
     * The private diagnostic view for one ordinary saved account.
     *
     * @author lare96
     */
    record Inspection(Entry entry, Decision lastDecision) {}

    private record Session(Bot bot, long startingMillis, boolean normalLogout) {}

    private final BotLifecycleSettings settings;
    private final Clock clock;
    private final RandomGenerator random;
    private final Map<String, Entry> entries = new HashMap<>();
    private final Map<String, Long> transitions = new HashMap<>();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, Decision> lastDecisions = new HashMap<>();
    private final Map<String, Double> playedHours = new HashMap<>();
    private final EnumMap<State, Integer> counts = new EnumMap<>(State.class);
    private Instant shortageSince;

    BotLifecycle(BotLifecycleSettings settings, Clock clock, RandomGenerator random) {
        this.settings = settings;
        this.clock = clock;
        this.random = random;
        for (State state : State.values()) counts.put(state, 0);
    }

    boolean enabled() {
        return settings != null && settings.enabled();
    }

    static boolean ordinary(Bot bot) {
        return !bot.isTemporary() && !bot.isEventBot() && !bot.isConnectedPlayer();
    }

    synchronized void restore(Snapshot snapshot, Predicate<String> ordinarySaved) {
        if (snapshot == null || snapshot.entries() == null || snapshot.transitions() == null) {
            throw new IllegalArgumentException("Invalid lifecycle snapshot.");
        }
        entries.clear();
        counts.replaceAll((state, count) -> 0);
        for (var item : snapshot.entries().entrySet()) {
            if (item.getKey() == null || item.getValue() == null || !item.getValue().valid()) {
                throw new IllegalArgumentException("Invalid lifecycle entry.");
            }
            if (ordinarySaved.test(item.getKey())) {
                replace(item.getKey(), item.getValue());
            }
        }
        transitions.clear();
        for (var item : snapshot.transitions().entrySet()) {
            if (item.getKey() == null || item.getValue() == null || item.getValue() < 0L) {
                throw new IllegalArgumentException("Invalid lifecycle transition count.");
            }
            transitions.put(item.getKey(), item.getValue());
        }
        playedHours.clear();
        if (snapshot.playedHours() != null) {
            snapshot.playedHours().forEach((name, hours) -> {
                if (hours != null && Double.isFinite(hours) && hours >= 0 && ordinarySaved.test(name)) {
                    playedHours.put(name, hours);
                }
            });
        }
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(Map.copyOf(entries), Map.copyOf(transitions), Map.copyOf(playedHours));
    }

    synchronized boolean active(String username) {
        Entry entry = entries.get(username);
        return entry == null || entry.state() == State.ACTIVE;
    }

    synchronized void login(Bot bot) {
        if (enabled() && ordinary(bot)) {
            sessions.put(bot.getUsername(), new Session(bot, bot.getTimePlayed().toMillis(), false));
        }
    }

    synchronized void scheduledLogout(Bot bot) {
        Session session = sessions.get(bot.getUsername());
        if (session != null && session.bot() == bot && !session.normalLogout()) {
            sessions.put(bot.getUsername(), new Session(bot, session.startingMillis(), true));
        }
    }

    /**
     * Consumes an accepted ordinary session once, evaluating the departure on the game thread.
     *
     * @param bot The bot being removed from the world.
     * @param ordinaryTotal Number of ordinary persistent accounts.
     * @return Whether durable lifecycle state changed.
     */
    synchronized boolean logout(Bot bot, int ordinaryTotal) {
        String username = bot.getUsername();
        Session session = sessions.get(username);
        if (session == null || session.bot() != bot) return false;
        sessions.remove(username);
        if (!enabled() || !session.normalLogout() || !ordinary(bot) || !active(username)) return false;
        long playedMillis = bot.getTimePlayed().toMillis();
        double hours = playedMillis / 3_600_000.0;
        double sessionHours = Math.max(0L, playedMillis - session.startingMillis()) / 3_600_000.0;
        Decision decision = evaluate(bot, hours, sessionHours, ordinaryTotal);
        lastDecisions.put(username, decision);
        playedHours.put(username, hours);
        if (sessionHours == 0.0) return false;
        if (counts.get(State.DORMANT) >= Math.floor(settings.dormancy().cap() * ordinaryTotal)) {
            transitions.merge("dormancy cap evaluations", 1L, Long::sum);
        }
        if (counts.get(State.RETIRED) >= Math.floor(settings.retirement().cap() * ordinaryTotal)) {
            transitions.merge("retirement cap evaluations", 1L, Long::sum);
        }
        double roll = random.nextDouble();
        Instant now = clock.instant();
        if (roll < decision.retiredChance()) {
            if (settings.retirement().multiplier(counts.get(State.RETIRED), ordinaryTotal) == 0.0) return false;
            enter(username, new Entry(State.RETIRED, now, now.plus(settings.retirementMinimumDays(), ChronoUnit.DAYS),
                    "retired"));
            return true;
        }
        if (roll < decision.retiredChance() + decision.dormantChance()) {
            if (settings.dormancy().multiplier(counts.get(State.DORMANT), ordinaryTotal) == 0.0) return false;
            double inclination = Math.clamp(decision.personality() * decision.progression() * decision.positive() *
                    decision.negative() * decision.stagnation() - 1.0, -1.0, 1.0);
            Instant end = now.plus(settings.drawBreakMinutes(random, inclination), ChronoUnit.MINUTES);
            enter(username, new Entry(State.DORMANT, now, end, "dormant"));
            return true;
        }
        return false;
    }

    private Decision evaluate(Bot bot, double hours, double sessionHours, int total) {
        var memory = bot.getMemory();
        var goals = memory.getGoals();
        var outlook = memory.getOutlook();
        int totalLevel = 0;
        for (Skill skill : bot.getSkills()) totalLevel += skill.getStaticLevel();

        double motivation = (goals.drive() + goals.focus()) * 0.5;
        double engagement = (motivation + unit(bot.getPersonality().getConfidence()) +
                unit(bot.getPersonality().getSocial())) / 3.0;
        double personality = settings.personalityMaximum() -
                engagement * (settings.personalityMaximum() - settings.personalityMinimum());
        double progression = settings.levelModifier(totalLevel);
        long lookback = Duration.ofHours(settings.memoryLookbackHours()).toMillis();
        var evidence = memory.getDiary().lifecycleEvidence(lookback, goals.hasAim() ? goals.aimSkill() : -1);
        double friendship = memory.getPeople().feelings().values().stream()
                .mapToDouble(feeling -> Math.max(0.0, (feeling - 0.5) * 2.0)).max().orElse(0.0);
        double progress = goals.hasAim() && evidence.aimProductive() > 0 ? unit(goals.progress()) : 0.0;
        double achievement = Math.min(1.0, Math.max(evidence.positive() / 3.0,
                outlook.count(BotOutlookMemory.Event.REACHED_GOAL, BotOutlookMemory.KEPT) / 2.0));
        for (var moment : memory.getSelf().moments()) {
            if (moment.what() != BotSelfMemory.Moment.FIRST_CHEATED &&
                    moment.atReal() >= memory.realTime() - lookback) achievement = Math.max(achievement, 0.5);
        }
        double positive = 1.0 - settings.positiveProtection() *
                Math.max(progress, Math.max(friendship, achievement));
        boolean observed = evidence.minutes() >= settings.minimumEvidenceHours() * 60L;
        int adverseEvents = outlook.count(BotOutlookMemory.Event.KILLED_BY_PLAYER, BotOutlookMemory.KEPT) +
                outlook.count(BotOutlookMemory.Event.KILLED_BY_MONSTER, BotOutlookMemory.KEPT) +
                outlook.count(BotOutlookMemory.Event.SCAMMED, BotOutlookMemory.KEPT) +
                outlook.count(BotOutlookMemory.Event.LOST_WEALTH, BotOutlookMemory.KEPT);
        // The diary and outlook can describe the same event. Use the stronger count, not their sum.
        int adverse = Math.max(evidence.adverse(), adverseEvents);
        double negative = 1.0;
        if (observed && evidence.adverse() >= 2 && adverse >= settings.minimumNegativeOutcomes() &&
                outlook.of(EmotionType.HAPPY) < 0.0) {
            double severity = Math.min(1.0, adverse / (2.0 * settings.minimumNegativeOutcomes()));
            negative += severity * (settings.negativeMaximum() - 1.0);
        }
        double stagnation = 1.0;
        if (observed && goals.hasAim() && goals.stalled() && evidence.aimIdle() >= 2) {
            double severity = Math.min(1.0, evidence.aimIdle() / 4.0);
            stagnation += severity * (settings.stagnationMaximum() - 1.0);
        }
        double common = personality * progression * positive * negative;
        double dormantPressure = settings.dormancy().multiplier(counts.get(State.DORMANT), total);
        double retiredPressure = settings.retirement().multiplier(counts.get(State.RETIRED), total);
        double dormant = sessionProbability(settings.base(hours, false) * bounded(common * stagnation) *
                dormantPressure, sessionHours, settings.referenceHours());
        double retired = sessionProbability(settings.base(hours, true) * bounded(common) *
                retiredPressure, sessionHours, settings.referenceHours());
        // Configuration and unusually long sessions must still leave a valid categorical distribution.
        double sum = dormant + retired;
        if (sum > 1.0) {
            dormant /= sum;
            retired /= sum;
        }
        return new Decision(hours, sessionHours, totalLevel, personality, progression, positive, negative,
                stagnation, dormantPressure, retiredPressure, dormant, retired);
    }

    private double bounded(double factor) {
        return Math.clamp(factor, settings.combinedMinimum(), settings.combinedMaximum());
    }

    private static double unit(double value) {
        return Double.isFinite(value) ? Math.clamp(value, 0.0, 1.0) : 0.5;
    }

    static double sessionProbability(double perPeriod, double playedHours, double referenceHours) {
        if (playedHours <= 0 || perPeriod <= 0) return 0.0;
        if (perPeriod >= 1.0) return 1.0;
        return -Math.expm1(Math.log1p(-perPeriod) * playedHours / referenceHours);
    }

    /**
     * Processes due transitions even with no vacant slots. Retirement reviews use a stable seed for each date,
     * so a replay after an interrupted save cannot give that review another result.
     *
     * @return Whether a durable state or review date changed.
     */
    synchronized boolean advance(Instant now, Predicate<String> ordinarySaved) {
        if (settings == null) return false;
        boolean changed = entries.entrySet().removeIf(item -> {
            if (ordinarySaved.test(item.getKey())) return false;
            counts.merge(item.getValue().state(), -1, Integer::sum);
            return true;
        });
        for (var item : entries.entrySet()) {
            Entry entry = item.getValue();
            if (entry.state() == State.ACTIVE || entry.next().isAfter(now)) continue;
            String username = item.getKey();
            if (entry.state() == State.DORMANT) {
                enter(username, new Entry(State.ACTIVE, entry.next(), null, "dormancy ended"));
                changed = true;
                continue;
            }
            Instant review = entry.next();
            boolean returned = false;
            while (!review.isAfter(now)) {
                double days = Duration.between(entry.since(), review).toMillis() / 86_400_000.0;
                long seed = 31L * username.hashCode() + entry.since().toEpochMilli();
                seed = 31L * seed + review.toEpochMilli();
                if (new SplittableRandom(seed).nextDouble() < settings.returnChance(days)) {
                    enter(username, new Entry(State.ACTIVE, review, null, "returned from retirement"));
                    returned = true;
                    break;
                }
                review = review.plus(settings.retirementReviewDays(), ChronoUnit.DAYS);
            }
            if (!returned) {
                replace(username, new Entry(State.RETIRED, entry.since(), review, entry.reason()));
            }
            changed = true;
        }
        return changed;
    }

    /**
     * Wakes only as many nearly finished dormant accounts as a sustained shortage actually needs.
     *
     * @return The usernames whose breaks were shortened.
     */
    synchronized List<String> reserve(Instant now, int online, int target, int openings,
                                      boolean hasEligibleActive, Predicate<String> canAttemptLogin) {
        if (!enabled() || openings <= 0 || target <= 0 || online >= settings.reserveOnlineShare() * target ||
                hasEligibleActive) {
            shortageSince = null;
            return List.of();
        }
        if (shortageSince == null) shortageSince = now;
        if (now.isBefore(shortageSince.plus(settings.reserveShortageMinutes(), ChronoUnit.MINUTES))) return List.of();

        List<String> candidates = entries.entrySet().stream()
                .filter(item -> item.getValue().state() == State.DORMANT && item.getValue().next().isAfter(now))
                .filter(item -> completed(item.getValue(), now) >= settings.reserveCompletedShare())
                .filter(item -> canAttemptLogin.test(item.getKey()))
                .sorted(Comparator.comparing((Map.Entry<String, Entry> item) -> item.getValue().next())
                        .thenComparing(Map.Entry::getKey))
                .limit(openings).map(Map.Entry::getKey).toList();
        for (String candidate : candidates) {
            enter(candidate, new Entry(State.ACTIVE, now, null, "reserve return"));
        }
        return candidates;
    }

    private static double completed(Entry entry, Instant now) {
        return (double) Duration.between(entry.since(), now).toMillis() /
                Duration.between(entry.since(), entry.next()).toMillis();
    }

    private void enter(String username, Entry entry) {
        replace(username, entry);
        transitions.merge(entry.reason(), 1L, Long::sum);
    }

    private void replace(String username, Entry entry) {
        Entry previous = entries.put(username, entry);
        if (previous != null) counts.merge(previous.state(), -1, Integer::sum);
        counts.merge(entry.state(), 1, Integer::sum);
    }

    synchronized Inspection inspect(String username) {
        return new Inspection(entries.get(username), lastDecisions.get(username));
    }

    synchronized Map<String, Object> statistics(int ordinaryTotal, int online, int onlineTarget) {
        Map<String, Object> result = new HashMap<>();
        int dormant = counts.get(State.DORMANT);
        int retired = counts.get(State.RETIRED);
        result.put("enabled", enabled());
        result.put("ordinaryAccounts", ordinaryTotal);
        result.put("active", Math.max(0, ordinaryTotal - dormant - retired));
        result.put("dormant", dormant);
        result.put("retired", retired);
        result.put("online", online);
        result.put("onlineTarget", onlineTarget);
        result.put("transitions", Map.copyOf(transitions));
        if (settings != null) {
            List<Integer> bands = new ArrayList<>();
            settings.progression().forEach(ignored -> bands.add(0));
            playedHours.values().forEach(hours -> {
                int band = settings.band(hours);
                bands.set(band, bands.get(band) + 1);
            });
            result.put("dormantTarget", settings.dormancy().target());
            result.put("dormantCap", settings.dormancy().cap());
            result.put("retiredTarget", settings.retirement().target());
            result.put("retiredCap", settings.retirement().cap());
            result.put("observedProgressionBands", bands);
            result.put("progressionMilestoneHours", settings.progression().stream()
                    .map(BotLifecycleSettings.Milestone::hours).toList());
            result.put("observedAccounts", playedHours.size());
        }
        return result;
    }
}
