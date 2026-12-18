package io.luna.net.dashboard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * The JSON the dashboard speaks: compact, with camelCase names and times as epoch milliseconds. Fields that are
 * {@code null} are left out.
 *
 * @author cbartram
 */
final class DashboardJson {

    /**
     * Uses field names as they are, unlike {@link io.luna.util.GsonUtils#GSON}, which is meant for files.
     */
    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(Instant.class, (JsonSerializer<Instant>) (time, type, context) ->
                    new JsonPrimitive(time.toEpochMilli()))
            .disableHtmlEscaping()
            .create();

    /**
     * Encodes a value as UTF-8 JSON on a single line.
     */
    static byte[] encode(Object value) {
        return GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Reads one text field of a JSON object.
     *
     * @param json The JSON text.
     * @param field The field's name.
     * @return The text, or {@code null} if {@code json} is not an object with that field as a string.
     */
    static String text(String json, String field) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            return null;
        }
        JsonElement value = root.isJsonObject() ? root.getAsJsonObject().get(field) : null;
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private DashboardJson() {
    }
}
