package com.b2b.orders.infrastructure.http;

import static com.b2b.orders.infrastructure.http.ApiContract.CLIENT_NOT_FOUND;
import static com.b2b.orders.infrastructure.http.ApiContract.PRODUCT_NOT_AVAILABLE_IN_MARKET;
import static com.b2b.orders.infrastructure.http.ApiContract.PRODUCT_NOT_FOUND;

import com.b2b.orders.application.port.out.ExternalDefinitiveException;
import com.b2b.orders.application.port.out.ExternalTarget;
import com.b2b.orders.domain.model.Client;
import com.b2b.orders.domain.model.ClientStatus;
import com.b2b.orders.domain.model.Market;
import com.b2b.orders.domain.model.Product;
import com.b2b.orders.domain.model.ProductLookup;
import com.b2b.orders.domain.model.ProductStatus;
import com.b2b.orders.domain.model.Segment;
import com.b2b.orders.domain.model.TaxCategory;
import com.b2b.orders.domain.model.TaxRegime;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/** DTO to domain mapping. A value outside the contract enums decides nothing: it is a definitive error. */
final class CatalogMappers {

    private CatalogMappers() {}

    static ResponseMapper<Optional<Client>> client(String requestedId, Duration retryAfterCap) {
        return new ResponseMapper<>(
                ExternalTarget.CLIENTS_API,
                body -> Optional.of(toClient(JsonBodies.read(body, ClientResponse.class, ExternalTarget.CLIENTS_API), requestedId)),
                Map.of(CLIENT_NOT_FOUND, Optional.empty()),
                retryAfterCap);
    }

    static ResponseMapper<ProductLookup> product(String requestedId, Duration retryAfterCap) {
        return new ResponseMapper<>(
                ExternalTarget.PRODUCTS_API,
                body -> new ProductLookup.Found(
                        toProduct(JsonBodies.read(body, ProductResponse.class, ExternalTarget.PRODUCTS_API), requestedId)),
                Map.of(
                        PRODUCT_NOT_FOUND, new ProductLookup.NotFound(),
                        PRODUCT_NOT_AVAILABLE_IN_MARKET, new ProductLookup.NotAvailableInMarket()),
                retryAfterCap);
    }

    private static Client toClient(ClientResponse body, String requestedId) {
        requireSameId(body.clientId(), requestedId, ExternalTarget.CLIENTS_API);
        return new Client(
                body.clientId(),
                enumValue(ClientStatus.class, body.status(), ExternalTarget.CLIENTS_API),
                enumValue(Segment.class, body.segment(), ExternalTarget.CLIENTS_API),
                enumValue(TaxRegime.class, body.taxRegime(), ExternalTarget.CLIENTS_API),
                Market.fromCode(body.market()).orElseThrow(() -> invalid(ExternalTarget.CLIENTS_API, "market")));
    }

    private static Product toProduct(ProductResponse body, String requestedId) {
        requireSameId(body.productId(), requestedId, ExternalTarget.PRODUCTS_API);
        return new Product(
                body.productId(),
                body.sku(),
                enumValue(ProductStatus.class, body.status(), ExternalTarget.PRODUCTS_API),
                enumValue(TaxCategory.class, body.taxCategory(), ExternalTarget.PRODUCTS_API));
    }

    private static void requireSameId(String received, String requested, ExternalTarget target) {
        if (!requested.equals(received)) {
            throw invalid(target, "id");
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value, ExternalTarget target) {
        if (value != null) {
            for (E candidate : type.getEnumConstants()) {
                if (candidate.name().equals(value)) {
                    return candidate;
                }
            }
        }
        throw invalid(target, type.getSimpleName());
    }

    private static ExternalDefinitiveException invalid(ExternalTarget target, String field) {
        return new ExternalDefinitiveException(target, "missing or unknown value for " + field, null);
    }
}
