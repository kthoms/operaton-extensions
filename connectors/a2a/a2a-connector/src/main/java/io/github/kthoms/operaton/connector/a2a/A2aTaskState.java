/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

/** The states of an A2A task (protocol value {@code TASK_STATE_<name>}). */
public enum A2aTaskState {
    SUBMITTED(false),
    WORKING(false),
    COMPLETED(true),
    FAILED(true),
    CANCELED(true),
    INPUT_REQUIRED(true),
    REJECTED(true),
    AUTH_REQUIRED(true);

    private static final String PREFIX = "TASK_STATE_";

    private final boolean settled;

    A2aTaskState(boolean settled) {
        this.settled = settled;
    }

    /** True when polling can stop: the task is final or waits for the client. */
    public boolean isSettled() {
        return settled;
    }

    /** True when the agent will not change the task any more. */
    public boolean isFinal() {
        return this == COMPLETED || this == FAILED || this == CANCELED || this == REJECTED;
    }

    /** The value on the wire, for example {@code TASK_STATE_COMPLETED}. */
    public String wireValue() {
        return PREFIX + name();
    }

    /** Parses the wire value. @throws A2aException for anything else, including {@code TASK_STATE_UNSPECIFIED} */
    public static A2aTaskState fromWire(String value) {
        for (A2aTaskState state : values()) {
            if (state.wireValue().equals(value)) {
                return state;
            }
        }
        throw new A2aException(
                "The agent returned the unknown task state '" + value + "'; this connector implements A2A 1.0");
    }
}
