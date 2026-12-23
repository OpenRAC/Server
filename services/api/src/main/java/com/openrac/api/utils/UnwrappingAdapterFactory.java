package com.openrac.api.utils;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import com.openrac.api.model.message.Unwrapped;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Writes the fields of an {@link Unwrapped} part beside the fields of the record that holds it.
 */

final class UnwrappingAdapterFactory implements TypeAdapterFactory {
    /**
     * @param gson The converter being set up.
     * @param type A type it is about to write.
     * @param <T> The type.
     * @return A writer for records with unwrapped parts, or null to leave the type alone.
     */

    @Override
    public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        List<String> parts = Arrays.stream(type.getRawType().getDeclaredFields()).filter(field -> field.isAnnotationPresent(Unwrapped.class))
                .map(Field::getName).toList();
        // Every other type keeps Gson's own writer.
        if (parts.isEmpty()) return null;

        return new UnwrappingAdapter<>(gson, gson.getDelegateAdapter(this, type), parts);
    }

    /**
     * Moves the fields of each part one level up.
     * @param <T> The record it writes.
     */

    private static final class UnwrappingAdapter<T> extends TypeAdapter<T> {
        private final Gson gson;
        private final TypeAdapter<T> delegate;
        private final List<String> parts;

        /**
         * @param gson The converter that writes the finished tree.
         * @param delegate Gson's own writer for the record.
         * @param parts The names of its unwrapped parts.
         */

        private UnwrappingAdapter(Gson gson, TypeAdapter<T> delegate, List<String> parts) {
            this.gson = gson;
            this.delegate = delegate;
            this.parts = parts;
        }

        /**
         * @param writer Where the JSON goes.
         * @param value The record, or null.
         * @throws IOException When the writer fails.
         */

        @Override
        public void write(JsonWriter writer, T value) throws IOException {
            JsonElement tree = delegate.toJsonTree(value);
            gson.toJson(tree.isJsonObject() ? unwrap(tree.getAsJsonObject()) : tree, writer);
        }

        /**
         * @param reader Where the JSON comes from.
         * @return Nothing, answers are only ever written.
         */

        @Override
        public T read(JsonReader reader) {
            throw new UnsupportedOperationException("Responses are never read.");
        }

        /**
         * @param tree A record as Gson writes it.
         * @return The same fields, with each part's own in the part's place.
         */

        private JsonObject unwrap(JsonObject tree) {
            JsonObject result = new JsonObject();
            for (Map.Entry<String, JsonElement> field : tree.entrySet()) {
                // An absent part leaves out all of its fields.
                if (field.getValue().isJsonNull()) continue;

                // A part keeps its position, so fields stay in a readable order.
                if (parts.contains(field.getKey())) field.getValue().getAsJsonObject().asMap().forEach(result::add);
                else result.add(field.getKey(), field.getValue());
            }
            return result;
        }
    }
}
