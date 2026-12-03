package com.b2b.orders.domain.eligibility;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.RejectionReason;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Rules that decide whether an order may be approved. Reasons follow a fixed precedence (client rules first, then
 * NOT_FOUND > NOT_AVAILABLE_IN_MARKET > DISCONTINUED) so the outcome is deterministic. Details never echo data
 * supplied by the producer.
 */
public class EligibilityPolicy {

    public Optional<RejectionReason> checkClient(Order order, Optional<Client> client) {
        if (client.isEmpty()) {
            return Optional.of(reason(ReasonCode.CLIENT_NOT_FOUND, "Client does not exist", List.of()));
        }
        if (client.get().status() != ClientStatus.ACTIVE) {
            return Optional.of(reason(ReasonCode.CLIENT_BLOCKED, "Client is not active", List.of()));
        }
        if (client.get().market() != order.market()) {
            return Optional.of(reason(ReasonCode.CLIENT_MARKET_MISMATCH,
                    "Client does not operate in market " + order.market(), List.of()));
        }
        return Optional.empty();
    }

    /** {@code lookups} must hold an answer for every product of the order. */
    public Optional<RejectionReason> checkProducts(Order order, Map<String, ProductLookup> lookups) {
        return firstFailing(order, lookups, ProductLookup.NotFound.class::isInstance, ReasonCode.PRODUCT_NOT_FOUND,
                "Products do not exist")
                .or(() -> firstFailing(order, lookups, ProductLookup.NotAvailableInMarket.class::isInstance,
                        ReasonCode.PRODUCT_NOT_AVAILABLE_IN_MARKET, "Products not sold in market " + order.market()))
                .or(() -> firstFailing(order, lookups, EligibilityPolicy::isDiscontinued,
                        ReasonCode.PRODUCT_DISCONTINUED, "Products not active in market " + order.market()));
    }

    private Optional<RejectionReason> firstFailing(Order order, Map<String, ProductLookup> lookups,
            Predicate<ProductLookup> fails, ReasonCode code, String detail) {
        List<String> productIds = order.items().stream()
                .map(OrderLine::productId)
                .filter(id -> fails.test(lookupOf(lookups, id)))
                .toList();
        return productIds.isEmpty() ? Optional.empty() : Optional.of(reason(code, detail, productIds));
    }

    private static ProductLookup lookupOf(Map<String, ProductLookup> lookups, String productId) {
        ProductLookup lookup = lookups.get(productId);
        if (lookup == null) {
            throw new IllegalArgumentException("No catalog answer for a product of the order");
        }
        return lookup;
    }

    private static boolean isDiscontinued(ProductLookup lookup) {
        return lookup instanceof ProductLookup.Found found && isDiscontinued(found.product());
    }

    private static boolean isDiscontinued(Product product) {
        return product.status() != ProductStatus.ACTIVE;
    }

    private static RejectionReason reason(ReasonCode code, String detail, List<String> productIds) {
        return new RejectionReason(code, detail, productIds);
    }
}
