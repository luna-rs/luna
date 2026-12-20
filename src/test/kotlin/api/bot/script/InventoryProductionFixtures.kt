package api.bot.script

import api.predef.*
import engine.bot.coordinator.skill.ScriptFixtures
import engine.bot.gear.BotItemTracker
import io.luna.game.action.Action
import io.luna.game.action.ActionQueue
import io.luna.game.event.EventListener
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent
import io.luna.game.model.EntityState
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Inventory
import io.luna.game.model.item.Item
import io.luna.game.model.def.WidgetDefinition
import io.luna.game.model.def.EquipmentDefinition
import io.luna.game.model.def.WeaponDefinition
import io.luna.game.model.def.WeaponTypeDefinition
import io.luna.game.model.def.AmmoDefinition
import io.luna.game.model.def.CombatSpellDefinition
import io.luna.util.parser.impl.*
import io.luna.game.model.mob.attr.AttributeMap
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.brain.BotPersonality
import io.luna.game.model.mob.bot.memory.BotMemory
import org.mockito.Mockito.*
import kotlinx.coroutines.Job

/**
 * Mock world/bot fixture with real inventory, bank, and gameplay action queue; no server or network is started.
 *
 * @author lare96
 */
object InventoryProductionFixtures {
    /**
     * Direct lifecycle-hook tests need an active job for BotScript.stop to perform normal cancellation.
     */
    fun <T : BotScript> active(script: T): T {
        val progress = AbstractBotScript::class.java.getDeclaredField("progress")
        progress.isAccessible = true
        progress.set(script, Job())
        return script
    }

    fun initialize() {
        ScriptFixtures.initialize()
        for (id in listOf(5292, 5063, 8880, 8866, 8899, 8938)) {
            if (WidgetDefinition.ALL.get(id).isEmpty) {
                val definition = mock(WidgetDefinition::class.java)
                `when`(definition.id()).thenReturn(id)
                WidgetDefinition.ALL.storeDefinition(definition)
            }
        }
    }

    fun bot(): Bot {
        val fixtureWorld = world
        val bot = mock(Bot::class.java, RETURNS_DEEP_STUBS)
        `when`(bot.attributes()).thenReturn(AttributeMap())
        `when`(bot.preferences.pk).thenReturn(null)
        `when`(bot.world).thenReturn(fixtureWorld)
        `when`(bot.health).thenReturn(99)
        `when`(bot.state).thenReturn(EntityState.ACTIVE)
        for (id in listOf(SKILL_CRAFTING, SKILL_HERBLORE)) {
            `when`(bot.skill(id).staticLevel).thenReturn(99)
            `when`(bot.skill(id).level).thenReturn(99)
        }
        val inventory = Inventory(bot).also { it.setListeners(BotItemTracker(bot)) }
        `when`(bot.inventory).thenReturn(inventory)
        val bank = Bank(bot).also { it.setListeners(BotItemTracker(bot)) }
        `when`(bot.bank).thenReturn(bank)
        `when`(bot.actions).thenReturn(ActionQueue(bot))
        // Quotes pass through the market memory, and a mocked one prices everything at 0.
        val market = BotMemory({ 0L }, System::currentTimeMillis, { BotPersonality.DEFAULT }).market
        `when`(bot.memory.market).thenReturn(market)
        return bot
    }

    /**
     * Loads native combat metadata once in dependency order for suites sharing the same test JVM.
     */
    fun initializeCombat() {
        initialize()
        if (WeaponTypeDefinition.ALL.isEmpty()) WeaponTypeDefinitionFileParser().run()
        if (EquipmentDefinition.ALL.size == 0) EquipmentDefinitionFileParser().run()
        if (WeaponDefinition.ALL.size == 0) WeaponDefinitionFileParser().run()
        if (AmmoDefinition.ALL.isEmpty()) AmmoDefinitionFileParser().run()
        if (CombatSpellDefinition.getSpells().isEmpty()) CombatSpellDefinitionFileParser().run()
    }

    fun bank(bot: Bot, vararg items: Item) {
        items.forEach { check(bot.bank.add(it)) }
    }

    fun inventory(bot: Bot, vararg items: Item) {
        items.forEach { check(bot.inventory.add(it)) }
    }

    fun execute(bot: Bot, action: Action<*>) {
        bot.actions.submit(action)
        check(action.run()) { "Fixture expects a single completed gameplay operation." }
    }

    /**
     * Loads the actual compiled registration script and executes its server-launch callback.
     */
    @Suppress("UNCHECKED_CAST")
    fun register(name: String) {
        val first = scriptListeners.size
        Class.forName("game.bot.scripts.Register$name").getConstructor(Array<String>::class.java)
            .newInstance(emptyArray<String>() as Any)
        val added = scriptListeners.drop(first)
        check(added.size == 1)
        (added.single() as EventListener<ServerLaunchEvent>).apply(mock(ServerLaunchEvent::class.java))
    }
}
