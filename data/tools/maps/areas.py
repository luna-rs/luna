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

# For objects whose shape depends on a varbit: which one of its shapes to use instead of the first. Most are the ways
# through Meiyerditch as they are once somebody has opened them, because Luna lacks the quest that does.
CHOSEN_SHAPES = {
    18116: 2,  # The mended ladder
    18122: 1, 18124: 1,  # The hole in the city wall, from above and from below
    18083: 2, 18084: 2,  # The table that hides a tunnel, moved aside
    18128: 1, 18129: 2, 18130: 2,  # Loose walls that are pushed over and bridge a gap
    18131: 1, 18132: 2, 18133: 2,
    18134: 1, 18135: 2, 18136: 2,
    39312: 12,  # Castle Gates of Darkmeyer with an option to enter
    57722: 8,  # Energy Barrier south of Port Phasmatys without a toll
    44595: 11,  # Rubble before the Necropolis with an option to climb over
}

# Objects that are larger than the shape they take, by the number of the shape, with their width and length.
SIZES = {
    57723: (1, 2),  # Energy Barrier south of Port Phasmatys
}

# Objects that are left out, by their newer number, x, y and plane, because they shut a place off for good.
LEFT_OUT = {
    # One barricade of Meiyerditch for each of two blocks that have no other way in.
    (17644, 3604, 3292, 0), (17644, 3637, 3322, 0),
}

# Options for objects that have none on the newer map, by the number of the option there. Without one the client does not
# let a player click them.
OPTIONS = {
    44049: {30: b"Open"},  # Gates of Menaphos
}

# The side that the hinge is on, for closed doors that swing as a leaf of a double door. Others are single doors.
LEAVES = {
    37938: "LEFT", 37937: "RIGHT",  # Crombwick Manor in Slepe
    39251: "LEFT", 39253: "RIGHT",  # Darkmeyer
    39507: "LEFT",  # Slepe, a mirrored door without a second leaf
}

# Newer objects that the scripts of the server name. Their 377 numbers are written to imported_objects.json.
SCRIPTED = {
    36522, 36523,  # City Gate of Prifddinas
    29613, 39313,  # Castle Gates of Darkmeyer
    39170,  # Cracked wall between Darkmeyer and Meiyerditch
    39172, 39173,  # Wall between Meiyerditch and the city wall
    44049, 44037, 44039,  # Gates of Menaphos and the unseen wall behind them
    44003,  # Rubble on the way to the Necropolis
    43989, 43990,  # Stepping stones of the Necropolis
    31757,  # Rocks between Corsair Cove and the Feldip Hills
    31758, 31759,  # Rocks between the resource area of Corsair Cove and the Feldip Hills
    31756, 34948, 34949,  # Gangplanks of Corsair Cove and Prifddinas
    41326,  # Shantay pass at Unkah
    31616,  # Magical Barrier of the Myths' Guild
    57723,  # Energy Barrier south of Port Phasmatys
    # Meiyerditch
    17955, 17961, 17958, 17959, 17960,  # Boat and the rocks beside it
    18034, 18036, 18037, 18038,  # Hole in the city wall and the rubble under it
    18070, 18071, 18072, 18073, 18089, 18090, 18093, 18094, 18097, 18098, 18109, 18110, 18111, 18112, 18113, 18114,
    18117, 18118,  # Floorboards
    18076, 18077, 18081, 18082, 18103, 18104,  # Walls that bridge a gap
    18078, 18088, 17980,  # Walls to crawl under and to push
    18061, 18085,  # Tunnel
    18086, 18087, 18095, 18096, 18105, 18106, 18107, 18108,  # Shelves
    18099, 18100,  # Washing line
}

# Options of newer NPCs that belong to something Luna does not have. The NPCs come without them.
LEFT_OUT_OPTIONS = {
    "Collect", "Exchange",  # Grand Exchange, and the store of the tool leprechaun
    "Relocate", "Redecorate", "Buy-plank",  # Construction
    "Catch", "Tease", "Fur Clothing",  # Hunter
    "Sing", "Enchant", "Repair",  # Crystal and Barrows equipment
    "Pay (north)", "Pay (south)", "Statistics", "Pet", "Join", "Charter", "Take-net", "Deposit-all",
}
