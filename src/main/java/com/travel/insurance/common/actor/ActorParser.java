package com.travel.insurance.common.actor;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Optional;

final class ActorParser {

    private ActorParser() {
    }

    /** An actor when the node is a JSON object (even an empty one); absent for null, missing or non-objects. */
    static Optional<Actor> fromNode(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Optional.empty();
        }
        return Optional.of(new Actor(text(node, "username"), text(node, "providerUserId"),
                text(node, "inboundUserId")));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }
}
