package game.npc.spawn.mythsGuild

import game.npc.spawn.ImportedShop
import io.luna.game.model.item.shop.Shop

/*
 * The shops of the Myths' Guild. The mythical capes of Jack do not exist in this game.
 */

ImportedShop.create("Myths' Guild Herbalist", 7953, pricing = Shop.StockPricing(0.7, 0.01)) {
    233 x 5 every 100 // Pestle and mortar
    227 x 45 every 100 // Vial of water
    229 x 50 every 100 // Vial
    221 x 50 every 20 // Eye of newt
}

ImportedShop.create("Myths' Guild Armoury", 7952, pricing = Shop.StockPricing(0.5, 0.001, 1.5)) {
    2368 x 1 every 500 // Shield right half
}

ImportedShop.create("Myths' Guild Weaponry", 8036, pricing = Shop.StockPricing(0.6, 0.02)) {
    1215 x 2 every 500 // Dragon dagger
    1305 x 2 every 500 // Dragon longsword
    1434 x 2 every 500 // Dragon mace
    1377 x 2 every 500 // Dragon battleaxe
}
