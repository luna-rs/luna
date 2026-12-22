package game.npc.spawn.darkmeyer

import game.npc.spawn.ImportedShop
import io.luna.game.model.item.shop.Shop

/*
 * The shops of Darkmeyer, without the clothes of the vyres.
 */

ImportedShop.create("Darkmeyer General Store", 9721, pricing = Shop.StockPricing(0.4, 0.03, 1.3), general = true) {
    1931 x 10 every 50 // Pot
    1935 x 10 every 50 // Jug
    1925 x 10 every 50 // Bucket
    1923 x 10 every 50 // Bowl
    590 x 5 every 80 // Tinderbox
    1755 x 5 every 80 // Chisel
    2347 x 5 every 80 // Hammer
    946 x 5 every 80 // Knife
    952 x 5 every 80 // Spade
    1733 x 5 every 50 // Needle
    1734 x 20 every 20 // Thread
    954 x 5 every 80 // Rope
}

ImportedShop.create("Darkmeyer Lantern Shop", 9720, pricing = Shop.StockPricing(0.4, 0.03, 1.2)) {
    590 x 5 every 50 // Tinderbox
    36 x 20 every 80 // Candle
    596 x 10 every 100 // Torch
    4525 x 5 every 100 // Oil lamp
    4535 x 5 every 100 // Oil lantern
    4546 x 5 every 100 // Bullseye lantern
}

ImportedShop.create("Darkmeyer Meat Shop", 9723, pricing = Shop.StockPricing(0.6, 0.03)) {
    2132 x 15 every 100 // Raw beef
    2138 x 15 every 100 // Raw chicken
    2134 x 20 every 100 // Raw rat meat
    2136 x 10 every 120 // Raw bear meat
}

ImportedShop.create("Darkmeyer Seamstress", 9724, pricing = Shop.StockPricing(0.4, 0.02, 1.3)) {
    1733 x 8 every 50 // Needle
    1734 x 50 every 20 // Thread
    1759 x 20 every 50 // Ball of wool
    950 x 5 every 100 // Silk
    6814 x 3 every 100 // Fur
}
