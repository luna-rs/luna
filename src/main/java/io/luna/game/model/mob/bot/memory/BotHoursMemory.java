package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * The hours a bot usually plays.
 * <p>
 * A bot has a start and an end for an ordinary day and another pair for the weekend. They are given once and kept, so
 * the same bot is around at the same time of day for as long as the account lives. Saturday and Sunday begin at the
 * weekend start. Friday and Saturday night run to the weekend end. An end past midnight runs into the next morning.
 * <p>
 * The part also keeps when the bot last called it a day early, so that it does not do so twice running. Nothing here
 * fades, and every time is real time.
 *
 * @author TheLining
 */
public final class BotHoursMemory implements BotMemoryPart {

    /**
     * A bot's usual hours, in minutes after local midnight of the day they start on.
     *
     * @param from The start on a weekday.
     * @param until The end of a night from Sunday to Thursday. It may be past {@code 1440}.
     * @param weekendFrom The start on a Saturday or a Sunday. It may be before midnight, as a negative number.
     * @param weekendUntil The end of a Friday or a Saturday night.
     */
    public record Hours(int from, int until, int weekendFrom, int weekendUntil) {

        /**
         * Makes a set of hours from any four numbers. The weekday start is brought into the day and the others move
         * with it. The weekend start stays within half a day of the weekday one, and both ends are placed so that
         * every day's hours last from {@link #SHORTEST} to {@link #LONGEST} minutes.
         *
         * @return The hours as they are kept.
         */
        public static Hours of(int from, int until, int weekendFrom, int weekendUntil) {
            int moved = Math.floorMod(from, DAY) - from;
            int start = from + moved;
            int weekendStart = Math.clamp(weekendFrom + moved, start - DAY / 2, start + DAY / 2);
            int earliestEnd = Math.max(start, weekendStart) + SHORTEST;
            int latestEnd = Math.min(start, weekendStart) + LONGEST;
            return new Hours(start, Math.clamp(until + moved, earliestEnd, latestEnd), weekendStart,
                    Math.clamp(weekendUntil + moved, earliestEnd, latestEnd));
        }

        /**
         * @param day A day, counted from a Monday.
         * @return When the hours that start on that day begin, in milliseconds on the same count.
         */
        public long start(long day) {
            int weekday = (int) Math.floorMod(day, 7L);
            return day * DAY_MILLIS + (weekday >= 5 ? weekendFrom : from) * MINUTE;
        }

        /**
         * @param day A day, counted from a Monday.
         * @return When the hours that start on that day end, in milliseconds on the same count.
         */
        public long end(long day) {
            int weekday = (int) Math.floorMod(day, 7L);
            return day * DAY_MILLIS + (weekday == 4 || weekday == 5 ? weekendUntil : until) * MINUTE;
        }

        /**
         * @param since The start of a stretch of local time.
         * @param until The end of it.
         * @return How much of the stretch falls inside the bot's hours, in milliseconds.
         */
        public long inside(long since, long until) {
            long inside = 0;
            for (long day = Math.floorDiv(since, DAY_MILLIS) - 2; start(day) < until; day++) {
                inside += Math.max(0, Math.min(end(day), until) - Math.max(start(day), since));
            }
            return inside;
        }

        /**
         * @param at A local time.
         * @return Whether the bot's hours cover it.
         */
        public boolean covers(long at) {
            return nextStart(at) == at;
        }

        /**
         * @param at A local time.
         * @return That time if the bot's hours cover it, otherwise when they next begin.
         */
        public long nextStart(long at) {
            for (long day = Math.floorDiv(at, DAY_MILLIS) - 2; ; day++) {
                long start = start(day);
                if (start > at) {
                    return start;
                }
                if (at < end(day)) {
                    return at;
                }
            }
        }
    }

    /**
     * The minutes in a day.
     */
    public static final int DAY = 1_440;

    /**
     * The shortest a bot's hours can be, in minutes.
     */
    public static final int SHORTEST = 60;

    /**
     * The longest a bot's hours can be, in minutes.
     */
    public static final int LONGEST = 1_380;

    /**
     * How long a bot that called it a day early waits before it may do so again, in milliseconds.
     */
    public static final long EARLY_AGAIN = 12 * 3_600_000L;

    /**
     * A Monday, from which local days are counted.
     */
    private static final LocalDate FIRST_MONDAY = LocalDate.of(2024, 1, 1);

    private static final long MINUTE = 60_000L;

    private static final long DAY_MILLIS = DAY * MINUTE;

    /**
     * The memory this part belongs to.
     */
    private final BotMemory memory;

    /**
     * The bot's hours, or {@code null} until they are given.
     */
    private Hours hours;

    /**
     * When the bot last called it a day early, in real time, or {@code 0}.
     */
    private long leftEarlyReal;

    /**
     * When the bot last logged in, in real time, or {@code 0}. Not saved.
     */
    private long sinceReal;

    /**
     * Whether the bot has looked at leaving early since it logged in. Not saved.
     */
    private boolean weighedLeaving;

    /**
     * Whether the bot has stayed on longer since it logged in. Not saved.
     */
    private boolean ranOn;

    BotHoursMemory(BotMemory memory) {
        this.memory = memory;
    }

    /**
     * Turns a real time into local time counted from a Monday, which is what {@link Hours} works in. The difference
     * between two local times a few hours apart is the real time between them, except across a clock change.
     *
     * @param atReal A real time, in milliseconds since the epoch.
     * @param zone The time zone the bot's day is in.
     * @return The local time, in milliseconds.
     */
    public static long local(long atReal, ZoneId zone) {
        ZonedDateTime at = Instant.ofEpochMilli(atReal).atZone(zone);
        return ChronoUnit.DAYS.between(FIRST_MONDAY, at.toLocalDate()) * DAY_MILLIS +
                at.toLocalTime().toNanoOfDay() / 1_000_000L;
    }

    /**
     * @return The bot's hours, or {@code null} if it has none yet.
     */
    public Hours hours() {
        return hours;
    }

    /**
     * Gives the bot its hours. A bot keeps the first it is given.
     *
     * @param given The hours.
     */
    public void give(Hours given) {
        if (hours == null && given != null) {
            hours = Hours.of(given.from, given.until, given.weekendFrom, given.weekendUntil);
        }
    }

    /**
     * Takes in that the bot has just logged in.
     */
    public void cameOn() {
        sinceReal = memory.realTime();
        weighedLeaving = false;
        ranOn = false;
    }

    /**
     * @return How long the bot has been on since it logged in, in milliseconds, or {@code 0} if that is not known.
     */
    public long onFor() {
        return sinceReal == 0 ? 0 : Math.max(0, memory.realTime() - sinceReal);
    }

    /**
     * Asks whether the bot may weigh calling it a day early now. It may once per login, and not within
     * {@link #EARLY_AGAIN} of the last time it left early. Asking uses the turn up.
     *
     * @return Whether it may.
     */
    public boolean weighLeaving() {
        if (weighedLeaving || leftEarlyReal != 0 && memory.realTime() - leftEarlyReal < EARLY_AGAIN) {
            return false;
        }
        weighedLeaving = true;
        return true;
    }

    /**
     * Takes in that the bot has called it a day early.
     */
    public void leftEarly() {
        leftEarlyReal = memory.realTime();
    }

    /**
     * Asks whether the bot may stay on longer. It may once per login. Asking uses the turn up.
     *
     * @return Whether it may.
     */
    public boolean runOn() {
        if (ranOn) {
            return false;
        }
        ranOn = true;
        return true;
    }

    @Override
    public String key() {
        return "hours";
    }

    @Override
    public JsonElement save() {
        JsonObject data = new JsonObject();
        if (hours != null) {
            data.addProperty("from", hours.from);
            data.addProperty("until", hours.until);
            data.addProperty("weekend_from", hours.weekendFrom);
            data.addProperty("weekend_until", hours.weekendUntil);
        }
        if (leftEarlyReal > 0) {
            data.addProperty("left_early_real", leftEarlyReal);
        }
        return data;
    }

    @Override
    public void load(JsonElement data) {
        clear();
        if (data == null || !data.isJsonObject()) {
            return;
        }
        JsonObject root = data.getAsJsonObject();
        Double from = number(root, "from");
        Double until = number(root, "until");
        Double weekendFrom = number(root, "weekend_from");
        Double weekendUntil = number(root, "weekend_until");
        if (from != null && until != null && weekendFrom != null && weekendUntil != null) {
            hours = Hours.of(minutes(from), minutes(until), minutes(weekendFrom), minutes(weekendUntil));
        }
        Double leftEarly = number(root, "left_early_real");
        leftEarlyReal = leftEarly == null || leftEarly <= 0 ? 0 : leftEarly.longValue();
    }

    @Override
    public void clear() {
        hours = null;
        leftEarlyReal = 0;
        sinceReal = 0;
        weighedLeaving = false;
        ranOn = false;
    }

    @Override
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        if (hours == null) {
            lines.add("Hours: none given yet");
        } else {
            lines.add("Hours: " + clock(hours.from) + " to " + clock(hours.until) + ", weekends " +
                    clock(hours.weekendFrom) + " to " + clock(hours.weekendUntil));
        }
        if (leftEarlyReal > 0) {
            lines.add("Called it a day early " + Math.max(0, memory.realTime() - leftEarlyReal) / 3_600_000L +
                    " h ago");
        }
        return lines;
    }

    /**
     * @return Minutes after midnight as a time of day.
     */
    private static String clock(int minutes) {
        int inDay = Math.floorMod(minutes, DAY);
        return String.format("%02d:%02d", inDay / 60, inDay % 60);
    }

    /**
     * @return A saved number brought into the range any of the four times can have.
     */
    private static int minutes(double value) {
        return (int) Math.clamp(value, -2.0 * DAY, 4.0 * DAY);
    }

    /**
     * @return A saved number, or {@code null} if it is not one.
     */
    private static Double number(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        double number = value.getAsDouble();
        return Double.isFinite(number) ? number : null;
    }
}
