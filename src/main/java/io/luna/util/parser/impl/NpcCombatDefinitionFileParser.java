package io.luna.util.parser.impl;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.luna.game.model.def.NpcCombatDefinition;
import io.luna.game.model.def.NpcCombatMovement;
import io.luna.game.model.mob.NpcAggressionProfile;
import io.luna.game.model.mob.NpcAggressionProfile.NpcAggressionPolicy;
import io.luna.util.GsonUtils;
import io.luna.util.parser.JsonFileParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Paths;

import static org.apache.logging.log4j.util.Unbox.box;

/**
 * A {@link JsonFileParser} implementation that reads NPC combat definitions.
 *
 * @author lare96
 */
public final class NpcCombatDefinitionFileParser extends JsonFileParser<NpcCombatDefinition> {

    /**
     * The logger.
     */
    private static final Logger logger = LogManager.getLogger();

    /**
     * Creates a new {@link NpcCombatDefinitionFileParser}.
     */
    public NpcCombatDefinitionFileParser() {
        super(Paths.get("data", "game", "def", "npcs", "npc_combat.jsonc"));
    }

    @Override
    public NpcCombatDefinition convert(JsonObject token) {
        boolean imported = token.has("old_school_id");
        int id = ImportedNpcs.idOf(token);
        int respawnTicks = token.get("respawn_ticks").getAsInt();
        NpcAggressionProfile aggression = readProfile(token.get("aggression"));
        boolean poisonous = token.get("poisonous").getAsBoolean();
        int poisonSeverity = token.has("poison_severity") ? token.get("poison_severity").getAsInt() : 0;
        boolean immunePoison = token.get("immune_poison").getAsBoolean();
        int hitpoints = token.get("hitpoints").getAsInt();
        int maximumHit = token.get("maximum_hit").getAsInt();
        int attackSpeed = token.get("attack_speed").getAsInt();
        int attackAnimation = readAnimation(token, "attack_animation", imported);
        int defenceAnimation = readAnimation(token, "defence_animation", imported);
        int deathAnimation = readAnimation(token, "death_animation", imported);
        int attackBonus = token.get("attack_bonus").getAsInt();
        int magicBonus = token.get("magic_bonus").getAsInt();
        int rangedBonus = token.get("ranged_bonus").getAsInt();
        int[] skills = GsonUtils.getAsType(token.get("skills"), int[].class);
        int[] bonuses = GsonUtils.getAsType(token.get("bonuses"), int[].class);
        String attackOption = token.has("attack_option") ? token.get("attack_option").getAsString() : "Attack";
        JsonObject movement = token.getAsJsonObject("movement");
        NpcCombatMovement rules = movement == null ? NpcCombatMovement.DEFAULT : new NpcCombatMovement(
                movement.get("max_range").getAsInt(), movement.get("attack_range").getAsInt(),
                movement.get("retreat_hitpoints").getAsInt());
        return new NpcCombatDefinition(id, respawnTicks, aggression, poisonous, immunePoison, hitpoints, maximumHit,
                attackSpeed, attackAnimation, defenceAnimation, deathAnimation, attackBonus, magicBonus,
                rangedBonus, skills, bonuses, rules, poisonSeverity, attackOption,
                readSound(token, "attack_sound"), readSound(token, "ranged_attack_sound"), readSound(token, "death_sound"),
                readSound(token, "defend_sound"));
    }

    /**
     * Reads an optional cache sound id. Omitted and explicit null values retain silent legacy definitions.
     */
    private int readSound(JsonObject token, String name) {
        JsonElement value = token.get(name);
        return value == null || value.isJsonNull() ? -1 : value.getAsInt();
    }

    /**
     * Reads an animation, which an imported NPC names by its Old School number.
     */
    private int readAnimation(JsonObject token, String name, boolean imported) {
        int animation = token.get(name).getAsInt();
        return imported ? ImportedNpcs.animation(animation) : animation;
    }

    @Override
    public void onCompleted(ImmutableList<NpcCombatDefinition> tokenObjects) {
        NpcCombatDefinition.ALL.storeAndLock(tokenObjects);
        logger.debug("Loaded {} NPC combat definitions!", box(tokenObjects.size()));
    }

    private NpcAggressionProfile readProfile(JsonElement element) {
        if (element.isJsonNull()) {
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        NpcAggressionPolicy policy = NpcAggressionPolicy.valueOf(object.get("policy").getAsString());
        int toleranceMinutes = object.get("tolerance_minutes").getAsInt();
        int huntRange = object.has("hunt_range") ? object.get("hunt_range").getAsInt() : -1;
        boolean lineOfSight = object.has("line_of_sight") && object.get("line_of_sight").getAsBoolean();
        return new NpcAggressionProfile(policy, toleranceMinutes, huntRange, lineOfSight);
    }
}
