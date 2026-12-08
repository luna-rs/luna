package game.content.tearsOfGuthix

import api.predef.*
import api.predef.ext.*
import io.luna.game.event.impl.LoginEvent
import io.luna.game.event.impl.ServerStateChangedEvent.ServerLaunchEvent

TearsOfGuthix.initialize()

on(ServerLaunchEvent::class) { world.schedule(1) { TearsOfGuthix.tick() } }

on(LoginEvent::class) { TearsOfGuthix.login(plr) }

object1(TearsOfGuthix.JUNA) { Juna.talk(plr) }

object1(TearsOfGuthix.WEEPING_WALL) { TearsOfGuthix.collect(plr, gameObject.position) }
