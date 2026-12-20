package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a bot knows of its own past: lifetime counts, and the moments it would tell someone about.
 * <p>
 * The counts never fade. They are how many players and monsters the bot has killed, how often each has killed it, how
 * many good drops it has had and how often it has been cheated. Kills of bosses are also counted for each boss.
 * <p>
 * A moment is one thing that happened, with what it was and when: a good drop, the first player the bot killed, a
 * round number of kills, its first kill of a boss, the first time it was cheated and the most it has been worth.
 * Moments are permanent. There is one of each first and one of each mark, where a higher mark takes the place of the
 * lower. Drops fill the rest of the {@link #MOST_MOMENTS} places, and once those are full the cheapest drop other than
 * the newest makes room. So a bot always knows its best drops and its latest one.
 * <p>
 * Nothing here changes what a bot chooses to do. It is read when the bot talks about itself. Players, monsters and
 * items are held by name and id, and every time is real time.
 *
 * @author TheLining
 */
public final class BotSelfMemory implements BotMemoryPart {

    /**
     * Something the bot keeps a lifetime count of.
     */
    public enum Count {

        /**
         * Players the bot has killed.
         */
        PLAYER_KILLS,

        /**
         * Monsters the bot has killed.
         */
        MONSTER_KILLS,

        /**
         * Times a player has killed the bot.
         */
        DEATHS_TO_PLAYERS,

        /**
         * Times a monster has killed the bot.
         */
        DEATHS_TO_MONSTERS,

        /**
         * Rare or valuable drops the bot has had.
         */
        GOOD_DROPS,

        /**
         * Times the bot has been scammed in a trade or lured.
         */
        CHEATED;

        /**
         * All counts, read once.
         */
        private static final Count[] ALL = values();

        /**
         * The name it is saved under.
         */
        private final String key = name().toLowerCase(Locale.ROOT);
    }

    /**
     * A kind of moment.
     */
    public enum Moment {

        /**
         * A rare or valuable drop. Holds the item, what it was worth and the monster it came from.
         */
        DROP(0, false),

        /**
         * The first kill of a boss. Holds the boss's name. There is one for each boss.
         */
        FIRST_BOSS_KILL(1, false),

        /**
         * The first player the bot killed. Holds their name.
         */
        FIRST_PLAYER_KILL(2, true),

        /**
         * The highest round number of player kills the bot has reached.
         */
        PLAYER_KILLS(2, true),

        /**
         * The first time the bot was cheated. Holds the name of who did it.
         */
        FIRST_CHEATED(2, true),

        /**
         * The highest round sum the bot has been worth.
         */
        WORTH(2, true);

        /**
         * All kinds, read once.
         */
        private static final Moment[] ALL = values();

        /**
         * How firmly moments of this kind are kept when there are too many. The lowest goes first.
         */
        private final int rank;

        /**
         * Whether the bot keeps only one moment of this kind.
         */
        private final boolean single;

        Moment(int rank, boolean single) {
            this.rank = rank;
            this.single = single;
        }
    }

    /**
     * One moment the bot remembers.
     *
     * @param what The kind of moment.
     * @param name The player or monster it was about, or {@code null}.
     * @param item The item's id for a drop, or {@code 0}.
     * @param size What a drop was worth, or the mark reached, or {@code 0}.
     * @param atReal When it happened, in real time.
     */
    public record Milestone(Moment what, String name, int item, long size, long atReal) {
    }

    /**
     * How many moments are kept.
     */
    public static final int MOST_MOMENTS = 16;

    /**
     * The first sum that counts as a mark of what the bot is worth. Each later mark is ten times the one before.
     */
    public static final long FIRST_WORTH_MARK = 100_000L;

    /**
     * The numbers of player kills that count as marks. Past the last, every multiple of it is one.
     */
    private static final long[] KILL_MARKS = {10, 25, 50, 100, 250, 500, 1_000, 2_500, 5_000};

    /**
     * The most a count can reach.
     */
    private static final long MOST_COUNT = 9_999_999L;

    /**
     * The longest name that is kept.
     */
    private static final int LONGEST_NAME = 40;

    /**
     * Which moment goes first when there are too many: the least firmly kept kind, then the smallest, then the oldest.
     */
    private static final Comparator<Milestone> LEAST_NOTABLE =
            Comparator.<Milestone>comparingInt(moment -> moment.what.rank).thenComparingLong(Milestone::size)
                    .thenComparingLong(Milestone::atReal);

    /**
     * The memory this part belongs to.
     */
    private final BotMemory memory;

    /**
     * The lifetime counts, by {@link Count#ordinal()}.
     */
    private final long[] counts = new long[Count.ALL.length];

    /**
     * How often the bot has killed each boss, by the boss's name. It has at most one entry for each boss of the game.
     */
    private final Map<String, Long> bossKills = new LinkedHashMap<>();

    /**
     * The moments, oldest first.
     */
    private final List<Milestone> moments = new ArrayList<>();

    /**
     * The all-time best drop, kept even after it leaves the recent moments.
     */
    private Milestone bestDrop;

    /**
     * The most the bot has been seen to be worth.
     */
    private long richest;

    BotSelfMemory(BotMemory memory) {
        this.memory = memory;
    }

    /**
     * @param count What was counted.
     * @return How many times it has happened to the bot.
     */
    public long count(Count count) {
        return counts[count.ordinal()];
    }

    /**
     * @return How often the bot has killed each boss, by the boss's name. Bosses it has not killed are left out.
     */
    public Map<String, Long> bossKills() {
        return Collections.unmodifiableMap(bossKills);
    }

    /**
     * @param name The name of a boss.
     * @return How often the bot has killed it.
     */
    public long bossKills(String name) {
        return bossKills.getOrDefault(clean(name), 0L);
    }

    /**
     * @return How many times the bot has been killed by a player or a monster.
     */
    public long deaths() {
        return count(Count.DEATHS_TO_PLAYERS) + count(Count.DEATHS_TO_MONSTERS);
    }

    /**
     * Takes in a player the bot killed.
     *
     * @param name The player's name.
     * @return The moment this kill made, which is the bot's first kill or a round number of them, or {@code null}.
     */
    public Milestone killedPlayer(String name) {
        long kills = add(Count.PLAYER_KILLS);
        if (kills == 1) {
            return keep(new Milestone(Moment.FIRST_PLAYER_KILL, clean(name), 0, 0L, memory.realTime()));
        }
        return isKillMark(kills) ? keep(new Milestone(Moment.PLAYER_KILLS, null, 0, kills, memory.realTime())) :
                null;
    }

    /**
     * Takes in a monster the bot killed.
     *
     * @param name The monster's name.
     * @param boss Whether it is a boss.
     * @return The moment this kill made, which is the bot's first kill of that boss, or {@code null}.
     */
    public Milestone killedMonster(String name, boolean boss) {
        add(Count.MONSTER_KILLS);
        String kept = clean(name);
        if (!boss || kept == null) {
            return null;
        }
        bossKills.put(kept, Math.min(MOST_COUNT, bossKills(kept) + 1));
        if (find(Moment.FIRST_BOSS_KILL, kept) != null) {
            return null;
        }
        return keep(new Milestone(Moment.FIRST_BOSS_KILL, kept, 0, 0L, memory.realTime()));
    }

    /**
     * Takes in a death of the bot.
     *
     * @param toPlayer Whether a player killed it. Otherwise a monster did.
     */
    public void died(boolean toPlayer) {
        add(toPlayer ? Count.DEATHS_TO_PLAYERS : Count.DEATHS_TO_MONSTERS);
    }

    /**
     * Takes in a rare or valuable drop.
     *
     * @param item The item's id.
     * @param worth What the drop was worth when the bot got it.
     * @param from The name of the monster it came from, or {@code null}.
     * @return Whether it is worth more than every drop the bot remembers.
     */
    public boolean dropped(int item, long worth, String from) {
        add(Count.GOOD_DROPS);
        if (item <= 0 || worth <= 0) {
            return false;
        }
        boolean record = bestDrop == null || worth > bestDrop.size;
        Milestone drop = new Milestone(Moment.DROP, clean(from), item, worth, memory.realTime());
        rememberDrop(drop);
        keep(drop);
        return record;
    }

    /**
     * Takes in the bot being scammed in a trade or lured.
     *
     * @param by The name of who did it, or {@code null}.
     * @return The moment it made, if this is the first time, or {@code null}.
     */
    public Milestone cheated(String by) {
        if (add(Count.CHEATED) != 1) {
            return null;
        }
        return keep(new Milestone(Moment.FIRST_CHEATED, clean(by), 0, 0L, memory.realTime()));
    }

    /**
     * Takes in what the bot is worth now.
     *
     * @param wealth What everything it owns is worth.
     * @return The mark it has just passed for the first time, or {@code null}. The first look at an account never
     * gives one, as nobody knows when that account passed the marks under it.
     */
    public Milestone worth(long wealth) {
        long before = richest;
        if (wealth <= before) {
            return null;
        }
        richest = wealth;
        long mark = worthMark(wealth);
        Milestone reached = mark == 0 ? null : keep(new Milestone(Moment.WORTH, null, 0, mark, memory.realTime()));
        return before > 0 ? reached : null;
    }

    /**
     * @return The most the bot has been seen to be worth.
     */
    public long richest() {
        return richest;
    }

    /**
     * @param what A kind of moment.
     * @return The biggest moment of that kind, including the all-time drop record. The later one wins a tie.
     */
    public Milestone best(Moment what) {
        if (what == Moment.DROP) {
            return bestDrop;
        }
        Milestone best = null;
        for (Milestone moment : moments) {
            if (moment.what == what && (best == null || moment.size >= best.size)) {
                best = moment;
            }
        }
        return best;
    }

    /**
     * @param what A kind of moment.
     * @param within How far back to look, in milliseconds of real time.
     * @return The newest moment of that kind in that time, or {@code null}.
     */
    public Milestone latest(Moment what, long within) {
        long since = memory.realTime() - within;
        for (int index = moments.size() - 1; index >= 0; index--) {
            Milestone moment = moments.get(index);
            if (moment.what == what) {
                return moment.atReal >= since ? moment : null;
            }
        }
        return null;
    }

    /**
     * @return Every moment the bot remembers, oldest first.
     */
    public List<Milestone> moments() {
        return List.copyOf(moments);
    }

    @Override
    public String key() {
        return "self";
    }

    @Override
    public JsonElement save() {
        JsonObject data = new JsonObject();
        JsonObject counted = new JsonObject();
        for (Count count : Count.ALL) {
            if (count(count) > 0) {
                counted.addProperty(count.key, count(count));
            }
        }
        if (counted.size() > 0) {
            data.add("counts", counted);
        }
        if (!bossKills.isEmpty()) {
            JsonObject killed = new JsonObject();
            bossKills.forEach(killed::addProperty);
            data.add("boss_kills", killed);
        }
        if (richest > 0) {
            data.addProperty("richest", richest);
        }
        if (bestDrop != null) {
            data.add("best_drop", saveMoment(bestDrop));
        }
        JsonArray kept = new JsonArray();
        for (Milestone moment : moments) {
            kept.add(saveMoment(moment));
        }
        if (!kept.isEmpty()) {
            data.add("moments", kept);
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
        JsonElement counted = root.get("counts");
        if (counted != null && counted.isJsonObject()) {
            for (Count count : Count.ALL) {
                counts[count.ordinal()] = whole(counted.getAsJsonObject(), count.key, MOST_COUNT);
            }
        }
        JsonElement killed = root.get("boss_kills");
        if (killed != null && killed.isJsonObject()) {
            for (String key : killed.getAsJsonObject().keySet()) {
                String boss = clean(key);
                long kills = whole(killed.getAsJsonObject(), key, MOST_COUNT);
                if (boss != null && kills > 0) {
                    bossKills.put(boss, kills);
                }
            }
        }
        richest = whole(root, "richest", Long.MAX_VALUE);
        JsonElement record = root.get("best_drop");
        if (record != null && record.isJsonObject()) {
            Milestone drop = moment(record.getAsJsonObject());
            if (drop != null && drop.what == Moment.DROP) {
                rememberDrop(drop);
            }
        }
        JsonElement kept = root.get("moments");
        if (kept != null && kept.isJsonArray()) {
            List<Milestone> read = new ArrayList<>();
            for (JsonElement element : kept.getAsJsonArray()) {
                Milestone moment = element.isJsonObject() ? moment(element.getAsJsonObject()) : null;
                if (moment != null) {
                    read.add(moment);
                    if (moment.what == Moment.DROP) {
                        rememberDrop(moment);
                    }
                }
            }
            read.sort(Comparator.comparingLong(Milestone::atReal));
            read.forEach(this::keep);
            for (Milestone moment : read) {
                if (moment.what == Moment.FIRST_BOSS_KILL) {
                    // A save without counts still tells which bosses the bot has killed at least once.
                    bossKills.putIfAbsent(moment.name, 1L);
                }
            }
        }
    }

    @Override
    public void clear() {
        Arrays.fill(counts, 0L);
        bossKills.clear();
        moments.clear();
        bestDrop = null;
        richest = 0L;
    }

    @Override
    public List<String> describe() {
        long realTime = memory.realTime();
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder("Self: ");
        for (Count count : Count.ALL) {
            line.append(count.key.replace('_', ' ')).append(' ').append(count(count)).append(", ");
        }
        lines.add(line.append("richest ").append(richest).toString());
        bossKills.forEach((boss, kills) -> lines.add("Boss: " + boss + ", kills " + kills));
        for (int index = moments.size() - 1; index >= 0; index--) {
            Milestone moment = moments.get(index);
            StringBuilder told = new StringBuilder("Moment: ")
                    .append(moment.what.name().toLowerCase(Locale.ROOT).replace('_', ' '));
            if (moment.item > 0) {
                told.append(", item ").append(moment.item);
            }
            if (moment.size > 0) {
                told.append(", ").append(moment.size);
            }
            if (moment.name != null) {
                told.append(", ").append(moment.name);
            }
            lines.add(told.append(", ").append(Math.max(0, realTime - moment.atReal) / 3_600_000L).append(" h ago")
                    .toString());
        }
        return lines;
    }

    /**
     * Counts one more.
     *
     * @return The count after it.
     */
    private long add(Count count) {
        int index = count.ordinal();
        counts[index] = Math.min(MOST_COUNT, counts[index] + 1);
        return counts[index];
    }

    /**
     * Keeps a moment. A kind the bot keeps one of gives way to it unless the one held is bigger, a boss the bot has
     * already killed is not kept twice, and past {@link #MOST_MOMENTS} the least notable other moment makes room.
     *
     * @return The moment, or {@code null} if it was not kept.
     */
    private Milestone keep(Milestone moment) {
        if (moment.what.single) {
            Milestone held = find(moment.what, null);
            if (held != null && held.size >= moment.size) {
                return null;
            }
            moments.remove(held);
        } else if (moment.what == Moment.FIRST_BOSS_KILL && find(moment.what, moment.name) != null) {
            return null;
        }
        moments.add(moment);
        while (moments.size() > MOST_MOMENTS) {
            Milestone least = null;
            for (Milestone other : moments) {
                if (other != moment && (least == null || LEAST_NOTABLE.compare(other, least) < 0)) {
                    least = other;
                }
            }
            moments.remove(least);
        }
        return moment;
    }

    /**
     * @param name The name the moment must hold, or {@code null} for any.
     * @return The first moment of a kind, or {@code null}.
     */
    private Milestone find(Moment what, String name) {
        for (Milestone moment : moments) {
            if (moment.what == what && (name == null || name.equalsIgnoreCase(moment.name))) {
                return moment;
            }
        }
        return null;
    }

    private void rememberDrop(Milestone drop) {
        if (bestDrop == null || drop.size > bestDrop.size ||
                (drop.size == bestDrop.size && drop.atReal >= bestDrop.atReal)) {
            bestDrop = drop;
        }
    }

    private static JsonObject saveMoment(Milestone moment) {
        JsonObject entry = new JsonObject();
        entry.addProperty("what", moment.what.name());
        if (moment.name != null) {
            entry.addProperty("name", moment.name);
        }
        if (moment.item > 0) {
            entry.addProperty("item", moment.item);
        }
        if (moment.size > 0) {
            entry.addProperty("size", moment.size);
        }
        entry.addProperty("at_real", moment.atReal);
        return entry;
    }

    /**
     * Reads one saved moment, or gives {@code null} if it does not hold what its kind needs.
     */
    private static Milestone moment(JsonObject entry) {
        Moment what = kind(text(entry, "what"));
        long atReal = whole(entry, "at_real", Long.MAX_VALUE);
        if (what == null || atReal <= 0) {
            return null;
        }
        String name = clean(text(entry, "name"));
        int item = (int) whole(entry, "item", Integer.MAX_VALUE);
        long size = whole(entry, "size", Long.MAX_VALUE);
        boolean complete = switch (what) {
            case DROP -> item > 0 && size > 0;
            case FIRST_BOSS_KILL -> name != null;
            case PLAYER_KILLS, WORTH -> size > 0;
            default -> true;
        };
        return complete ? new Milestone(what, name, what == Moment.DROP ? item : 0, size, atReal) : null;
    }

    /**
     * @return Whether a number of player kills is a mark.
     */
    private static boolean isKillMark(long kills) {
        for (long mark : KILL_MARKS) {
            if (kills == mark) {
                return true;
            }
        }
        long last = KILL_MARKS[KILL_MARKS.length - 1];
        return kills > last && kills % last == 0;
    }

    /**
     * @return The highest mark a sum has reached, or {@code 0} if it is under the first.
     */
    private static long worthMark(long wealth) {
        long mark = 0L;
        for (long next = FIRST_WORTH_MARK; next <= wealth && next > 0; next *= 10) {
            mark = next;
            if (next > Long.MAX_VALUE / 10) {
                break;
            }
        }
        return mark;
    }

    private static Moment kind(String name) {
        if (name == null) {
            return null;
        }
        for (Moment moment : Moment.ALL) {
            if (moment.name().equals(name)) {
                return moment;
            }
        }
        return null;
    }

    /**
     * @return A name as it is kept, or {@code null} if there is none.
     */
    private static String clean(String name) {
        if (name == null) {
            return null;
        }
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > LONGEST_NAME ? trimmed.substring(0, LONGEST_NAME) : trimmed;
    }

    /**
     * @return A saved whole number from {@code 0} to {@code most}, or {@code 0} if it is not one.
     */
    private static long whole(JsonObject entry, String key, long most) {
        JsonElement value = entry.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return 0L;
        }
        double number = value.getAsDouble();
        return Double.isFinite(number) && number > 0.0 ? Math.min(most, (long) number) : 0L;
    }

    private static String text(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() ? null :
                value.getAsString();
    }
}
