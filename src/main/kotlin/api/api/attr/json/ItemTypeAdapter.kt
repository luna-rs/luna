package api.attr.json

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import io.luna.game.model.item.DynamicItem
import io.luna.game.model.item.Item
import io.luna.game.model.mob.attr.Attribute
import io.luna.game.model.mob.attr.AttributeMap


/**
 * A type adapter that will enable [Item]s to be persisted as attributes.
 *
 * @author lare96
 */
object ItemTypeAdapter : TypeAdapter<Item>() {

    override fun write(writer: JsonWriter, value: Item) {
        writer.beginObject()
        writer.name("id").value(value.id)
        writer.name("amount").value(value.amount)
        if (value is DynamicItem) {
            val jsonString = Attribute.getGsonInstance().toJson(value.attributes())
            writer.name("attributes").jsonValue(jsonString)
        }
        writer.endObject()
    }

    override fun read(reader: JsonReader): Item {
        var id: Int? = null
        var amount: Int? = null
        var attributes: AttributeMap? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (val name = reader.nextName()) {
                "id" -> id = reader.nextInt()
                "amount" -> amount = reader.nextInt()
                "attributes" -> attributes = Attribute.getGsonInstance().fromJson(reader, AttributeMap::class.java)
                else -> throw JsonParseException("Unexpected item field [$name].")
            }
        }
        reader.endObject()
        val itemId = requireNotNull(id) { "Missing item id." }
        val quantity = requireNotNull(amount) { "Missing item amount." }
        return if (attributes == null) Item(itemId, quantity) else DynamicItem(itemId, attributes)
    }
}
