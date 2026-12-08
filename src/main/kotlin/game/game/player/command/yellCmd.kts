package game.player.command

import api.predef.*

cmd("yell") {
    world.yellChat.send(plr, args.joinToString(" "))
}
