package com.b2b.orders.application.support;

import com.b2b.orders.application.port.in.ProcessingOutcome;
import com.b2b.orders.application.port.out.ProcessingMetrics;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class RecordingMetrics implements ProcessingMetrics {

    private final List<ProcessingOutcome> outcomes = new ArrayList<>();
    private final List<String> deadLetters = new ArrayList<>();

    @Override
    public void processed(ProcessingOutcome outcome, Duration duration) {
        outcomes.add(outcome);
    }

    @Override
    public void deadLettered(String category) {
        deadLetters.add(category);
    }

    public List<ProcessingOutcome> outcomes() {
        return outcomes;
    }

    public List<String> deadLetters() {
        return deadLetters;
    }
}
