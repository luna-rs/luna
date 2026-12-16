package engine

import api.event.Matcher
import api.predef.scriptListeners
import api.predef.scriptMatchers
import com.google.common.collect.Multimap
import io.luna.game.event.Event
import io.luna.game.event.EventListener
import io.luna.game.event.EventMatcherListener
import io.luna.game.event.impl.ButtonClickEvent
import io.luna.game.model.mob.Player

/**
 * Loads a compiled plugin script for tests and hands back the `button(id) { }` handlers it registers, and optionally
 * its `on(...)` listeners.
 *
 * Button handlers go through `Matcher.ButtonMatcher` into `scriptMatchers`, not `scriptListeners`, so this reads them
 * from the matcher's private `actions` multimap. Everything the script registered is removed again, so it never
 * answers events of other tests in the same JVM; the returned handlers and listeners still run when applied directly.
 *
 * @author cbartram
 */
object ButtonScripts {

    /**
     * The handlers a script registered: its `button(id) { }` handlers for the ids asked for, and its `on(...)`
     * listeners in the order it registered them.
     */
    class LoadedScript(val buttons: Map<Int, EventMatcherListener<ButtonClickEvent>>,
                       private val listeners: List<EventListener<*>>) {

        /**
         * Hands [event] to each listener registered for exactly its type, as the event pipeline does.
         */
        @Suppress("UNCHECKED_CAST")
        fun post(event: Event) {
            listeners.filter { it.eventType == event.javaClass }.forEach { (it as EventListener<Event>).apply(event) }
        }
    }

    /**
     * Loads [scriptClass] (the class a `.kts` file compiles to) and returns its button handlers for [ids].
     */
    fun load(scriptClass: String, vararg ids: Int): Map<Int, EventMatcherListener<ButtonClickEvent>> =
        loadScript(scriptClass, *ids).buttons

    /**
     * Loads [scriptClass] and returns its button handlers for [ids] and all of its `on(...)` listeners.
     */
    @Suppress("UNCHECKED_CAST")
    fun loadScript(scriptClass: String, vararg ids: Int): LoadedScript {
        val matcher = Matcher.get<ButtonClickEvent, Int>()
        val actions = Matcher::class.java.getDeclaredField("actions").apply { isAccessible = true }
            .get(matcher) as Multimap<Int, EventMatcherListener<ButtonClickEvent>>
        val firstMatcher = scriptMatchers.size
        val firstListener = scriptListeners.size
        try {
            Class.forName(scriptClass).getConstructor(Array<String>::class.java)
                .newInstance(emptyArray<String>() as Any)
            val added = scriptMatchers.drop(firstMatcher).toSet()
            return LoadedScript(ids.associateWith { id -> actions[id].single { it in added } },
                                scriptListeners.drop(firstListener))
        } finally {
            val added = scriptMatchers.drop(firstMatcher).toSet()
            actions.values().removeAll(added)
            scriptMatchers.subList(firstMatcher, scriptMatchers.size).clear()
            scriptListeners.subList(firstListener, scriptListeners.size).clear()
        }
    }

    /**
     * Clicks [id] for [player] through its loaded handler.
     */
    fun Map<Int, EventMatcherListener<ButtonClickEvent>>.click(player: Player, id: Int) =
        getValue(id).apply(ButtonClickEvent(player, id))
}
