package io.luna.game.model.mob.block;

/**
 * Represents a graphic (spot animation) performed by a mob.
 * <p>
 * Graphics correspond to temporary visual effects such as spell casts, projectile impacts, teleport effects, and
 * other overlay animations. They are displayed independently of the mob's main animation sequence.
 *
 * @author lare96
 */
public final class Graphic {

    /**
     * Controls which graphic can replace the graphic already queued for the current tick.
     *
     * @author lare96
     */
    public enum GraphicPriority {
        NORMAL,
        HIGH,
        IMMUTABLE
    }

    /**
     * A constant graphic representing the absence of any effect.
     */
    public static final Graphic NULL = new Graphic(-1);

    /**
     * Graphic identifier.
     */
    private final int id;

    /**
     * Delay before the graphic starts.
     */
    private final int delay;

    /**
     * Height (or layering) modifier.
     */
    private final int height;

    private final GraphicPriority priority;

    /**
     * Creates a new graphic.
     *
     * @param id The graphic ID.
     * @param height The graphic height/layer.
     * @param delay Delay before display.
     */
    public Graphic(int id, int height, int delay) {
        this(id, height, delay, GraphicPriority.NORMAL);
    }

    /**
     * Creates a graphic with the given priority, height, and delay.
     *
     * @param id The graphic ID.
     * @param height The graphic height/layer.
     * @param delay Delay before display.
     * @param priority The graphic priority.
     */
    public Graphic(int id, int height, int delay, GraphicPriority priority) {
        this.id = id;
        this.height = height;
        this.delay = delay;
        this.priority = priority;
    }

    /**
     * Creates a graphic with the given priority and zero height and delay.
     *
     * @param id The graphic ID.
     * @param priority The graphic priority.
     */
    public Graphic(int id, GraphicPriority priority) {
        this(id, 0, 0, priority);
    }

    /**
     * Creates a graphic with no delay.
     *
     * @param id The graphic ID.
     * @param height The graphic height.
     */
    public Graphic(int id, int height) {
        this(id, height, 0);
    }

    /**
     * Creates a graphic with no delay and height 0.
     *
     * @param id The graphic ID.
     */
    public Graphic(int id) {
        this(id, 0);
    }

    /**
     * Checks whether this graphic can replace the graphic queued in the current update.
     *
     * @param other The currently queued graphic.
     * @return Whether this graphic can replace the current one.
     */
    public boolean overrides(Graphic other) {
        return other == null ||
                (other.priority != GraphicPriority.IMMUTABLE && priority.compareTo(other.priority) >= 0);
    }

    /**
     * @return Graphic ID.
     */
    public int getId() {
        return id;
    }

    /**
     * @return Graphic delay.
     */
    public int getDelay() {
        return delay;
    }

    /**
     * @return Graphic height.
     */
    public int getHeight() {
        return height;
    }
}
