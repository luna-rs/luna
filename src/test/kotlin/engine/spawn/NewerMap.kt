package engine.spawn

import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableMap
import io.luna.LunaContext
import io.luna.game.cache.Cache
import io.luna.game.cache.codec.MapDecoder
import io.luna.game.cache.codec.NpcDefinitionDecoder
import io.luna.game.cache.codec.ObjectDefinitionDecoder
import io.luna.game.cache.map.MapIndexTable
import io.luna.game.cache.map.MapObjectSet
import io.luna.game.cache.map.MapTileGridSet
import io.luna.game.model.Position
import io.luna.game.model.World
import io.luna.game.model.chunk.ChunkManager
import io.luna.game.model.collision.CollisionManager
import io.luna.game.model.def.GameObjectDefinition
import io.luna.game.model.def.NpcDefinition
import io.luna.game.model.`object`.GameObject
import io.luna.game.model.`object`.GameObjectList
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * The collision of some squares of the map, built from the installed cache by the real [CollisionManager].
 *
 * @param squares The squares to build, by their x and y in squares of 64 tiles.
 * @author cbartram
 */
class NewerMap(squares: Set<Pair<Int, Int>>) {

    private val table: MapIndexTable
    private val manager: CollisionManager

    /**
     * All NPC definitions of the cache. The shared repository may hold those of another test.
     */
    val npcs: List<NpcDefinition>

    init {
        val cache = Cache()
        cache.open()
        cache.runDecoders(null, MapDecoder())
        cache.waitForDecoders()
        val objects = ImmutableList.builder<GameObjectDefinition>().also { ObjectDefinitionDecoder().decode(cache, it) }.build()
        npcs = ImmutableList.builder<NpcDefinition>().also { NpcDefinitionDecoder().decode(cache, it) }.build()
        cache.close()

        val whole = cache.mapIndexTable
        val wanted = { position: Position -> position.x / 64 to position.y / 64 in squares }
        val tiles = whole.tileSet.filter { wanted(it.key.region.absPosition) }.associate { it.key to it.value }
        val placed = whole.objectSet.filter { wanted(it.position) }
        table = MapIndexTable(whole.indexTable, MapObjectSet(ImmutableList.copyOf(placed)), MapTileGridSet(ImmutableMap.copyOf(tiles)))

        val world = mock(World::class.java)
        val context = mock(LunaContext::class.java)
        val decoded = mock(Cache::class.java)
        val list = mock(GameObjectList::class.java)
        `when`(decoded.mapIndexTable).thenReturn(table)
        `when`(context.cache).thenReturn(decoded)
        `when`(context.world).thenReturn(world)
        `when`(world.context).thenReturn(context)
        `when`(world.objects).thenReturn(list)
        val chunks = ChunkManager(world)
        `when`(world.chunks).thenReturn(chunks)
        manager = CollisionManager(world)
        `when`(world.collisionManager).thenReturn(manager)

        // An object looks itself up in the shared repository, which another test may have filled. The definitions behind
        // the end of it are added, and each object then gets its own from this cache.
        if (GameObjectDefinition.ALL.stream().noneMatch { it.id() == objects.last().id() }) {
            GameObjectDefinition.ALL.storeDefinition(objects.last())
        }
        val definition = GameObject::class.java.getDeclaredField("definition").apply { isAccessible = true }
        `when`(list.register(org.mockito.ArgumentMatchers.any())).thenAnswer {
            val added = it.getArgument<GameObject>(0)
            definition.set(added, objects[added.id])
            manager.updateEntity(added, false)
            true
        }
        manager.build(false)
    }

    /**
     * The collision flags of a tile, on the plane that people walk on.
     */
    fun flags(x: Int, y: Int, z: Int): Int = manager.view(false).get(x, y, z)

    /**
     * Whether the ground of a tile is water and no bridge leads over it.
     */
    fun isWater(x: Int, y: Int, z: Int): Boolean {
        val bridged = table.getTile(Position(x, y, 1)).isBridge
        return table.getTile(Position(x, y, if (bridged) z + 1 else z)).isWater
    }
}
