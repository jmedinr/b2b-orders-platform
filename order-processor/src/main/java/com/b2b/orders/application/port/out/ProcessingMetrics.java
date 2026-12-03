package com.b2b.orders.application.port.out;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import java.time.Duration;

/** What operations want to count about processing; the adapter decides the metrics system and the label names. */
public interface ProcessingMetrics {

    /** One event handled without an exception, with the time it took. */
    void processed(ProcessingOutcome outcome, Duration duration);

    /** One message sent to the dead-letter topic. */
    void deadLettered(String category);
}
