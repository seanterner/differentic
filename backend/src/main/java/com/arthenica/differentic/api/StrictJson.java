package com.arthenica.differentic.api;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Token-aware deserializers for the {@code POST /compare} request. Ordinary binding coerces some
 * scalars of the wrong JSON kind (a number to a {@code String}, {@code "true"} or {@code 1} to a
 * {@code Boolean}); these accept only the expected token and otherwise fail binding, which the
 * unreadable-request handler reports as {@code INVALID_REQUEST}. A JSON {@code null} never reaches
 * them, so nullable fields keep their defaults. Applied per property so no other endpoint changes.
 */
final class StrictJson {

    private StrictJson() {}

    /** Accepts only a JSON string. */
    static final class Text extends ValueDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) {
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return (String) ctxt.handleUnexpectedToken(String.class, p);
            }
            return p.getString();
        }
    }

    /** Accepts only JSON {@code true} or {@code false}. */
    static final class Flag extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser p, DeserializationContext ctxt) {
            return switch (p.currentToken()) {
                case VALUE_TRUE -> Boolean.TRUE;
                case VALUE_FALSE -> Boolean.FALSE;
                default -> (Boolean) ctxt.handleUnexpectedToken(Boolean.class, p);
            };
        }
    }

    /** Accepts only a JSON object, then binds it as {@link IgnoreOptions} with its strict flags. */
    static final class Ignore extends ValueDeserializer<IgnoreOptions> {
        @Override
        public IgnoreOptions deserialize(JsonParser p, DeserializationContext ctxt) {
            if (p.currentToken() != JsonToken.START_OBJECT) {
                return (IgnoreOptions) ctxt.handleUnexpectedToken(IgnoreOptions.class, p);
            }
            return ctxt.readValue(p, IgnoreOptions.class);
        }
    }
}
