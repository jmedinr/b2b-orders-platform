package com.b2b.orders.domain.eligibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.ReasonCode;
import com.b2b.orders.domain.model.RejectionReason;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EligibilityPolicyTest {

    private final EligibilityPolicy policy = new EligibilityPolicy();
    private final Order order = new Order("E1", 1, "O1", Market.MX, Currency.MXN, "CLI-1", null,
            List.of(line("A"), line("B"), line("C")));

    private static OrderLine line(String id) {
        return new OrderLine(id, 1, BigDecimal.ONE);
    }

    private static Client client(ClientStatus status, Market market) {
        return new Client("CLI-1", status, Segment.RETAIL, TaxRegime.GENERAL, market);
    }

    private static ProductLookup found(String id, ProductStatus status) {
        return new ProductLookup.Found(new Product(id, "SKU", status, TaxCategory.STANDARD));
    }

    private static final ProductLookup NOT_FOUND = new ProductLookup.NotFound();
    private static final ProductLookup NOT_IN_MARKET = new ProductLookup.NotAvailableInMarket();

    @Test
    void should_accept_an_active_client_of_the_same_market() {
        assertThat(policy.checkClient(order, Optional.of(client(ClientStatus.ACTIVE, Market.MX)))).isEmpty();
    }

    @Test
    void should_reject_when_the_client_does_not_exist() {
        assertThat(policy.checkClient(order, Optional.empty())).map(RejectionReason::code)
                .contains(ReasonCode.CLIENT_NOT_FOUND);
    }

    @Test
    void should_reject_when_the_client_is_blocked() {
        assertThat(policy.checkClient(order, Optional.of(client(ClientStatus.BLOCKED, Market.MX))))
                .map(RejectionReason::code).contains(ReasonCode.CLIENT_BLOCKED);
    }

    @Test
    void should_reject_when_the_client_market_differs_from_the_order_market() {
        assertThat(policy.checkClient(order, Optional.of(client(ClientStatus.ACTIVE, Market.CO))))
                .map(RejectionReason::code).contains(ReasonCode.CLIENT_MARKET_MISMATCH);
    }

    @Test
    void should_prefer_blocked_over_market_mismatch() {
        assertThat(policy.checkClient(order, Optional.of(client(ClientStatus.BLOCKED, Market.CO))))
                .map(RejectionReason::code).contains(ReasonCode.CLIENT_BLOCKED);
    }

    @Test
    void should_accept_when_every_product_is_active() {
        Map<String, ProductLookup> lookups = Map.of("A", found("A", ProductStatus.ACTIVE),
                "B", found("B", ProductStatus.ACTIVE), "C", found("C", ProductStatus.ACTIVE));

        assertThat(policy.checkProducts(order, lookups)).isEmpty();
    }

    @Test
    void should_list_every_discontinued_product_in_order_item_order() {
        Map<String, ProductLookup> lookups = Map.of("A", found("A", ProductStatus.DISCONTINUED),
                "B", found("B", ProductStatus.ACTIVE), "C", found("C", ProductStatus.DISCONTINUED));

        RejectionReason reason = policy.checkProducts(order, lookups).orElseThrow();

        assertThat(reason.code()).isEqualTo(ReasonCode.PRODUCT_DISCONTINUED);
        assertThat(reason.productIds()).containsExactly("A", "C");
    }

    @Test
    void should_reject_products_not_sold_in_the_market() {
        Map<String, ProductLookup> lookups = Map.of("A", found("A", ProductStatus.ACTIVE), "B", NOT_IN_MARKET,
                "C", found("C", ProductStatus.ACTIVE));

        RejectionReason reason = policy.checkProducts(order, lookups).orElseThrow();

        assertThat(reason.code()).isEqualTo(ReasonCode.PRODUCT_NOT_AVAILABLE_IN_MARKET);
        assertThat(reason.productIds()).containsExactly("B");
    }

    @Test
    void should_prefer_not_found_over_not_available_over_discontinued() {
        Map<String, ProductLookup> lookups = Map.of("A", found("A", ProductStatus.DISCONTINUED), "B", NOT_IN_MARKET,
                "C", NOT_FOUND);

        RejectionReason reason = policy.checkProducts(order, lookups).orElseThrow();
        assertThat(reason.code()).isEqualTo(ReasonCode.PRODUCT_NOT_FOUND);
        assertThat(reason.productIds()).containsExactly("C");

        Map<String, ProductLookup> withoutNotFound = Map.of("A", found("A", ProductStatus.DISCONTINUED),
                "B", NOT_IN_MARKET, "C", found("C", ProductStatus.ACTIVE));
        assertThat(policy.checkProducts(order, withoutNotFound).orElseThrow().code())
                .isEqualTo(ReasonCode.PRODUCT_NOT_AVAILABLE_IN_MARKET);
    }

    @Test
    void should_fail_loudly_when_the_catalog_gave_no_answer_for_a_product() {
        Map<String, ProductLookup> lookups = Map.of("A", found("A", ProductStatus.ACTIVE));

        assertThatThrownBy(() -> policy.checkProducts(order, lookups)).isInstanceOf(IllegalArgumentException.class);
    }
}
