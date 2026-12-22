"""The two files of a map square: its ground and the objects on it."""
from cache_files import u16

PLANES = 4
SIZE = 64
BLOCKED = 1
BRIDGE = 2
OPEN_SEA = object()
# How far a floor is above the one below when its tile has no height of its own.
FLOOR_HEIGHT = 30


class Tile:
    __slots__ = "overlay", "shape", "flags", "underlay", "height"

    def __init__(self):
        self.overlay = self.shape = self.flags = self.underlay = 0
        # None for the height the client works out by itself.
        self.height = None


def read_ground(data, width):
    """The tiles by plane, x and y. The 377 cache has opcodes and overlays of one byte, newer ones of two."""
    at = 0

    def take():
        nonlocal at
        at += width
        return data[at - 1] if width == 1 else u16(data, at - 2)

    tiles = {}
    for plane in range(PLANES):
        for x in range(SIZE):
            for y in range(SIZE):
                tile = tiles[plane, x, y] = Tile()
                while opcode := take():
                    if opcode == 1:
                        tile.height = data[at]
                        at += 1
                        break
                    if opcode <= 49:
                        tile.overlay, tile.shape = take(), opcode - 2
                    elif opcode <= 81:
                        tile.flags = opcode - 49
                    else:
                        tile.underlay = opcode - 81
    return tiles


def write_ground(tiles):
    out = bytearray()
    for plane in range(PLANES):
        for x in range(SIZE):
            for y in range(SIZE):
                tile = tiles[plane, x, y]
                if tile.overlay:
                    out += bytes([tile.shape + 2, tile.overlay])
                if tile.flags:
                    out.append(tile.flags + 49)
                if tile.underlay:
                    out.append(tile.underlay + 81)
                usual = tile.height is None or plane > 0 and tile.height == FLOOR_HEIGHT
                out += b"\0" if usual else bytes([1, tile.height])
    return bytes(out)


def open_sea(water):
    """A square of nothing but water."""
    tiles = {}
    for plane in range(PLANES):
        for x in range(SIZE):
            for y in range(SIZE):
                tile = tiles[plane, x, y] = Tile()
                if plane == 0:
                    tile.overlay, tile.flags, tile.height = water, BLOCKED, 1
    return tiles


def read_objects(data):
    """The number, x, y, plane, type and rotation of every object."""
    at = 0

    def smart():
        nonlocal at
        if data[at] < 128:
            at += 1
            return data[at - 1]
        at += 2
        return u16(data, at - 2) - 0x8000

    result = []
    number = -1
    while True:
        step = part = smart()
        while part == 0x7fff:
            part = smart()
            step += part
        if step == 0:
            return result
        number += step
        place = 0
        while step := smart():
            place += step - 1
            result.append((number, place >> 6 & 63, place & 63, place >> 12, data[at] >> 2, data[at] & 3))
            at += 1


def write_objects(objects):
    out = bytearray()

    def smart(value):
        out.extend([value] if value < 128 else (value + 0x8000).to_bytes(2, "big"))

    last = -1
    by_number = {}
    for number, x, y, plane, kind, rotation in objects:
        by_number.setdefault(number, []).append((plane << 12 | x << 6 | y, kind << 2 | rotation))
    for number, places in sorted(by_number.items()):
        smart(number - last)
        last = number
        at = 0
        for place, look in sorted(places):
            smart(place - at + 1)
            at = place
            out.append(look)
        smart(0)
    smart(0)
    return bytes(out)
