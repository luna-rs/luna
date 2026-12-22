package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Who a bot knows, and how it feels about each of them.
 * <p>
 * Every person is held under their username with two strengths: a grudge and a liking. Both fade by half over a set
 * stretch of the bot's time online. A person with neither left is forgotten unless the bot remembers messaging them
 * after a PK. The feeling other code asks for is {@code 0.5 + liking - grudge}, so {@code 0.0} is strong dislike,
 * {@code 0.5} is neutral and {@code 1.0} is strong approval. Someone the bot has never met is neutral.
 * <p>
 * A grudge from being killed or chased off is {@link #GRUDGE_HALF_LIFE ordinary}: one kill is held for about a week of
 * play. A grudge from being cheated is {@link #DEEP_GRUDGE_HALF_LIFE deep} and lasts months. Kind bots let go sooner.
 * Killing someone back settles as much grudge as one kill leaves, and good dealings settle a little of it. A bot can
 * also {@link #hear} about somebody from a person it likes. That grudge is weak, and {@link #isHearsay known} to be
 * second hand.
 * <p>
 * Liking comes in small steps from good dealings, and each kind of dealing can only raise it so far. None of them
 * reaches the level other code reads as love. From {@link #FRIENDSHIP} on it is enough for a friendship.
 * <p>
 * The number of people is limited by how social the bot is. When the limit is reached, the person the bot feels
 * least about makes room.
 *
 * @author TheLining
 */
public final class BotPeopleMemory implements BotMemoryPart {

    /**
     * Something a person did that the bot holds on to.
     */
    public enum Event {

        /**
         * They killed the bot.
         */
        KILLED_ME(0.25, false, 0.0, 0.0),

        /**
         * They attacked the bot and drove it off. It takes two of these within a few days of play to make a grudge
         * the bot acts on.
         */
        CHASED_ME(0.06, false, 0.0, 0.0),

        /**
         * They cheated the bot in a trade.
         */
        SCAMMED_ME(0.50, true, 0.0, 0.0),

        /**
         * They led the bot somewhere to be killed for its items.
         */
        LURED_ME(0.50, true, 0.0, 0.0),

        /**
         * The bot killed them, which settles one kill's worth of grudge.
         */
        KILLED_THEM(-0.25, false, 0.0, 0.0),

        /**
         * They greeted the bot or spoke to it by name.
         */
        GREETED_ME(0.0, false, 0.03, 0.10),

        /**
         * They and the bot were at the same place for a while. See {@link #sawAround}.
         */
        SEEN_AROUND(0.0, false, 0.03, 0.10),

        /**
         * They and the bot had a whole conversation. See {@link #talked}.
         */
        TALKED(0.0, false, 0.04, 0.30),

        /**
         * They and the bot completed a trade, which settles a little grudge.
         */
        TRADED(-0.05, false, 0.05, 0.25),

        /**
         * They and the bot worked together for pay.
         */
        PARTNERED(0.0, false, 0.05, 0.25),

        /**
         * They and the bot were in a boss party or on a minigame team together, which settles a little grudge.
         */
        TEAMED(-0.05, false, 0.08, 0.35),

        /**
         * Somebody the bot likes warned it about them. How much grudge that adds depends on the news, see
         * {@link #hear}.
         */
        HEARD_ABOUT(0.0, false, 0.0, 0.0);

        /**
         * How much grudge the event adds, or settles if below zero.
         */
        private final double grudge;

        /**
         * Whether the grudge is the slow-fading kind.
         */
        private final boolean deep;

        /**
         * How much liking the event adds.
         */
        private final double liking;

        /**
         * The most liking this kind of event can build up to.
         */
        private final double likingLimit;

        Event(double grudge, boolean deep, double liking, double likingLimit) {
            this.grudge = grudge;
            this.deep = deep;
            this.liking = liking;
            this.likingLimit = likingLimit;
        }
    }

    /**
     * One person the bot knows.
     */
    private static final class Person {

        /**
         * Their username.
         */
        private final String name;

        /**
         * The grudge held at {@link #grudgeAt}.
         */
        private double grudge;

        /**
         * When {@link #grudge} was last set.
         */
        private long grudgeAt;

        /**
         * Whether the grudge fades at the deep rate.
         */
        private boolean deep;

        /**
         * Whether the grudge is only as strong as it is because of what others told the bot.
         */
        private boolean hearsay;

        /**
         * When a conversation with them last counted, or a negative number if none has.
         */
        private long talkedAt = -1;

        /**
         * The liking held at {@link #likingAt}.
         */
        private double liking;

        /**
         * When {@link #liking} was last set.
         */
        private long likingAt;

        /**
         * The last thing that happened between them and the bot, or {@code null}.
         */
        private Event last;

        /**
         * When {@link #last} happened.
         */
        private long lastAt;

        /**
         * Whether the bot previously sent this person a message after they killed it.
         */
        private boolean pkDeathMessageSent;

        private Person(String name) {
            this.name = name;
        }
    }

    /**
     * How the bot feels about one person now.
     *
     * @param name Their username.
     * @param feeling The feeling toward them, from {@code 0.0} to {@code 1.0}, where {@link #NEUTRAL} is neutral.
     * @param grudge The grudge against them, or {@code 0.0} if none is left.
     * @param deep Whether that grudge is the slow-fading kind.
     * @param liking The liking for them, or {@code 0.0} if none is left.
     * @param last The last thing that happened between them and the bot, or {@code null}.
     * @param sinceLast The bot's time online since then in milliseconds, or {@code -1} without a last event.
     */
    public record Known(String name, double feeling, double grudge, boolean deep, double liking, Event last,
                        long sinceLast) {
    }

    /**
     * The feeling toward someone the bot knows nothing about.
     */
    public static final double NEUTRAL = 0.5;

    /**
     * The time online over which an ordinary grudge halves, for a bot of average kindness.
     */
    public static final long GRUDGE_HALF_LIFE = hours(120);

    /**
     * The time online over which a deep grudge halves, for a bot of average kindness.
     */
    public static final long DEEP_GRUDGE_HALF_LIFE = hours(720);

    /**
     * The time online over which liking halves.
     */
    public static final long LIKING_HALF_LIFE = hours(168);

    /**
     * A grudge at least this strong is one the bot acts on. It is where a feeling leaves the neutral band.
     */
    public static final double GRUDGE_HELD = 0.10;

    /**
     * Liking at least this strong makes somebody a friend, if they feel the same.
     */
    public static final double FRIENDSHIP = 0.20;

    /**
     * The strongest grudge that hearing about somebody can leave.
     */
    public static final double HEARSAY_LIMIT = 0.12;

    /**
     * How much of the grudge of the one who tells about somebody a trusting listener takes over.
     */
    private static final double HEARSAY_SHARE = 0.5;

    /**
     * How much time online passes before another conversation with the same person counts.
     */
    private static final long TALK_AGAIN = 30 * 60_000L;

    /**
     * A grudge or liking weaker than this is gone.
     */
    private static final double FORGOTTEN = 0.02;

    /**
     * How many people the least social bot keeps track of.
     */
    private static final int FEWEST_PEOPLE = 16;

    /**
     * How many more people the most social bot keeps track of.
     */
    private static final int EXTRA_PEOPLE = 32;

    /**
     * The memory this part belongs to.
     */
    private final BotMemory memory;

    /**
     * Everyone the bot knows, by username.
     */
    private final Map<String, Person> people = new LinkedHashMap<>();

    BotPeopleMemory(BotMemory memory) {
        this.memory = memory;
    }

    /**
     * @param username Who to ask about.
     * @return How the bot feels about them now, from {@code 0.0} to {@code 1.0}.
     */
    public double feeling(String username) {
        Person person = people.get(username);
        return person == null ? NEUTRAL : feeling(person, memory.now());
    }

    /**
     * @param username Who to ask about.
     * @return The grudge the bot holds against them now, from {@code 0.0} to {@code 1.0}.
     */
    public double grudge(String username) {
        Person person = people.get(username);
        return person == null ? 0.0 : grudge(person, memory.now());
    }

    /**
     * @param username Who to ask about.
     * @return Whether the bot bears them a grudge strong enough to act on.
     */
    public boolean holdsGrudge(String username) {
        return grudge(username) >= GRUDGE_HELD;
    }

    /**
     * @param username Who to ask about.
     * @return How much the bot likes them now, from {@code 0.0} to {@code 1.0}, whatever grudge it bears them.
     */
    public double liking(String username) {
        Person person = people.get(username);
        return person == null ? 0.0 : liking(person, memory.now());
    }

    /**
     * @param username Who to ask about.
     * @return Whether the grudge against them comes from what others told the bot, and not from what they did to it.
     */
    public boolean isHearsay(String username) {
        Person person = people.get(username);
        return person != null && person.hearsay;
    }

    /**
     * @param username Who to ask about.
     * @return The bot's time online since anything last happened between them, or {@code -1} for a stranger.
     */
    public long sinceLast(String username) {
        Person person = people.get(username);
        return person == null || person.last == null ? -1 : Math.max(0, memory.now() - person.lastAt);
    }

    /**
     * @param username Who to ask about.
     * @param within How far back to look, in milliseconds of the bot's time online.
     * @return Whether the last thing between them was a good dealing, no longer ago than {@code within}.
     */
    public boolean dealtWellWith(String username, long within) {
        Person person = people.get(username);
        return person != null && person.last != null && person.last != Event.SEEN_AROUND && person.last.liking > 0.0 &&
                memory.now() - person.lastAt < within;
    }

    /**
     * @param events The events to look for.
     * @return The username of whoever most recently did one of {@code events} as their last act, or {@code null}.
     */
    public String latest(Event... events) {
        Person latest = null;
        for (Person person : people.values()) {
            if (person.last == null || latest != null && person.lastAt < latest.lastAt) {
                continue;
            }
            for (Event event : events) {
                if (person.last == event) {
                    latest = person;
                    break;
                }
            }
        }
        return latest == null ? null : latest.name;
    }

    /**
     * @param username Who to ask about.
     * @return Whether the bot remembers sending this person a PK death message.
     */
    public boolean hasSentPkDeathMessage(String username) {
        Person person = people.get(username);
        return person != null && person.pkDeathMessageSent;
    }

    /**
     * Remembers a delivered PK death message independently of the bot's last dealing and feelings.
     *
     * @param username Who received the message.
     */
    public void rememberPkDeathMessage(String username) {
        Person person = person(username);
        if (person != null) {
            person.pkDeathMessageSent = true;
        }
    }

    /**
     * Records something that happened between a person and the bot.
     * <p>
     * An event that only settles a grudge does nothing for someone the bot does not know.
     *
     * @param username Who it happened with.
     * @param event What happened.
     */
    public void remember(String username, Event event) {
        boolean adds = event.grudge > 0.0 || event.liking > 0.0;
        Person person = adds ? person(username) : people.get(username);
        if (person == null) {
            return;
        }
        long now = memory.now();
        if (event.grudge != 0.0) {
            double held = grudge(person, now);
            // A deep grudge stays deep for as long as any of it is left.
            person.deep = event.deep || person.deep && held >= FORGOTTEN;
            person.hearsay = person.hearsay && event.grudge < 0.0;
            person.grudge = clamp(held + event.grudge);
            person.grudgeAt = now;
        }
        if (event.liking > 0.0) {
            double liked = liking(person, now);
            person.liking = Math.max(liked, Math.min(event.likingLimit, liked + event.liking));
            person.likingAt = now;
        }
        person.last = event;
        person.lastAt = now;
        // The most recent dealings come last, which settles ties in time.
        people.remove(person.name);
        people.put(person.name, person);
    }

    /**
     * Records a whole conversation. Another one with the same person soon after changes nothing, so liking takes several
     * meetings and not one long chat.
     *
     * @param username Who the bot talked with.
     */
    public void talked(String username) {
        long now = memory.now();
        Person known = people.get(username);
        if (known != null && known.talkedAt >= 0 && now - known.talkedAt < TALK_AGAIN) {
            return;
        }
        remember(username, Event.TALKED);
        Person person = people.get(username);
        if (person != null) {
            person.talkedAt = now;
        }
    }

    /**
     * Records that somebody was near the bot. Those who often are at the same places come to like each other a little,
     * but never enough for a friendship by that alone. It is no dealing, so it does not replace the last one.
     *
     * @param username Who was near.
     */
    public void sawAround(String username) {
        Person known = people.get(username);
        Event last = known == null ? null : known.last;
        long lastAt = known == null ? 0 : known.lastAt;
        remember(username, Event.SEEN_AROUND);
        if (last != null && last != Event.SEEN_AROUND) {
            known.last = last;
            known.lastAt = lastAt;
        }
    }

    /**
     * Finds the worst thing somebody did to the bot itself that it still bears a grudge for. What it only heard about
     * others is left out, so a story never travels further than one step.
     *
     * @return Who did it, or {@code null} if the bot has nothing to tell.
     */
    public Known worstOffender() {
        long now = memory.now();
        Person worst = null;
        for (Person person : people.values()) {
            boolean firstHand = !person.hearsay && (person.last == Event.KILLED_ME || person.last == Event.SCAMMED_ME ||
                    person.last == Event.LURED_ME);
            if (firstHand && grudge(person, now) >= GRUDGE_HELD &&
                    (worst == null || grudge(person, now) > grudge(worst, now))) {
                worst = person;
            }
        }
        return worst == null ? null : known(worst, now);
    }

    /**
     * Takes in a warning about somebody. The more the bot likes the one who tells it, the more it believes. It does not
     * listen to bad news about a person it likes, and news never weakens a grudge it has already.
     *
     * @param teller Who tells it.
     * @param offender Who the news is about.
     * @param grudge The grudge that the teller bears them.
     * @return Whether the news changed how the bot feels.
     */
    public boolean hear(String teller, String offender, double grudge) {
        double trust = clamp(liking(teller) / FRIENDSHIP);
        double believed = Math.min(HEARSAY_LIMIT, clamp(grudge) * HEARSAY_SHARE * trust);
        if (believed < FORGOTTEN || offender.equals(teller) || believed <= grudge(offender) ||
                liking(offender) >= FRIENDSHIP / 2) {
            return false;
        }
        Person person = person(offender);
        if (person == null) {
            return false;
        }
        long now = memory.now();
        if (grudge(person, now) < FORGOTTEN) {
            person.deep = false;
            person.last = Event.HEARD_ABOUT;
            person.lastAt = now;
        }
        person.hearsay = true;
        person.grudge = believed;
        person.grudgeAt = now;
        return true;
    }

    /**
     * @return The current feeling toward everyone the bot does not feel neutral about, by username.
     */
    public Map<String, Double> feelings() {
        Map<String, Double> feelings = new LinkedHashMap<>();
        long now = memory.now();
        for (Person person : people.values()) {
            double feeling = feeling(person, now);
            if (Math.abs(feeling - NEUTRAL) >= FORGOTTEN) {
                feelings.put(person.name, feeling);
            }
        }
        return feelings;
    }

    /**
     * Copies how the bot feels about everyone it knows. Game thread only.
     *
     * @return An immutable list of them all, starting with the one it feels most about, either way.
     */
    public List<Known> known() {
        long now = memory.now();
        return people.values().stream()
                .sorted(Comparator.comparingDouble((Person person) -> weight(person, now)).reversed())
                .map(person -> known(person, now)).toList();
    }

    private Known known(Person person, long now) {
        double grudge = grudge(person, now);
        double liking = liking(person, now);
        boolean held = grudge >= FORGOTTEN;
        return new Known(person.name, feeling(person, now), held ? grudge : 0.0, held && person.deep,
                liking >= FORGOTTEN ? liking : 0.0, person.last,
                person.last == null ? -1 : Math.max(0, now - person.lastAt));
    }

    /**
     * @return How many people the bot can keep track of, by how social it is.
     */
    public int capacity() {
        double social = memory.personality().getSocial();
        return FEWEST_PEOPLE + (int) Math.round(EXTRA_PEOPLE * (Double.isFinite(social) ? clamp(social) : 0.5));
    }

    /**
     * @return How many people the bot knows.
     */
    public int size() {
        return people.size();
    }

    @Override
    public String key() {
        return "people";
    }

    @Override
    public JsonElement save() {
        // Fading has no memory of its own, so the faded strengths and one shared time say everything.
        long now = memory.now();
        JsonArray known = new JsonArray();
        for (Person person : people.values()) {
            double grudge = grudge(person, now);
            double liking = liking(person, now);
            if (Math.max(grudge, liking) < FORGOTTEN && !person.pkDeathMessageSent) {
                continue;
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("name", person.name);
            if (grudge >= FORGOTTEN) {
                entry.addProperty("grudge", rounded(grudge));
                if (person.deep) {
                    entry.addProperty("deep", true);
                }
                if (person.hearsay) {
                    entry.addProperty("hearsay", true);
                }
            }
            if (liking >= FORGOTTEN) {
                entry.addProperty("liking", rounded(liking));
            }
            if (person.last != null) {
                entry.addProperty("last", person.last.name());
                entry.addProperty("last_at", person.lastAt);
            }
            if (person.talkedAt >= 0) {
                entry.addProperty("talked_at", person.talkedAt);
            }
            if (person.pkDeathMessageSent) {
                entry.addProperty("pk_death_pm", true);
            }
            known.add(entry);
        }
        JsonObject data = new JsonObject();
        data.addProperty("as_of", now);
        data.add("known", known);
        return data;
    }

    @Override
    public void load(JsonElement data) {
        clear();
        if (data == null || !data.isJsonObject()) {
            return;
        }
        JsonObject root = data.getAsJsonObject();
        JsonElement known = root.get("known");
        if (known == null || !known.isJsonArray()) {
            return;
        }
        long now = memory.now();
        long asOf = (long) number(root, "as_of", now);
        for (JsonElement element : known.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject entry = element.getAsJsonObject();
            String name = text(entry, "name");
            if (name == null || name.isEmpty()) {
                continue;
            }
            double grudge = clamp(number(entry, "grudge", 0.0));
            double liking = clamp(number(entry, "liking", 0.0));
            boolean pkDeathMessageSent = flag(entry, "pk_death_pm");
            if (Math.max(grudge, liking) < FORGOTTEN && !pkDeathMessageSent) {
                continue;
            }
            Person person = new Person(name);
            person.grudge = grudge;
            person.grudgeAt = asOf;
            person.liking = liking;
            person.likingAt = asOf;
            person.deep = entry.has("deep") && entry.get("deep").isJsonPrimitive() && entry.get("deep").getAsBoolean();
            person.hearsay = flag(entry, "hearsay");
            person.talkedAt = (long) number(entry, "talked_at", -1.0);
            person.last = event(text(entry, "last"));
            person.lastAt = (long) number(entry, "last_at", 0.0);
            person.pkDeathMessageSent = pkDeathMessageSent;
            people.put(name, person);
        }
        int capacity = capacity();
        while (people.size() > capacity) {
            people.remove(weakest(now).name);
        }
    }

    @Override
    public void clear() {
        people.clear();
    }

    @Override
    public List<String> describe() {
        long now = memory.now();
        List<String> lines = new ArrayList<>();
        lines.add("People: " + people.size() + " of " + capacity());
        people.values().stream()
                .sorted(Comparator.comparingDouble((Person person) -> weight(person, now)).reversed())
                .forEach(person -> {
                    StringBuilder line = new StringBuilder(person.name).append(": feeling ")
                            .append(rounded(feeling(person, now)));
                    double grudge = grudge(person, now);
                    if (grudge >= FORGOTTEN) {
                        line.append(person.deep ? ", deep grudge " : ", grudge ").append(rounded(grudge));
                    }
                    double liking = liking(person, now);
                    if (liking >= FORGOTTEN) {
                        line.append(", liking ").append(rounded(liking));
                    }
                    if (person.last != null) {
                        line.append(", ").append(person.last).append(' ')
                                .append(Math.max(0, now - person.lastAt) / hours(1)).append(" h ago");
                    }
                    lines.add(line.toString());
                });
        return lines;
    }

    /**
     * Finds a person, making room for them first if they are new.
     *
     * @param username Their username.
     * @return The person, or {@code null} if there is no name to hold them under.
     */
    private Person person(String username) {
        if (username == null || username.isEmpty()) {
            return null;
        }
        Person known = people.get(username);
        if (known != null) {
            return known;
        }
        long now = memory.now();
        people.values().removeIf(person -> weight(person, now) < FORGOTTEN && !person.pkDeathMessageSent);
        if (people.size() >= capacity()) {
            people.remove(weakest(now).name);
        }
        Person person = new Person(username);
        people.put(username, person);
        return person;
    }

    /**
     * @return The person the bot feels least about.
     */
    private Person weakest(long now) {
        Person weakest = null;
        double least = Double.MAX_VALUE;
        for (Person person : people.values()) {
            double weight = weight(person, now);
            if (weight < least) {
                least = weight;
                weakest = person;
            }
        }
        return weakest;
    }

    /**
     * @return How much the bot still feels about a person, either way.
     */
    private double weight(Person person, long now) {
        return Math.max(grudge(person, now), liking(person, now));
    }

    private double feeling(Person person, long now) {
        return clamp(NEUTRAL + liking(person, now) - grudge(person, now));
    }

    /**
     * @return A person's liking after halving once for every half-life since it was set.
     */
    private double liking(Person person, long now) {
        return person.liking <= 0.0 ? 0.0 :
                person.liking * Math.pow(0.5, Math.max(0, now - person.likingAt) / (double) LIKING_HALF_LIFE);
    }

    /**
     * @return A person's grudge after halving once for every half-life since it was set.
     */
    private double grudge(Person person, long now) {
        if (person.grudge <= 0.0) {
            return 0.0;
        }
        double kindness = memory.personality().getKindness();
        double patience = 1.4 - 0.8 * (Double.isFinite(kindness) ? clamp(kindness) : 0.5);
        double halfLife = (person.deep ? DEEP_GRUDGE_HALF_LIFE : GRUDGE_HALF_LIFE) * patience;
        return person.grudge * Math.pow(0.5, Math.max(0, now - person.grudgeAt) / halfLife);
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double rounded(double value) {
        return Math.round(value * 1_000.0) / 1_000.0;
    }

    private static long hours(long hours) {
        return hours * 3_600_000L;
    }

    private static double number(JsonObject entry, String key, double otherwise) {
        JsonElement value = entry.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return otherwise;
        }
        double number = value.getAsDouble();
        return Double.isFinite(number) ? number : otherwise;
    }

    private static boolean flag(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    private static String text(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() ? null :
                value.getAsString();
    }

    private static Event event(String name) {
        if (name != null) {
            for (Event event : Event.values()) {
                if (event.name().equals(name)) {
                    return event;
                }
            }
        }
        return null;
    }
}
