package io.luna.net.msg.in;

import io.luna.game.event.impl.CommandEvent;
import io.luna.game.model.mob.Player;
import io.luna.net.msg.GameMessage;
import io.luna.net.msg.GameMessageReader;
import io.luna.util.logging.LoggingSettings.FileOutputType;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Logger;

import java.util.Set;

/**
 * A {@link GameMessageReader} implementation that decodes data sent when a {@link Player} tries to
 * activate a command.
 *
 * @author lare96
 */
public final class CommandMessageReader extends GameMessageReader<CommandEvent> {

    /**
     * An asynchronous logger that will handle command logs.
     */
    private static final Logger logger = FileOutputType.COMMANDS.getLogger();

    /**
     * The {@code COMMANDS} logging level.
     */
    private static final Level COMMANDS = FileOutputType.COMMANDS.getLevel();

    /**
     * Commands whose arguments keep the case they were typed in, because other players read them.
     */
    private static final Set<String> CASE_PRESERVING = Set.of("yell", "broadcast", "warn");

    @Override
    public CommandEvent decode(Player player, GameMessage msg) {
        String original = msg.getPayload().getString();
        String string = original.toLowerCase();
        int index = string.indexOf(' ');
        if (index == -1) {
            return new CommandEvent(player, string, string);
        }
        String name = string.substring(0, index);
        if (CASE_PRESERVING.contains(name)) {
            string = original;
        }
        String[] args = string.substring(index + 1).split(" ");
        return new CommandEvent(player, string, name, args);
    }

    @Override
    public void handle(Player player, CommandEvent event) {
        logger.log(COMMANDS, "{}: {}", player.getUsername(), event.getCompleteString());
    }
}
