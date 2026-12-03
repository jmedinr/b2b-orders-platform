package com.b2b.orders.domain.validation;

import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.MoneyRules;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Applies the input-contract rules that JSON Schema cannot express, collecting every violation. */
public class OrderValidator {

    public Order validate(OrderDraft draft) {
        List<ValidationError> errors = new ArrayList<>();
        String eventId = identifier(draft.eventId(), "eventId", OrderLimits.IDENTIFIER, true, errors);
        String orderId = identifier(draft.orderId(), "orderId", OrderLimits.IDENTIFIER, true, errors);
        String clientId = identifier(draft.clientId(), "clientId", OrderLimits.IDENTIFIER, true, errors);
        String channel = identifier(draft.channel(), "channel", OrderLimits.CHANNEL, false, errors);
        long eventVersion = eventVersion(draft.eventVersion(), errors);
        Optional<Market> market = market(draft.market(), errors);
        Optional<Currency> currency = currency(draft.currency(), market, errors);
        List<OrderLine> items = items(draft.items(), errors);
        Optional<Instant> occurredAt = occurredAt(draft.occurredAt(), errors);

        if (!errors.isEmpty()) {
            throw new InvalidOrderException(errors);
        }
        return new Order(eventId, eventVersion, orderId, market.orElseThrow(), currency.orElseThrow(), clientId,
                channel, items, occurredAt);
    }

    private Optional<Instant> occurredAt(String value, List<ValidationError> errors) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(value));
        } catch (DateTimeParseException e) {
            errors.add(new ValidationError(ValidationErrorCode.INVALID_TIMESTAMP, "occurredAt"));
            return Optional.empty();
        }
    }

    private String identifier(String value, String field, Pattern pattern, boolean required,
            List<ValidationError> errors) {
        if (value == null) {
            if (required) {
                errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, field));
            }
            return null;
        }
        if (!pattern.matcher(value).matches()) {
            errors.add(new ValidationError(ValidationErrorCode.INVALID_IDENTIFIER, field));
            return null;
        }
        return value;
    }

    private long eventVersion(Long value, List<ValidationError> errors) {
        if (value == null) {
            errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, "eventVersion"));
            return 0;
        }
        if (value < OrderLimits.MIN_EVENT_VERSION || value > OrderLimits.MAX_EVENT_VERSION) {
            errors.add(new ValidationError(ValidationErrorCode.INVALID_EVENT_VERSION, "eventVersion"));
        }
        return value;
    }

    private Optional<Market> market(String value, List<ValidationError> errors) {
        if (value == null) {
            errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, "market"));
            return Optional.empty();
        }
        Optional<Market> market = Market.fromCode(value);
        if (market.isEmpty()) {
            errors.add(new ValidationError(ValidationErrorCode.UNSUPPORTED_MARKET, "market"));
        }
        return market;
    }

    private Optional<Currency> currency(String value, Optional<Market> market, List<ValidationError> errors) {
        if (value == null) {
            errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, "currency"));
            return Optional.empty();
        }
        Optional<Currency> currency = Currency.fromCode(value);
        if (currency.isEmpty()) {
            errors.add(new ValidationError(ValidationErrorCode.UNSUPPORTED_CURRENCY, "currency"));
            return Optional.empty();
        }
        if (market.isPresent() && market.get().currency() != currency.get()) {
            errors.add(new ValidationError(ValidationErrorCode.CURRENCY_MARKET_MISMATCH, "currency"));
        }
        return currency;
    }

    private List<OrderLine> items(List<ItemDraft> drafts, List<ValidationError> errors) {
        if (drafts == null) {
            errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, "items"));
            return List.of();
        }
        if (drafts.isEmpty()) {
            errors.add(new ValidationError(ValidationErrorCode.ITEMS_EMPTY, "items"));
            return List.of();
        }
        if (drafts.size() > OrderLimits.MAX_ITEMS) {
            errors.add(new ValidationError(ValidationErrorCode.TOO_MANY_ITEMS, "items"));
            return List.of();
        }
        List<OrderLine> lines = new ArrayList<>();
        Set<String> seenProductIds = new HashSet<>();
        for (int index = 0; index < drafts.size(); index++) {
            ItemDraft draft = drafts.get(index);
            String path = "items[" + index + "]";
            if (draft == null) {
                errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, path));
                continue;
            }
            String productId = identifier(draft.productId(), path + ".productId", OrderLimits.IDENTIFIER, true, errors);
            if (productId != null && !seenProductIds.add(productId)) {
                errors.add(new ValidationError(ValidationErrorCode.DUPLICATE_PRODUCT_ID, path + ".productId"));
            }
            Integer quantity = quantity(draft.quantity(), path + ".quantity", errors);
            BigDecimal unitPrice = unitPrice(draft.unitPrice(), path + ".unitPrice", errors);
            if (productId != null && quantity != null && unitPrice != null) {
                lines.add(new OrderLine(productId, quantity, unitPrice));
            }
        }
        return lines;
    }

    private Integer quantity(BigDecimal value, String field, List<ValidationError> errors) {
        if (!isPresentAndSafe(value, field, errors)) {
            return null;
        }
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.signum() <= 0 || normalized.scale() > 0) {
            errors.add(new ValidationError(ValidationErrorCode.INVALID_QUANTITY, field));
            return null;
        }
        if (normalized.compareTo(BigDecimal.valueOf(OrderLimits.MAX_QUANTITY)) > 0) {
            errors.add(new ValidationError(ValidationErrorCode.QUANTITY_OUT_OF_BOUNDS, field));
            return null;
        }
        return normalized.intValueExact();
    }

    private BigDecimal unitPrice(BigDecimal value, String field, List<ValidationError> errors) {
        if (!isPresentAndSafe(value, field, errors)) {
            return null;
        }
        if (value.signum() < 0) {
            errors.add(new ValidationError(ValidationErrorCode.NEGATIVE_UNIT_PRICE, field));
            return null;
        }
        if (value.stripTrailingZeros().scale() > OrderLimits.MAX_UNIT_PRICE_SCALE) {
            errors.add(new ValidationError(ValidationErrorCode.UNIT_PRICE_SCALE_EXCEEDED, field));
            return null;
        }
        if (value.compareTo(OrderLimits.MAX_UNIT_PRICE) > 0) {
            errors.add(new ValidationError(ValidationErrorCode.UNIT_PRICE_OUT_OF_BOUNDS, field));
            return null;
        }
        return MoneyRules.round(value);
    }

    /** RS-03a: cheap precision/scale checks before any operation, so `1e999999999` never reaches arithmetic. */
    private boolean isPresentAndSafe(BigDecimal value, String field, List<ValidationError> errors) {
        if (value == null) {
            errors.add(new ValidationError(ValidationErrorCode.REQUIRED_FIELD_MISSING, field));
            return false;
        }
        boolean safe = value.precision() <= OrderLimits.MAX_NUMBER_PRECISION
                && value.scale() >= OrderLimits.MIN_NUMBER_SCALE
                && value.scale() <= OrderLimits.MAX_NUMBER_SCALE;
        if (!safe) {
            errors.add(new ValidationError(ValidationErrorCode.NUMBER_OUT_OF_RANGE, field));
        }
        return safe;
    }
}
