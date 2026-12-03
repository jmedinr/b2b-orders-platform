package com.b2b.orders.application.port.out;

import com.b2b.orders.domain.model.Client;
import java.util.Optional;

public interface ClientDirectoryPort {

    /**
     * @return the client, or empty when the directory answers that it does not exist
     * @throws com.b2b.orders.domain.failure.ExternalTransientException retries exhausted
     * @throws com.b2b.orders.domain.failure.ExternalDefinitiveException unusable answer
     */
    Optional<Client> find(String clientId);
}
