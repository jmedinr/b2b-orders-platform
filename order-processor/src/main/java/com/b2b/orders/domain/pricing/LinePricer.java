package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.MoneyRules;
import com.b2b.orders.domain.model.OrderLine;
import com.b2b.orders.domain.model.PricedLine;
import com.b2b.orders.domain.model.Product;
import java.math.BigDecimal;

/** Order of calculation fixed by the business rules; every monetary amount is rounded HALF_UP to 2 decimals. */
public class LinePricer {

    private final TaxPolicy taxPolicy;
    private final DiscountPolicy discountPolicy;

    public LinePricer(TaxPolicy taxPolicy, DiscountPolicy discountPolicy) {
        this.taxPolicy = taxPolicy;
        this.discountPolicy = discountPolicy;
    }

    public PricedLine price(OrderLine line, Product product, Client client, Market market) {
        BigDecimal discountRate = discountPolicy.rate(client.segment(), line.quantity());
        BigDecimal taxRate = taxPolicy.rate(market, product.taxCategory(), client.taxRegime());

        BigDecimal gross = MoneyRules.round(line.unitPrice().multiply(BigDecimal.valueOf(line.quantity())));
        BigDecimal discount = MoneyRules.round(gross.multiply(discountRate));
        BigDecimal net = gross.subtract(discount);
        BigDecimal tax = MoneyRules.round(net.multiply(taxRate));
        BigDecimal lineTotal = net.add(tax);

        return new PricedLine(product.productId(), product.sku(), product.status(), product.taxCategory(),
                line.quantity(), line.unitPrice(), gross, discountRate, discount, net, taxRate, tax, lineTotal);
    }
}
