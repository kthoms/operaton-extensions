/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import org.operaton.bpm.engine.ProcessEngineException;

/** A duration, timer or due date could not be resolved with a business calendar; the message names the input. */
public class BusinessCalendarException extends ProcessEngineException {

    private static final long serialVersionUID = 1L;

    public BusinessCalendarException(String message, Throwable cause) {
        super(message, cause);
    }

    public BusinessCalendarException(String message) {
        super(message);
    }
}
