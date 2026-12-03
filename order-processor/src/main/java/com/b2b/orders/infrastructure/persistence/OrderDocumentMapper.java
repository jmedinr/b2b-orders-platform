package com.b2b.orders.infrastructure.persistence;

import static com.b2b.orders.infrastructure.persistence.OrderFields.*;

import com.b2b.orders.domain.event.OrderResultEvent;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.FailureCategory;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.PricedOrder;
import com.b2b.orders.domain.model.ProcessedOrder;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.PublicationState;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.StoredResult;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import com.b2b.orders.infrastructure.observability.MdcKeys;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.slf4j.MDC;

/**
 * Domain to BSON mapping by hand: money is {@code Decimal128} (RNF-05), dates are BSON dates, and a document is always
 * written whole (a replacement), so nothing of a previous version survives. Dates keep millisecond precision;
 * {@link #fromDocument} is what the rest of the system sees, so a republication is identical to the first one.
 */
final class OrderDocumentMapper {

    private OrderDocumentMapper() {}

    static Document toDocument(ProcessedOrder processed) {
        Order order = processed.order();
        Document document = new Document(ID, order.orderId())
                .append(SCHEMA_VERSION, SCHEMA_VERSION_VALUE)
                .append(EVENT_ID, order.eventId())
                .append(EVENT_VERSION, order.eventVersion())
                .append(OCCURRED_AT, order.occurredAt().map(Date::from).orElse(null))
                .append(STATUS, processed.status().name())
                .append(MARKET, order.market().name())
                .append(CURRENCY, order.currency().name())
                .append(CHANNEL, order.channel())
                .append(CLIENT_ID, order.clientId())
                .append(CLIENT, processed.client().map(OrderDocumentMapper::clientDocument).orElse(null))
                .append(LINES, lines(processed))
                .append(TOTALS, totals(processed.decision()))
                .append(REASON, reason(processed.decision()))
                .append(LAST_TECHNICAL_FAILURE, null)
                .append(RECEIVED_AT, Date.from(processed.receivedAt()))
                .append(PROCESSED_AT, Date.from(processed.processedAt()))
                .append(TRACE, trace())
                .append(PUBLICATION, publication(processed));
        return document;
    }

    static Document lastTechnicalFailure(ProcessedOrder failed) {
        Decision.TechnicalFailure failure = (Decision.TechnicalFailure) failed.decision();
        return new Document(EVENT_ID, failed.order().eventId())
                .append(EVENT_VERSION, failed.order().eventVersion())
                .append(REASON, new Document(CODE, failure.category().name()).append(DETAIL, failure.summary()))
                .append(FAILED_AT, Date.from(failed.processedAt()));
    }

    static StoredResult fromDocument(Document document) {
        int schemaVersion = document.getInteger(SCHEMA_VERSION, 0);
        if (schemaVersion != SCHEMA_VERSION_VALUE) {
            throw new IllegalStateException("unsupported schemaVersion " + schemaVersion);
        }
        OrderStatus status = OrderStatus.valueOf(document.getString(STATUS));
        Document publication = document.get(PUBLICATION, Document.class);
        Order order = order(document);
        ProcessedOrder processed = new ProcessedOrder(
                order,
                Optional.ofNullable(document.get(CLIENT, Document.class)).map(OrderDocumentMapper::client),
                decision(document, status),
                instant(document, RECEIVED_AT),
                instant(document, PROCESSED_AT),
                Optional.ofNullable(publication.getString(EVENT_ID)));
        return new StoredResult(processed, PublicationState.valueOf(publication.getString(STATUS)));
    }

    private static Order order(Document document) {
        List<OrderLine> items = document.getList(LINES, Document.class).stream()
                .map(line -> new OrderLine(line.getString(LINE_PRODUCT_ID), line.getInteger(LINE_QUANTITY),
                        decimal(line, LINE_UNIT_PRICE)))
                .toList();
        return new Order(document.getString(EVENT_ID), document.getLong(EVENT_VERSION), document.getString(ID),
                Market.valueOf(document.getString(MARKET)), Currency.valueOf(document.getString(CURRENCY)),
                document.getString(CLIENT_ID), document.getString(CHANNEL), items,
                Optional.ofNullable(document.getDate(OCCURRED_AT)).map(Date::toInstant));
    }

    private static Decision decision(Document document, OrderStatus status) {
        return switch (status) {
            case APPROVED -> new Decision.Approved(new PricedOrder(
                    document.getList(LINES, Document.class).stream().map(OrderDocumentMapper::pricedLine).toList(),
                    totals(document.get(TOTALS, Document.class))));
            case REJECTED -> {
                Document reason = document.get(REASON, Document.class);
                yield new Decision.Rejected(new RejectionReason(ReasonCode.valueOf(reason.getString(CODE)),
                        reason.getString(DETAIL), reason.getList(PRODUCT_IDS, String.class)));
            }
            case TECHNICAL_FAILURE -> {
                Document reason = document.get(REASON, Document.class);
                yield new Decision.TechnicalFailure(FailureCategory.valueOf(reason.getString(CODE)),
                        reason.getString(DETAIL));
            }
        };
    }

    private static Document clientDocument(Client client) {
        return new Document(CLIENT_ID, client.clientId())
                .append(STATUS, client.status().name())
                .append(SEGMENT, client.segment().name())
                .append(TAX_REGIME, client.taxRegime().name())
                .append(MARKET, client.market().name());
    }

    private static Client client(Document document) {
        return new Client(document.getString(CLIENT_ID), ClientStatus.valueOf(document.getString(STATUS)),
                Segment.valueOf(document.getString(SEGMENT)), TaxRegime.valueOf(document.getString(TAX_REGIME)),
                Market.valueOf(document.getString(MARKET)));
    }

    /** Priced lines for APPROVED; only the input (productId, quantity, unitPrice) for the other statuses. */
    private static List<Document> lines(ProcessedOrder processed) {
        if (processed.decision() instanceof Decision.Approved approved) {
            return approved.pricing().lines().stream().map(OrderDocumentMapper::pricedLineDocument).toList();
        }
        return processed.order().items().stream()
                .map(line -> new Document(LINE_PRODUCT_ID, line.productId())
                        .append(LINE_QUANTITY, line.quantity())
                        .append(LINE_UNIT_PRICE, decimal(line.unitPrice())))
                .toList();
    }

    private static Document pricedLineDocument(PricedLine line) {
        return new Document(LINE_PRODUCT_ID, line.productId())
                .append(LINE_SKU, line.sku())
                .append(LINE_PRODUCT_STATUS, line.productStatus().name())
                .append(LINE_TAX_CATEGORY, line.taxCategory().name())
                .append(LINE_QUANTITY, line.quantity())
                .append(LINE_UNIT_PRICE, decimal(line.unitPrice()))
                .append(LINE_GROSS, decimal(line.grossSubtotal()))
                .append(LINE_DISCOUNT_RATE, decimal(line.discountRate()))
                .append(LINE_DISCOUNT, decimal(line.discount()))
                .append(LINE_NET, decimal(line.netSubtotal()))
                .append(LINE_TAX_RATE, decimal(line.taxRate()))
                .append(LINE_TAX_AMOUNT, decimal(line.taxAmount()))
                .append(LINE_TOTAL, decimal(line.lineTotal()));
    }

    private static PricedLine pricedLine(Document line) {
        return new PricedLine(line.getString(LINE_PRODUCT_ID), line.getString(LINE_SKU),
                ProductStatus.valueOf(line.getString(LINE_PRODUCT_STATUS)),
                TaxCategory.valueOf(line.getString(LINE_TAX_CATEGORY)), line.getInteger(LINE_QUANTITY),
                decimal(line, LINE_UNIT_PRICE), decimal(line, LINE_GROSS), decimal(line, LINE_DISCOUNT_RATE),
                decimal(line, LINE_DISCOUNT), decimal(line, LINE_NET), decimal(line, LINE_TAX_RATE),
                decimal(line, LINE_TAX_AMOUNT), decimal(line, LINE_TOTAL));
    }

    private static Document totals(Decision decision) {
        return decision instanceof Decision.Approved approved ? totalsDocument(approved.pricing().totals()) : null;
    }

    private static Document totalsDocument(OrderTotals totals) {
        return new Document(LINE_GROSS, decimal(totals.grossSubtotal()))
                .append(LINE_DISCOUNT, decimal(totals.discount()))
                .append(LINE_NET, decimal(totals.netSubtotal()))
                .append(TOTAL_TAX, decimal(totals.tax()))
                .append(TOTAL_GRAND, decimal(totals.grandTotal()));
    }

    private static OrderTotals totals(Document totals) {
        return new OrderTotals(decimal(totals, LINE_GROSS), decimal(totals, LINE_DISCOUNT), decimal(totals, LINE_NET),
                decimal(totals, TOTAL_TAX), decimal(totals, TOTAL_GRAND));
    }

    private static Document reason(Decision decision) {
        return switch (decision) {
            case Decision.Approved approved -> null;
            case Decision.Rejected rejected -> new Document(CODE, rejected.reason().code().name())
                    .append(DETAIL, rejected.reason().detail())
                    .append(PRODUCT_IDS, rejected.reason().productIds());
            case Decision.TechnicalFailure failure ->
                new Document(CODE, failure.category().name()).append(DETAIL, failure.summary());
        };
    }

    /** Where the message came from, taken from the logging context the consumer set; absent keys are left out. */
    private static Document trace() {
        Document trace = new Document();
        putText(trace, CORRELATION_ID, MdcKeys.CORRELATION_ID);
        putText(trace, TOPIC, MdcKeys.TOPIC);
        putNumber(trace, PARTITION, MdcKeys.PARTITION);
        putNumber(trace, OFFSET, MdcKeys.OFFSET);
        return trace;
    }

    private static void putText(Document trace, String field, String mdcKey) {
        String value = MDC.get(mdcKey);
        if (value != null) {
            trace.append(field, value);
        }
    }

    private static void putNumber(Document trace, String field, String mdcKey) {
        String value = MDC.get(mdcKey);
        if (value != null) {
            try {
                trace.append(field, Long.parseLong(value));
            } catch (NumberFormatException e) {
                // A malformed value only loses that trace field; it must never block the result from being saved.
            }
        }
    }

    private static Document publication(ProcessedOrder processed) {
        if (processed.decision() instanceof Decision.TechnicalFailure) {
            return new Document(STATUS, PublicationState.NOT_REQUIRED.name());
        }
        return new Document(STATUS, PublicationState.PENDING.name())
                .append(EVENT_ID, processed.resultEventId().orElseThrow())
                .append(PAYLOAD, payload(OrderResultEvent.from(processed)))
                .append(PUBLISHED_AT, null);
    }

    /** The {@code orders.processed.v1} event as stored for (re)publication; money stays exact. */
    private static Document payload(OrderResultEvent event) {
        return new Document(EVENT_ID, event.eventId())
                .append(EVENT_VERSION, event.eventVersion())
                .append(OCCURRED_AT, event.occurredAt().toString())
                .append(SOURCE_EVENT_ID, event.sourceEventId())
                .append(ORDER_ID, event.orderId())
                .append(CLIENT_ID, event.clientId())
                .append(STATUS, event.status().name())
                .append(MARKET, event.market().name())
                .append(CURRENCY, event.currency().name())
                .append(TOTALS, event.totals().map(OrderDocumentMapper::totalsDocument).orElse(null))
                .append(REASON, event.reason().map(reason -> new Document(CODE, reason.code().name())
                        .append(DETAIL, reason.detail())
                        .append(PRODUCT_IDS, reason.productIds())).orElse(null));
    }

    private static Decimal128 decimal(BigDecimal value) {
        return new Decimal128(value);
    }

    private static BigDecimal decimal(Document document, String field) {
        return document.get(field, Decimal128.class).bigDecimalValue();
    }

    private static Instant instant(Document document, String field) {
        return document.getDate(field).toInstant();
    }
}
