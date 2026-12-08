package api.attr.json

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.item.ItemContainer
import io.luna.game.model.item.ItemContainer.StackPolicy
import io.luna.game.model.mob.attr.Attribute

/**
 * A type adapter that will enable [ItemContainer]s to be persisted as attributes.
 *
 * @author lare96
 */
object ItemContainerTypeAdapter : TypeAdapter<ItemContainer>() {

    override fun write(writer: JsonWriter, value: ItemContainer) {
        writer.beginObject().name("capacity").value(value.capacity())
        writer.name("stack_policy").value(value.policy.name)
        writer.name("widget_id").value(value.primaryWidget)
        writer.name("items").beginArray()
        for (item in value.save()) {
            writer.jsonValue(Attribute.getGsonInstance().toJson(item))
        }
        writer.endArray().endObject()
    }

    override fun read(reader: JsonReader): ItemContainer {
        var capacity: Int? = null
        var stackPolicy: StackPolicy? = null
        var widgetId: Int? = null
        var entries: List<IndexedItem>? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (val name = reader.nextName()) {
                "capacity" -> capacity = reader.nextInt()
                "stack_policy" -> stackPolicy = StackPolicy.valueOf(reader.nextString())
                "widget_id" -> widgetId = reader.nextInt()
                "items" -> {
                    val gson = Attribute.getGsonInstance()
                    reader.beginArray()
                    entries = buildList {
                        while (reader.hasNext()) {
                            add(gson.fromJson(reader, IndexedItem::class.java))
                        }
                    }
                    reader.endArray()
                }
                else -> throw JsonParseException("Unexpected item container field [$name].")
            }
        }
        reader.endObject()
        val container = ItemContainer(
            requireNotNull(capacity) { "Missing container capacity." },
            requireNotNull(stackPolicy) { "Missing container stack policy." },
            requireNotNull(widgetId) { "Missing container widget id." }
        )
        for (item in requireNotNull(entries) { "Missing container items." }) {
            container.set(item.index, item.toItem())
        }
        return container
    }
}
