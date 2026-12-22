package game.npc.spawn.unkah

import game.npc.spawn.ImportedShop
import io.luna.game.model.item.shop.Shop

/*
 * Ishmael's stall in Unkah.
 */

ImportedShop.create("Ishmael's Fish He Sells", 10618, pricing = Shop.StockPricing(0.7, 0.01)) {
    303 x 5 every 100 // Small fishing net
    307 x 5 every 100 // Fishing rod
    309 x 5 every 100 // Fly fishing rod
    311 x 2 every 400 // Harpoon
    301 x 2 every 400 // Lobster pot
    313 x 1500 every 1 // Fishing bait
    314 x 1000 every 1 // Feather
    317 zero 10 every 300 // Raw shrimps
    327 x 200 every 1 // Raw sardine
    345 zero 10 every 900 // Raw herring
    321 zero 10 every 1200 // Raw anchovies
    335 zero 10 every 1500 // Raw trout
    349 zero 10 every 1800 // Raw pike
    331 zero 10 every 2100 // Raw salmon
    359 zero 10 every 2300 // Raw tuna
    377 zero 10 every 2600 // Raw lobster
    371 zero 10 every 2900 // Raw swordfish
}
