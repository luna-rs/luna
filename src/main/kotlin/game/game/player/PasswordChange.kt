package game.player

import game.content.bankPin.BankPin
import game.content.bankPin.PinPurpose
import io.luna.game.LoginService.PasswordChangeGrant
import io.luna.game.model.EntityState
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.PlayerCredentials
import io.luna.game.model.mob.overlay.TextInput
import java.lang.ref.WeakReference
import java.time.Duration

/**
 * Opens the password prompt only after a fresh Bank PIN check.
 *
 * @author lare96
 */
object PasswordChange {

    /**
     * Starts a new PIN challenge, clearing any previously authorized prompt.
     */
    fun start(player: Player) {
        if (!canChange(player) || !BankPin.requireActiveForPasswordChange(player)) return
        player.overlays.closeWindows()
        BankPin.openKeypad(player, PinPurpose.PASSWORD_CHANGE)
    }

    /**
     * Opens the one-use prompt after the PIN has been verified for this request.
     */
    fun prompt(player: Player, grant: PasswordChangeGrant) {
        if (!canChange(player)) return
        player.sendMessage("Enter your new password.")
        player.overlays.open(object : TextInput() {
            override fun input(player: Player, value: String) {
                val password = PlayerCredentials.normalizePassword(value)
                if (password.isEmpty() || password.length > 20) {
                    player.sendMessage("Your password must be between 1 and 20 characters.")
                    return
                }
                // Text prompts carry letters and digits only; any other character arrives as '_'.
                if ('_' in password) {
                    player.sendMessage("Your new password can only use letters and numbers.")
                    return
                }
                val world = player.world
                val target = WeakReference(player)
                world.loginService.changePassword(player, password, grant).whenCompleteAsync({ changed, error ->
                    val current = target.get()
                    if (current != null && current.state == EntityState.ACTIVE &&
                        world.playerMap[current.username] === current) {
                        when {
                            error != null -> current.sendMessage("Unable to confirm your password was saved. Please try again.")
                            changed == true -> current.sendMessage("Your password has been changed.")
                            else -> current.sendMessage("Enter your Bank PIN again with ::changepass to change your password.")
                        }
                    }
                }, world.context.game.gameExecutor)
            }
        })
    }

    private fun canChange(player: Player): Boolean {
        if (player.world.loginService.hasPendingPasswordChange(player.username)) {
            player.sendMessage("Your password change is still being saved.")
            return false
        }
        val wait = PlayerCredentials.passwordChangeWaitMillis(player.lastPasswordChangeAt, System.currentTimeMillis())
        if (wait > 0) {
            val remaining = Duration.ofMillis(wait).plusMillis(59_999)
            val hours = remaining.toHours()
            val minutes = remaining.toMinutesPart()
            val time = when {
                hours == 0L -> "$minutes min"
                minutes == 0 -> "$hours hr"
                else -> "$hours hr $minutes min"
            }
            player.sendMessage("You can change your password again in $time.")
            return false
        }
        return true
    }
}
