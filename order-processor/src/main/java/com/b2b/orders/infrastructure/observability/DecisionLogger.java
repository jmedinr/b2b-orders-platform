package com.b2b.orders.infrastructure.observability;

import com.b2b.orders.application.port.out.DecisionObserver;
import com.b2b.orders.domain.model.Decision;
import com.b2b.orders.domain.model.ProcessedOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The DECIDED line of Annex B: status and, for a technical failure, its category; never the order content. */
public final class DecisionLogger implements DecisionObserver {

    private static final Logger LOG = LoggerFactory.getLogger(DecisionLogger.class);
    private static final String DECIDED = "DECIDED";

    @Override
    public void decided(ProcessedOrder processed) {
        if (processed.decision() instanceof Decision.TechnicalFailure failure) {
            EventLog.warn(LOG, DECIDED, "decision status={} category={}", processed.status(), failure.category());
            return;
        }
        EventLog.info(LOG, DECIDED, "decision status={}", processed.status());
    }
}
