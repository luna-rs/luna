"""Object, NPC, floor and animation definitions of both caches."""
import colorsys
import re
from copy import copy

from cache_files import name_hash, number, u16
from models import CLASSIC_TEXTURES

NONE = 0xffff
WALLS = {0, 1, 2, 3, 9}
TAGS = re.compile(rb"<[^>]*>")


class Reader:
    def __init__(self, data, at=0):
        self.data, self.at = data, at

    def take(self, size):
        self.at += size
        if self.at > len(self.data):
            raise ValueError("definition is cut short")
        return number(self.data, self.at - size, size)

    def text(self, end):
        start = self.at
        self.at = self.data.index(end, start) + 1
        return self.data[start:self.at - 1]


class ObjectShape:
    """What an object looks like and how it blocks. Attributes without a 377 counterpart are left out."""

    def __init__(self):
        self.name = b""
        self.models = None
        self.types = None
        self.width = self.length = 1
        # Attributes that are only present or absent, by their 377 number.
        self.marks = set()
        # Attributes that are copied as they are: number of bytes and value.
        self.values = {}
        self.options = {}
        self.colours = []
        self.textures = []
        self.shapes = None
        # The icon on the minimap: a picture of `mapfunction` in the 377 cache, a map element in the newer one.
        self.icon = None
        # Blocks the tile when it lies on the ground (type 22).
        self.blocks_as_decoration = False

    def set_models(self, models, types):
        if models and self.models is None:
            self.models, self.types = models, types

    @property
    def animation(self):
        value = self.values.get(24, (2, NONE))[1]
        return None if value == NONE else value

    @property
    def interactive(self):
        chosen = self.values.get(19)
        if chosen:
            return chosen[1] == 1
        return bool(self.options) or self.models is not None and (self.types is None or self.types[0] == 10)

    def is_closed_door(self, kind):
        """Whether it is a wall (types 0 to 3 and 9) that a player has to open first."""
        return kind in WALLS and 17 not in self.marks and any(text.lower() == b"open" for text in self.options.values())

    def footprint(self):
        """What has to be equal for an object of one cache to stand in for the same one of the other."""
        return (self.name.lower(), self.width, self.length, tuple(self.types or ()), self.models is None,
                17 in self.marks, 18 in self.marks, 74 in self.marks)


COPIED_BYTES = {19: 1, 28: 1, 29: 1, 39: 1, 69: 1, 75: 1, 24: 2, 65: 2, 66: 2, 67: 2, 68: 2, 70: 2, 71: 2, 72: 2}
MARKS = {17, 18, 21, 22, 23, 62, 64, 73, 74}


def _shared_attribute(shape, attribute, reader, text_end):
    """Reads an attribute both caches have. False if it is not one of those."""
    if attribute == 1:
        pairs = [(reader.take(2), reader.take(1)) for _ in range(reader.take(1))]
        shape.set_models([model for model, _ in pairs], [kind for _, kind in pairs])
    elif attribute == 2:
        shape.name = reader.text(text_end)
    elif attribute == 5:
        shape.set_models([reader.take(2) for _ in range(reader.take(1))], None)
    elif attribute == 14:
        shape.width = reader.take(1)
    elif attribute == 15:
        shape.length = reader.take(1)
    elif attribute in MARKS:
        shape.marks.add(attribute)
    elif attribute in COPIED_BYTES:
        shape.values[attribute] = COPIED_BYTES[attribute], reader.take(COPIED_BYTES[attribute])
    elif 30 <= attribute < 35:
        shape.options[attribute] = reader.text(text_end)
    elif attribute == 40:
        shape.colours = [(reader.take(2), reader.take(2)) for _ in range(reader.take(1))]
    else:
        return False
    return True


def read_classic_object(data):
    shape, reader = ObjectShape(), Reader(data)
    while attribute := reader.take(1):
        if _shared_attribute(shape, attribute, reader, b"\n"):
            continue
        if attribute == 3 or 35 <= attribute < 39:
            reader.text(b"\n")
        elif attribute == 60:
            shape.icon = reader.take(2)
        elif attribute == 77:
            reader.take(4)
            shape.shapes = [reader.take(2) for _ in range(reader.take(1) + 1)]
        else:
            raise ValueError(f"unknown attribute {attribute}")
    return shape


def read_newer_object(data):
    shape, reader = ObjectShape(), Reader(data)
    while attribute := reader.take(1):
        if _shared_attribute(shape, attribute, reader, b"\0"):
            continue
        if attribute == 6:
            pairs = [(reader.take(4), reader.take(1)) for _ in range(reader.take(1))]
            shape.set_models([model for model, _ in pairs], [kind for _, kind in pairs])
        elif attribute == 7:
            shape.set_models([reader.take(4) for _ in range(reader.take(1))], None)
        elif attribute == 27:
            shape.blocks_as_decoration = True
        elif attribute == 41:
            shape.textures = [(reader.take(2), reader.take(2)) for _ in range(reader.take(1))]
        elif attribute in (77, 92, 97, 98):
            size = 2 if attribute < 97 else 3
            none = (1 << 8 * size) - 1
            reader.take(4)
            other = reader.take(size) if attribute in (92, 98) else none
            shape.shapes = [reader.take(size) for _ in range(reader.take(1) + 1)] + [other]
            shape.shapes = [None if value == none else value for value in shape.shapes]
        elif attribute == 81:
            reader.take(1)
            shape.marks.add(21)
        elif attribute in (3, 35, 36, 37, 38):
            reader.text(b"\0")
        elif attribute == 42:
            reader.take(reader.take(1))
        elif attribute == 78:
            reader.take(4)
        elif attribute == 79:
            reader.take(6)
            reader.take(2 * reader.take(1))
        elif attribute == 100:
            reader.take(2)
            reader.text(b"\0")
        elif attribute == 101:
            reader.take(13)
            reader.text(b"\0")
        elif attribute == 102:
            reader.take(15)
            reader.text(b"\0")
        elif attribute == 249:
            for _ in range(reader.take(1)):
                text = reader.take(1)
                reader.take(3)
                if text:
                    reader.text(b"\0")
                else:
                    reader.take(4)
        elif attribute in (89, 90, 94):
            pass
        elif attribute in (91, 95, 96):
            reader.take(1)
        elif attribute == 82:
            shape.icon = reader.take(2)
        elif attribute in (60, 61):
            reader.take(2)
        elif attribute == 93:
            reader.take(6)
        else:
            raise ValueError(f"unknown attribute {attribute}")
    if reader.at != len(data):
        raise ValueError("definition has bytes left over")
    if 69 in shape.values:
        # The sides it cannot be used from are four bits. The newer game has a fifth that would block the others once a
        # 377 client or server turns them with the object.
        shape.values[69] = 1, shape.values[69][1] & 0xf
    # The 377 client would show the newer colour tags as text.
    shape.name = TAGS.sub(b"", shape.name)
    shape.options = {attribute: TAGS.sub(b"", text) for attribute, text in shape.options.items()}
    return shape


def write_object(shape, models, animation, colours, marks, values):
    """A 377 definition. Models, animation, colours, marks and values are passed because they change on the way."""
    out = bytearray()
    if models:
        if shape.types is None:
            out += bytes([5, len(models)]) + b"".join(model.to_bytes(2, "big") for model in models)
        else:
            out += bytes([1, len(models)])
            out += b"".join(model.to_bytes(2, "big") + bytes([kind]) for model, kind in zip(models, shape.types))
    if shape.name and shape.name != b"null":
        out += b"\x02" + shape.name + b"\n"
    out += bytes([14, shape.width, 15, shape.length])
    out += bytes(sorted(marks))
    for attribute, (size, value) in sorted(values.items()):
        out += bytes([attribute]) + value.to_bytes(size, "big")
    if animation is not None:
        out += b"\x18" + animation.to_bytes(2, "big")
    for attribute, text in sorted(shape.options.items()):
        out += bytes([attribute]) + text + b"\n"
    if colours:
        out += bytes([40, len(colours)])
        out += b"".join(old.to_bytes(2, "big") + new.to_bytes(2, "big") for old, new in colours)
    return bytes(out + b"\0")


def rgb(colour):
    """The 24 bit colour of a face colour, which has 6 bits of hue, 3 of saturation and 7 of lightness."""
    parts = colorsys.hls_to_rgb((colour >> 10) / 64, (colour & 127) / 128, (colour >> 7 & 7) / 8)
    return int.from_bytes(bytes(round(part * 255) for part in parts), "big")


class Floors:
    """
    Gives newer floors a number in flo.dat, where underlays and overlays share one list.

    A tile has one byte for its overlay, and an underlay shares its byte with other things, so an underlay cannot have
    a number above 174. New ones take slots that no square of the 377 map uses.
    """

    UNDERLAYS = 174
    LIMIT = 255
    WATER = 1

    def __init__(self, data, used, newer, texture_colours):
        self.texture_colours = texture_colours
        self.floors = []
        reader = Reader(data)
        for _ in range(reader.take(2)):
            start = reader.at
            floor = self._read(reader, b"\n")
            self.floors.append((floor, data[start:reader.at]))
        self.free = [i for i in range(1, len(self.floors) + 1) if i not in used]
        self.underlays = {file: number(content, 1, 3) if content[0] == 1 else 0
                          for file, content in newer.files(2, 1).items()}
        self.overlays = {file: self._read(Reader(content), b"\0") for file, content in newer.files(2, 4).items()}
        self.numbers = {}
        water = [i for i, (floor, _) in enumerate(self.floors, 1) if floor["texture"] == self.WATER]
        self.water = water[0]
        self.added = 0

    @staticmethod
    def _read(reader, text_end):
        floor = dict(colour=0, texture=-1, hides=True, map=None)
        while attribute := reader.take(1):
            if attribute == 1:
                floor["colour"] = reader.take(3)
            elif attribute == 2:
                floor["texture"] = reader.take(1)
            elif attribute == 5:
                floor["hides"] = False
            elif attribute == 6:
                reader.text(text_end)
            elif attribute == 7:
                floor["map"] = reader.take(3)
            elif attribute != 3:
                raise ValueError(f"unknown floor attribute {attribute}")
        return floor

    def is_water(self, overlay):
        """Whether a newer overlay is a river or the sea. Textures from 130 on are shades of sea."""
        texture = self.overlays[overlay - 1]["texture"] if overlay else -1
        return texture == self.WATER or texture >= 130

    def overlay(self, newer):
        if newer == 0:
            return 0
        if self.is_water(newer):
            return self.water
        floor = self.overlays[newer - 1]
        if floor["texture"] >= CLASSIC_TEXTURES:
            floor = dict(floor, colour=rgb(self.texture_colours[floor["texture"]]), texture=-1)
        return self._number(("overlay", newer), floor)

    def underlay(self, newer):
        if newer == 0:
            return 0
        colour = self.underlays[newer - 1]
        return self._number(("underlay", newer), dict(colour=colour, texture=-1, hides=True, map=None))

    def _number(self, key, floor):
        if key in self.numbers:
            return self.numbers[key]
        under = key[0] == "underlay"
        for i, (known, _) in enumerate(self.floors, 1):
            same_colour = (known["colour"], known["texture"], known["map"]) == (floor["colour"], -1, None)
            if (same_colour and i <= self.UNDERLAYS) if under else known == floor:
                self.numbers[key] = i
                if i in self.free:
                    self.free.remove(i)
                return i
        content = bytearray(b"\x01" + floor["colour"].to_bytes(3, "big"))
        if floor["texture"] >= 0:
            content += bytes([2, floor["texture"]])
        if not floor["hides"]:
            content.append(5)
        if floor["map"] is not None:
            content += b"\x07" + floor["map"].to_bytes(3, "big")
        entry = floor, bytes(content + b"\0")
        if under or len(self.floors) >= self.LIMIT:
            if not self.free:
                raise ValueError("no room for another floor")
            slot = self.free.pop(0)
            self.floors[slot - 1] = entry
        else:
            self.floors.append(entry)
            slot = len(self.floors)
        self.added += 1
        self.numbers[key] = slot
        return slot

    def write(self):
        return len(self.floors).to_bytes(2, "big") + b"".join(content for _, content in self.floors)


class Animations:
    """Adds newer animations behind the 377 ones. Those driven by a skeleton file instead of frames are left out."""

    MOST_FRAMES = 255
    # The client unpacks a file into a buffer of 65,000 bytes.
    MOST_BYTES = 60000

    def __init__(self, data, newer, versions):
        self.data = bytearray(data)
        self.count = u16(data, 0)
        self.newer, self.versions = newer, versions
        self.sequences = newer.files(2, 12)
        self.groups = {}
        self.numbers = {}
        self.frame_numbers = {}
        # The frames that wait to be written, by rig.
        self.waiting = {}

    def number(self, newer, rules=False):
        """
        The 377 number of a newer animation, or None if the client cannot play it. With rules it also keeps which
        animation goes first and whether it stops a walk, which matter for NPCs and not for objects.
        """
        key = (newer, "rules") if rules else newer
        if key not in self.numbers:
            self.numbers[key] = self._add(self.sequences[newer], rules) if newer in self.sequences else None
        return self.numbers[key]

    def _add(self, data, rules):
        frames, durations, loop, kept = self._read(data)
        try:
            numbers = [self._frame(frame) for frame in frames[:self.MOST_FRAMES]]
        except KeyError:
            return None
        if not numbers:
            return None
        self.data += bytes([1, len(numbers)])
        for frame, duration in zip(numbers, durations):
            self.data += frame.to_bytes(2, "big") + b"\xff\xff" + max(1, duration).to_bytes(2, "big")
        if loop is not None:
            self.data += b"\x02" + loop.to_bytes(2, "big")
        if rules:
            self.data += kept
        self.data += b"\0"
        self.count += 1
        return self.count - 1

    @staticmethod
    def _read(data):
        """
        The frames, how long each is shown, how many are repeated, and the attributes about priority as they are stored.
        Stops at the first attribute after them.
        """
        reader = Reader(data)
        frames, durations, loop, kept = [], [], None, bytearray()
        while attribute := reader.take(1):
            if attribute == 1:
                count = reader.take(2)
                durations = [reader.take(2) for _ in range(count)]
                low = [reader.take(2) for _ in range(count)]
                frames = [value | reader.take(2) << 16 for value in low]
            elif attribute == 2:
                loop = reader.take(2)
            elif attribute in (6, 7):
                reader.take(2)
            elif attribute in (5, 8, 9, 10, 11):
                kept += bytes([attribute, reader.take(1)])
            elif attribute == 16:
                reader.take(1)
            elif attribute == 3:
                reader.take(reader.take(1))
            elif attribute == 4:
                kept.append(attribute)
            else:
                break
        return frames, durations, loop, bytes(kept)

    def _frame(self, frame):
        if frame not in self.frame_numbers:
            group = frame >> 16
            if group not in self.groups:
                self.groups[group] = self.newer.files(0, group)
            content = self.groups[group][frame & 0xffff]
            added = len(self.versions["anim_index"]) // 2
            self.versions["anim_index"].extend(b"\0\0")
            self.frame_numbers[frame] = added
            self.waiting.setdefault(u16(content, 0), []).append((added, content))
        return self.frame_numbers[frame]

    def _rig(self, rig):
        """Newer rigs store the sizes of all label lists before the lists, 377 rigs each size in front of its list."""
        data = self.newer.group(1, rig)
        steps = data[0]
        out = bytearray(data[:1 + steps])
        at = 1 + steps * 2
        for size in data[1 + steps:1 + steps * 2]:
            out += bytes([size]) + data[at:at + size]
            at += size
        return bytes(out)

    def write(self):
        for rig, frames in self.waiting.items():
            skeleton = self._rig(rig)
            batch, size = [], len(skeleton)
            for frame in frames + [None]:
                if batch and (frame is None or size + len(frame[1]) + 8 > self.MOST_BYTES):
                    self._write_file(skeleton, batch)
                    batch, size = [], len(skeleton)
                if frame:
                    batch.append(frame)
                    size += len(frame[1]) + 8
        self.waiting = {}
        self.data[:2] = self.count.to_bytes(2, "big")
        return bytes(self.data)

    def _write_file(self, skeleton, frames):
        heads, flags, amounts = bytearray(), bytearray(), bytearray()
        for frame, content in frames:
            steps = content[2]
            heads += frame.to_bytes(2, "big") + bytes([steps])
            flags += content[3:3 + steps]
            amounts += content[3 + steps:]
        durations = b"\x01" * len(frames)
        lengths = b"".join(len(part).to_bytes(2, "big") for part in (heads, flags, amounts, durations))
        file = self.versions.add(self.versions.cache.ANIMATIONS,
                                 len(frames).to_bytes(2, "big") + bytes(heads + flags + amounts) + durations + skeleton
                                 + lengths)
        for frame, _ in frames:
            self.versions["anim_index"][frame * 2:frame * 2 + 2] = file.to_bytes(2, "big")


class Icons:
    """
    Finds the 377 minimap icon for a map element of the newer cache.

    Both caches have the marker objects of the 377 icons under the same numbers, which tells the picture that each icon
    became. Several elements share a picture, so they are compared by that.
    """

    def __init__(self, newer, classic_shapes, newer_shapes, closest):
        self.pictures = {element: self._picture(content) for element, content in newer.files(2, 35).items()}
        self.icons = dict(closest)
        for classic, other in zip(classic_shapes, newer_shapes):
            picture = self.pictures.get(other.icon) if other is not None else None
            if classic.icon is not None and picture is not None:
                self.icons[picture] = classic.icon

    @staticmethod
    def _picture(content):
        """The sprite of an element, or None if it only has a text. Only the category can come before it."""
        reader = Reader(content)
        attribute = reader.take(1)
        if attribute == 19:
            reader.take(2)
            attribute = reader.take(1)
        if attribute != 1:
            return None
        # A number above 32,767 takes four bytes, and the first bit tells which it is.
        high = reader.take(2)
        return (high & 0x7fff) << 16 | reader.take(2) if high & 0x8000 else high

    def number(self, element):
        """The 377 icon of an element, or None if that cache has nothing like it."""
        picture = self.pictures.get(element)
        return None if picture is None else self.icons.get(picture)


class Objects:
    """Gives newer objects a 377 number. One that is the same in both caches keeps the 377 definition."""

    # The scene of the client has 15 bits for the number of an object.
    LIMIT = 0x7fff
    # The client has this many map scenery pictures.
    MAP_PICTURES = 72
    # The most vertices or faces of a model, and bytes of its file, that the client has buffers for.
    MOST_CORNERS = 4096
    MOST_BYTES = 65000

    def __init__(self, archive, newer, animations, versions, convert_model, texture_colours, closest_icons, sizes,
                 options):
        data, index = archive[name_hash("loc.dat")], archive[name_hash("loc.idx")]
        self.classic_count = u16(index, 0)
        self.data, self.index = bytearray(data), bytearray(index)
        self.classic = {}
        self.offsets = []
        at = 2
        for i in range(self.classic_count):
            self.offsets.append(at)
            at += u16(index, 2 + i * 2)
        self.offsets.append(at)
        self.newer = newer.files(2, 6)
        self.cache = newer
        self.animations, self.versions = animations, versions
        self.convert_model, self.texture_colours = convert_model, texture_colours
        self.shapes, self.numbers, self.models = {}, {}, {}
        self.too_large = set()
        self.sizes, self.options = sizes, options
        self.icons = Icons(newer, [self.classic_shape(i) for i in range(self.classic_count)],
                           [self.shape(i) if i in self.newer else None for i in range(self.classic_count)],
                           closest_icons)

    @property
    def count(self):
        return u16(self.index, 0)

    def shape(self, newer):
        if newer not in self.shapes:
            shape = self.shapes[newer] = read_newer_object(self.newer[newer])
            shape.width, shape.length = self.sizes.get(newer, (shape.width, shape.length))
            shape.options.update(self.options.get(newer, {}))
        return self.shapes[newer]

    def classic_shape(self, classic):
        if classic not in self.classic:
            content = bytes(self.data[self.offsets[classic]:self.offsets[classic + 1]])
            self.classic[classic] = read_classic_object(content)
        return self.classic[classic]

    def keeps_classic(self, newer):
        return newer < self.classic_count and self.classic_shape(newer).footprint() == self.shape(newer).footprint()

    def standing(self, newer, chosen):
        """
        The object that stands on the map for one whose shape depends on a varbit, or None for nothing.

        The 377 game has none of the newer varbits, so the shape is settled here: the one in chosen, or else the one a
        new player sees.
        """
        while newer is not None and self.shape(newer).shapes and not self.keeps_classic(newer):
            newer = self.shape(newer).shapes[chosen.get(newer, 0)]
        return newer

    def number(self, newer, decoration):
        """
        The 377 number of an object, or None if the client cannot draw it. Ground decorations block by other rules, so
        they get their own definition.
        """
        if self.keeps_classic(newer):
            return newer
        shape = self.shape(newer)
        decoration = decoration and (shape.interactive and 17 not in shape.marks) != shape.blocks_as_decoration
        key = newer, decoration
        if key not in self.numbers:
            self.numbers[key] = self._add(newer, shape, decoration)
        return self.numbers[key]

    def open_door(self, newer):
        """
        The 377 number of a new closed door when it stands open, or None if the client cannot draw it. The open form
        looks the same and has another option.
        """
        key = newer, "open"
        if key not in self.numbers:
            shape = copy(self.shape(newer))
            shape.options = {attribute: b"Close" if text.lower() == b"open" else text
                             for attribute, text in shape.options.items()}
            self.numbers[key] = self._add(newer, shape, False)
        return self.numbers[key]

    def _add(self, newer, shape, decoration):
        marks, values = set(shape.marks), dict(shape.values)
        values.pop(24, None)
        if values.get(68, (2, 0))[1] >= self.MAP_PICTURES:
            del values[68]
        if decoration:
            if shape.blocks_as_decoration:
                marks.discard(17)
                values[19] = 1, 1
            else:
                marks.add(17)
        if shape.icon is not None:
            icon = self.icons.number(shape.icon)
            if icon is not None:
                values[60] = 2, icon
        colours = list(shape.colours)
        for old, new in shape.textures:
            if old in self.texture_colours and new in self.texture_colours:
                colours.append((self.texture_colours[old], self.texture_colours[new]))
        models = [self.model(model) for model in shape.models or []]
        if not models or None in models:
            return None
        animation = None if shape.animation is None else self.animations.number(shape.animation)
        content = write_object(shape, models, animation, colours, marks, values)
        added = self.count
        if added > self.LIMIT:
            raise ValueError("no room for another object")
        self.data += content
        self.index += len(content).to_bytes(2, "big")
        self.index[:2] = (added + 1).to_bytes(2, "big")
        return added

    def model(self, model):
        """The 377 number of a newer model, or None if it is too large for the client. NPCs share them."""
        if model not in self.models:
            content, vertices, faces = self.convert_model(self.cache.group(7, model), self.texture_colours)
            if max(vertices, faces) > self.MOST_CORNERS or len(content) > self.MOST_BYTES:
                self.too_large.add(model)
                self.models[model] = None
            else:
                self.models[model] = self.versions.add(self.versions.cache.MODELS, content)
        return self.models[model]


class NpcShape:
    """What an NPC looks like and what a player can do with it."""

    def __init__(self):
        self.name = b""
        self.models, self.heads = [], []
        self.size = 1
        self.stand = None
        # Walk ahead, turn around, and walk to the right and to the left. Only the first one if the others are None.
        self.walk = [None] * 4
        self.options = {}
        self.colours, self.textures = [], []
        # Attributes that are only present or absent, and those that are copied with their number of bytes.
        self.marks, self.values = set(), {}
        # The NPCs it can take the shape of, with the one for every other value of the varbit at the end.
        self.shapes = None


NPC_MARKS = {93, 99, 107}
NPC_VALUES = {95: 2, 97: 2, 98: 2, 100: 1, 101: 1, 103: 2}


def read_newer_npc(data):
    shape, reader = NpcShape(), Reader(data)

    def animation():
        value = reader.take(2)
        return None if value == NONE else value

    while attribute := reader.take(1):
        if attribute in (1, 61):
            shape.models = [reader.take(2 if attribute == 1 else 4) for _ in range(reader.take(1))]
        elif attribute in (60, 62):
            shape.heads = [reader.take(2 if attribute == 60 else 4) for _ in range(reader.take(1))]
        elif attribute == 2:
            shape.name = reader.text(b"\0")
        elif attribute == 12:
            shape.size = reader.take(1)
        elif attribute == 13:
            shape.stand = animation()
        elif attribute == 14:
            shape.walk[0] = animation()
        elif attribute == 17:
            shape.walk = [animation() for _ in range(4)]
        elif 30 <= attribute < 35:
            text = TAGS.sub(b"", reader.text(b"\0"))
            if text.lower() != b"hidden":
                shape.options[attribute] = text
        elif attribute in (40, 41):
            pairs = [(reader.take(2), reader.take(2)) for _ in range(reader.take(1))]
            if attribute == 40:
                shape.colours = pairs
            else:
                shape.textures = pairs
        elif attribute in NPC_MARKS:
            shape.marks.add(attribute)
        elif attribute in NPC_VALUES:
            shape.values[attribute] = NPC_VALUES[attribute], reader.take(NPC_VALUES[attribute])
        elif attribute in (106, 118):
            reader.take(4)
            other = reader.take(2) if attribute == 118 else NONE
            shape.shapes = [reader.take(2) for _ in range(reader.take(1) + 1)] + [other]
            shape.shapes = [None if value == NONE else value for value in shape.shapes]
        elif attribute == 102:
            icons = reader.take(1)
            for bit in range(8):
                if icons >> bit & 1:
                    reader.take(4 if reader.data[reader.at] & 0x80 else 2)
                    reader.take(2 if reader.data[reader.at] & 0x80 else 1)
        elif attribute == 249:
            for _ in range(reader.take(1)):
                text = reader.take(1)
                reader.take(3)
                if text:
                    reader.text(b"\0")
                else:
                    reader.take(4)
        elif attribute in (109, 111, 122, 123, 129, 130, 145, 147):
            pass
        elif attribute in (15, 16, 18, 74, 75, 76, 77, 78, 79, 114, 116, 124, 126, 146):
            reader.take(2)
        elif attribute in (115, 117):
            reader.take(8)
        elif attribute in (251, 252):
            reader.take(2 if attribute == 251 else 13)
            reader.text(b"\0")
        else:
            raise ValueError(f"unknown attribute {attribute}")
    if reader.at != len(data):
        raise ValueError("definition has bytes left over")
    shape.name = TAGS.sub(b"", shape.name)
    return shape


class Npcs:
    """Adds newer NPCs behind the 377 ones, which stay as they are."""

    # An NPC has 13 bits in the packet that shows it to players, and all of them set would end the list.
    LIMIT = 0x1ffe

    def __init__(self, archive, newer, animations, model, texture_colours, left_out):
        """:param left_out: the options that Luna has nothing for."""
        self.left_out = left_out
        self.data, self.index = bytearray(archive[name_hash("npc.dat")]), bytearray(archive[name_hash("npc.idx")])
        self.classic_count = self.count
        self.newer = newer.files(2, 9)
        self.animations, self.model, self.texture_colours = animations, model, texture_colours
        self.numbers = {}
        # What the client cannot draw or play, as lines for the report.
        self.problems = []

    @property
    def count(self):
        return u16(self.index, 0)

    def standing(self, newer, chosen):
        """The NPC that a new player sees for one that changes with a varbit, or the shape with the number in chosen."""
        shape = own = read_newer_npc(self.newer[newer])
        while shape.shapes:
            following = shape.shapes[chosen or 0]
            if following is None:
                raise SystemExit(f"NPC {newer} has nothing to show. Choose one of its shapes: {shape.shapes}")
            chosen = None
            shape = read_newer_npc(self.newer[following])
        # The newer client moves it the way of the NPC that it stands in for.
        shape.stand = shape.stand if own.stand is None else own.stand
        shape.walk = shape.walk if own.walk[0] is None else own.walk
        return shape

    def _animation(self, newer, animation, use):
        """The 377 number of an animation of an NPC, which is reported if the client cannot play it."""
        number = None if animation is None else self.animations.number(animation, True)
        if animation is not None and number is None:
            self.problems.append(f"NPC {newer} cannot play {use} {animation}, which needs a skeleton file or is missing")
        return number

    def add(self, newer, extra=(), chosen=None, stand=None, walk=None, without=None, less=None):
        """
        Adds an NPC and returns its 377 number.

        :param extra: animations that the server plays, such as those of a fight.
        :param chosen: which of its shapes to take, for one that changes with a varbit.
        :param stand: an animation to stand with in place of its own.
        :param walk: an animation to walk with in place of its own.
        :param without: the slot of an option that this NPC does not get, from 1 to 5.
        :param less: a model that it does not wear, such as the hat of an event.
        """
        shape = self.standing(newer, chosen)
        if less is not None and less not in shape.models:
            raise SystemExit(f"NPC {newer} has no model {less} to leave out. It has {shape.models}")
        models = [self.model(model) for model in shape.models if model != less]
        heads = [self.model(model) for model in shape.heads]
        if not models or None in models:
            raise SystemExit(f"NPC {newer} has no model that the client can draw")
        if None in heads:
            self.problems.append(f"NPC {newer} has no chat head, because a model of it is too large")
            heads = []
        colours = list(shape.colours)
        for old, new in shape.textures:
            if old in self.texture_colours and new in self.texture_colours:
                colours.append((self.texture_colours[old], self.texture_colours[new]))
        # One animation for all directions if the turns cannot be played.
        ways = [walk] * 4 if walk is not None else shape.walk
        ways = [self._animation(newer, way, "walk") for way in ways]
        ways = [ways[0] if way is None else way for way in ways]
        standing = self._animation(newer, shape.stand if stand is None else stand, "stand")
        for animation in extra:
            self._animation(newer, animation, "animation")

        numbers = lambda values: b"".join(value.to_bytes(2, "big") for value in values)
        out = bytearray([1, len(models)]) + numbers(models)
        if shape.name and shape.name != b"null":
            out += b"\x02" + shape.name + b"\n"
        out += bytes([12, shape.size])
        if standing is not None:
            out += b"\x0d" + numbers([standing])
        if ways[0] is not None:
            out += b"\x11" + numbers(ways)
        for attribute, text in sorted(shape.options.items()):
            if attribute - 29 != without and text.decode("latin-1") not in self.left_out:
                out += bytes([attribute]) + text + b"\n"
        if colours:
            out += bytes([40, len(colours)]) + b"".join(numbers(pair) for pair in colours)
        if heads:
            out += bytes([60, len(heads)]) + numbers(heads)
        out += bytes(sorted(shape.marks))
        for attribute, (size, value) in sorted(shape.values.items()):
            out += bytes([attribute]) + value.to_bytes(size, "big")
        out.append(0)

        added = self.count
        if added > self.LIMIT:
            raise ValueError("no room for another NPC")
        self.data += out
        self.index += len(out).to_bytes(2, "big")
        self.index[:2] = (added + 1).to_bytes(2, "big")
        self.numbers[newer] = added
        return added
