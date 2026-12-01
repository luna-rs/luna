package io.luna.game.model.mob.bot.schedule;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import io.luna.Luna;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.brain.BotPersonalityManager.PersonalityTemplateType;
import io.luna.game.model.mob.bot.memory.BotHoursMemory;
import io.luna.game.model.mob.bot.memory.BotHoursMemory.Hours;
import io.luna.game.model.mob.bot.memory.BotMemory;
import io.luna.game.model.mob.bot.memory.BotOutlookMemory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Fits the bot schedule to the hours each bot usually plays, and the online goal to the time of day.
 * <p>
 * The {@link BotScheduleService} draws how long a bot stays on and how long it stays away. Nothing here draws a time
 * of its own. A drawn session loses the part of it that falls outside the bot's {@link BotHoursMemory hours}, and a
 * drawn break that would end outside them has a preferred return closer to the next time they begin. How much of
 * that is applied is the pull. A logout only moves by whole hours, as the scheduler's own sessions are whole hours
 * long. This keeps ordinary logouts falling in the same bunches.
 * <p>
 * A bot is given its hours once, by the habit of its personality type. A share of bots keep their habit on another
 * clock, any number of hours round the day. That share is what makes the night as quiet as the night dial asks: the
 * online goal can follow the share of bots whose hours cover the hour, with the busiest hour of the week as the
 * configured count. By default the configured count is used throughout the week.
 * <p>
 * The settings are in {@code data/game/bots/hours.jsonc}.
 *
 * @author TheLining
 */
public final class BotHours {

    /**
     * When a kind of player is usually on. Times are minutes after midnight on a weekday.
     */
    public enum Habit {

        /**
         * On from the afternoon to mid evening, and from late morning at the weekend.
         */
        AFTER_SCHOOL(945, 1_260, 150, 30, 45, 1.0),

        /**
         * On for the evening.
         */
        EVENING(1_095, 1_395, 60, 30, 90, 1.0),

        /**
         * On for the evening and past midnight.
         */
        LATE(1_155, 1_470, 60, 45, 90, 1.0),

        /**
         * On from late morning into the night, and less tied to it.
         */
        ALL_DAY(660, 1_590, 0, 30, 120, 0.5);

        /**
         * All habits, read once.
         */
        private static final Habit[] ALL = values();

        /**
         * The usual start and end.
         */
        private final int from, until;

        /**
         * How much earlier a Saturday or Sunday starts, and how much later a Friday or Saturday night ends.
         */
        private final int earlier, later;

        /**
         * How far one bot's hours sit from the habit's, as a standard deviation in minutes.
         */
        private final int spread;

        /**
         * How much of the pull a bot with this habit feels.
         */
        private final double keeps;

        Habit(int from, int until, int earlier, int later, int spread, double keeps) {
            this.from = from;
            this.until = until;
            this.earlier = earlier;
            this.later = later;
            this.spread = spread;
            this.keeps = keeps;
        }

        /**
         * @param type A personality type.
         * @return The habit bots of that type have.
         */
        public static Habit of(PersonalityTemplateType type) {
            if (type == null) {
                return EVENING;
            }
            return switch (type) {
                case KID -> AFTER_SCHOOL;
                case NO_LIFE -> ALL_DAY;
                case PKER -> LATE;
                default -> EVENING;
            };
        }

        /**
         * @return How much of the pull a bot with this habit feels, from {@code 0.0} to {@code 1.0}.
         */
        public double keeps() {
            return keeps;
        }
    }

    /**
     * The settings used for individual schedules and the world population.
     *
     * @param pull How strongly a bot keeps to its hours, from {@code 0.0} (not at all) to {@code 1.0}.
     * @param night The online goal at a weekday's quietest hour as a share of its busiest. {@code 1.0} is flat.
     * @param varyPopulation Whether the online goal can follow the time of day.
     */
    public record Dials(double pull, double night, boolean varyPopulation) {

        /**
         * Settings that change nothing.
         */
        public static final Dials OFF = new Dials(0.0, 1.0, false);

        public Dials {
            pull = Double.isFinite(pull) ? Math.clamp(pull, 0.0, 1.0) : 0.0;
            night = Double.isFinite(night) && night > 0.0 ? Math.min(1.0, night) : 1.0;
        }
    }

    /**
     * Where the settings are read from.
     */
    private static final Path DIALS_PATH = Paths.get("data", "game", "bots", "hours.jsonc");

    /**
     * How many made-up bots the online goal is worked out from.
     */
    private static final int SAMPLE = 24_000;

    /**
     * The habits of the made-up bots, in the mix the personality types come in.
     */
    private static final Habit[] SAMPLE_MIX = {Habit.EVENING, Habit.EVENING, Habit.EVENING, Habit.EVENING,
            Habit.EVENING, Habit.AFTER_SCHOOL, Habit.LATE, Habit.ALL_DAY};

    /**
     * The day of the week the night dial is measured on: a Wednesday, with weekdays on both sides.
     */
    private static final int MIDWEEK = 2;

    /**
     * How far the end of one bot's hours sits from its start plus the habit's length, as a standard deviation in
     * minutes.
     */
    private static final int STRETCH = 30;

    /**
     * The minutes the scheduler adds to every session it draws.
     */
    private static final long SETTLING_IN = 30;

    /**
     * How far back something counts as having just happened, in milliseconds.
     */
    private static final long JUST_NOW = 30 * 60_000L;

    /**
     * How much longer a bot on a good run stays.
     */
    private static final Duration RUN_ON = Duration.ofHours(1);

    /**
     * The chance that a bot of middling confidence on a bad run calls it a day.
     */
    private static final double LEAVE_CHANCE = 1.0 / 3.0;

    private static final long MINUTE = 60_000L;

    private static final long HOUR = 60 * MINUTE;

    private static final long DAY = 24 * HOUR;

    private static final Logger logger = LogManager.getLogger();

    /**
     * The settings in use, read on first need.
     */
    private static volatile Dials dials;

    /**
     * The share of bots that keep another clock, worked out on first need, or a negative number before then.
     */
    private static volatile double elsewhere = -1.0;

    /**
     * The online goal for each hour of each day of the week as a share of the busiest hour, Monday first, worked out
     * on first need.
     */
    private static volatile double[][] goal;

    private BotHours() {
    }

    /**
     * @return The settings in use.
     */
    public static Dials dials() {
        Dials current = dials;
        if (current == null) {
            current = read(DIALS_PATH);
            dials = current;
        }
        return current;
    }

    /**
     * Replaces the settings in use.
     *
     * @param next The new settings.
     */
    static void use(Dials next) {
        dials = next;
        elsewhere = -1.0;
        goal = null;
    }

    /**
     * @return Whether the online goal changes with the time of day.
     */
    public static boolean followsDay() {
        Dials settings = dials();
        return settings.varyPopulation() && settings.night() < 1.0;
    }

    /**
     * @return The online goal now as a share of the configured count.
     */
    public static double share() {
        return share(BotHoursMemory.local(System.currentTimeMillis(), ZoneId.systemDefault()));
    }

    /**
     * @param local A local time, counted from a Monday.
     * @return The online goal at that time as a share of the configured count: the share of bots whose hours cover
     * it, with the busiest hour of the week as {@code 1.0} and straight lines between the middles of the hours.
     */
    static double share(long local) {
        if (!followsDay()) {
            return 1.0;
        }
        double[][] table = goal;
        if (table == null) {
            table = goal(elsewhere());
            goal = table;
        }
        long day = Math.floorDiv(local, DAY);
        double position = Math.floorMod(local, DAY) / (double) HOUR - 0.5;
        int hour = (int) Math.floor(position);
        double part = position - hour;
        return at(table, day, hour) * (1.0 - part) + at(table, day, hour + 1) * part;
    }

    /**
     * @return The share of bots that keep another clock at the night in use.
     */
    static double elsewhere() {
        double share = elsewhere;
        if (share < 0.0) {
            share = elsewhere(dials().night());
            elsewhere = share;
        }
        return share;
    }

    /**
     * @param night The quietest hour of a midweek day as a share of its busiest.
     * @return The share of bots that have to keep another clock to make the night that quiet.
     */
    static double elsewhere(double night) {
        if (night >= 1.0) {
            return 1.0;
        }
        double[] home = cover(0.0)[MIDWEEK];
        double low = Double.MAX_VALUE, high = 0.0, mean = 0.0;
        for (double share : home) {
            low = Math.min(low, share);
            high = Math.max(high, share);
            mean += share / home.length;
        }
        double lift = night * high - low;
        return lift <= 0.0 ? 0.0 : Math.clamp(lift / (lift + mean * (1.0 - night)), 0.0, 1.0);
    }

    /**
     * Makes up a bot's hours from its habit: the habit's hours moved by the bot's own amount, a little longer or
     * shorter, and for a bot on another clock moved any number of hours round the day.
     *
     * @param habit The bot's habit.
     * @param elsewhere The share of bots that keep another clock.
     * @param random Where the rolls come from.
     * @return The hours.
     */
    static Hours give(Habit habit, double elsewhere, RandomGenerator random) {
        double own = random.nextGaussian() * habit.spread;
        double turned = random.nextDouble() < elsewhere ? random.nextDouble() * BotHoursMemory.DAY : 0.0;
        double stretch = random.nextGaussian() * STRETCH;
        int from = (int) Math.round(habit.from + own + turned);
        int until = (int) Math.round(habit.until + own + turned + stretch);
        return Hours.of(from, until, from - habit.earlier, until + habit.later);
    }

    /**
     * Fits a drawn logout to a bot's hours. Each hour of the session outside them is cut by the pull, in whole
     * hours.
     *
     * @param hours The bot's hours.
     * @param login When the bot logged in, in real time.
     * @param drawn The logout the scheduler drew, in real time.
     * @param pull How strongly the bot keeps to its hours.
     * @param shortest The shortest session the scheduler allows, in milliseconds.
     * @param zone The time zone the bot's day is in.
     * @return The logout to use. Never later than the drawn one, and never sooner than the shortest session unless
     * the drawn one is.
     */
    static long leaveAt(Hours hours, long login, long drawn, double pull, long shortest, ZoneId zone) {
        long session = drawn - login;
        if (pull <= 0.0 || session <= 0) {
            return drawn;
        }
        long since = BotHoursMemory.local(login, zone);
        long outside = session - hours.inside(since, since + session);
        long cut = Math.round(pull * outside / HOUR) * HOUR;
        return Math.min(drawn, Math.max(login + shortest, drawn - cut));
    }

    /**
     * Fits a drawn login to a bot's hours. A break that ends outside them runs on toward the next time they begin,
     * by the pull.
     *
     * @param hours The bot's hours.
     * @param drawn The login the scheduler drew, in real time.
     * @param pull How strongly the bot keeps to its hours.
     * @param zone The time zone the bot's day is in.
     * @return The login to use. Never sooner than the drawn one.
     */
    static long returnAt(Hours hours, long drawn, double pull, ZoneId zone) {
        if (pull <= 0.0) {
            return drawn;
        }
        long local = BotHoursMemory.local(drawn, zone);
        return drawn + Math.round(pull * (hours.nextStart(local) - local));
    }

    /**
     * Takes in that a bot has logged in, and fits the logout the scheduler drew for it to its hours. A bot without
     * hours is given them here.
     *
     * @param bot The bot that logged in.
     * @param drawn The logout the scheduler drew.
     * @return The logout to use.
     */
    public static Instant logout(Bot bot, Instant drawn) {
        Dials settings = dials();
        BotMemory memory = settings.pull() <= 0.0 || bot.isTemporary() ? null : bot.getMemory();
        if (memory == null) {
            return drawn;
        }
        memory.getHours().cameOn();
        Habit habit = Habit.of(memory.personality().getType());
        Hours hours = hoursOf(memory, habit);
        if (hours == null) {
            return drawn;
        }
        return Instant.ofEpochMilli(leaveAt(hours, System.currentTimeMillis(), drawn.toEpochMilli(),
                settings.pull() * habit.keeps, shortestSession(), ZoneId.systemDefault()));
    }

    /**
     * Fits the preferred login for a bot that is logging out to its hours.
     *
     * @param bot The bot that is logging out.
     * @param drawn The login the scheduler drew.
     * @return The preferred login. The scheduler can fill an opening from the original time.
     */
    static Instant preferredLogin(Bot bot, Instant drawn) {
        Dials settings = dials();
        BotMemory memory = settings.pull() <= 0.0 || bot.isTemporary() ? null : bot.getMemory();
        if (memory == null) {
            return drawn;
        }
        Habit habit = Habit.of(memory.personality().getType());
        Hours hours = hoursOf(memory, habit);
        if (hours == null) {
            return drawn;
        }
        long latest = System.currentTimeMillis() + Luna.settings().bots().maximumLogoutHours() * HOUR;
        long back = returnAt(hours, drawn.toEpochMilli(), settings.pull() * habit.keeps, ZoneId.systemDefault());
        return Instant.ofEpochMilli(Math.max(drawn.toEpochMilli(), Math.min(back, latest)));
    }

    /**
     * Lets how a bot's day is going move its logout, when one of its sessions has just closed. On a bad run with
     * something bad just behind it, the bot may call it a day: its logout moves to now and the scheduler logs it out
     * the usual way. On a good run with something good just behind it, the bot stays an hour longer. Each happens at
     * most once per login, and neither before the scheduler's shortest session has passed.
     *
     * @param bot The bot whose session closed.
     */
    public static void review(Bot bot) {
        BotMemory memory = dials().pull() <= 0.0 || bot.isTemporary() ? null : bot.getMemory();
        if (memory == null) {
            return;
        }
        BotHoursMemory hours = memory.getHours();
        if (hours.hours() == null || hours.onFor() < shortestSession()) {
            return;
        }
        BotOutlookMemory outlook = memory.getOutlook();
        BotScheduleService schedule = bot.getManager().getScheduleService();
        switch (outlook.run()) {
            case BAD -> {
                if (outlook.latest(false, JUST_NOW) != null && hours.weighLeaving() &&
                        ThreadLocalRandom.current().nextDouble() < leaveChance(memory.personality().getConfidence())) {
                    hours.leftEarly();
                    Instant now = Instant.now();
                    schedule.moveLogoutRequest(bot.getUsernameHash(),
                            logoutAt -> logoutAt.isAfter(now) ? now : logoutAt);
                }
            }
            case GOOD -> {
                if (outlook.latest(true, JUST_NOW) != null && hours.runOn()) {
                    schedule.moveLogoutRequest(bot.getUsernameHash(), logoutAt -> logoutAt.plus(RUN_ON));
                }
            }
            default -> {
            }
        }
    }

    /**
     * @param confidence The bot's confidence trait.
     * @return The chance that it calls it a day on a bad run: half as likely for the surest bot as for one of
     * middling confidence, and half as likely again for the least sure.
     */
    static double leaveChance(double confidence) {
        double sure = Double.isFinite(confidence) ? Math.clamp(confidence, 0.0, 1.0) : 0.5;
        return Math.clamp(LEAVE_CHANCE * (1.5 - sure), 0.0, 1.0);
    }

    /**
     * @return The bot's hours, given now if it has none, or {@code null} if it cannot hold any.
     */
    private static Hours hoursOf(BotMemory memory, Habit habit) {
        BotHoursMemory part = memory.getHours();
        if (part.hours() == null) {
            part.give(give(habit, elsewhere(), ThreadLocalRandom.current()));
        }
        return part.hours();
    }

    /**
     * @return The shortest session the scheduler allows, in milliseconds.
     */
    private static long shortestSession() {
        return (Luna.settings().bots().minimumLoginHours() * 60L + SETTLING_IN) * MINUTE;
    }

    /**
     * @return The share of made-up bots whose hours cover the middle of each hour of each day of the week, Monday
     * first.
     */
    private static double[][] cover(double elsewhere) {
        Random random = new Random(SAMPLE);
        Hours[] sample = new Hours[SAMPLE];
        for (int index = 0; index < SAMPLE; index++) {
            sample[index] = give(SAMPLE_MIX[index % SAMPLE_MIX.length], elsewhere, random);
        }
        double[][] cover = new double[7][24];
        for (int weekday = 0; weekday < 7; weekday++) {
            for (int hour = 0; hour < 24; hour++) {
                // A week with another week before it, so Monday's small hours follow a Sunday night.
                long at = (7 + weekday) * DAY + hour * HOUR + HOUR / 2;
                int covered = 0;
                for (Hours hours : sample) {
                    if (hours.covers(at)) {
                        covered++;
                    }
                }
                cover[weekday][hour] = covered / (double) SAMPLE;
            }
        }
        return cover;
    }

    /**
     * @return The online goal for each hour of each day of the week, with the busiest hour as {@code 1.0}.
     */
    private static double[][] goal(double elsewhere) {
        double[][] table = cover(elsewhere);
        double busiest = 0.0;
        for (double[] day : table) {
            for (double share : day) {
                busiest = Math.max(busiest, share);
            }
        }
        for (double[] day : table) {
            for (int hour = 0; hour < day.length; hour++) {
                day[hour] = busiest <= 0.0 ? 1.0 : day[hour] / busiest;
            }
        }
        return table;
    }

    /**
     * @return The goal for an hour of a day, where an hour before the first or after the last is the neighbouring
     * day's.
     */
    private static double at(double[][] table, long day, int hour) {
        long onDay = day + Math.floorDiv(hour, 24);
        return table[(int) Math.floorMod(onDay, 7L)][Math.floorMod(hour, 24)];
    }

    /**
     * @return The settings in a file, or ones that change nothing if it cannot be read.
     */
    static Dials read(Path path) {
        try (BufferedReader file = Files.newBufferedReader(path)) {
            JsonReader reader = new JsonReader(file);
            reader.setLenient(true);
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            JsonElement varyPopulation = root.get("vary_population");
            boolean vary = varyPopulation != null && varyPopulation.isJsonPrimitive() &&
                    varyPopulation.getAsJsonPrimitive().isBoolean() && varyPopulation.getAsBoolean();
            return new Dials(number(root, "pull", 0.0), number(root, "night", 1.0), vary);
        } catch (Exception e) {
            logger.warn("Could not read {}. Bots keep no hours of their own.", path, e);
            return Dials.OFF;
        }
    }

    private static double number(JsonObject root, String key, double otherwise) {
        JsonElement value = root.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ?
                value.getAsDouble() : otherwise;
    }
}
