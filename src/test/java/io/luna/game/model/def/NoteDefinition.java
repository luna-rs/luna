package io.luna.game.model.def;

import java.lang.reflect.Array;
import java.util.OptionalInt;

/**
 * The bank note of an item, which the common item fixture leaves out. Every test class shares the item definitions, so a
 * class that adds a note closes it again after its last test.
 *
 * @author cbartram
 */
public final class NoteDefinition implements AutoCloseable {

    private final int id;

    private final boolean added;

    /**
     * Adds a tradeable note, unless there is one already.
     *
     * @param id The note's id.
     * @param itemId The id of the item it stands for.
     */
    public NoteDefinition(int id, int itemId) {
        this.id = id;
        added = ItemDefinition.ALL.get(id).isEmpty();
        if (added) {
            ItemDefinition.ALL.storeDefinition(new ItemDefinition(id, ItemDefinition.ALL.retrieve(itemId).getName(), "",
                    0, 0, 0, 0, 0, 0, 0, true, 0, false, new String[0], new String[0], OptionalInt.of(itemId), 0, 0, 0,
                    OptionalInt.empty(), 0.0, true));
        }
    }

    /**
     * Removes the note if this added it.
     */
    @Override
    public void close() throws ReflectiveOperationException {
        if (!added) {
            return;
        }
        var definitions = ArrayDefinitionRepository.class.getDeclaredField("definitions");
        definitions.setAccessible(true);
        Array.set(definitions.get(ItemDefinition.ALL), id, null);
        var size = DefinitionRepository.class.getDeclaredField("size");
        size.setAccessible(true);
        size.setInt(ItemDefinition.ALL, ItemDefinition.ALL.getSize() - 1);
    }
}
