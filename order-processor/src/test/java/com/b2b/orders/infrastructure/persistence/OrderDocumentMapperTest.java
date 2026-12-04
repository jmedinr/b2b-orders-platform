package com.b2b.orders.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.domain.model.MessageTrace;
import com.b2b.orders.domain.model.StoredResult;
import org.bson.Document;
import org.junit.jupiter.api.Test;

/** Results persisted by the previous version (no trace, or an incomplete one) still read back. */
class OrderDocumentMapperTest {

    private static Document stored() {
        return OrderDocumentMapper.toDocument(ResultFixtures.approved("ORD-1", "evt-1", 1));
    }

    private static MessageTrace traceOf(Document document) {
        StoredResult result = OrderDocumentMapper.fromDocument(document);
        return result.processed().trace();
    }

    @Test
    void should_read_the_trace_that_was_stored() {
        assertThat(traceOf(stored())).isEqualTo(ResultFixtures.TRACE);
    }

    @Test
    void should_read_placeholders_when_the_document_has_no_trace() {
        Document legacy = stored();
        legacy.remove("trace");

        assertThat(traceOf(legacy)).isEqualTo(new MessageTrace("unknown", "unknown", -1, -1));
    }

    @Test
    void should_read_placeholders_for_the_keys_missing_from_the_trace() {
        Document legacy = stored();
        legacy.get("trace", Document.class).remove("partition");
        legacy.get("trace", Document.class).remove("topic");

        assertThat(traceOf(legacy)).isEqualTo(new MessageTrace("evt-1", "unknown", -1, 4521L));
    }
}
