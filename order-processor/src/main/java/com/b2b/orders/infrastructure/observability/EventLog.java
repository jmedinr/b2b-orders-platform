package com.b2b.orders.infrastructure.observability;

import org.slf4j.Logger;

/** One log line per transition with an explicit {@code event} field (architecture proposal, Annex B). */
public final class EventLog {

    public static final String EVENT = "event";

    private EventLog() {}

    public static void info(Logger log, String event, String message, Object... args) {
        log.atInfo().addKeyValue(EVENT, event).log(message, args);
    }

    public static void error(Logger log, String event, Throwable cause, String message, Object... args) {
        log.atError().addKeyValue(EVENT, event).setCause(cause).log(message, args);
    }

    public static void warn(Logger log, String event, String message, Object... args) {
        log.atWarn().addKeyValue(EVENT, event).log(message, args);
    }
}
