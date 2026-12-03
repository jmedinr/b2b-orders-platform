package com.b2b.orders.application.support;

import com.b2b.orders.application.port.out.ResultPublisherPort;
import com.b2b.orders.domain.model.ProcessedOrder;
import java.util.ArrayList;
import java.util.List;

public class RecordingResultPublisher implements ResultPublisherPort {

    private final List<ProcessedOrder> published = new ArrayList<>();
    private boolean failing;

    public void failNextPublications(boolean failing) {
        this.failing = failing;
    }

    @Override
    public void publish(ProcessedOrder processed) {
        if (failing) {
            throw new IllegalStateException("broker unavailable");
        }
        published.add(processed);
    }

    public List<ProcessedOrder> published() {
        return published;
    }
}
