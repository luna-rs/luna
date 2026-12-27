package io.luna.game.model.mob.dialogue;

import io.luna.game.model.mob.Player;
import io.luna.game.model.mob.overlay.OverlayType;
import io.luna.net.msg.out.WidgetTextMessageWriter;
import io.luna.net.msg.out.WidgetVisibilityMessageWriter;

import java.util.List;

/**
 * A {@link DialogueInterface} implementation that opens a dialogue which displays a series of options.
 *
 * @author lare96 
 */
public class OptionDialogue extends DialogueInterface {

    /**
     * The title shown when none is set.
     */
    private static final String DEFAULT_TITLE = "Select an Option";

    /**
     * The options.
     */
    private final String[] options;

    /**
     * The title, or {@code null} for {@link #DEFAULT_TITLE}.
     */
    private String title;

    private boolean npcPrompt;
    private String selectedReply;

    /**
     * Creates a new {@link OptionDialogue}.
     *
     * @param options The options.
     */
    public OptionDialogue(String... options) {
        super(DialogueUtils.optionDialogue(options.length));
        this.options = options;
    }

    void setNpcPrompt(boolean npcPrompt) {
        this.npcPrompt = npcPrompt;
    }

    String getSelectedReply() {
        return selectedReply;
    }

    /**
     * Runs the chosen branch once, making its label available only while the branch opens its reply.
     * A farewell with no follow-up page can still answer the NPC who asked the question.
     */
    public final void select(Player player, int option) {
        if (option < 1 || option > options.length || selectedReply != null) {
            return;
        }
        selectedReply = options[option - 1];
        try {
            switch (option) {
                case 1 -> first(player);
                case 2 -> second(player);
                case 3 -> third(player);
                case 4 -> fourth(player);
                case 5 -> fifth(player);
            }
            if (npcPrompt && !player.isBot() && player.getOverlays().getOverlay(OptionDialogue.class) == this &&
                    !player.getOverlays().containsType(OverlayType.INPUT)) {
                player.newDialogue().player(selectedReply).open();
            }
        } finally {
            selectedReply = null;
        }
    }

    /**
     * A function invoked when the first option is clicked.
     *
     * @param player The player.
     */
    public void first(Player player) {

    }

    /**
     * A function invoked when the second option is clicked.
     *
     * @param player The player.
     */
    public void second(Player player) {

    }

    /**
     * A function invoked when the third option is clicked.
     *
     * @param player The player.
     */
    public void third(Player player) {

    }

    /**
     * A function invoked when the fourth option is clicked.
     *
     * @param player The player.
     */
    public void fourth(Player player) {

    }

    /**
     * A function invoked when the fifth option is clicked.
     *
     * @param player The player.
     */
    public void fifth(Player player) {

    }

    /**
     * @return The options, in the order they are shown.
     */
    public List<String> getOptions() {
        return List.of(options);
    }

    /**
     * Sets the title shown above the options. A custom title is framed by the wider pair of swords, so longer text
     * fits.
     *
     * @param title The title, or {@code null} for {@link #DEFAULT_TITLE}.
     */
    public void setTitle(String title) {
        this.title = title;
    }

    @Override
    public final boolean init(Player player) {
        // The client keeps the last title and swords it was sent, so a dialogue without a title resets them.
        int[] swords = DialogueUtils.optionSwordLayers(options.length);
        player.queue(new WidgetTextMessageWriter(title == null ? DEFAULT_TITLE : title, getId() + 1));
        player.queue(new WidgetVisibilityMessageWriter(swords[0], title != null));
        player.queue(new WidgetVisibilityMessageWriter(swords[1], title == null));

        int textWidgetId = getId() + 2;
        for (String line : options) {
            player.queue(new WidgetTextMessageWriter(line, textWidgetId++));
        }
        return true;
    }
}