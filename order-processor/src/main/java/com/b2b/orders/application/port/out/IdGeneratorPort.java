package com.b2b.orders.application.port.out;

public interface IdGeneratorPort {

    /** Id of the output event; stored with the result so republications reuse it. */
    String newEventId();
}
