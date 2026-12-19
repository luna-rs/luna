package game.skill.slayer

/**
 * A class representing an active slayer task.
 *
 * @author lare96
 */
class ActiveSlayerTask(val task: SlayerTaskType, val assignee: SlayerMaster, var remaining: Int,
                       var lastProgressAt: Long = System.currentTimeMillis(), var failedAttempts: Int = 0) {

    /**
     * Records a failed outing without changing the assignment's remaining kills.
     */
    fun recordFailedAttempt() {
        failedAttempts = (failedAttempts + 1).coerceAtMost(3)
        if (lastProgressAt <= 0L) lastProgressAt = System.currentTimeMillis()
    }

    /**
     * Requires several failed outings and time for ordinary supply errands before replacement.
     */
    fun repeatedlyBlocked(now: Long = System.currentTimeMillis()): Boolean =
        failedAttempts >= 3 && lastProgressAt > 0L && now - lastProgressAt >= 30 * 60_000L

    /**
     * Decrements `1` from the remaining amount of tasks. If [remaining] becomes `0` as a result of this, `true` will
     * be returned.
     */
    fun decrement(): Boolean {
        failedAttempts = 0
        lastProgressAt = System.currentTimeMillis()
        return --remaining <= 0
    }
}