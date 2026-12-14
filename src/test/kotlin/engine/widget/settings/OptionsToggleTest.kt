package engine.widget.settings

import api.bot.script.InventoryProductionFixtures
import engine.ButtonScripts
import engine.ButtonScripts.click
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.varp.PersistentVarp
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.*

/**
 * Checks that the options tab buttons of `toggle.kts` send the values their cache buttons highlight on (interface 904
 * "select" buttons), so the client shows the option the player clicked.
 *
 * @author cbartram
 */
class OptionsToggleTest {
    companion object {
        private lateinit var buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>

        @JvmStatic @BeforeAll fun loadScript() {
            InventoryProductionFixtures.initialize()
            buttons = ButtonScripts.load("engine.widget.settings.Toggle", 913, 914, 915, 916)
        }
    }

    @ParameterizedTest(name = "button {0} sets {1} to {2}")
    @CsvSource("913,MOUSE_TYPE,0", "914,MOUSE_TYPE,1", "915,CHAT_EFFECTS,0", "916,CHAT_EFFECTS,1")
    fun optionsButtonsSendTheValueTheirCacheButtonHighlightsOn(button: Int, varp: PersistentVarp, value: Int) {
        val player = mock(Player::class.java)
        buttons.click(player, button)
        verify(player).sendVarp(varp, value)
        verify(player, never()).sendVarp(eq(varp), anyBoolean())
    }
}
