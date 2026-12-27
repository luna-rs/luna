package io.luna.game.model.mob.bot.memory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Personal, fading evidence about prices, successful exchanges and unsuccessful market exposure.
 * The market remains the authority for items, coins and execution history.
 *
 * @author lare96
 */
public final class BotMarketMemory implements BotMemoryPart {

    private static final long DAY = 86_400_000L;
    private static final long FAILURE_LIFETIME = 7 * DAY;
    private static final long TRADE_LIFETIME = 30 * DAY;
    // Enough to remember every simultaneous offer, without unbounded growth from cancelled listings.
    private static final int MAX_EXPOSURES = 32;
    private static final int MAX_EXPOSURE_LENGTH = 96;
    private static final Gson JSON = new Gson();
    private final BotMemory memory;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private String stream = "";
    private long sequence;

    private static final class Entry {
        double failures;
        long failureAt;
        LinkedHashSet<String> exposures;
        double trades;
        double units;
        double coins;
        long tradeAt;

        /**
         * Records each listing once per fill. Direct trade visits have no listing ID and use only the cooldown.
         */
        boolean rememberExposure(String exposure) {
            if (exposure == null) return true;
            if (exposure.length() > MAX_EXPOSURE_LENGTH) return false;
            if (exposures == null) exposures = new LinkedHashSet<>();
            if (!exposures.add(exposure)) return false;
            if (exposures.size() > MAX_EXPOSURES) exposures.removeFirst();
            return true;
        }
    }

    BotMarketMemory(BotMemory memory) {
        this.memory = memory;
    }

    private int capacity() {
        return 32 + (int) (96 * Math.clamp(memory.personality().getIntelligence(), 0.0, 1.0));
    }

    private static String key(int id, boolean buying) {
        return id + (buying ? ":b" : ":s");
    }

    private static double decay(double value, long at, long now, long halfLife, long lifetime) {
        return at <= 0 || now < at || now - at >= lifetime ? 0.0 :
                value * Math.pow(0.5, (double) (now - at) / halfLife);
    }

    private Entry entry(int id, boolean buying) {
        var name = key(id, buying);
        var result = entries.remove(name);
        if (result == null) result = new Entry();
        entries.put(name, result);
        while (entries.size() > capacity()) entries.remove(entries.keySet().iterator().next());
        return result;
    }

    public void unsuccessful(int id, boolean buying, String exposure) {
        if (id <= 0 || id > 65535) return;
        long now = memory.realTime();
        var value = entry(id, buying);
        if (value.failureAt > 0 && now - value.failureAt < 600_000L) return;
        if (!value.rememberExposure(exposure)) return;
        value.failures = Math.min(4.0, decay(value.failures, value.failureAt, now, DAY, FAILURE_LIFETIME) + 1.0);
        value.failureAt = now;
    }

    public void completed(int id, boolean buying) {
        var value = entries.get(key(id, buying));
        if (value != null) {
            value.failures = 0;
            value.failureAt = 0;
            value.exposures = null;
        }
    }

    public long quote(int id, boolean buying, long price, long minimum, long maximum) {
        var value = entries.get(key(id, buying));
        double failure = value == null ? 0.0 : decay(value.failures, value.failureAt,
                memory.realTime(), DAY, FAILURE_LIFETIME);
        long base = Math.max(1L, price);
        long adjustment = (long) (base * Math.min(0.20, failure * 0.05));
        long adjusted = buying ? (adjustment > Long.MAX_VALUE - base ? Long.MAX_VALUE : base + adjustment) : base - adjustment;
        return buying ? Math.clamp(adjusted, 1L, Math.max(1L, maximum)) : Math.max(Math.max(1L, minimum), adjusted);
    }

    /**
     * Observes real exchanged quantities, with older market experience losing weight over time.
     */
    public void traded(int id, boolean buying, int quantity, long coins, long at) {
        long now = memory.realTime();
        if (id <= 0 || id > 65535 || quantity <= 0 || coins <= 0 || at <= 0 || at > now || now - at >= TRADE_LIFETIME) return;
        var value = entry(id, buying);
        double weight = Math.pow(0.5, (double) (now - at) / (7 * DAY));
        value.trades = decay(value.trades, value.tradeAt, now, 7 * DAY, TRADE_LIFETIME) + weight;
        value.units = decay(value.units, value.tradeAt, now, 7 * DAY, TRADE_LIFETIME) + quantity * weight;
        value.coins = decay(value.coins, value.tradeAt, now, 7 * DAY, TRADE_LIFETIME) + coins * weight;
        value.tradeAt = now;
        if (at >= value.failureAt) completed(id, buying);
    }

    /**
     * A recent sale reference from this account's own executed trades, or zero if none remains.
     */
    public long salePrice(int id) {
        var value = entries.get(key(id, false));
        if (value == null || decay(value.trades, value.tradeAt, memory.realTime(), 7 * DAY, TRADE_LIFETIME) < 0.25 || value.units <= 0) return 0L;
        return Math.max(1L, (long) (value.coins / value.units));
    }

    public int learnedSaleQuantity(int id) {
        var value = entries.get(key(id, false));
        if (value == null) return 0;
        return (int) Math.min(Integer.MAX_VALUE, decay(value.units, value.tradeAt,
                memory.realTime(), 7 * DAY, TRADE_LIFETIME));
    }

    public String stream() { return stream; }
    public long sequence() { return sequence; }

    public void advance(String marketStream, long marketSequence) {
        if (!stream.equals(marketStream) || marketSequence > sequence) {
            stream = marketStream;
            sequence = marketSequence;
        }
    }

    @Override
    public String key() { return "market"; }

    @Override
    public JsonElement save() {
        var root = new JsonObject();
        root.addProperty("stream", stream);
        root.addProperty("sequence", sequence);
        var data = new JsonObject();
        long now = memory.realTime();
        entries.forEach((key, value) -> {
            if (decay(value.failures, value.failureAt, now, DAY, FAILURE_LIFETIME) > 0 ||
                    decay(value.trades, value.tradeAt, now, 7 * DAY, TRADE_LIFETIME) > 0) data.add(key, JSON.toJsonTree(value));
        });
        root.add("items", data);
        return root;
    }

    @Override
    public void load(JsonElement data) {
        clear();
        if (!data.isJsonObject()) return;
        var root = data.getAsJsonObject();
        try {
            var value = root.get("stream");
            if (value != null && value.getAsString().length() <= 36) stream = value.getAsString();
            if (root.has("sequence")) sequence = Math.max(0, root.get("sequence").getAsLong());
        } catch (RuntimeException ignored) {
            stream = "";
            sequence = 0;
        }
        if (!root.has("items") || !root.get("items").isJsonObject()) return;
        for (var row : root.getAsJsonObject("items").entrySet()) {
            try {
                if (!row.getKey().matches("[1-9][0-9]{0,4}:[bs]")) continue;
                var value = JSON.fromJson(row.getValue(), Entry.class);
                if (value == null || !Double.isFinite(value.failures) || !Double.isFinite(value.trades) ||
                        !Double.isFinite(value.units) || !Double.isFinite(value.coins) || value.failures < 0 ||
                        value.failures > 4 || value.trades < 0 || value.units < 0 || value.coins < 0 ||
                        value.exposures != null && (value.exposures.size() > MAX_EXPOSURES ||
                                value.exposures.stream().anyMatch(id -> id == null || id.length() > MAX_EXPOSURE_LENGTH))) continue;
                // Older saves stored only the last counted listing.
                var last = row.getValue().getAsJsonObject().get("exposure");
                if (value.exposures == null && last != null && !last.isJsonNull() &&
                        !value.rememberExposure(last.getAsString())) continue;
                entries.put(row.getKey(), value);
                if (entries.size() >= capacity()) break;
            } catch (RuntimeException ignored) {
                // An invalid saved entry cannot discard the remaining history.
            }
        }
    }

    @Override
    public void clear() {
        entries.clear();
        stream = "";
        sequence = 0;
    }

    @Override
    public List<String> describe() {
        var lines = new ArrayList<String>();
        entries.forEach((key, value) -> lines.add(key + " executions=" + Math.round(value.trades) +
                " units=" + Math.round(value.units) + " failed exposure=" + Math.round(value.failures)));
        return lines;
    }
}
