package dev.jobradar.radar.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Small readings of a JSON tree that every feed adapter needs, with a missing value as an empty result. */
public final class Json {

    private Json() {}

    /** A string or number at the path, stripped; empty when absent, null or blank. */
    public static Optional<String> text(JsonNode node, String... path) {
        JsonNode value = at(node, path);
        if (value.isString() || value.isNumber() || value.isBoolean()) {
            String text = value.asString().strip();
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        }
        return Optional.empty();
    }

    /** A required string: its absence means the structure is not the one the adapter knows. */
    public static String require(JsonNode node, String... path) {
        return text(node, path)
                .orElseThrow(() -> new UnreadableListing("Missing " + String.join(".", path) + " in " + excerpt(node)));
    }

    /** The array at the path; a missing or non-array value is an unrecognised structure. */
    public static List<JsonNode> array(JsonNode node, String... path) {
        JsonNode value = at(node, path);
        if (!value.isArray()) {
            throw new UnreadableListing("Expected an array at " + String.join(".", path) + " in " + excerpt(node));
        }
        return new ArrayList<>(value.values());
    }

    /** The array at the path, or none when the field is absent or null. */
    public static List<JsonNode> optionalArray(JsonNode node, String... path) {
        JsonNode value = at(node, path);
        return value.isArray() ? new ArrayList<>(value.values()) : List.of();
    }

    /** Every string of an array at the path; absent is none. */
    public static List<String> texts(JsonNode node, String... path) {
        List<String> texts = new ArrayList<>();
        for (JsonNode item : optionalArray(node, path)) {
            text(item).ifPresent(texts::add);
        }
        return texts;
    }

    public static JsonNode at(JsonNode node, String... path) {
        JsonNode current = node;
        for (String step : path) {
            current = current.path(step);
        }
        return current;
    }

    public static String excerpt(JsonNode node) {
        String text = node.toString();
        return text.length() > 200 ? text.substring(0, 200) + "…" : text;
    }
}
