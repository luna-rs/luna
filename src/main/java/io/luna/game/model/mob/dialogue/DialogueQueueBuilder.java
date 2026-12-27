package io.luna.game.model.mob.dialogue;

import io.luna.game.model.item.Item;
import io.luna.game.model.mob.Player;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;

import static com.google.common.base.Preconditions.checkState;

/**
 * A builder that uses chaining to enable the dynamic and concise construction of dialogues. Unless otherwise
 * necessary, this model should be accessed through {@link Player#newDialogue()}.
 *
 * @author lare96
 */
public final class DialogueQueueBuilder {

    /**
     * Represents a single dialogue option.
     */
    public static final class DialogueOption {

        /**
         * The name of this option.
         */
        private final String name;

        /**
         * What happens when this option is clicked.
         */
        private final Consumer<Player> action;

        /**
         * Creates a new {@link DialogueOption}.
         *
         * @param name The name of this option.
         * @param action What happens when this option is clicked.
         */
        public DialogueOption(String name, Consumer<Player> action) {
            this.name = name;
            this.action = action;
        }
    }

    /**
     * The player.
     */
    private final Player player;

    /**
     * The queue of dialogues.
     */
    private final ArrayDeque<DialogueInterface> dialogues;

    /**
     * If this builder is locked.
     */
    private boolean locked;

    /**
     * Creates a new {@link DialogueQueueBuilder}.
     *
     * @param player The player.
     */
    public DialogueQueueBuilder(Player player) {
        this.player = player;
        dialogues = new ArrayDeque<>();
    }

    /**
     * Shortcut to {@link PlayerDialogue#PlayerDialogue(Expression, String...)}. Text too wide for the box is
     * wrapped, continuing in more boxes when needed.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder player(Expression expression, String... text) {
        checkLocked();
        for (String[] lines : DialogueUtils.chatBoxes(text)) {
            dialogues.add(new PlayerDialogue(expression, lines));
        }
        return this;
    }

    /**
     * Shortcut to {@link PlayerDialogue#PlayerDialogue(Expression, String...)} with the
     * default expression value.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder player(String... text) {
        return player(Expression.DEFAULT, text);
    }

    /**
     * Shortcut to {@link NpcDialogue#NpcDialogue(int, int, String...)}. Text too wide for the box is wrapped,
     * continuing in more boxes when needed.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder npc(int npcId, int expression, String... text) {
        checkLocked();
        for (String[] lines : DialogueUtils.chatBoxes(text)) {
            dialogues.add(new NpcDialogue(npcId, expression, lines));
        }
        return this;
    }

    /**
     * Shortcut to {@link NpcDialogue#NpcDialogue(int, Expression, String...)}. Text too wide for the box is
     * wrapped, continuing in more boxes when needed.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder npc(int npcId, Expression expression, String... text) {
        checkLocked();
        for (String[] lines : DialogueUtils.chatBoxes(text)) {
            dialogues.add(new NpcDialogue(npcId, expression, lines));
        }
        return this;
    }

    /**
     * Shortcut to {@link NpcDialogue#NpcDialogue(int, Expression, String...)} with the
     * default expression value.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder npc(int npcId, String... text) {
        return npc(npcId, Expression.DEFAULT, text);
    }

    /**
     * Shortcut to {@link TextDialogue#TextDialogue(String...)}. Text too wide for the box is wrapped, continuing in
     * more boxes when needed.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder text(String... text) {
        checkLocked();
        for (String[] lines : DialogueUtils.textBoxes(text)) {
            dialogues.add(new TextDialogue(lines));
        }
        return this;
    }

    /**
     * Shortcut to {@link OptionDialogue#OptionDialogue(String...)} with a dynamic amount of options.
     * The limit is {@code 5}.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder options(List<DialogueOption> options) {
        checkLocked();
        switch (options.size()) {
            case 0:
            case 1:
                throw new IllegalStateException("The minimum amount of options is 2.");
            case 2:
                return options(options.get(0).name, options.get(0).action,
                        options.get(1).name, options.get(1).action);
            case 3:
                return options(options.get(0).name, options.get(0).action,
                        options.get(1).name, options.get(1).action,
                        options.get(2).name, options.get(2).action);
            case 4:
                return options(options.get(0).name, options.get(0).action,
                        options.get(1).name, options.get(1).action,
                        options.get(2).name, options.get(2).action,
                        options.get(3).name, options.get(3).action);
            case 5:
                return options(options.get(0).name, options.get(0).action,
                        options.get(1).name, options.get(1).action,
                        options.get(2).name, options.get(2).action,
                        options.get(3).name, options.get(3).action,
                        options.get(4).name, options.get(4).action);
            default:
                throw new IllegalStateException("The maximum amount of options is 5.");
        }
    }

    /**
     * Shortcut to {@link OptionDialogue#OptionDialogue(String...)} with two options.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder options(String option0, Consumer<Player> action0,
                                        String option1, Consumer<Player> action1) {
        checkLocked();
        dialogues.add(new OptionDialogue(option0, option1) {
            @Override
            public void first(Player player) {
                action0.accept(player);
            }

            @Override
            public void second(Player player) {
                action1.accept(player);
            }
        });
        return this;
    }

    /**
     * Shortcut to {@link OptionDialogue#OptionDialogue(String...)} with three options.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder options(String option0, Consumer<Player> action0,
                                        String option1, Consumer<Player> action1,
                                        String option2, Consumer<Player> action2) {
        checkLocked();
        dialogues.add(new OptionDialogue(option0, option1, option2) {
            @Override
            public void first(Player player) {
                action0.accept(player);
            }

            @Override
            public void second(Player player) {
                action1.accept(player);
            }

            @Override
            public void third(Player player) {
                action2.accept(player);
            }
        });
        return this;
    }

    /**
     * Shortcut to {@link OptionDialogue#OptionDialogue(String...)} with four options.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder options(String option0, Consumer<Player> action0,
                                        String option1, Consumer<Player> action1,
                                        String option2, Consumer<Player> action2,
                                        String option3, Consumer<Player> action3) {
        checkLocked();
        dialogues.add(new OptionDialogue(option0, option1, option2, option3) {
            @Override
            public void first(Player player) {
                action0.accept(player);
            }

            @Override
            public void second(Player player) {
                action1.accept(player);
            }

            @Override
            public void third(Player player) {
                action2.accept(player);
            }

            @Override
            public void fourth(Player player) {
                action3.accept(player);
            }
        });
        return this;
    }

    /**
     * Shortcut to {@link OptionDialogue#OptionDialogue(String...)} with all five options.
     *
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder options(String option0, Consumer<Player> action0,
                                        String option1, Consumer<Player> action1,
                                        String option2, Consumer<Player> action2,
                                        String option3, Consumer<Player> action3,
                                        String option4, Consumer<Player> action4) {
        checkLocked();
        dialogues.add(new OptionDialogue(option0, option1, option2, option3, option4) {
            @Override
            public void first(Player player) {
                action0.accept(player);
            }

            @Override
            public void second(Player player) {
                action1.accept(player);
            }

            @Override
            public void third(Player player) {
                action2.accept(player);
            }

            @Override
            public void fourth(Player player) {
                action3.accept(player);
            }

            @Override
            public void fifth(Player player) {
                action4.accept(player);
            }
        });
        return this;
    }

    /**
     * Appends an item display. When {@code addItem} is true, the dialogue grants the item once
     * when reached; building an abandoned queue does not grant anything. When false, the caller
     * owns the transfer and the dialogue only displays it, even with a full inventory.
     *
     * @param item The item to display and optionally give.
     * @param displayText The display text, or {@code null} for the default item description.
     * @param addItem Whether the dialogue should grant the item.
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder give(Item item, String displayText, boolean addItem) {
        checkLocked();
        dialogues.add(new GiveItemDialogue(item, displayText, addItem));
        return this;
    }

    /**
     * Appends an item display with the default description and the same transfer policy as
     * {@link #give(Item, String, boolean)}.
     *
     * @param item The item to display and optionally give.
     * @param addItem Whether the dialogue should grant the item.
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder give(Item item, boolean addItem) {
        return give(item, null, addItem);
    }

    /**
     * Attaches the argued consumer to the first appended dialogue, to be run when the first dialogue opens.
     *
     * @param action The action to run.
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder first(Consumer<Player> action) {
        checkLocked();

        DialogueInterface firstDialogue = dialogues.peekFirst();

        checkState(firstDialogue != null, "No first dialogue to attach action to.");
        firstDialogue.setOpenAction(action);
        return this;
    }

    /**
     * Attaches an action to the opening of the most recently appended dialogue.
     */
    public DialogueQueueBuilder onLastOpen(Consumer<Player> action) {
        checkLocked();
        DialogueInterface dialogue = dialogues.peekLast();
        checkState(dialogue != null, "No dialogue to attach action to.");
        dialogue.setOpenAction(action);
        return this;
    }

    /**
     * Sets the title of the last appended dialogue, which must be an {@link OptionDialogue}.
     *
     * @param title The title.
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder title(String title) {
        checkLocked();

        DialogueInterface lastDialogue = dialogues.peekLast();

        checkState(lastDialogue instanceof OptionDialogue, "No option dialogue to set the title of.");
        ((OptionDialogue) lastDialogue).setTitle(title);
        return this;
    }

    /**
     * Throws an exception if this builder is locked.
     */
    private void checkLocked() {
        checkState(!locked, "Cannot append to dialogue builder once it has been locked.");
    }

    /**
     * Attaches the argued consumer to the last appended dialogue, to be run when the last dialogue is forwarded.
     *
     * @param action The action to run.
     * @return This builder, for chaining.
     */
    public DialogueQueueBuilder then(Consumer<Player> action) {
        checkLocked();
        if (dialogues.isEmpty()) {
            action.accept(player);
        } else {
            DialogueInterface lastDialogue = dialogues.peekLast();

            checkState(lastDialogue != null, "No last dialogue to attach action to.");
            lastDialogue.setContinueAction(action);
        }
        locked = true;
        return this;
    }

    /**
     * Opens the dialogue, using a direct overlay when it has only one page.
     */
    public void open() {
        open(false);
    }

    /**
     * Opens a dialogue queue even for a single page, so a continuation after an option has a new queue owner.
     */
    public void openQueued() {
        open(true);
    }

    private void open(boolean queueSinglePage) {
        // An authored player opening already voices the response, including any custom expression or wording.
        if (dialogues.peekFirst() instanceof NpcDialogue && !player.isBot()) {
            OptionDialogue menu = player.getOverlays().getOverlay(OptionDialogue.class);
            if (menu != null && menu.getSelectedReply() != null) {
                List<String[]> boxes = DialogueUtils.chatBoxes(menu.getSelectedReply());
                for (String[] lines : boxes.reversed()) {
                    dialogues.addFirst(new PlayerDialogue(Expression.DEFAULT, lines));
                }
            }
        }

        if (!queueSinglePage && dialogues.size() == 1) {
            // Optimization for single-entry dialogues.
            DialogueInterface dialogue = dialogues.peekFirst();
            if(dialogue != null) {
                player.getOverlays().open(dialogue);
            }
        } else {
            player.setDialogues(new DialogueQueue(player, dialogues));
            player.getDialogues().advance();
        }

        // Lock so that this builder's reference to 'dialogues' is immutable.
        locked = true;
    }
}
