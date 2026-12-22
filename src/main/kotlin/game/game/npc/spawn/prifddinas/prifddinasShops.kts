package game.npc.spawn.prifddinas

import game.npc.spawn.ImportedShop
import io.luna.game.model.item.shop.Shop

/*
 * The shops and stalls of Prifddinas. Amrod and Lliann only deal in crystal and elven clothes, which this game does not
 * have, and Islwyn's bows and shields are in game.content.tirannwn.
 */

ImportedShop.create("Aneirin's Armour", 9157, pricing = Shop.StockPricing(0.6, 0.02)) {
    1121 x 4 every 300 // Mithril platebody
    1123 x 3 every 400 // Adamant platebody
    1113 x 1 every 15000 // Rune chainbody
    1071 x 4 every 300 // Mithril platelegs
    1073 x 3 every 400 // Adamant platelegs
    1079 x 1 every 15000 // Rune platelegs
    1085 x 4 every 300 // Mithril plateskirt
    1091 x 3 every 400 // Adamant plateskirt
    1093 x 1 every 15000 // Rune plateskirt
    1159 x 4 every 300 // Mithril full helm
    1161 x 3 every 400 // Adamant full helm
    1163 x 1 every 15000 // Rune full helm
}

ImportedShop.create("Branwen's Farming Shop", 9167, pricing = Shop.StockPricing(0.7, 0.01)) {
    5341 x 500 every 10 // Rake
    5343 x 500 every 10 // Seed dibber
    5329 x 500 every 10 // Secateurs
    952 x 500 every 10 // Spade
    5325 x 500 every 120 // Gardening trowel
    5331 x 500 every 10 // Watering can
    5350 x 500 every 10 // Plant pot
    6032 x 500 every 10 // Compost
    5418 x 500 every 10 // Empty sack
    5376 x 500 every 10 // Basket
    1925 x 100 every 10 // Bucket
}

ImportedShop.create("Prifddinas Spice Stall", 9161, pricing = Shop.StockPricing(0.7, 0.02)) {
    2007 x 1 every 100 // Spice
    946 x 1 every 2 // Knife
    1550 x 2 every 5 // Garlic
}

ImportedShop.create("Iorwerth's Arms", 9156, pricing = Shop.StockPricing(0.25, 0.01, 1.5)) {
    1211 x 4 every 100 // Adamant dagger
    1213 x 3 every 100 // Rune dagger
    1215 x 2 every 500 // Dragon dagger
    1331 x 2 every 500 // Adamant scimitar
    1333 x 1 every 1000 // Rune scimitar
    3200 x 7 every 100 // Adamant halberd
    3202 x 7 every 100 // Rune halberd
    3204 x 5 every 500 // Dragon halberd
}

ImportedShop.create("Prifddinas Foodstuffs", 9154, pricing = Shop.StockPricing(0.7, 0.01)) {
    1933 x 3 every 100 // Pot of flour
    1927 x 3 every 100 // Bucket of milk
    339 x 3 every 100 // Cod
    333 x 3 every 100 // Trout
    365 x 3 every 100 // Bass
    2003 x 10 every 100 // Stew
    2309 x 10 every 100 // Bread
    1985 x 10 every 100 // Cheese
    1942 x 10 every 100 // Potato
    1957 x 10 every 100 // Onion
    1982 x 10 every 100 // Tomato
    1965 x 10 every 100 // Cabbage
    1963 x 10 every 100 // Banana
    1951 x 3 every 100 // Redberries
    2132 x 5 every 100 // Raw beef
    2138 x 5 every 100 // Raw chicken
    1973 x 10 every 100 // Chocolate bar
    1891 x 5 every 100 // Cake
}

ImportedShop.create("Amlodd's Magical Supplies", 9169, pricing = Shop.StockPricing(0.55, 0.001)) {
    556 x 5000 every 10 // Air rune
    555 x 5000 every 10 // Water rune
    557 x 5000 every 10 // Earth rune
    554 x 5000 every 10 // Fire rune
    558 x 5000 every 10 // Mind rune
    559 x 5000 every 10 // Body rune
    562 x 250 every 10 // Chaos rune
    561 x 250 every 30 // Nature rune
    564 x 250 every 30 // Cosmic rune
    563 x 250 every 30 // Law rune
    560 x 250 every 15 // Death rune
    565 x 250 every 30 // Blood rune
}

ImportedShop.create("Elgan's Exceptional Staffs!", 9155, pricing = Shop.StockPricing(0.55, 0.01)) {
    1391 x 5 every 100 // Battlestaff
    1379 x 5 every 100 // Staff
    1389 x 5 every 200 // Magic staff
    1381 x 2 every 1000 // Staff of air
    1383 x 2 every 1000 // Staff of water
    1385 x 2 every 1000 // Staff of earth
    1387 x 2 every 1000 // Staff of fire
}

ImportedShop.create("Farming Supplies", 9138, pricing = Shop.StockPricing(0.0, 0.001), slot = 5) {
    6036 x 1000 every 1 // Plant cure
    6032 x 1000 every 1 // Compost
    5341 x 1000 every 1 // Rake
    5350 x 1000 every 1 // Plant pot
    5331 x 1000 every 1 // Watering can
    5325 x 1000 every 1 // Gardening trowel
    5343 x 1000 every 1 // Seed dibber
}

ImportedShop.create("Prifddinas Gem Stall", 9163, pricing = Shop.StockPricing(0.8, 0.02)) {
    1607 x 2 every 15000 // Sapphire
    1605 x 1 every 35000 // Emerald
    1603 x 1 every 60000 // Ruby
    1601 zero 10 every 4000 // Diamond
}

ImportedShop.create("Guinevere's Dyes", 9164, pricing = Shop.StockPricing(0.55, 0.01, 1.3)) {
    1763 x 10 every 100 // Red dye
    1765 x 10 every 100 // Yellow dye
    1767 x 10 every 100 // Blue dye
    1769 x 10 every 100 // Orange dye
    1771 x 10 every 100 // Green dye
    1773 x 10 every 100 // Purple dye
}

ImportedShop.create("Prifddinas General Store", 9158, pricing = Shop.StockPricing(0.4, 0.03, 1.3), general = true) {
    1931 x 3 every 100 // Pot
    1935 x 2 every 100 // Jug
    1925 x 2 every 100 // Bucket
    1923 x 2 every 50 // Bowl
    1887 x 2 every 50 // Cake tin
    229 x 10 every 100 // Vial
    590 x 2 every 100 // Tinderbox
    1755 x 2 every 100 // Chisel
    952 x 2 every 100 // Spade
    2347 x 5 every 100 // Hammer
    946 x 2 every 100 // Knife
    970 x 50 every 200 // Papyrus
}

ImportedShop.create("Gwyn's Mining Emporium", 9159, pricing = Shop.StockPricing(0.6, 0.02)) {
    1267 x 5 every 100 // Iron pickaxe
    1269 x 4 every 200 // Steel pickaxe
    1273 x 3 every 300 // Mithril pickaxe
    1271 x 2 every 500 // Adamant pickaxe
    1275 x 1 every 600 // Rune pickaxe
    1755 x 10 every 100 // Chisel
}

ImportedShop.create("Iwan's Maces", 9153, pricing = Shop.StockPricing(0.6, 0.01)) {
    1428 x 3 every 3000 // Mithril mace
    1430 x 2 every 5000 // Adamant mace
    1432 x 1 every 8000 // Rune mace
}

ImportedShop.create("Prifddinas Herbal Supplies", 9168, pricing = Shop.StockPricing(0.7, 0.01)) {
    233 x 3 every 100 // Pestle and mortar
    229 x 100 every 500 // Vial
    227 x 100 every 500 // Vial of water
    221 x 50 every 10 // Eye of newt
}

ImportedShop.create("Prifddinas' Seamstress", 9165, pricing = Shop.StockPricing(0.4, 0.02, 1.3)) {
    1734 x 100 every 5 // Thread
    1733 x 3 every 100 // Needle
    1759 x 20 every 100 // Ball of wool
    950 x 5 every 100 // Silk
    6814 x 3 every 100 // Fur
    948 x 3 every 10 // Bear fur
    958 x 3 every 100 // Grey wolf fur
}

ImportedShop.create("Prifddinas Silver Stall", 9160, pricing = Shop.StockPricing(0.7, 0.02)) {
    1714 x 2 every 100 // Unstrung symbol
    442 x 1 every 2000 // Silver ore
    2355 x 1 every 1000 // Silver bar
}

ImportedShop.create("Construction Supplies", 9140, pricing = Shop.StockPricing(0.5, 0.0001, 1.3), slot = 4) {
    4819 x 1000 every 100 // Bronze nails
    4820 x 1000 every 100 // Iron nails
    1539 x 1000 every 100 // Steel nails
}

ImportedShop.create("Sian's Ranged Weaponry", 9166, pricing = Shop.StockPricing(0.55, 0.01)) {
    888 x 700 every 60 // Mithril arrow
    890 x 600 every 120 // Adamant arrow
    892 x 500 every 130 // Rune arrow
    853 x 5 every 100 // Maple shortbow
    851 x 5 every 100 // Maple longbow
    857 x 5 every 150 // Yew shortbow
    855 x 5 every 150 // Yew longbow
}
