"""
Adds map squares and NPCs of a newer Old School cache to a revision 377 cache, for the server and the client alike.

    python -I data/tools/maps/import_maps.py --classic luna-cache.zip --newer cache/ --out luna-cache-maps.zip

Neither input is changed. See README.md in this folder.
"""
import argparse
import hashlib
import json
import sys
from collections import Counter
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

from areas import (AREAS, CHOSEN_SHAPES, CLOSEST_ICONS, COASTS, KEPT, LEAVES, LEFT_OUT, LEFT_OUT_OPTIONS,  # noqa: E402
                   OPTIONS, SCRIPTED, SIZES)
from cache_files import ClassicCache, NewerCache, VersionList, name_hash, read_archive, u16, write_archive  # noqa: E402
from definitions import Animations, Floors, Npcs, Objects  # noqa: E402
from models import convert  # noqa: E402
from terrain import (BLOCKED, BRIDGE, OPEN_SEA, open_sea, read_ground, read_objects, write_ground,  # noqa: E402
                     write_objects)

# The client unpacks a file into a buffer of this many bytes.
MOST_BYTES = 65000
# The largest file that the client reads from its cache, `FileStore` in its client.java.
MOST_CONFIG_BYTES = 600000
GROUND_DECORATION = 22
STRAIGHT_WALL, DIAGONAL_WALL = 0, 9


def convert_ground(tiles, floors):
    """
    Changes newer tiles to 377 ones. Boats sail on the newer sea, so its tiles are not marked as blocked there, and a
    player would walk on the water. A tile under a bridge or a pier stays as it is, because the walkable one is above.
    """
    for (plane, x, y), tile in tiles.items():
        bridged = plane == 0 and tiles[1, x, y].flags & BRIDGE
        if floors.is_water(tile.overlay) and not bridged:
            tile.flags |= BLOCKED
        tile.overlay = floors.overlay(tile.overlay)
        tile.underlay = floors.underlay(tile.underlay)


def inside(rectangles, x, y):
    return any(west <= x <= east and south <= y <= north for west, south, east, north in rectangles)


def write_numbers(folder, objects, doors, scripted):
    """
    Writes the 377 numbers that the server needs: the new doors in the form of its own door files, and the objects that
    its scripts name by their newer numbers.
    """
    lists = {"imported_doors.json": [], "imported_double_doors.json": []}
    for newer, closed in sorted(doors.items()):
        door = {"closed": closed, "open": objects.open_door(newer)}
        if newer in LEAVES:
            door["side"] = LEAVES[newer]
        lists["imported_double_doors.json" if newer in LEAVES else "imported_doors.json"].append(door)
    for name, entries in lists.items():
        lines = ",\n".join("  " + json.dumps(entry) for entry in entries)
        (folder / "doors" / name).write_text(f"[\n{lines}\n]\n", encoding="utf-8", newline="\n")
    write_json(folder / "imported_objects.json", scripted)


def write_json(path, numbers):
    lines = ",\n".join(f'  "{newer}": {number}' for newer, number in sorted(numbers.items()))
    path.write_text(f"{{\n{lines}\n}}\n", encoding="utf-8", newline="\n")


def import_npcs(path, npcs):
    """
    Adds the NPCs of a list, in its order. A line has the newer number of an NPC and then those of the animations that
    the server plays for it. shape=, stand= and walk= override what the definition says, without= takes an option off it
    and less= a model. The rest behind # is a remark.
    """
    for line in path.read_text(encoding="utf-8").splitlines():
        words = line.split("#")[0].split()
        if not words:
            continue
        choices = {name: int(value) for name, value in (word.split("=") for word in words if "=" in word)}
        newer, *extra = (int(word) for word in words if "=" not in word)
        if newer in npcs.numbers:
            raise SystemExit(f"NPC {newer} is in {path.name} twice")
        if newer not in npcs.newer:
            raise SystemExit(f"the newer cache has no NPC {newer}")
        npcs.add(newer, extra, choices.pop("shape", None), choices.pop("stand", None), choices.pop("walk", None),
                 choices.pop("without", None), choices.pop("less", None))
        if choices:
            raise SystemExit(f"NPC {newer} in {path.name} has unknown words: {', '.join(choices)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--classic", required=True, help="the 377 cache, a zip or a folder")
    parser.add_argument("--newer", required=True, help="folder with main_file_cache.dat2 of the newer cache")
    parser.add_argument("--out", required=True, help="the zip to write")
    parser.add_argument("--numbers", default=Path(__file__).resolve().parents[2] / "game" / "world", type=Path,
                        help="folder for the numbers that the server needs, data/game/world by default")
    parser.add_argument("--npcs", default=Path(__file__).resolve().parent / "npcs.txt", type=Path,
                        help="the list of NPCs to add, npcs.txt in this folder by default")
    parser.add_argument("--only", nargs="*", choices=AREAS, help="areas to add, all of them by default")
    arguments = parser.parse_args()
    if arguments.only and arguments.numbers == parser.get_default("numbers"):
        parser.error("--only needs --numbers, because the server does not start with the numbers of only some areas")

    classic, newer = ClassicCache(arguments.classic), NewerCache(arguments.newer)
    versions = VersionList(classic)
    config = read_archive(classic.read(0, 2))
    present = versions.squares()

    used = set()
    for terrain, _ in present.values():
        for tile in read_ground(classic.unpacked(classic.MAPS, terrain), 1).values():
            used |= {tile.overlay, tile.underlay}
    # A texture definition holds its average colour in the form that faces have theirs in.
    colours = {texture: u16(content, 2) for texture, content in newer.files(9, 0).items()}
    floors = Floors(config[name_hash("flo.dat")], used, newer, colours)
    animations = Animations(config[name_hash("seq.dat")], newer, versions)
    objects = Objects(config, newer, animations, versions, convert, colours, CLOSEST_ICONS, SIZES, OPTIONS)

    placed, doors, scripted = 0, {}, {}
    dropped, kinds, icons = Counter(), Counter(), Counter()
    for area in arguments.only or AREAS:
        for (x, y), source in AREAS[area].items():
            if source is OPEN_SEA:
                ground, standing = open_sea(floors.water), []
            else:
                files = newer.files(5, source[0] << 8 | source[1])
                if not files:
                    raise SystemExit(f"the newer cache has no square {source}")
                ground = read_ground(files[0], 2)
                convert_ground(ground, floors)
                coast, kept = COASTS.get((x, y), [(0, 0, 63, 63)]), KEPT.get((x, y), [])
                water = open_sea(floors.water)
                for plane, tile_x, tile_y in ground:
                    if not inside(coast, tile_x, tile_y):
                        ground[plane, tile_x, tile_y] = water[plane, tile_x, tile_y]
                standing = []
                if kept:
                    terrain, scenery = (classic.unpacked(classic.MAPS, file) for file in present[x << 8 | y])
                    ground.update((at, tile) for at, tile in read_ground(terrain, 1).items() if inside(kept, *at[1:]))
                    standing = [thing for thing in read_objects(scenery) if inside(kept, *thing[1:3])]
                for number, dx, dy, plane, kind, rotation in read_objects(files[1]):
                    if not inside(coast, dx, dy) or inside(kept, dx, dy):
                        continue
                    if (number, x << 6 | dx, y << 6 | dy, plane) in LEFT_OUT:
                        continue
                    chosen = objects.standing(number, CHOSEN_SHAPES)
                    if chosen is None:
                        dropped[number] += 1
                        continue
                    added = objects.number(chosen, kind == GROUND_DECORATION)
                    if added is None:
                        dropped[number] += 1
                        continue
                    element = None if objects.keeps_classic(chosen) else objects.shape(chosen).icon
                    if element is not None and objects.icons.number(element) is None:
                        icons[objects.icons.pictures.get(element)] += 1
                    if not objects.keeps_classic(chosen) and objects.shape(chosen).is_closed_door(kind):
                        # The server swings straight walls, and diagonal ones if they are single doors.
                        if kind != STRAIGHT_WALL and (kind != DIAGONAL_WALL or chosen in LEAVES):
                            raise SystemExit(f"the server cannot open door {chosen} of type {kind}")
                        doors[chosen] = added
                    if chosen in SCRIPTED and scripted.setdefault(chosen, added) != added:
                        raise SystemExit(f"object {chosen} has two numbers")
                    standing.append((added, dx, dy, plane, kind, rotation))
            ground, scenery = write_ground(ground), write_objects(standing)
            if max(len(ground), len(scenery)) > MOST_BYTES:
                raise SystemExit(f"square {x},{y} is too large for the client: {len(ground)} and {len(scenery)} bytes")
            versions.set_square(x << 8 | y, versions.add(classic.MAPS, ground), versions.add(classic.MAPS, scenery))
            placed += len(standing)
            kinds["replaced" if (x << 8 | y) in present else "added"] += 1

    missing = SCRIPTED - scripted.keys()
    if missing and not arguments.only:
        raise SystemExit(f"scripts need objects that are not on the map: {sorted(missing)}")
    write_numbers(arguments.numbers, objects, doors, scripted)

    npcs = Npcs(config, newer, animations, objects.model, colours, LEFT_OUT_OPTIONS)
    import_npcs(arguments.npcs, npcs)
    write_json(arguments.numbers / "imported_npcs.json", npcs.numbers)
    write_json(arguments.numbers / "imported_animations.json",
               {key[0]: number for key, number in animations.numbers.items()
                if isinstance(key, tuple) and number is not None})

    config[name_hash("seq.dat")] = animations.write()
    config[name_hash("flo.dat")] = floors.write()
    config[name_hash("loc.dat")], config[name_hash("loc.idx")] = bytes(objects.data), bytes(objects.index)
    config[name_hash("npc.dat")], config[name_hash("npc.idx")] = bytes(npcs.data), bytes(npcs.index)
    config_archive = write_archive(config)
    if len(config_archive) > MOST_CONFIG_BYTES:
        raise SystemExit(f"the definitions are too large for the client: {len(config_archive)} bytes")
    classic.write(0, 2, config_archive)
    versions.save()
    classic.write_zip(arguments.out)

    print(f"{kinds['added']} squares added and {kinds['replaced']} replaced, with {placed} objects")
    print(f"new definitions: {objects.count - objects.classic_count} objects, {len(objects.models) - len(objects.too_large)} models, "
          f"{sum(value is not None for value in animations.numbers.values())} of {len(animations.numbers)} animations, "
          f"{floors.added} floors")
    print(f"{sum(dropped.values())} objects left out: nothing to see for a new player, no model, or one of the "
          f"{len(objects.too_large)} models that are too large for the client")
    print(f"{sum(icons.values())} minimap icons left out, because Luna has nothing like them. By sprite: "
          + ", ".join(f"{sprite} x{count}" for sprite, count in sorted(icons.items(), key=str)))
    print(f"{len(doors)} kinds of new doors and {len(scripted)} objects with scripts, numbers in {arguments.numbers}")
    print(f"{len(npcs.numbers)} NPCs added, from number {npcs.classic_count} on")
    for problem in npcs.problems:
        print("  " + problem)
    print(f"the definitions take {len(config_archive)} of the {MOST_CONFIG_BYTES} bytes that the client reads")
    print("sha256", hashlib.sha256(Path(arguments.out).read_bytes()).hexdigest(), arguments.out)


if __name__ == "__main__":
    main()
