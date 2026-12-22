"""
Adds map squares of a newer Old School cache to a revision 377 cache, for the server and the client alike.

    python -I data/tools/maps/import_maps.py --classic luna-cache.zip --newer cache/ --out luna-cache-maps.zip

Neither input is changed. See README.md in this folder.
"""
import argparse
import hashlib
import sys
from collections import Counter
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

from areas import (AREAS, CHOSEN_SHAPES, CLOSEST_ICONS, COASTS, KEPT, LEFT_OUT, OPENED_TILES,  # noqa: E402
                   WALKED_THROUGH)
from cache_files import ClassicCache, NewerCache, VersionList, name_hash, read_archive, u16, write_archive  # noqa: E402
from definitions import Animations, Floors, Objects  # noqa: E402
from models import convert  # noqa: E402
from terrain import (BLOCKED, BRIDGE, OPEN_SEA, open_sea, read_ground, read_objects, write_ground,  # noqa: E402
                     write_objects)

# The client unpacks a file into a buffer of this many bytes.
MOST_BYTES = 65000
GROUND_DECORATION = 22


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


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--classic", required=True, help="the 377 cache, a zip or a folder")
    parser.add_argument("--newer", required=True, help="folder with main_file_cache.dat2 of the newer cache")
    parser.add_argument("--out", required=True, help="the zip to write")
    parser.add_argument("--only", nargs="*", choices=AREAS, help="areas to add, all of them by default")
    arguments = parser.parse_args()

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
    objects = Objects(config, newer, animations, versions, convert, colours, WALKED_THROUGH, CLOSEST_ICONS)

    placed, doors, dropped, kinds, icons = 0, 0, Counter(), Counter(), Counter()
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
                for tile_x, tile_y, plane in OPENED_TILES:
                    if (tile_x >> 6, tile_y >> 6) == (x, y):
                        ground[plane, tile_x & 63, tile_y & 63].flags &= ~BLOCKED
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
                    chosen = objects.standing(number, CHOSEN_SHAPES)
                    # The server only opens the doors of the 377 cache, so a new one would shut its building for good.
                    if chosen is not None and (number in LEFT_OUT or not objects.keeps_classic(chosen)
                                               and objects.shape(chosen).is_closed_door(kind)):
                        doors += 1
                        continue
                    if chosen is not None:
                        element = None if objects.keeps_classic(chosen) else objects.shape(chosen).icon
                        chosen = objects.number(chosen, kind == GROUND_DECORATION)
                    if chosen is None:
                        dropped[number] += 1
                        continue
                    if element is not None and objects.icons.number(element) is None:
                        icons[objects.icons.pictures.get(element)] += 1
                    standing.append((chosen, dx, dy, plane, kind, rotation))
            ground, scenery = write_ground(ground), write_objects(standing)
            if max(len(ground), len(scenery)) > MOST_BYTES:
                raise SystemExit(f"square {x},{y} is too large for the client: {len(ground)} and {len(scenery)} bytes")
            versions.set_square(x << 8 | y, versions.add(classic.MAPS, ground), versions.add(classic.MAPS, scenery))
            placed += len(standing)
            kinds["replaced" if (x << 8 | y) in present else "added"] += 1

    config[name_hash("seq.dat")] = animations.write()
    config[name_hash("flo.dat")] = floors.write()
    config[name_hash("loc.dat")], config[name_hash("loc.idx")] = bytes(objects.data), bytes(objects.index)
    classic.write(0, 2, write_archive(config))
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
    print(f"{doors} closed doors and barriers left out, so that the way is open")
    print("sha256", hashlib.sha256(Path(arguments.out).read_bytes()).hexdigest(), arguments.out)


if __name__ == "__main__":
    main()
