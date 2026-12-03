package com.b2b.orders.domain.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Currency;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Order;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.OrderTotals;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.PricedOrder;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class PricingTest {

    private final TaxPolicy taxPolicy = new TaxPolicy();
    private final DiscountPolicy discountPolicy = new DiscountPolicy();
    private final LinePricer linePricer = new LinePricer(taxPolicy, discountPolicy);
    private final OrderPricer orderPricer = new OrderPricer(linePricer);

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static Client client(Segment segment, TaxRegime regime, Market market) {
        return new Client("CLI-1", ClientStatus.ACTIVE, segment, regime, market);
    }

    private static Product product(String id, TaxCategory category) {
        return new Product(id, "SKU-" + id, ProductStatus.ACTIVE, category);
    }

    @ParameterizedTest
    @CsvSource({
        "MX,STANDARD,0.16", "MX,REDUCED,0.08", "MX,EXEMPT,0",
        "CO,STANDARD,0.19", "CO,REDUCED,0.05", "CO,EXEMPT,0",
        "PE,STANDARD,0.18", "PE,REDUCED,0.10", "PE,EXEMPT,0"
    })
    void should_apply_the_rate_of_the_market_and_tax_category(Market market, TaxCategory category, String rate) {
        assertThat(taxPolicy.rate(market, category, TaxRegime.GENERAL)).isEqualByComparingTo(rate);
    }

    @Test
    void should_fail_with_an_explicit_error_instead_of_a_null_pointer_when_the_tax_category_is_absent() {
        assertThatThrownBy(() -> taxPolicy.rate(Market.MX, null, TaxRegime.GENERAL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Product("P", "SKU", ProductStatus.ACTIVE, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("taxCategory");
    }

    @ParameterizedTest
    @CsvSource({
        "MX,STANDARD", "MX,REDUCED", "MX,EXEMPT",
        "CO,STANDARD", "CO,REDUCED", "CO,EXEMPT",
        "PE,STANDARD", "PE,REDUCED", "PE,EXEMPT"
    })
    void should_charge_the_simplified_regime_the_same_tax_as_the_general_one(Market market, TaxCategory category) {
        assertThat(taxPolicy.rate(market, category, TaxRegime.SIMPLIFIED))
                .isEqualByComparingTo(taxPolicy.rate(market, category, TaxRegime.GENERAL));
    }

    @ParameterizedTest
    @EnumSource(TaxCategory.class)
    void should_charge_no_tax_when_the_client_regime_is_exempt(TaxCategory category) {
        for (Market market : Market.values()) {
            assertThat(taxPolicy.rate(market, category, TaxRegime.EXEMPT)).isEqualByComparingTo("0");
        }
    }

    @ParameterizedTest
    @CsvSource({"19,0", "20,0.03", "21,0.03", "1000000,0.03"})
    void should_discount_wholesale_clients_from_twenty_units(int quantity, String rate) {
        assertThat(discountPolicy.rate(Segment.WHOLESALE, quantity)).isEqualByComparingTo(rate);
    }

    @ParameterizedTest
    @CsvSource({"1", "20", "500"})
    void should_never_discount_retail_clients(int quantity) {
        assertThat(discountPolicy.rate(Segment.RETAIL, quantity)).isEqualByComparingTo("0");
    }

    @Test
    void should_price_a_line_in_the_order_gross_discount_net_tax_total() {
        PricedLine line = linePricer.price(new OrderLine("PRD-001", 24, d("35.50")), product("PRD-001", TaxCategory.STANDARD),
                client(Segment.WHOLESALE, TaxRegime.GENERAL, Market.MX), Market.MX);

        assertThat(line.grossSubtotal()).isEqualTo(d("852.00"));
        assertThat(line.discount()).isEqualTo(d("25.56"));
        assertThat(line.netSubtotal()).isEqualTo(d("826.44"));
        assertThat(line.taxAmount()).isEqualTo(d("132.23"));
        assertThat(line.lineTotal()).isEqualTo(d("958.67"));
        assertThat(line.discountRate()).isEqualByComparingTo("0.03");
        assertThat(line.taxRate()).isEqualByComparingTo("0.16");
    }

    @Test
    void should_round_a_half_discount_up() {
        PricedLine line = linePricer.price(new OrderLine("P", 50, d("0.01")), product("P", TaxCategory.STANDARD),
                client(Segment.WHOLESALE, TaxRegime.GENERAL, Market.CO), Market.CO);

        assertThat(line.grossSubtotal()).isEqualTo(d("0.50"));
        assertThat(line.discount()).isEqualTo(d("0.02"));
        assertThat(line.netSubtotal()).isEqualTo(d("0.48"));
        assertThat(line.taxAmount()).isEqualTo(d("0.09"));
        assertThat(line.lineTotal()).isEqualTo(d("0.57"));
    }

    @Test
    void should_round_a_half_tax_up() {
        PricedLine line = linePricer.price(new OrderLine("P", 1, d("0.05")), product("P", TaxCategory.REDUCED),
                client(Segment.RETAIL, TaxRegime.GENERAL, Market.PE), Market.PE);

        assertThat(line.taxAmount()).isEqualTo(d("0.01"));
        assertThat(line.lineTotal()).isEqualTo(d("0.06"));
    }

    @Test
    void should_charge_zero_tax_for_an_exempt_client_whatever_the_product() {
        PricedLine line = linePricer.price(new OrderLine("P", 10, d("100.00")), product("P", TaxCategory.STANDARD),
                client(Segment.RETAIL, TaxRegime.EXEMPT, Market.MX), Market.MX);

        assertThat(line.taxAmount()).isEqualTo(d("0.00"));
        assertThat(line.lineTotal()).isEqualTo(d("1000.00"));
    }

    @Test
    void should_sum_rounded_line_amounts_not_the_exact_amounts() {
        // Three lines of 0.01 at 8%: each tax is 0.0008 -> 0.00, so the total tax is 0.00 (sum of rounded values).
        Order order = new Order("E1", 1, "O1", Market.MX, Currency.MXN, "CLI-1", null,
                List.of(new OrderLine("A", 1, d("0.01")), new OrderLine("B", 1, d("0.01")), new OrderLine("C", 1, d("0.01"))));
        Map<String, Product> products = Map.of("A", product("A", TaxCategory.REDUCED),
                "B", product("B", TaxCategory.REDUCED), "C", product("C", TaxCategory.REDUCED));

        OrderTotals totals = orderPricer.price(order, client(Segment.RETAIL, TaxRegime.GENERAL, Market.MX), products).totals();

        assertThat(totals.grossSubtotal()).isEqualTo(d("0.03"));
        assertThat(totals.tax()).isEqualTo(d("0.00"));
        assertThat(totals.grandTotal()).isEqualTo(d("0.03"));
    }

    /** S16 seed data: CLI-99821 (MX, WHOLESALE, GENERAL), PRD-001 and PRD-008 STANDARD in MX. */
    @Test
    void should_reproduce_the_example_output_figures_of_the_challenge() {
        Order order = new Order("01J8ZP6M5E4RH0K7Y2N9A3TQWX", 1, "ORD-MX-000147", Market.MX, Currency.MXN, "CLI-99821",
                "C1", List.of(new OrderLine("PRD-001", 24, d("35.50")), new OrderLine("PRD-008", 12, d("82.00"))));
        Client client = new Client("CLI-99821", ClientStatus.ACTIVE, Segment.WHOLESALE, TaxRegime.GENERAL, Market.MX);
        Map<String, Product> products = Map.of("PRD-001", product("PRD-001", TaxCategory.STANDARD),
                "PRD-008", product("PRD-008", TaxCategory.STANDARD));

        PricedOrder priced = orderPricer.price(order, client, products);

        assertThat(priced.totals()).isEqualTo(new OrderTotals(d("1836.00"), d("25.56"), d("1810.44"), d("289.67"), d("2100.11")));
        assertThat(priced.lines()).extracting(PricedLine::lineTotal).containsExactly(d("958.67"), d("1141.44"));
    }
}
