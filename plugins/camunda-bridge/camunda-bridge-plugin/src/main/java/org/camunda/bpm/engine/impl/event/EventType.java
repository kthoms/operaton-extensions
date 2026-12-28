// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.event;

import java.util.Objects;

/**
 * Camunda 7's event type: the four constants carry Operaton's names ({@code name()} is what an event subscription's
 * {@code getEventType()} returns). The constructor is private, as in Camunda 7.
 */
public final class EventType {

    public static final EventType MESSAGE = new EventType(org.operaton.bpm.engine.impl.event.EventType.MESSAGE);

    public static final EventType SIGNAL = new EventType(org.operaton.bpm.engine.impl.event.EventType.SIGNAL);

    public static final EventType COMPENSATE = new EventType(org.operaton.bpm.engine.impl.event.EventType.COMPENSATE);

    public static final EventType CONDITONAL = new EventType(org.operaton.bpm.engine.impl.event.EventType.CONDITONAL);

    private final org.operaton.bpm.engine.impl.event.EventType delegate;

    private EventType(org.operaton.bpm.engine.impl.event.EventType delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    public String name() {
        return delegate.name();
    }
}
