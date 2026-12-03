package com.b2b.orders.domain.model;

/** A client as the directory describes it; the adapter maps unknown or absent enums to a definitive failure. */
public record Client(String clientId, ClientStatus status, Segment segment, TaxRegime taxRegime, Market market) {

    public Client {
        Guards.required(clientId, "clientId");
        Guards.required(status, "status");
        Guards.required(segment, "segment");
        Guards.required(taxRegime, "taxRegime");
        Guards.required(market, "market");
    }
}
