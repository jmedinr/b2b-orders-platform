package com.b2b.orders.domain.model;

/**
 * A product as the catalog describes it. The adapter must map an unknown or absent status or taxCategory to an
 * ExternalDefinitiveException before building one: the domain never guesses a tax category.
 */
public record Product(String productId, String sku, ProductStatus status, TaxCategory taxCategory) {

    public Product {
        Guards.required(productId, "productId");
        Guards.required(status, "status");
        Guards.required(taxCategory, "taxCategory");
    }
}
