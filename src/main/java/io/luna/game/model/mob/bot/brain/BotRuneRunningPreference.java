package io.luna.game.model.mob.bot.brain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import game.skill.runecrafting.enterAltar.Altar;
import io.luna.game.model.mob.PlayerCredentials;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Persists a new account's introductory rune-running allowance and optional profit-session cooldown.
 * Native online playtime owns the allowance; restored profiles begin without a checkpoint so offline time
 * cannot consume it. Legacy accounts receive no introductory allowance.
 *
 * @author lare96
 */
public final class BotRuneRunningPreference {
    /**
     * Maximum introductory allowance, measured in online milliseconds.
     */
    public static final long MAX_MILLIS = 3L * 60 * 60 * 1000;

    /**
     * Online time still allocated to introductory rune running.
     */
    private long remainingMillis;
    /**
     * Earliest wall-clock time at which another optional profit session may be considered.
     */
    private long sessionAfter;
    /**
     * Native online-playtime checkpoint; a loaded profile starts without one.
     */
    private transient long playtimeCheckpoint = -1;

    /**
     * Completed paid deliveries by canonical employer username, independent of the current session.
     */
    private final Map<String, Employer> employers = new LinkedHashMap<>();

    /**
     * The completed delivery count and most recent altar.
     *
     * @author lare96
     */
    private record Employer(int paidRuns, Altar lastAltar) { }

    /**
     * Creates a bounded allowance. Zero represents an ordinary or completed account.
     */
    public BotRuneRunningPreference(long remainingMillis) {
        this.remainingMillis = Math.clamp(remainingMillis, 0, MAX_MILLIS);
    }

    /**
     * Whether a one-off introductory allowance remains available.
     */
    public boolean isIntroductory() {
        return remainingMillis > 0;
    }

    /**
     * Accounts for online time once per bot tick. Backwards checkpoints rebase without consuming time.
     */
    public void advance(long onlineMillis) {
        advance(onlineMillis, true);
    }

    /**
     * Counts only time spent in a running session, preserving the allowance while no host is available.
     */
    public void advance(long onlineMillis, boolean working) {
        if (!working) {
            playtimeCheckpoint = -1;
            return;
        }
        if (playtimeCheckpoint >= 0 && onlineMillis >= playtimeCheckpoint) {
            remainingMillis = Math.max(0, remainingMillis - (onlineMillis - playtimeCheckpoint));
        }
        playtimeCheckpoint = onlineMillis;
    }

    /**
     * Transfers a legacy scavenging introduction once without renewing an existing runner's cooldown.
     */
    public void inheritIntroduction(long unusedMillis) {
        remainingMillis = Math.max(remainingMillis, Math.clamp(unusedMillis, 0, MAX_MILLIS));
    }

    /**
     * Ends introductory participation without changing the account's skills or permanent identity.
     */
    public void completeIntroduction() {
        remainingMillis = 0;
    }

    /**
     * Checks the saved session cooldown without consuming it during activity selection.
     */
    public boolean canStartSession(long now) {
        return now >= sessionAfter;
    }

    /**
     * Starts a cooldown before optional session dispatch, including failed or interrupted attempts.
     */
    public boolean trySession(long now, long cooldownMillis) {
        if (!canStartSession(now)) return false;
        long cooldown = Math.max(0, cooldownMillis);
        sessionAfter = now > Long.MAX_VALUE - cooldown ? Long.MAX_VALUE : now + cooldown;
        return true;
    }

    /**
     * Records one completed, paid delivery after native trade settlement.
     */
    public void recordPaidRun(String employerName, Altar altar) {
        String name = canonicalEmployer(employerName);
        if (name == null) return;
        Employer previous = employers.get(name);
        int count = previous == null ? 1 : previous.paidRuns();
        if (previous != null && count < Integer.MAX_VALUE) count++;
        employers.put(name, new Employer(count, altar));
    }

    /**
     * Returns the number of completed, paid deliveries for this account.
     */
    public int paidRunsFor(String employerName) {
        Employer employer = employers.get(canonicalEmployer(employerName));
        return employer == null ? 0 : employer.paidRuns();
    }

    /**
     * A repeat employer has paid for at least three completed deliveries.
     */
    public boolean isRepeatEmployer(String employerName) {
        return paidRunsFor(employerName) >= 3;
    }

    /**
     * Returns the last successfully serviced altar, if known.
     */
    public Altar lastPaidAltar(String employerName) {
        Employer employer = employers.get(canonicalEmployer(employerName));
        return employer == null ? null : employer.lastAltar();
    }

    private static String canonicalEmployer(String name) {
        return PlayerCredentials.canonicalUsername(name.toLowerCase(Locale.ROOT).trim()).orElse(null);
    }

    /**
     * Saves durable progress while leaving native player playtime as the clock authority.
     */
    public JsonObject save() {
        JsonObject data = new JsonObject();
        data.addProperty("remainingMillis", remainingMillis);
        data.addProperty("sessionAfter", sessionAfter);
        JsonObject savedEmployers = new JsonObject();
        employers.forEach((name, employer) -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("paidRuns", employer.paidRuns());
            entry.addProperty("lastAltar", employer.lastAltar().name());
            savedEmployers.add(name, entry);
        });
        data.add("employers", savedEmployers);
        return data;
    }

    /**
     * Restores bounded progress without generating an allowance when saved fields are absent.
     */
    public static BotRuneRunningPreference load(JsonObject data) {
        BotRuneRunningPreference preference = new BotRuneRunningPreference(
                data.has("remainingMillis") ? data.get("remainingMillis").getAsLong() : 0);
        preference.sessionAfter = data.has("sessionAfter") ? Math.max(0, data.get("sessionAfter").getAsLong()) : 0;
        JsonElement savedEmployers = data.get("employers");
        if (savedEmployers != null && savedEmployers.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : savedEmployers.getAsJsonObject().entrySet()) {
                String name = canonicalEmployer(entry.getKey());
                if (name == null || !entry.getValue().isJsonObject()) continue;
                JsonObject employer = entry.getValue().getAsJsonObject();
                if (!employer.has("paidRuns") || !employer.has("lastAltar")) continue;
                try {
                    int count = employer.get("paidRuns").getAsInt();
                    Altar altar = Altar.valueOf(employer.get("lastAltar").getAsString());
                    if (count > 0) preference.employers.merge(name, new Employer(count, altar),
                            (first, second) -> first.paidRuns() >= second.paidRuns() ? first : second);
                } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException ignored) {
                    // A malformed employer record should not prevent the rest of the profile from loading.
                }
            }
        }
        return preference;
    }
}
