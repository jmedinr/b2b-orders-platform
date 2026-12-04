package com.b2b.orders.application;

import static com.b2b.orders.infrastructure.persistence.ResultFixtures.approved;
import static org.assertj.core.api.Assertions.assertThat;

import com.b2b.orders.application.port.in.OrderQueryOutcome;
import com.b2b.orders.application.service.GetOrderService;
import com.b2b.orders.application.support.InMemoryOrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class GetOrderServiceTest {

    private final InMemoryOrderRepository repository = new InMemoryOrderRepository();
    private final GetOrderService service = new GetOrderService(repository);

    @Test
    void should_return_the_stored_result_of_a_known_order() {
        repository.save(approved("ORD-1", "evt-1", 1));

        assertThat(service.find("ORD-1")).isInstanceOf(OrderQueryOutcome.Found.class);
    }

    @Test
    void should_report_not_found_for_a_valid_id_without_result() {
        assertThat(service.find("ORD-404")).isInstanceOf(OrderQueryOutcome.NotFound.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "a b", "a.b", "ORD/1", "ORD-1'; --"})
    void should_reject_an_id_outside_the_pattern_without_touching_the_store(String id) {
        assertThat(service.find(id)).isInstanceOf(OrderQueryOutcome.InvalidId.class);
    }
}
