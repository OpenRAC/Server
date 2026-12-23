package com.openrac.api.model.message;

import com.google.gson.JsonElement;

import com.openrac.api.utils.JsonUtils;

/**
 * A typed answer. Every route returns one, so its field names live in one record.
 */

public interface MessageResponse {
    /**
     * @return The JSON tree, before the personal data policy runs.
     */

    default JsonElement toTree() {
        return JsonUtils.toTree(this);
    }
}
