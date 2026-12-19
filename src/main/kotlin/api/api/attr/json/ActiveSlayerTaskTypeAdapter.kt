package api.attr.json

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import game.skill.slayer.ActiveSlayerTask
import game.skill.slayer.SlayerMaster
import game.skill.slayer.SlayerTaskType

/**
 * A type adapter that will enable [ActiveSlayerTask]s to be persisted as attributes.
 *
 * @author lare96
 */
object ActiveSlayerTaskTypeAdapter : TypeAdapter<ActiveSlayerTask?>() {

    override fun write(writer: JsonWriter, value: ActiveSlayerTask?) {
        if (value != null) {
            writer.beginObject()
            writer.name("task").value(value.task.name)
            writer.name("assignee").value(value.assignee.name)
            writer.name("remaining").value(value.remaining)
            writer.name("lastProgressAt").value(value.lastProgressAt)
            writer.name("failedAttempts").value(value.failedAttempts)
            writer.endObject()
        } else {
           writer.nullValue()
        }
    }

    override fun read(reader: JsonReader): ActiveSlayerTask? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        var task: SlayerTaskType? = null
        var assignee: SlayerMaster? = null
        var remaining: Int? = null
        var lastProgressAt = 0L
        var failedAttempts = 0
        reader.beginObject()
        while (reader.hasNext()) {
            when (val name = reader.nextName()) {
                "task" -> task = SlayerTaskType.valueOf(reader.nextString())
                "assignee" -> assignee = SlayerMaster.valueOf(reader.nextString())
                "remaining" -> remaining = reader.nextInt()
                "lastProgressAt" -> lastProgressAt = reader.nextLong()
                "failedAttempts" -> failedAttempts = reader.nextInt().coerceIn(0, 3)
                else -> throw JsonParseException("Unexpected Slayer task field [$name].")
            }
        }
        reader.endObject()
        return ActiveSlayerTask(
            requireNotNull(task) { "Missing Slayer task." },
            requireNotNull(assignee) { "Missing Slayer task assignee." },
            requireNotNull(remaining) { "Missing Slayer task remaining count." },
            lastProgressAt,
            failedAttempts
        )
    }
}
