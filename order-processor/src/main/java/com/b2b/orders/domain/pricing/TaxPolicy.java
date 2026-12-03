package com.b2b.orders.domain.pricing;

import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

/**
 * Tax rate by market and product tax category (PDF section 7); an EXEMPT client regime overrides the table (PDF
 * section 7). The guide does not define SIMPLIFIED: it uses the table like GENERAL, following tax practice (simplified
 * regimes change how the buyer pays its own taxes, not the VAT charged on the goods it buys).
 */
public class TaxPolicy {

    private static final BigDecimal NO_TAX = BigDecimal.ZERO;
    private static final Map<Market, Map<TaxCategory, BigDecimal>> RATES = rates();

    public BigDecimal rate(Market market, TaxCategory category, TaxRegime regime) {
        if (market == null || category == null || regime == null) {
            throw new IllegalArgumentException("market, tax category and tax regime are required");
        }
        if (regime == TaxRegime.EXEMPT) {
            return NO_TAX;
        }
        return RATES.get(market).get(category);
    }

    private static Map<Market, Map<TaxCategory, BigDecimal>> rates() {
        Map<Market, Map<TaxCategory, BigDecimal>> table = new EnumMap<>(Market.class);
        table.put(Market.MX, byCategory("0.16", "0.08"));
        table.put(Market.CO, byCategory("0.19", "0.05"));
        table.put(Market.PE, byCategory("0.18", "0.10"));
        return table;
    }

    private static Map<TaxCategory, BigDecimal> byCategory(String standard, String reduced) {
        Map<TaxCategory, BigDecimal> rates = new EnumMap<>(TaxCategory.class);
        rates.put(TaxCategory.STANDARD, new BigDecimal(standard));
        rates.put(TaxCategory.REDUCED, new BigDecimal(reduced));
        rates.put(TaxCategory.EXEMPT, NO_TAX);
        return rates;
    }
}
