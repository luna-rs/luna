package io.luna.game.persistence;

import api.bot.action.trading.BotTradeIntentions;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import io.luna.Luna;
import io.luna.game.GameService;
import io.luna.game.GameSettings.PasswordStrength;
import io.luna.game.LogoutService;
import io.luna.game.model.Position;
import io.luna.game.model.item.IndexedItem;
import io.luna.game.model.item.WeightListener;
import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.PlayerAggressionTolerance;
import io.luna.game.model.mob.PlayerPrivacy;
import io.luna.game.model.mob.PlayerRights;
import io.luna.game.model.mob.Skill;
import io.luna.game.model.mob.Spellbook;
import io.luna.game.model.mob.attr.Attribute;
import io.luna.game.model.mob.bot.Bot;
import io.luna.game.model.mob.bot.brain.BotPersonality;
import io.luna.game.model.mob.bot.script.BotScriptSnapshot;
import io.luna.game.model.mob.combat.CombatSpell;
import io.luna.game.model.mob.combat.CombatStance;
import io.luna.game.model.mob.combat.CombatStyle;

import java.lang.reflect.Type;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A model acting as a proxy for {@link Player} save data. It primarily ensures thread safety for interactions between
 * {@link GameService} and {@link LogoutService}. All fields in this class intended for serialization should be public.
 *
 * @author lare96
 */
public class PlayerData {

    /**
     * Reads compact style lists and the earlier weapon-to-style format.
     *
     * @author lare96
     */
    private static final class CombatStylesReader implements JsonDeserializer<Set<CombatStyle>> {
        @Override
        public Set<CombatStyle> deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            Iterable<JsonElement> choices;
            if (json.isJsonObject()) {
                choices = json.getAsJsonObject().asMap().values();
            } else if (json.isJsonArray()) {
                choices = json.getAsJsonArray();
            } else {
                return null;
            }
            EnumSet<CombatStyle> styles = EnumSet.noneOf(CombatStyle.class);
            for (JsonElement choice : choices) {
                if (choice.isJsonPrimitive() && choice.getAsJsonPrimitive().isString()) {
                    CombatStyle style = context.deserialize(choice, CombatStyle.class);
                    if (style != null) {
                        styles.add(style);
                    }
                }
            }
            return styles;
        }
    }

    /* This should be avoided this unless necessary and attributes used instead. But if you wish to save player data
       the 'old' way simply declare a field then add it to the 'save' and 'load' functions. */
    public int databaseId;
    public volatile String password;
    public long lastPasswordChangeAt;
    public Position position;
    public PlayerRights rights;
    @SerializedName(value = "last_ip_hash", alternate = "lastIpHash")
    public String lastIpHash;

    /**
     * The raw address from a legacy save, kept available for offline moderation until migration.
     */
    @SerializedName(value = "last_ip", alternate = "lastIp")
    private String lastIp;

    public Instant logoutTime;
    public int[] appearance;
    public List<IndexedItem> inventory;
    public List<IndexedItem> bank;
    public List<IndexedItem> equipment;
    public Skill[] skills;
    public List<Long> friends;
    public List<Long> ignores;
    public Instant unbanInstant;
    public Instant unmuteInstant;
    public double runEnergy;
    public double weight;
    public Spellbook spellbook;
    public Duration timePlayed;
    public Instant createdAt;
    public PlayerPrivacy privacyOptions;
    public Map<String, Integer> varps;
    public Map<String, Object> attributes;
    public JsonArray potions;
    public CombatStance lastCombatStance;
    @JsonAdapter(CombatStylesReader.class)
    public Set<CombatStyle> combatStyles;
    public int specialAttackEnergy;
    public int poisonSeverity;
    public int teleBlock;
    public CombatSpell autocast;
    public boolean autocasting;
    public PlayerAggressionTolerance tolerance;

    // Bot-specific attributes.
    public List<BotScriptSnapshot> scripts;
    public BotPersonality personality;
    public JsonObject preferences;
    public JsonObject memory;
    public transient Boolean isBot; // We use boxed version to ensure its set by save()/load()

    /**
     * The username of the player this data belongs to.
     */
    private transient final String username;

    /**
     * Hands out snapshot sequence numbers, so the newer of two snapshots can be told apart.
     */
    private static final AtomicLong SEQUENCE = new AtomicLong();

    /**
     * When this snapshot was taken, relative to every other snapshot. Data loaded from storage has {@code 0}.
     */
    private transient long sequence;

    /**
     * Creates a new {@link PlayerData}.
     *
     * @param username The username of the player this data belongs to.
     */
    public PlayerData(String username) {
        this.username = username;
        sequence = SEQUENCE.incrementAndGet();
    }

    /**
     * Sets a persistent attribute on a prepared snapshot before installing it on the live player.
     */
    public <T> void setAttribute(Attribute<T> attribute, T value) {
        attributes.put(attribute.getPersistenceKey() + "@" + attribute.getValueType().getName(), value);
    }

    /**
     * Loads {@code player}'s data from this model.
     * Bot identity is restored before queued scripts, whose constructors may cache personality or preference choices.
     */
    public void load(Player player) {
        player.getAttributes().load(BankPinCredential.migrateLegacy(player.getUsernameHash(), attributes));
        player.setDatabaseId(databaseId);
        player.setHashedPassword(password);
        player.setLastPasswordChangeAt(lastPasswordChangeAt);
        player.setPosition(position);
        player.setRights(rights);
        player.getAppearance().setValues(appearance);
        player.getInventory().load(inventory);
        player.getBank().load(bank);
        player.getEquipment().load(equipment);
        player.getSkills().set(skills);
        player.getFriends().addAll(friends);
        player.getIgnores().addAll(ignores);
        player.setUnbanInstant(unbanInstant);
        player.setUnmuteInstant(unmuteInstant);
        player.setRunEnergy(runEnergy, true);
        player.setWeight(WeightListener.totalWeight(player), true);
        player.getVarpManager().fromMap(varps);
        player.updateSpellbook(spellbook, false);
        player.setTimePlayed(timePlayed);
        player.setCreatedAt(createdAt);
        player.setPrivacyOptions(privacyOptions);
        player.getCombat().getWeapon().restoreStyles(combatStyles);
        player.getCombat().getWeapon().refreshWeapon(lastCombatStance);
        player.getCombat().getSpecialBar().setEnergy(specialAttackEnergy);
        player.getCombat().getMagic().setAutocastSpell(autocast, false);
        player.getCombat().getMagic().setAutocasting(autocasting);
        player.getTolerance().load(tolerance);
        if (player.isBot()) {
            Bot bot = (Bot) player;
            bot.setPersonality(personality);
            bot.getMemory().load(memory);
            bot.getPreferences().load(preferences);
            bot.getScriptStack().load(scripts);
            BotTradeIntentions.INSTANCE.restoreActiveAcquisition(bot);
            isBot = true;
        } else {
            isBot = false;
        }
    }

    /**
     * Saves {@code player}'s data to this model.
     */
    public PlayerData save(Player player) {
        String hashedPw = player.getHashedPassword();
        if (hashedPw == null) {
            if (!player.isBot() && Luna.settings().game().passwordStrength() != PasswordStrength.NONE) {
                throw new IllegalStateException("Prepare the account password hash before creating save data.");
            }
            password = "password";
        } else {
            // We have a hashed password, use it.
            password = hashedPw;
        }
        lastPasswordChangeAt = player.getLastPasswordChangeAt();

        databaseId = player.getDatabaseId();
        // Private space is recycled and is not restored with this save. Recovery must not run activity cleanup.
        position = player.getDynamicMap() == null ? player.getControllers().getPrimary().getPersistencePosition() :
                player.getDynamicMap().getRecoveryPosition(player);
        rights = player.getRights();
        lastIpHash = player.getClient().getIpAddressHash();
        logoutTime = Instant.now();
        appearance = player.getAppearance().toArray();
        inventory = player.getInventory().save();
        bank = player.getBank().save();
        equipment = player.getEquipment().save();
        skills = player.getSkills().toArray();
        friends = new ArrayList<>(player.getFriends());
        ignores = new ArrayList<>(player.getIgnores());
        unbanInstant = player.getUnbanInstant();
        unmuteInstant = player.getUnmuteInstant();
        runEnergy = player.getRunEnergy();
        weight = player.getWeight();
        varps = player.getVarpManager().toMap();
        spellbook = player.getSpellbook();
        timePlayed = player.getTimePlayed();
        createdAt = player.getCreatedAt();
        privacyOptions = player.getPrivacyOptions();
        lastCombatStance = player.getCombat().getWeapon().getStyleDef().getStance();
        combatStyles = player.getCombat().getWeapon().saveStyles();
        specialAttackEnergy = player.getCombat().getSpecialBar().getEnergy();
        autocast = player.getCombat().getMagic().getAutocastSpell().getSpell();
        autocasting = player.getCombat().getMagic().isAutocasting();
        tolerance = player.getTolerance();
        if (player.isBot()) {
            Bot bot = (Bot) player;
            scripts = bot.getScriptStack().save();
            personality = bot.getPersonality();
            preferences = bot.getPreferences().save();
            memory = bot.getMemory().save();
            isBot = true;
        } else {
            isBot = false;
        }
        // Write live status effects into their attribute before copying the attributes.
        player.getStatus().save();
        attributes = player.getAttributes().save();
        return this;
    }

    /**
     * @return The username of the player this data belongs to.
     */
    public String getUsername() {
        return username;
    }

    /**
     * @return The old saved address, if the migration has not converted this account.
     */
    public String getLegacyLastIp() {
        return lastIp;
    }

    /**
     * @return When this snapshot was taken, relative to every other snapshot.
     */
    long getSequence() {
        return sequence;
    }

    /**
     * Marks this data as the newest snapshot of its player.
     */
    void restamp() {
        sequence = SEQUENCE.incrementAndGet();
    }

    /**
     * @return {@code true} if the underlying player is banned.
     */
    public boolean isBanned() {
        return unbanInstant != null && !Instant.now().isAfter(unbanInstant);
    }
}
