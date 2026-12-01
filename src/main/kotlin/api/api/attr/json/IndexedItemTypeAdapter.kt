package api.attr.json

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import io.luna.game.model.item.DynamicIndexedItem
import io.luna.game.model.item.IndexedItem
import io.luna.game.model.mob.attr.Attribute
import io.luna.game.model.mob.attr.AttributeMap

/**
 * A type adapter that will enable [IndexedItem]s to be persisted as attributes.
 *
 * @author lare96
 */
object IndexedItemTypeAdapter : TypeAdapter<IndexedItem>() {

    override fun write(writer: JsonWriter, value: IndexedItem) {
        writer.beginObject()
        writer.name("index").value(value.index)
        writer.name("id").value(value.id)
        writer.name("amount").value(value.amount)
        if (value is DynamicIndexedItem) {
            writer.name("attributes").jsonValue(Attribute.getGsonInstance().toJson(value.attributes))
        }
        writer.endObject()
    }

    override fun read(reader: JsonReader): IndexedItem {
        var index: Int? = null
        var id: Int? = null
        var amount: Int? = null
        var attributes: AttributeMap? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (val name = reader.nextName()) {
                "index" -> index = reader.nextInt()
                "id" -> id = reader.nextInt()
                "amount" -> amount = reader.nextInt()
                "attributes" -> attributes = Attribute.getGsonInstance().fromJson(reader, AttributeMap::class.java)
                else -> throw JsonParseException("Unexpected indexed item field [$name].")
            }
        }
        reader.endObject()
        val slot = requireNotNull(index) { "Missing indexed item index." }
        val itemId = requireNotNull(id) { "Missing indexed item id." }
        val quantity = requireNotNull(amount) { "Missing indexed item amount." }
        return if (attributes == null) IndexedItem(slot, itemId, quantity) else DynamicIndexedItem(slot, itemId, attributes)
    }
}
