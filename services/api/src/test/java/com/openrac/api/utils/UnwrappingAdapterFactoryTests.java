package com.openrac.api.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.model.message.Unwrapped;

/**
 * Answers whose parts share one level of fields.
 */

@DisplayName("Unwrapped parts")
class UnwrappingAdapterFactoryTests {
    @Test
    @DisplayName("A part's fields stand in its place, and other records stay nested")
    void testUnwrapping() {
        Answer answer = new Answer(1, new Part("a", null), new Part("b", 2));
        Assertions.assertEquals("{\"id\":1,\"name\":\"a\",\"nested\":{\"name\":\"b\",\"count\":2}}", JsonUtils.toJson(answer));
    }

    @Test
    @DisplayName("An absent part leaves out its fields")
    void testAbsentPart() {
        Assertions.assertEquals("{\"id\":1}", JsonUtils.toJson(new Answer(1, null, null)));
    }

    /** An answer with the same part twice, once unwrapped. */

    private record Answer(int id, @Unwrapped Part part, Part nested) {}

    /** A part with a field that may be absent. */

    private record Part(String name, Integer count) {}
}
