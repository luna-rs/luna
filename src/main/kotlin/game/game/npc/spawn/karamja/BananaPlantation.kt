package game.npc.spawn.karamja

import api.attr.Attr
import api.attr.getValue
import api.attr.setValue
import io.luna.game.model.mob.Player

/**
 * Whether Luthas has given the player the job of filling the crate.
 */
var Player.bananaCrateJob by Attr.boolean().persist("banana_crate_job")

/**
 * How many bananas the player has packed into the crate.
 */
var Player.bananaCrateBananas by Attr.int().persist("banana_crate_bananas")
