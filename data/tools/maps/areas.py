"""Which squares of the newer map are added, by their x and y in squares of 64 tiles."""
from terrain import OPEN_SEA


def block(xs, ys):
    return {(x, y): (x, y) for x in range(xs[0], xs[1] + 1) for y in range(ys[0], ys[1] + 1)}


def sea(*squares):
    """Open water where the newer map has islands that are not wanted."""
    return {square: OPEN_SEA for square in squares}


AREAS = {
    # Zul-Andra and Zulrah's shrine. The coast north of it is in the 377 map.
    "zulandra": {**block((33, 35), (47, 47)), **sea((33, 46), (34, 46), (35, 46), (36, 46))},
    # Corsair Cove, its resource area and the Myths' Guild.
    "feldip": {**block((38, 41), (43, 45)), **block((37, 37), (43, 46)), (42, 45): (42, 45)},
    # The surface has an empty lawn where Prifddinas is. The city lies elsewhere on the newer map in the same layout, so
    # it is put in the place of the lawn, and the gates lead into it.
    "tirannwn": {**block((33, 33), (51, 53)), **block((34, 35), (53, 53)), **sea((33, 54), (34, 54)),
                 (35, 54): (35, 54), (34, 51): (50, 94), (35, 51): (51, 94), (34, 52): (50, 95), (35, 52): (51, 95)},
    # Meiyerditch, Darkmeyer, Ver Sinhaza and Slepe.
    "morytania": {(55, 52): (55, 52), **block((56, 58), (49, 53)), **block((59, 59), (50, 53)), **sea((59, 49))},
    # Menaphos, Unkah, the Necropolis with the Tombs of Amascut, and the east coast.
    "desert": {**block((49, 49), (41, 44)), **block((48, 48), (42, 44)), **block((50, 54), (41, 42)),
               (50, 43): (50, 43), **block((52, 54), (43, 43)), **block((53, 54), (44, 44)), **block((54, 54), (45, 47)),
               **block((55, 55), (44, 48))},
    # The peninsula south of the Piscatoris Fishing Colony with its west coast, and the sea between it and Gwenith. The
    # 377 map has the east of the peninsula, but nobody can walk on it.
    "piscatoris": {**block((36, 37), (55, 56)), **block((35, 35), (55, 57)), **sea(*block((33, 34), (55, 58)))},
    # The end of the Varrock Sewers, with the lair of Scurrius behind the broken bars.
    "scurrius": {(51, 154): (51, 154)},
}

# Squares of which only the coast is wanted: rectangles that stay, by their corner tiles from 0 to 63, as west, south,
# east and north. Everything else in them becomes open water.
COASTS = {
    (35, 54): [(47, 0, 63, 63)],  # The mountains north of Gwenith, without the islands for boats
    (49, 41): [(58, 44, 63, 63)],  # The south western tip of Menaphos
    (35, 55): [(26, 3, 63, 63), (47, 0, 63, 2)],  # The west coast of Piscatoris, without the islet south of it
    (35, 56): [(19, 0, 63, 63)],
    (35, 57): [(46, 0, 63, 13)],
}

# Parts of replaced squares that stay as they are in the 377 cache, in the form of COASTS.
KEPT = {
    (36, 56): [(23, 52, 63, 63)],  # The mine and the ferry of the Piscatoris Fishing Colony, whose rocks can be mined
    (37, 55): [(13, 0, 63, 28), (38, 29, 63, 63)],  # The shore north of the Tree Gnome Stronghold
}

# For objects whose shape depends on a varbit: which one of its shapes to use instead of the first.
CHOSEN_SHAPES = {}

# Minimap icons, by the number of their sprite in the newer cache, that no object of the 377 cache has under the same
# number. The value is the `mapfunction` picture of the 377 client that is the same or comes closest. Icons for things
# that Luna does not have stay out: starts of newer quests (1454, which is picture 6), poll booths, raids, singing
# bowls, sand pits, dyes, dairy cows, Death's Domain, Forestry and the docks for boats.
CLOSEST_ICONS = {
    1505: 64,  # House portal
    1511: 63,  # Hunter area
    1515: 67,  # Estate agent
    1516: 68,  # Sawmill
    1518: 49,  # Agility shortcut, shown as agility training
    1534: 12,  # Dungeon that the newer map links to, shown as a dungeon
}

# Newer objects that shut a place off until a script lets the player through. There are no scripts for them yet, so they
# are left out.
LEFT_OUT = {
    36522, 36523,  # City Gate of Prifddinas
    39312, 39313,  # Castle Gates of Darkmeyer
    39170,  # Cracked wall between Darkmeyer and Meiyerditch
    17644, 17645, 17646,  # Barricades in the streets of Meiyerditch
    44049, 44037,  # Gates of Menaphos and the unseen wall behind them
    44595,  # Rubble on the way to the Necropolis
    31757,  # Rocks between Corsair Cove and the Feldip Hills
}

# Newer objects that stay, but that a player can walk through.
WALKED_THROUGH = {
    41326,  # Shantay pass at Unkah
    31616,  # Magical Barrier of the Myths' Guild
    57722,  # Energy Barrier south of Port Phasmatys
}

# Tiles, by x, y and plane, that the newer map blocks because a script moves the player over them.
OPENED_TILES = {
    (2456, 2861, 1), (2457, 2861, 1), (2458, 2861, 1),  # Under the Magical Barrier of the Myths' Guild
    (3348, 2759, 0),  # Under the rubble on the way to the Necropolis
    (2546, 2872, 0),  # Under the rocks between Corsair Cove and the Feldip Hills
}
