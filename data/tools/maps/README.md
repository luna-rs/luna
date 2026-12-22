# Map importer

Adds map squares of a newer Old School cache to the revision 377 cache. The server and the client read the result like
any other 377 cache, so the protocol stays as it is. It needs Python 3.8 or newer and nothing else.

The cache files are not in the repository, and neither is the result. Bring your own copy of the newer cache. The
importer was written for revision 243, whose map squares are not encrypted.

## Use

From the `luna` folder, with the server and the client stopped:

```bash
python -I data/tools/maps/import_maps.py --classic ../luna-cache/luna-cache.zip \
    --newer path/to/newer/cache --out ../luna-cache/luna-cache-maps.zip
rm data/game/cache/main_file_cache.*
./gradlew installCache -PcacheZip=../luna-cache/luna-cache-maps.zip
```

`luna-cache.zip` is the unchanged 377 cache, from the
[first release of the upstream client](https://github.com/luna-rs/luna-client/releases/tag/v1.0).

Then build or run `luna-client` with the same zip, given as an absolute path:

```bash
./gradlew run -PcacheZip=/absolute/path/to/luna-cache-maps.zip
```

Without `-PcacheZip` both sides use the published cache, which has the areas of the last published import. To undo it all,
install `luna-cache.zip` the same way. Always start from the original cache, not from a result of the importer.
`--only desert morytania` adds just those areas. It needs `--numbers` with another folder, because the server does not
start without the numbers of all areas.

## Publish

The same input gives the same zip, byte for byte. The number files belong to it: commit the ones of the same run, because
the numbers change whenever the areas do. With another cache the doors, gates and NPCs have other numbers, and
`ImportedObjectsTest` and `ImportedNpcsTest` fail. To give the zip to everybody:

1. Run the tests of both repositories with the new zip.
2. Upload it to the bucket `luna-static` with the command in `manifests/seaweedfs/README.md` in kube-services. A
   published zip is never replaced.
3. Change the URL and SHA-256 in `Dockerfile` and `gradle/cache.gradle.kts` here, and in `build.gradle` in `luna-client`.
4. Push both repositories together and release a client, because a client with the old cache does not show the new areas.

## What it adds

`areas.py` lists the squares, by 64 tiles: Zul-Andra, Corsair Cove with the Myths' Guild, Prifddinas with Gwenith, the
east of Morytania, the south and east of the desert, the peninsula south of the Piscatoris Fishing Colony, and the lair
of Scurrius in the Varrock Sewers. Prifddinas is stored away from the surface on the newer map. It
is put on the surface, where that map has an empty lawn, so players walk in through its gates.

## What changes on the way

* **Objects** that differ from the 377 ones get numbers after the last 377 one, because the client has 15 bits for them.
* **Varbits** of the newer game do not exist, so an object takes the shape a new player sees. `CHOSEN_SHAPES` overrides
  that.
* **Doors** with new numbers get an open form, which is the closed one with the option "Close". `LEAVES` says which ones
  swing as a leaf of a double door. Both numbers go into `data/game/world/doors/imported_doors.json` and
  `imported_double_doors.json`.
* **Gates and barriers** that a script handles are in `SCRIPTED`. Scripts name them by their newer number, which
  `data/game/world/imported_objects.json` turns into the one in the cache. The scripts are in
  `src/main/kotlin/game/game/obj/crossings`.
* **`LEFT_OUT`** has single objects that would shut a place off for good.
* **The sea** is blocked. The newer map leaves it open for boats.
* **Textures** past the client's 50 become the average colour of the texture.
* **Minimap icons** keep their picture where the 377 client has it. `CLOSEST_ICONS` picks one for the pictures that no
  377 object has. The importer lists the sprites of those that are left out, because Luna has nothing like them,
  such as poll booths and the starts of newer quests.
* **Coasts** in `COASTS` only keep that part of their square, and the rest of it is open water.
* **Replaced squares** keep the rectangles in `KEPT` as they are in the 377 cache.
* **Animations** that use a skeleton file and models with more than 4,096 faces are left out.

The way in and out of the lair of Scurrius has a script of its own, in
`src/main/kotlin/game/game/obj/entrances/ScurriusLair.kt`.

## NPCs

`npcs.txt` lists the newer NPCs to add, one line each:

```
9182 428 430 836  # Guard
```

That is the newer number of the NPC and those of the animations that the server plays for it, here to attack, to block
and to die. The importer brings its models, its chat head, the animations it stands and walks with, and those of the line.
The head of the file explains the other words. Only append lines, because the order gives the numbers after the last 377
NPC.

* The report names every NPC that cannot play one of its animations, or whose chat head is too large.
* An NPC takes the shape that a new player sees, unless `shape=` picks another one.
* `LEFT_OUT_OPTIONS` in `areas.py` has the options that Luna has nothing for, such as "Pet". They are taken off every NPC.
* `less=` takes a model off, such as the hats of the Christmas event in a cache from December.
* The new numbers go into `data/game/world/imported_npcs.json` and `imported_animations.json`. Everything else names an
  NPC by its Old School number: `old_school_id` in `npc_spawns.jsonc` and `npc_combat.jsonc`, `old_school_ids` in
  `drops.jsonc`, and `ImportedNpcs.npc(9182)` in scripts. The animations in such a fight are newer numbers too.
* Use the 377 NPC where the same one exists. Those are in `npc_spawns.jsonc` with a plain `id`.
* `ImportedNpcsTest` compares the list with the cache, and checks that nobody stands in a wall, on water or in somebody
  else.

The shops, talk lines and ferries of these NPCs are in `src/main/kotlin/game/game/npc/spawn`, in a folder for each area.
