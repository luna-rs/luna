package io.luna.game.model.mob.bot.memory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.luna.game.model.mob.Skill;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Remembers one recently used supply basket per skill. Each basket carries an immediate working minimum and
 * a stock target for repeat work. The combined item index is rebuilt only when a basket changes or expires.
 *
 * @author lare96
 */
public final class BotSupplyMemory implements BotMemoryPart {

    public static final int MAX_STOCK = Integer.MAX_VALUE;
    private static final int MAX_INPUTS = 32;
    private static final long MAX_AGE = 5 * 24 * 60 * 60_000L;

    /**
     * Two total ownership levels in native units.
     *
     * @author lare96
     */
    public record Stock(int minimum, int target) {

        public Stock {
            if (minimum < 1 || target < minimum || target > MAX_STOCK) {
                throw new IllegalArgumentException("Invalid supply quantity.");
            }
        }

        private Stock combine(Stock other) {
            return new Stock(Math.max(minimum, other.minimum), Math.max(target, other.target));
        }
    }

    /**
     * The training state that justified one complete working basket.
     *
     * @author lare96
     */
    public record Plan(int skill, int level, int aimTarget, long expiresAt, Map<Integer, Stock> items) { }

    private final BotMemory memory;
    private final Map<Integer, Plan> plans = new HashMap<>();
    private Map<Integer, Stock> indexed = Map.of();
    private long nextExpiry = Long.MAX_VALUE;

    BotSupplyMemory(BotMemory memory) {
        this.memory = memory;
    }

    /**
     * Replaces the skill's basket as a unit, including materials a new recipe no longer uses.
     */
    public void remember(int skill, int level, int aimTarget, Map<Integer, Stock> items, long duration) {
        if (!validSkill(skill, level, aimTarget) || !validItems(items) || duration <= 0 || duration > MAX_AGE) {
            throw new IllegalArgumentException("Invalid skilling supply plan.");
        }
        long now = memory.realTime();
        plans.put(skill, new Plan(skill, level, aimTarget, now + duration, Map.copyOf(items)));
        rebuild(now);
    }

    /**
     * Clears a basket when the skill changes to work that has no consumable supplies.
     */
    public void forget(int skill) {
        if (plans.remove(skill) != null) rebuild(memory.realTime());
    }

    /**
     * Drops baskets whose original training state has changed.
     */
    public void review(Predicate<Plan> keep) {
        long now = memory.realTime();
        if (plans.values().removeIf(plan -> plan.expiresAt <= now || !keep.test(plan))) rebuild(now);
    }

    /**
     * Uses the largest shared requirement when several skills can draw on the same physical stock.
     */
    public Map<Integer, Stock> stock(long now) {
        if (now >= nextExpiry) rebuild(now);
        return indexed;
    }

    /**
     * Copies the unexpired baskets, ordered by skill. Nothing is changed or removed. Game thread only.
     */
    public List<Plan> plans() {
        long now = memory.realTime();
        return plans.values().stream().filter(plan -> plan.expiresAt > now)
                .sorted(Comparator.comparingInt(Plan::skill)).toList();
    }

    private void rebuild(long now) {
        plans.values().removeIf(plan -> plan.expiresAt <= now);
        var stock = new HashMap<Integer, Stock>();
        nextExpiry = Long.MAX_VALUE;
        for (Plan plan : plans.values()) {
            nextExpiry = Math.min(nextExpiry, plan.expiresAt);
            plan.items.forEach((id, amount) -> stock.merge(id, amount, Stock::combine));
        }
        indexed = Map.copyOf(stock);
    }

    private static boolean validSkill(int skill, int level, int aimTarget) {
        return skill >= 0 && skill < Skill.NAMES.size() && level >= 1 && level <= 99 &&
                aimTarget >= 0 && aimTarget <= 99;
    }

    private static boolean validItems(Map<Integer, Stock> items) {
        return !items.isEmpty() && items.size() <= MAX_INPUTS &&
                items.keySet().stream().allMatch(id -> id > 0 && id <= 65535 && id != 995);
    }

    @Override
    public String key() {
        return "supplies";
    }

    @Override
    public JsonElement save() {
        stock(memory.realTime());
        var data = new JsonObject();
        for (Plan plan : plans.values()) {
            var entry = new JsonObject();
            entry.addProperty("level", plan.level);
            entry.addProperty("aim", plan.aimTarget);
            entry.addProperty("expires", plan.expiresAt);
            var materials = new JsonObject();
            plan.items.forEach((id, stock) -> {
                var amount = new JsonObject();
                amount.addProperty("min", stock.minimum);
                amount.addProperty("target", stock.target);
                materials.add(id.toString(), amount);
            });
            entry.add("items", materials);
            data.add(Integer.toString(plan.skill), entry);
        }
        return data;
    }

    @Override
    public void load(JsonElement data) {
        clear();
        if (!data.isJsonObject()) return;
        long now = memory.realTime();
        for (int skill : Skill.IDS) {
            var value = data.getAsJsonObject().get(Integer.toString(skill));
            if (value == null || !value.isJsonObject()) continue;
            try {
                var entry = value.getAsJsonObject();
                int level = entry.get("level").getAsInt();
                int aim = entry.get("aim").getAsInt();
                long expires = entry.get("expires").getAsLong();
                var items = entry.getAsJsonObject("items");
                if (!validSkill(skill, level, aim) || expires <= now || expires > now + MAX_AGE ||
                        items.size() > MAX_INPUTS) continue;
                var basket = new HashMap<Integer, Stock>();
                for (var row : items.entrySet()) {
                    var amount = row.getValue().getAsJsonObject();
                    basket.put(Integer.parseInt(row.getKey()), new Stock(amount.get("min").getAsInt(),
                            amount.get("target").getAsInt()));
                }
                if (validItems(basket)) plans.put(skill, new Plan(skill, level, aim, expires, Map.copyOf(basket)));
            } catch (IllegalArgumentException | IllegalStateException | NullPointerException |
                     UnsupportedOperationException ignored) {
                // A malformed basket cannot create demand or prevent the rest of the bot from loading.
            }
        }
        rebuild(now);
    }

    @Override
    public void clear() {
        plans.clear();
        indexed = Map.of();
        nextExpiry = Long.MAX_VALUE;
    }

    @Override
    public List<String> describe() {
        return List.of("Supply plans: " + stock(memory.realTime()).size() + " materials across " + plans.size() + " skills.");
    }
}
