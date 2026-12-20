package io.luna.util.parser.impl;

import com.google.common.collect.ImmutableSet;
import io.luna.game.model.mob.combat.state.NpcCombatContext;
import io.luna.util.GsonUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Parses the npc boss id definition file and loads the resulting ids into {@link NpcCombatContext}.
 *
 * @author lare96
 */
public final class BossFileParser implements Runnable {

    /**
     * The logger.
     */
    private static final Logger logger = LogManager.getLogger();

    @Override
    public void run() {
        try {
            Path file = Paths.get("data", "game", "def", "npcs", "bosses.jsonc");
            // The type of the elements matters, because Gson reads numbers of an unknown type as doubles.
            NpcCombatContext.setBosses(ImmutableSet.copyOf(GsonUtils.readAsType(file, Integer[].class)));
        } catch (IOException e) {
            logger.catching(e);
        }
    }
}