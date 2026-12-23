package com.openrac.api.net.http;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.utils.TextUtils;

import java.util.List;
import java.util.Set;

/**
 * The fields of a decoded body. Request records read themselves out of one, and anything missing,
 * mistyped or out of range is the caller's error.
 */

public final class RequestBody {
    private static final String ID_PATTERN = "[1-9][0-9]{0,17}";

    private final JsonObject fields;

    /**
     * @param fields The decoded fields.
     */

    RequestBody(JsonObject fields) {
        this.fields = fields;
    }

    /**
     * @param text A positive id as text.
     * @return Its value.
     */

    public static long parseId(String text) {
        // Eighteen digits always fit a long.
        if (!text.matches(ID_PATTERN)) throw ApiException.invalid();

        return Long.parseLong(text);
    }

    /**
     * Refuses a body with any other field.
     * @param allowed The fields this request takes.
     */

    public void requireOnly(String... allowed) {
        if (!Set.of(allowed).containsAll(fields.keySet())) throw ApiException.invalid();
    }

    /**
     * @return Whether no field was sent.
     */

    public boolean isEmpty() {
        return fields.isEmpty();
    }

    /**
     * @param name A field.
     * @return Whether it was sent.
     */

    public boolean has(String name) {
        return fields.has(name);
    }

    /**
     * @return The names of the fields sent, in order.
     */

    public Set<String> getNames() {
        return fields.keySet();
    }

    /**
     * @param name A required text field.
     * @param maxLength The most characters it may have.
     * @return Its text, neither blank nor padded.
     */

    public String getText(String name, int maxLength) {
        String text = getText(name, "", maxLength);
        // Padding would make two spellings of one value.
        if (text.isBlank() || !text.equals(text.strip())) throw ApiException.invalid();

        return text;
    }

    /**
     * @param name An optional text field.
     * @param fallback What an absent field reads as.
     * @param maxLength The most characters it may have.
     * @return Its text as sent, or the fallback.
     */

    public String getText(String name, String fallback, int maxLength) {
        if (!fields.has(name)) return fallback;

        JsonElement value = fields.get(name);
        // Numbers and flags are never coerced to text.
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !TextUtils.isClean(value.getAsString(), maxLength))
            throw ApiException.invalid();

        return value.getAsString();
    }

    /**
     * @return The reason the caller gave, empty when there is none the audit can keep.
     */

    String getReason() {
        boolean usable = fields.get("reason") instanceof JsonPrimitive value && value.isString()
                && TextUtils.isClean(value.getAsString(), ModerationConstants.MAX_REASON_LENGTH);
        return usable ? fields.get("reason").getAsString() : "";
    }

    /**
     * @param name An optional flag.
     * @param fallback What an absent field reads as.
     * @return Its value, or the fallback.
     */

    public boolean getFlag(String name, boolean fallback) {
        if (!fields.has(name)) return fallback;

        JsonElement value = fields.get(name);
        // The text "false" is not a flag.
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw ApiException.invalid();

        return value.getAsBoolean();
    }

    /**
     * @param name An optional whole number.
     * @param fallback What an absent field reads as.
     * @param min The least it may be.
     * @param max The most it may be.
     * @return Its value, or the fallback.
     */

    public int getNumber(String name, int fallback, int min, int max) {
        if (!fields.has(name)) return fallback;

        JsonElement value = fields.get(name);
        // Compare as a long, so nothing wraps into range.
        if (!isNumber(value) || value.getAsLong() < min || value.getAsLong() > max) throw ApiException.invalid();

        return value.getAsInt();
    }

    /**
     * @param name A required id, sent as a number or as digits.
     * @return Its value.
     */

    public long getId(String name) {
        JsonElement value = fields.get(name);
        // Absent and nested values are as wrong as zero.
        if (value == null || !value.isJsonPrimitive()) throw ApiException.invalid();

        return parseId(value.getAsString());
    }

    /**
     * @param name A required id, sent as a number.
     * @return Its value.
     */

    public long getNumericId(String name) {
        JsonElement value = fields.get(name);
        // Keep identifiers numeric throughout the round trip.
        if (value == null || !isNumber(value)) throw ApiException.invalid();

        return parseId(value.getAsString());
    }

    /**
     * @param name An optional list of strings.
     * @return Its entries, or an empty list when absent.
     */

    public List<String> getTexts(String name) {
        if (!fields.has(name)) return List.of();
        // An object or a lone value is not a list.
        if (!fields.get(name).isJsonArray()) throw ApiException.invalid();

        return fields.getAsJsonArray(name).asList().stream().map(JsonElement::getAsString).toList();
    }

    /**
     * @param name A field holding an object.
     * @return The object's own fields.
     */

    public RequestBody getObject(String name) {
        // The caller already asked whether the field was sent.
        if (!fields.get(name).isJsonObject()) throw ApiException.invalid();

        return new RequestBody(fields.getAsJsonObject(name));
    }

    /**
     * @param value A decoded value.
     * @return Whether it is a number.
     */

    private static boolean isNumber(JsonElement value) {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber();
    }
}
