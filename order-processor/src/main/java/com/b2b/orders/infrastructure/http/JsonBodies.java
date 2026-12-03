package com.b2b.orders.infrastructure.http;

import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;

/** Strict parsing of the API bodies: unknown fields are ignored (contract tolerance), duplicates and garbage are not. */
final class JsonBodies {

    private static final int MAX_NESTING = 20;
    private static final int MAX_STRING_LENGTH = 1_000;

    private static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_NESTING)
                            .maxStringLength(MAX_STRING_LENGTH)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private JsonBodies() {}

    static <T> T read(byte[] body, Class<T> type, ExternalTarget target) {
        try {
            T value = MAPPER.readValue(body, type);
            if (value == null) {
                throw new ExternalDefinitiveException(target, "empty response body", null);
            }
            return value;
        } catch (IOException e) {
            // The cause is kept for diagnosis; the message never echoes the body.
            throw new ExternalDefinitiveException(target, "unreadable response body", e);
        }
    }
}
