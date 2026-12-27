/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.example;

import jakarta.annotation.PostConstruct;
import java.util.concurrent.atomic.AtomicInteger;
import org.cibseven.bpm.engine.delegate.ExecutionListener;
import org.cibseven.community.reactor.CamundaReactor;
import org.cibseven.community.reactor.bus.CamundaEventBus;
import org.springframework.stereotype.Component;

/**
 * A subscriber of the CIB seven reactor extension: counts the {@code end} events of the order process's end event, one
 * per finished order (the reactor publishes the events of activities; the end event is the last one of the process).
 * It is written against the CIB seven API and the reactor's event bus, exactly as for a CIB seven engine.
 */
@Component
public class ProcessEndCounter {

    private final CamundaEventBus eventBus;
    private final AtomicInteger ended = new AtomicInteger();

    public ProcessEndCounter(CamundaEventBus eventBus) {
        this.eventBus = eventBus;
    }

    @PostConstruct
    void subscribe() {
        eventBus.register(
                CamundaReactor.selector()
                        .bpmn()
                        .process(OrderController.PROCESS_KEY)
                        .type("endEvent")
                        .event(ExecutionListener.EVENTNAME_END),
                (ExecutionListener) execution -> ended.incrementAndGet());
    }

    /** The number of orders that reached their end event since the application started. */
    public int ended() {
        return ended.get();
    }
}
