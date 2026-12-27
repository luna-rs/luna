package game.player.command

import api.bot.isRealBot
import api.bot.script.BotScript
import api.bot.script.ZonedBotScript
import api.bot.zone.SubZone
import api.bot.zone.Zone
import api.drops.DropTableHandler
import api.predef.*
import api.predef.ext.*
import engine.bot.coordinator.skill.SmithingScriptFactory
import engine.bot.gear.BotItemTracker.Companion.itemTracker
import engine.bot.economy.BotProductionMetrics
import game.bot.scripts.CastleWarsBotScript
import game.bot.scripts.FightCaveBotScript
import game.bot.scripts.FightPitBotScript
import game.bot.scripts.LogoutBotScript
import game.bot.scripts.PestControlBotScript
import game.bot.scripts.combat.PkBotScript
import game.player.QuestJournalInterface
import game.player.item.consume.food.Food
import game.skill.magic.Rune
import game.skill.mining.Ore
import game.skill.smithing.BarType
import io.luna.Luna
import io.luna.game.action.Action
import io.luna.game.action.ActionType
import io.luna.game.model.EntityState
import io.luna.game.model.Position
import io.luna.game.model.area.Area
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.item.Bank
import io.luna.game.model.item.Item
import io.luna.game.model.item.shop.Shop
import io.luna.game.model.item.shop.ShopInterface
import io.luna.game.model.mob.Npc
import io.luna.game.model.mob.Player
import io.luna.game.model.mob.Skill
import io.luna.game.model.mob.block.Animation
import io.luna.game.model.mob.block.Graphic
import io.luna.game.model.mob.block.Hit
import io.luna.game.model.mob.bot.Bot
import io.luna.game.model.mob.bot.BotLogManager
import io.luna.game.model.mob.bot.brain.BotBrain
import io.luna.game.model.mob.movement.wandering.SmartWanderingAction
import io.luna.game.model.mob.movement.wandering.WanderingFrequency
import io.luna.game.model.mob.overlay.StandardInterface
import io.luna.game.model.mob.overlay.TextInput
import io.luna.game.model.mob.varp.Varp
import io.luna.game.model.`object`.ObjectType
import io.luna.net.msg.out.FullScreenInterfaceMessageWriter
import io.luna.net.msg.out.SoundMessageWriter
import io.luna.util.CacheDumpUtils
import io.luna.util.NumberUtils
import io.luna.util.RandomUtils
import java.lang.Boolean.parseBoolean
import java.util.*
import kotlin.time.Duration.Companion.hours

// todo each command in its own file

/**
 * Enables the native client's collision debug mode for this development session and loaded region.
 */
cmd("noclip", RIGHTS_ADMIN) {
    if (plr.enableDebugNoclip()) {
        plr.sendMessage("Debug noclip enabled until the next region load or logout.")
    } else {
        plr.sendMessage("Debug noclip is available to administrators in development mode.")
    }
}

cmd("injectall", RIGHTS_DEV) {
    val name = getInputFrom(0)
    val script: ((Bot) -> BotScript)? = when (name) {
        "pest control" -> { it -> PestControlBotScript(it) }
        "fight cave" -> { it -> FightCaveBotScript(it) }
        "fight pit" -> { it -> FightPitBotScript(it) }
        "castle wars" -> { it -> CastleWarsBotScript(it) }
        "pking" -> { it -> PkBotScript(it, 1.hours) }
        else -> null
    }
    if (script != null) {
        for (bot in world.players) {
            if (bot is Bot) {
                bot.scriptStack.pushHead(script(bot))
            }
        }
    }
}

/**
 * A command that sends a client config.
 */
cmd("config", RIGHTS_DEV) {
    val id = asInt(0)
    val value = if (args.size == 1) 0 else asInt(1)
    plr.sendMessage("config[$id] = $value")
    plr.sendVarp(Varp(id, value))
}

cmd("shop", RIGHTS_DEV) {
    val shopList = ArrayList<Shop>()
    for (shop in world.shops.values()) {
        if (shop.viewing.isNotEmpty()) {
            shopList += shop
        }
    }
    plr.overlays.open(ShopInterface(shopList.random()))
}

cmd("botproductionsales", RIGHTS_DEV) {
    val sales = BotProductionMetrics.merchantSales()
    val average = if (sales.units > 0) sales.totalFillMillis / sales.units else 0L
    plr.sendMessage("Merchant work sold ${sales.units} units for ${sales.netCoins} GP")
    plr.sendMessage("Estimated profit ${sales.netCoins - sales.estimatedCost} GP, mean ${average}ms to sale")
}

cmd("botprofitstarts", RIGHTS_DEV) {
    for ((outcome, count) in BotProductionMetrics.generalProfitStartCounts()) {
        plr.sendMessage("General Profit ${outcome.name.lowercase().replace('_', ' ')} = $count")
    }
}

cmd("botblastfurnace", RIGHTS_DEV) {
    for ((stage, count) in BotProductionMetrics.furnaceCounts()) {
        plr.sendMessage("Blast Furnace ${stage.name.lowercase().replace('_', ' ')} = $count")
    }
}

cmd("botslayer", RIGHTS_DEV) {
    for ((stage, count) in BotProductionMetrics.slayerCounts()) {
        plr.sendMessage("Slayer ${stage.name.lowercase()} = $count")
    }
}

cmd("botprayer", RIGHTS_DEV) {
    val totals = BotProductionMetrics.prayerCounts()
    for ((stage, count) in totals) {
        plr.sendMessage("Prayer ${stage.name.lowercase()} = $count")
    }
    for (route in listOf("BURIAL", "WORSHIP")) {
        val elapsed = totals.getValue(BotProductionMetrics.PrayerStage.valueOf("${route}_MILLIS"))
        val xp = totals.getValue(BotProductionMetrics.PrayerStage.valueOf("${route}_XP_TENTHS"))
        if (elapsed > 0) plr.sendMessage("${route.lowercase()} XP per script hour = ${(xp * 360_000.0 / elapsed).toLong()}")
    }
}

cmd("botrunecrafting", RIGHTS_DEV) {
    for ((stage, count) in BotProductionMetrics.runecraftingCounts()) {
        plr.sendMessage("${stage.name.lowercase().replace('_', ' ')} = $count")
    }
}

cmd("botscript", RIGHTS_DEV) {
    val name = getInputFrom(0)
    for (nextPlr in world.players) {
        if (nextPlr.isRealBot()) {
            if (nextPlr.scriptStack.current()?.javaClass?.simpleName.equals(name, true)) {
                plr.sendMessage("Has script [$name] ${nextPlr.username}")
            }
        }
    }
}

cmd("forcescript", RIGHTS_DEV) {
    for (nextPlr in world.players) {
        if (nextPlr.isRealBot()) {
            nextPlr.bank.add(Item(Ore.IRON.item, 250))
            nextPlr.bank.add(Item(Ore.COAL.item, 250))
            nextPlr.smithing.staticLevel = BarType.STEEL.level
            nextPlr.scriptStack.pushHead(SmithingScriptFactory.getSmeltingScript(nextPlr, nextPlr.mining.staticLevel))
        }
    }
}

cmd("setbotcount", RIGHTS_DEV) {
    val amount = asInt(0)

}
cmd("goto", RIGHTS_DEV) {
    val name = getInputFrom(0).trim().uppercase().replace(' ', '_')
    for (zone in SubZone.entries) {
        if (zone.name == name) {
            plr.move(zone.inside)
            return@cmd
        }
    }
    for (zone in Zone.entries) {
        if (zone.name == name) {
            plr.move(zone.anchor)
            return@cmd
        }
    }
}
cmd("rockcrabs", RIGHTS_DEV) {

}
cmd("zonebots", RIGHTS_DEV) {
    for (nextPlr in world.players) {
        if (nextPlr.isRealBot()) {
            if (nextPlr.scriptStack.current() is ZonedBotScript) {
                plr.sendMessage("Has script [${nextPlr.scriptStack.current()?.javaClass?.simpleName}] ${nextPlr.username}")
            }
        }
    }
}

cmd("botstats", RIGHTS_DEV) {
    class BotStat(val totalLevel: Int, val combatLevel: Int, val username: String)

    val allStats = ArrayList<BotStat>(world.bots.onlineCount)
    for (plr in world.players) {
        if (plr.isRealBot()) {
            allStats += BotStat(plr.skills.sumOf { it.staticLevel }, plr.combatLevel, plr.username)
        }
    }
    val sortedTotalLevel = allStats.sortedByDescending { it.totalLevel }.toMutableList()
    val sortedCombatLevel = allStats.sortedByDescending { it.combatLevel }.toMutableList()
    val display = QuestJournalInterface("Bot level stats")
    display.addLine("TOTAL LEVEL")
    repeat(5) {
        if (sortedTotalLevel.isNotEmpty()) {
            val next = sortedTotalLevel.removeFirst()
            display.addLine("${next.username} | Total level: ${next.totalLevel}")
        }
    }
    display.addLine("COMBAT LEVEL")
    repeat(5) {
        if (sortedCombatLevel.isNotEmpty()) {
            val next = sortedCombatLevel.removeFirst()
            display.addLine("${next.username} | Combat level: ${next.combatLevel}")
        }
    }
    display.open(plr)
}

cmd("botskill", RIGHTS_DEV) {
    val id = asInt(0)
    var (level, levelUsername) = Pair<Int, String?>(0, null)
    for (plr in world.players) {
        if (plr.isRealBot()) {
            val newLevel = plr.skill(id).staticLevel
            if (newLevel > level) {
                level = newLevel
                levelUsername = plr.username
            }
        }
    }
    plr.sendMessage("Highest level for skill [${Skill.getName(id)}] $level, by $levelUsername")
}

cmd("botrich", RIGHTS_DEV) {
    var (value, valueUsername) = Pair<Long, String?>(0, null)
    for (plr in world.players) {
        if (plr.isRealBot()) {
            val newBankValue = plr.itemTracker.entrySet().sumOf {
                if (it.element == 995) {
                    it.count
                }
                val def = itemDef(it.element)
                if (!def.isTradeable || def.value < 1) {
                    0L
                } else {
                    (def.value * it.count).toLong()
                }
            }
            println(newBankValue) //todo test when one bot active with fiorcescipt
            if (newBankValue > value) {
                value = newBankValue
                valueUsername = plr.username
            }
        }
    }
    // 810K Rough estimate value of bot starting items.
    plr.sendMessage("Highest bank value ${NumberUtils.formatPrice(value - 810_000)}, by $valueUsername")
}

cmd("hasrunes", RIGHTS_DEV) {
    for (bot in world.players) {
        if (bot.isRealBot() && bot.inventory.containsAnyIds(Rune.ID_TO_RUNE.keys)) {
            plr.move(bot.position)
            break
        }
    }
}

cmd("saveall", RIGHTS_DEV) {
    plr.lock()
    plr.newDialogue().text("Starting mass save...").open()
    world.persistenceService.saveAll().thenRunAsync({
                                                        plr.unlock()
                                                        plr.newDialogue().text("Mass save complete.").open()
                                                    }, gameService.gameExecutor)
}

cmd("die", RIGHTS_DEV) {
    plr.damage(120, Hit.HitType.NORMAL)
}

/**
 * A command that re-dumps cache definitions.
 */
cmd("dumpcache", RIGHTS_DEV) {
    gameService.submit { CacheDumpUtils.dump() }
        .thenRunAsync({ plr.sendMessage("Cache dump complete.") }, gameService.gameExecutor)
    plr.sendMessage("Dumping cache data...")
}

/**
 * A command that creates and logs in bots. Arguments for amount and if their equipment should be randomized.
 */
cmd("bots", RIGHTS_DEV) {
    val username = "nhb"
    val count = if (args.isNotEmpty()) asInt(0) else 1
    val randomEquipment = if (args.size == 2) parseBoolean(args[1]) else false
    val array = WanderingFrequency.values()
    plr.submitAction(SmartWanderingAction(plr,
                                          Area.of(plr.position,
                                                  250),
                                          WanderingFrequency.NORMAL))
    repeat(count) {
        val bot = Bot.Builder(ctx).setUsername(username + it).build()
        bot.login().thenRun {
            bot.randomize()
            bot.submitAction(object : Action<Player>(bot, ActionType.SOFT, false, 5) {
                override fun run(): Boolean {
                    val npc = world.locator.findViewableNpcs(bot).firstOrNull()
                    if (!bot.combat.inCombat() && npc != null && npc.def().actions.contains("Attack") && npc.combatLevel > 0 && npc.isAlive) {
                        bot.combat.attack(npc)
                    }
                    delay = RandomUtils.inclusive(5, 25)
                    return false
                }
            })
            bot.submitAction(SmartWanderingAction(bot,
                                                  Area.of(
                                                      Luna.settings()
                                                          .game()
                                                          .startingPosition(),
                                                      250),
                                                  RandomUtils.random(
                                                      array)))
        }
    }
}

cmd("spawnbots", RIGHTS_DEV) {
    repeat(10) {

        val bot = Bot.Builder(ctx).setTemporary().setBrain(object : BotBrain() {
            override fun process(bot: Bot): BotCoordinator? {
                return null
            }
        }).setUsername("test$it").setTemporary().build()
        bot.speechStack.setDisableAll(true)
        bot.logManager.setStreamType(BotLogManager.BotStreamType.ALL)
        bot.login().thenRun {
            world.scheduleOnce(rand(2, 10)) {
                // FletchBotScript.testScript(bot)
            }
        }
    }
}

cmd("testscript", RIGHTS_DEV) {
    repeat(1) {
        val bot = Bot.Builder(ctx).setTemporary().setUsername("test$it").setTemporary().build()
        bot.speechStack.setDisableAll(true)
        bot.logManager.setStreamType(BotLogManager.BotStreamType.ALL)
        bot.login().thenRun {
            bot.bank.add(Item(Food.ID_TO_FOOD.keys.random(), 50_000))
            world.scheduleOnce(5) {
                bot.scriptStack.pushHead(LogoutBotScript(bot))
                // todo test rune essence mine
                /*if (rand(3) == 0) {
                    bot.scriptStack.pushHead(MineBotScript(bot,
                                                           setOf(Ore.TIN, Ore.COPPER),
                                                           Duration.INFINITE,
                                                           mutableListOf(SubZone.VARROCK_SE_MINE)))
                } else if (randBoolean()) {
                    bot.thieving.staticLevel = 60
                    bot.scriptStack.pushHead(PickpocketBotScript(bot,
                                                                 setOf(ThievingNpcType.GUARD,
                                                                       ThievingNpcType.KNIGHT_OF_ARDOUGNE),
                                                                 Duration.INFINITE,
                                                                 mutableListOf(SubZone.ARDOUGNE_SQUARE_THIEVING)))
                } else {
                    bot.thieving.staticLevel = 75
                    bot.scriptStack.pushHead(StealBotScript(bot,
                                                            if (randBoolean()) setOf(ThievingStallType.GEM) else
                                                                setOf(ThievingStallType.GEM,
                                                                      ThievingStallType.SILVER,
                                                                      ThievingStallType.SILK,
                                                                      ThievingStallType.SPICE,
                                                                      ThievingStallType.FUR),
                                                            Duration.INFINITE,
                                                            mutableListOf(SubZone.ARDOUGNE_SQUARE_THIEVING)))
                }*/
            }
        }
    }
}

/**
 * Deletes a saved record of a player.
 */
cmd("delete", RIGHTS_DEV) {
    plr.overlays.open(object : TextInput() {
        override fun input(player: Player, value: String) {
            plr.newDialogue().text("Are you sure you wish to delete all records for '$value' ?")
                .options("Yes",
                         {
                             world.persistenceService.delete(value)
                                 .thenRunAsync({ plr.sendMessage("Done, deleted $value") },
                                               gameService.gameExecutor)
                             plr.overlays.closeWindows()
                         },
                         "No",
                         { plr.overlays.closeWindows() }).open()
        }
    })
}

/**
 * A command that spawns a non-player character.
 */
cmd("npc", RIGHTS_DEV) {
    val npc = Npc(ctx, asInt(0), plr.position)
    world.addNpc(npc)
}
/**
 * A command that spawns a non-player character.
 */
cmd("npcblock", RIGHTS_DEV) {
    val area = Area.of(plr.position, 2)
    for (pos in area.computePositions()) {
        val npc = Npc(ctx, asInt(0), pos)
        world.addNpc(npc)
    }
}


/**
 * A command that spawns an object.
 */
cmd("object", RIGHTS_DEV) {
    val pos = plr.position
    world.addObject(id = asInt(0),
                    x = pos.x,
                    y = pos.y,
                    z = pos.z,
                    type = ObjectType.ALL[asInt(1)]!!,
                    plr = plr)
}

/**
 * A command that spawns an object.
 */
cmd("obj", RIGHTS_DEV) {
    val pos = plr.position
    world.addObject(id = asInt(0),
                    x = pos.x,
                    y = pos.y,
                    z = pos.z,
                    type = ObjectType.DEFAULT,
                    plr = plr)
}

cmd("ok", RIGHTS_DEV) {
    val bot = Bot.Builder(ctx).setUsername("elite111111")
        .setSpawnPosition(plr.position).build()
    bot.maxSkills()
    bot.login()

}
cmd("findnpc", RIGHTS_DEV) {
    val name = getInputFrom(0)
    val choices = ArrayList<Position>()
    for (next in world.npcs) {
        if (next.state == EntityState.ACTIVE && next.def().name.equals(name, true)) {
            choices += next.position
        }
    }
    plr.move(choices.random())
}
cmd("findfight", RIGHTS_DEV) {
    val choices = ArrayList<Position>()
    for (next in world.players) {
        if (next.combat.inCombat()) {
            choices += next.position
        }
    }
    plr.move(choices.random())
}
cmd("findbot", RIGHTS_DEV) {
    val subzones = EnumSet.noneOf(SubZone::class.java)
    val choices = ArrayList<SubZone>()
    for (next in world.players) {
        if (next.isRealBot() && !next.isViewableFrom(plr)) {
            subzones += next.subZones
        }
    }
    var count = 1
    plr.sendMessage("Viewable subzone list: ${subzones.size}")
    choices += subzones
    world.schedule(10, true) {
        if (plr.walking.isEmpty && !plr.overlays.hasWindow()) {
            if (choices.isNotEmpty()) {
                val nextSubzone = choices.removeAt(rand().nextInt(choices.size))
                plr.sendMessage("Moving to subzone #${count++}: $nextSubzone.")
                plr.move(world.locator.findNearestPlayer(nextSubzone.inside) { it.isRealBot() }?.position ?: nextSubzone.inside)
            } else {
                plr.sendMessage("Viewable subzone list has been exhausted.")
                it.cancel()
            }
        }
    }
}

/**
 * Simulates drops for whichever table is implemented.
 */
cmd("roll", RIGHTS_DEV) {
    val npc = asInt(0)
    var times = asInt(1)
    if (times > 50_000)
        times = 50_000
    val npcName = NpcDefinition.ALL[npc].orElseThrow().name
    plr.overlays.open(object : Bank.DynamicBankInterface("'$npcName x $times'") {
        override fun buildDisplayItems(player: Player?): ArrayList<Item> {
            val items = arrayListOf<Item>()
            val npcInstance = Npc(ctx, npc, plr.position)
            val table = DropTableHandler.getDropTable(npc)
            if (table != null) {
                repeat(times) {
                    items.addAll(table.roll(npcInstance, plr))
                }
            }
            return items
        }
    })
}


/**
 * A command that sends the current position.
 */
cmd("mypos", RIGHTS_DEV) {
    plr.sendMessage(plr.position)
    plr.sendMessage(plr.chunk)
    plr.sendMessage(plr.position.region)
    val topleftx = plr.position.x - 52
    val toplefty = plr.position.y - 52
    plr.sendMessage("Local pos: ${
        Position(plr.position.x - topleftx, plr.position.y - toplefty)
    }")
}

/**
 * A command that opens an interface.
 */
cmd("interface", RIGHTS_DEV) {
    val id = asInt(0)
    plr.overlays.open(StandardInterface(id))
}

/**
 * A command that opens a full screen interface, drawn over a full screen background interface.
 */
cmd("fsinterface", RIGHTS_DEV) {
    val primaryId = asInt(0)
    val secondaryId = asInt(1)
    plr.queue(FullScreenInterfaceMessageWriter(primaryId, secondaryId))
}

/**
 * A command that plays a sound.
 */
cmd("sound", RIGHTS_DEV) {
    val id = asInt(0)
    plr.queue(SoundMessageWriter(id, 1, 0))
}

/**
 * A command that plays a graphic.
 */
cmd("graphic", RIGHTS_DEV) {
    val id = asInt(0)
    plr.graphic(Graphic(id, 100, 0))
}

/**
 * A command that plays an animation.
 */
cmd("animation", RIGHTS_DEV) {
    val id = asInt(0)
    plr.animation(Animation(id))
}

cmd("npcanim", RIGHTS_DEV) {
    val npcId = asInt(0)
    val animationId = asInt(1)

    var npc = world.locator.findNearestNpc(plr, Position.VIEWING_DISTANCE) { it.id == npcId }
    if (npc == null) {
        npc = world.addNpc(npcId, plr.position.x, plr.position.y)
        world.scheduleOnce(5) {
            npc.animation(Animation(animationId, Animation.AnimationPriority.HIGH))
        }
    } else {
        npc.animation(Animation(animationId, Animation.AnimationPriority.HIGH))
    }
}

/**
 * A command that restores special attack energy fully.
 */
cmd("sa", RIGHTS_DEV) {
    plr.combat.specialBar.energy = 100
    plr.combat.specialBar.update()
}

/**
 * A command that resets all skill level boosts.
 */
cmd("resetboosts", RIGHTS_DEV) {
    plr.skills.resetAll()
}
