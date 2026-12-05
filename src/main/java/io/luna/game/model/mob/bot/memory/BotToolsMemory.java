package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.luna.game.model.mob.Skill;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a bot knows about getting a better gathering tool: the tool it settled on for a skill, what that cost, whether it
 * could pay it, and which ways of getting one have recently let it down.
 * <p>
 * It is kept per gathering skill, Mining and Woodcutting. A skill's entry holds the tool the bot wants, the price it
 * last saw, whether the bot was too poor for it, how many tools its errands have brought, and one mark for each way it
 * tried that came back empty. The marks put the bot off a way for hours, where the diary's put-off lasts a quarter of
 * an hour. A part also holds the time online at which the bot looks again.
 * <p>
 * What is kept is about the world (shops, prices, who stands at a market), so a want and a mark fade by real time.
 *
 * @author TheLining
 */
public final class BotToolsMemory implements BotMemoryPart {

    /**
     * What a way that came back empty has left behind.
     *
     * @param at When it was last empty, in real time.
     * @param misses How many errands in a row it was empty.
     * @param cost What the tool cost when it was.
     */
    public record Mark(long at, int misses, long cost) {
    }

    /**
     * One gathering skill's tool.
     */
    private static final class Entry {

        /**
         * The tool the bot wants, or {@code 0}.
         */
        private int want;

        /**
         * The price of the tool when it was last looked at, in coins.
         */
        private long price;

        /**
         * When {@link #want} was set, in real time.
         */
        private long since;

        /**
         * Whether the bot could not pay for the tool.
         */
        private boolean saving;

        /**
         * The tools the bot's errands have brought.
         */
        private int got;

        /**
         * What each way that came back empty has left behind, by the way's name.
         */
        private final Map<String, Mark> marks = new LinkedHashMap<>();

        private boolean isEmpty() {
            return want == 0 && got == 0 && marks.isEmpty();
        }
    }

    /**
     * How long a want stays without being looked at again: two days of real time.
     */
    public static final long WANT_LIFE = 48 * 60 * 60_000L;

    /**
     * How long a mark stays: half a day of real time.
     */
    public static final long MARK_LIFE = 12 * 60 * 60_000L;

    /**
     * How long a way is put off after one empty errand. Each empty errand in a row adds as much again.
     */
    public static final long PUT_OFF = 2 * 60 * 60_000L;

    /**
     * The longest a way is put off for.
     */
    public static final long PUT_OFF_MOST = 12 * 60 * 60_000L;

    /**
     * The most ways a skill keeps marks for.
     */
    private static final int MAX_MARKS = 3;

    /**
     * The longest name of a way that is kept.
     */
    private static final int LONGEST_NAME = 24;

    /**
     * The memory this part belongs to.
     */
    private final BotMemory memory;

    /**
     * The entry of each gathering skill, by the skill's id.
     */
    private final Map<Integer, Entry> entries = new LinkedHashMap<>();

    /**
     * When the bot looks for a better tool next, in time online, or {@code 0} if it has not been set.
     */
    private long next;

    BotToolsMemory(BotMemory memory) {
        this.memory = memory;
    }

    /**
     * @param skill A skill's id.
     * @return Whether the part keeps tools for the skill.
     */
    public static boolean keeps(int skill) {
        return skill == Skill.MINING || skill == Skill.WOODCUTTING;
    }

    /**
     * @return When the bot looks again, in time online, or {@code 0} if that has not been set.
     */
    public long next() {
        return next;
    }

    /**
     * Sets when the bot looks again.
     *
     * @param next The time online, in milliseconds.
     */
    public void next(long next) {
        this.next = Math.max(0L, next);
    }

    /**
     * Records the tool the bot settled on for a skill.
     *
     * @param skill The skill's id.
     * @param tool The tool's item id.
     * @param price What it costs, in coins.
     * @param saving Whether the bot cannot pay that yet.
     */
    public void want(int skill, int tool, long price, boolean saving) {
        if (!keeps(skill) || tool <= 0 || tool > 65_535) {
            return;
        }
        Entry entry = entries.computeIfAbsent(skill, key -> new Entry());
        entry.want = tool;
        entry.price = Math.max(0L, price);
        entry.saving = saving;
        entry.since = memory.realTime();
    }

    /**
     * @param skill The skill's id.
     * @return The tool the bot wants for the skill, or {@code 0}.
     */
    public int want(int skill) {
        Entry entry = live(skill);
        return entry == null ? 0 : entry.want;
    }

    /**
     * @param skill The skill's id.
     * @return The price of the tool the bot wants, or {@code 0}.
     */
    public long price(int skill) {
        Entry entry = live(skill);
        return entry == null ? 0L : entry.price;
    }

    /**
     * @param skill The skill's id.
     * @return Whether the bot wants a tool for the skill it could not pay.
     */
    public boolean saving(int skill) {
        Entry entry = live(skill);
        return entry != null && entry.saving;
    }

    /**
     * Forgets the tool the bot wants, because it owns one as good.
     *
     * @param skill The skill's id.
     */
    public void settled(int skill) {
        Entry entry = entries.get(skill);
        if (entry != null) {
            entry.want = 0;
            entry.price = 0L;
            entry.saving = false;
            if (entry.isEmpty()) {
                entries.remove(skill);
            }
        }
    }

    /**
     * Notes that an errand by a way brought the bot a tool. Its marks are cleared.
     *
     * @param skill The skill's id.
     */
    public void got(int skill) {
        if (!keeps(skill)) {
            return;
        }
        Entry entry = entries.computeIfAbsent(skill, key -> new Entry());
        entry.got = Math.min(entry.got + 1, 9_999);
        entry.marks.clear();
        entry.want = 0;
        entry.price = 0L;
        entry.saving = false;
    }

    /**
     * @param skill The skill's id.
     * @return How many tools the bot's errands have brought for the skill.
     */
    public int brought(int skill) {
        Entry entry = entries.get(skill);
        return entry == null ? 0 : entry.got;
    }

    /**
     * Notes that an errand by a way came back empty.
     *
     * @param skill The skill's id.
     * @param way The way's name.
     * @param cost What the tool cost then, in coins.
     */
    public void missed(int skill, String way, long cost) {
        if (!keeps(skill) || way == null || way.isEmpty() || way.length() > LONGEST_NAME) {
            return;
        }
        Entry entry = entries.computeIfAbsent(skill, key -> new Entry());
        long now = memory.realTime();
        Mark previous = entry.marks.get(way);
        int misses = previous == null || now - previous.at() > MARK_LIFE ? 1 : Math.min(previous.misses() + 1, 99);
        entry.marks.remove(way);
        entry.marks.put(way, new Mark(now, misses, Math.max(0L, cost)));
        while (entry.marks.size() > MAX_MARKS) {
            entry.marks.remove(entry.marks.keySet().iterator().next());
        }
    }

    /**
     * @param skill The skill's id.
     * @param way The way's name.
     * @return Whether the bot is still put off the way: two hours after one empty errand, four after two in a row, and
     * so on up to twelve.
     */
    public boolean putOff(int skill, String way) {
        Entry entry = entries.get(skill);
        Mark mark = entry == null ? null : entry.marks.get(way);
        if (mark == null) {
            return false;
        }
        long now = memory.realTime();
        return now - mark.at() < Math.min(PUT_OFF_MOST, PUT_OFF * mark.misses());
    }

    /**
     * @param skill The skill's id.
     * @param way The way's name.
     * @return What the way last left behind, or {@code null}.
     */
    public Mark mark(int skill, String way) {
        Entry entry = entries.get(skill);
        return entry == null ? null : entry.marks.get(way);
    }

    private Entry live(int skill) {
        Entry entry = entries.get(skill);
        if (entry == null || entry.want == 0) {
            return null;
        }
        return memory.realTime() - entry.since > WANT_LIFE ? null : entry;
    }

    @Override
    public String key() {
        return "tools";
    }

    @Override
    public JsonElement save() {
        long now = memory.realTime();
        JsonObject data = new JsonObject();
        if (next > 0L) {
            data.addProperty("next", next);
        }
        JsonObject skills = new JsonObject();
        for (Map.Entry<Integer, Entry> row : entries.entrySet()) {
            Entry entry = row.getValue();
            JsonObject saved = new JsonObject();
            if (entry.want != 0 && now - entry.since <= WANT_LIFE) {
                saved.addProperty("want", entry.want);
                saved.addProperty("price", entry.price);
                saved.addProperty("since", entry.since);
                if (entry.saving) {
                    saved.addProperty("saving", true);
                }
            }
            if (entry.got > 0) {
                saved.addProperty("got", entry.got);
            }
            JsonObject ways = new JsonObject();
            for (Map.Entry<String, Mark> way : entry.marks.entrySet()) {
                Mark mark = way.getValue();
                if (now - mark.at() > MARK_LIFE) {
                    continue;
                }
                JsonObject saveMark = new JsonObject();
                saveMark.addProperty("at", mark.at());
                saveMark.addProperty("n", mark.misses());
                saveMark.addProperty("cost", mark.cost());
                ways.add(way.getKey(), saveMark);
            }
            if (!ways.isEmpty()) {
                saved.add("ways", ways);
            }
            if (!saved.isEmpty()) {
                skills.add(Integer.toString(row.getKey()), saved);
            }
        }
        if (!skills.isEmpty()) {
            data.add("skills", skills);
        }
        return data;
    }

    @Override
    public void load(JsonElement data) {
        clear();
        if (data == null || !data.isJsonObject()) {
            return;
        }
        JsonObject saved = data.getAsJsonObject();
        try {
            if (saved.has("next")) {
                next(saved.get("next").getAsLong());
            }
        } catch (RuntimeException ignored) {
            // A malformed time only means the bot sets a new one.
        }
        JsonElement skills = saved.get("skills");
        if (skills == null || !skills.isJsonObject()) {
            return;
        }
        long now = memory.realTime();
        for (Map.Entry<String, JsonElement> row : skills.getAsJsonObject().entrySet()) {
            try {
                int skill = Integer.parseInt(row.getKey());
                if (!keeps(skill) || !row.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject value = row.getValue().getAsJsonObject();
                Entry entry = new Entry();
                if (value.has("want")) {
                    int want = value.get("want").getAsInt();
                    long since = value.get("since").getAsLong();
                    if (want > 0 && want <= 65_535 && since <= now && now - since <= WANT_LIFE) {
                        entry.want = want;
                        entry.price = Math.max(0L, value.get("price").getAsLong());
                        entry.since = since;
                        entry.saving = value.has("saving") && value.get("saving").getAsBoolean();
                    }
                }
                if (value.has("got")) {
                    entry.got = Math.clamp(value.get("got").getAsInt(), 0, 9_999);
                }
                if (value.has("ways") && value.get("ways").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> way : value.getAsJsonObject("ways").entrySet()) {
                        if (entry.marks.size() >= MAX_MARKS || way.getKey().isEmpty() ||
                                way.getKey().length() > LONGEST_NAME || !way.getValue().isJsonObject()) {
                            continue;
                        }
                        try {
                            JsonObject mark = way.getValue().getAsJsonObject();
                            long at = mark.get("at").getAsLong();
                            if (at > now || now - at > MARK_LIFE) {
                                continue;
                            }
                            entry.marks.put(way.getKey(), new Mark(at, Math.clamp(mark.get("n").getAsInt(), 1, 99),
                                    Math.max(0L, mark.get("cost").getAsLong())));
                        } catch (RuntimeException ignored) {
                            // A mark that cannot be read is skipped.
                        }
                    }
                }
                if (!entry.isEmpty()) {
                    entries.put(skill, entry);
                }
            } catch (RuntimeException ignored) {
                // An entry that cannot be read is skipped.
            }
        }
    }

    @Override
    public void clear() {
        entries.clear();
        next = 0L;
    }

    @Override
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        long now = memory.realTime();
        for (Map.Entry<Integer, Entry> row : entries.entrySet()) {
            Entry entry = row.getValue();
            String name = Skill.getName(row.getKey());
            if (entry.want != 0 && now - entry.since <= WANT_LIFE) {
                lines.add("Tools, " + name + ": wants item " + entry.want + " at " + entry.price + " coins" +
                        (entry.saving ? ", saving for it" : "") + ".");
            }
            for (Map.Entry<String, Mark> way : entry.marks.entrySet()) {
                Mark mark = way.getValue();
                if (now - mark.at() <= MARK_LIFE) {
                    lines.add("Tools, " + name + ": " + way.getKey() + " came back empty " + mark.misses() +
                            " time(s), " + (now - mark.at()) / 60_000 + " min ago.");
                }
            }
            if (entry.got > 0) {
                lines.add("Tools, " + name + ": errands have brought " + entry.got + ".");
            }
        }
        if (lines.isEmpty()) {
            lines.add("Tools: nothing wanted.");
        }
        if (next > 0L) {
            lines.add("Tools: looks again in " + Math.max(0L, next - memory.now()) / 60_000 + " min of play.");
        }
        return lines;
    }
}
