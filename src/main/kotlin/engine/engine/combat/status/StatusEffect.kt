package engine.combat.status

import api.predef.ext.*
import com.google.gson.JsonObject
import io.luna.game.model.mob.Mob
import kotlin.time.Duration

/**
 * Base class for a timed combat status effect.
 *
 * [StatusAction] processes the effect every game tick through [isReady]. When [isReady] returns `true`, [run] is
 * called to apply the periodic or completion behaviour. Fixed-duration status types with absolute expiry take their
 * remaining time from the world tick, so missed status processing cannot extend their lifetime.
 *
 * For one-shot effects, [run] should return `true` so the effect is removed. For repeating effects, [run] can return
 * `false` so the countdown restarts and the effect continues.
 *
 * @param T The mob type affected by this effect.
 * @property mob The mob affected by this effect.
 * @param duration The duration between each [run] execution.
 * @property type The unique type of this status effect.
 * @property refreshable Whether an existing effect of this type can be replaced by a new one.
 * @author lare96
 */
abstract class StatusEffect<T : Mob>(val mob: T,
                                     private val duration: Duration,
                                     val type: StatusEffectType,
                                     val refreshable: Boolean) {

    /**
     * World tick on which an absolute-duration effect expires, or -1 until a deadline is established.
     */
    var expiresAt = -1L
        private set

    /**
     * Remaining ticks before this effect is ready to run. Absolute-duration effects derive this from their deadline.
     */
    var countdown = duration.toTicks()
        get() = if (expiresAt >= 0) {
            (expiresAt - mob.world.currentTick).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        } else {
            field
        }
        protected set

    /**
     * Starts this status effect, establishing its world-tick deadline where applicable.
     *
     * @param restored Whether this effect was restored from saved player data instead of newly applied.
     */
    fun start(restored: Boolean) {
        if (type.absoluteExpiry) {
            expiresAt = mob.world.currentTick + countdown.coerceAtLeast(0)
        }
        startEffect(restored)
    }

    /**
     * Performs effect-specific startup logic after timing has been initialized.
     *
     * @param restored Whether this effect was restored from saved player data instead of newly applied.
     */
    protected abstract fun startEffect(restored: Boolean)

    /**
     * Runs the effect once its countdown expires.
     *
     * @return `true` to remove the effect, or `false` to keep it active and restart the countdown.
     */
    abstract fun run(): Boolean

    /**
     * Checks whether an absolute expiry deadline has passed, independently of status-action processing.
     * Expired effects no longer participate in status queries or prevent replacement. Queries do not remove them;
     * normal status processing or replacement still owns completion callbacks.
     *
     * Countdown-only effects retain their normal lifecycle by returning `false`.
     *
     * @return `true` if this effect has reached its absolute expiry deadline.
     */
    open fun hasExpired(): Boolean = expiresAt >= 0 && mob.world.currentTick >= expiresAt

    /**
     * Processes one game tick and checks whether this effect is ready to run.
     *
     * [process] runs before countdown is decremented. When the countdown reaches zero, it is reset to the original
     * duration and this method returns `true`. Absolute-duration effects become ready when [hasExpired] is true.
     *
     * @return `true` if [run] should be called this tick, otherwise `false`.
     */
    fun isReady(): Boolean {
        process()

        if (type.absoluteExpiry) {
            return hasExpired()
        }
        if (--countdown > 0) {
            return false
        }

        countdown = duration.toTicks()
        return true
    }

    /**
     * Runs when this status effect is replaced is finishes normally.
     */
    open fun complete() {

    }

    /**
     * Runs every game tick before countdown is decremented.
     */
    open fun process() {

    }

    /**
     * Loads status-specific data.
     *
     * @param obj Saved status data, or `null` if no saved data exists.
     */
    open fun load(obj: JsonObject?) {

    }

    /**
     * Saves status-specific data.
     *
     * @return Serialized status data, or `null` if this effect should not be persisted.
     */
    open fun save(): JsonObject? {
        return null
    }
}
