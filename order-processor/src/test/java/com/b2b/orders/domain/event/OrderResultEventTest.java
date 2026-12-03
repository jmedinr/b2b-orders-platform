package com.b2b.orders.domain.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.b2b.orders.domain.model.OrderStatus;
import com.b2b.orders.infrastructure.persistence.ResultFixtures;
import org.junit.jupiter.api.Test;

class OrderResultEventTest {

    @Test
    void should_carry_totals_and_no_reason_when_approved() {
        OrderResultEvent event = OrderResultEvent.from(ResultFixtures.approved("ORD-1", "evt-1", 3));

        assertThat(event.status()).isEqualTo(OrderStatus.APPROVED);
        assertThat(event.eventId()).isEqualTo("out-evt-1");
        assertThat(event.sourceEventId()).isEqualTo("evt-1");
        assertThat(event.eventVersion()).isEqualTo(3);
        assertThat(event.totals()).isPresent();
        assertThat(event.reason()).isEmpty();
    }

    @Test
    void should_carry_the_reason_and_no_totals_when_rejected() {
        OrderResultEvent event = OrderResultEvent.from(ResultFixtures.rejected("ORD-1", "evt-1", 1));

        assertThat(event.totals()).isEmpty();
        assertThat(event.reason()).get().extracting(r -> r.code().name()).isEqualTo("CLIENT_BLOCKED");
    }

    @Test
    void should_refuse_to_announce_a_technical_failure() {
        assertThatThrownBy(() -> OrderResultEvent.from(ResultFixtures.failure("ORD-1", "evt-1", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
