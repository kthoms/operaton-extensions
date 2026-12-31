/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A bean the test processes call from an expression task ({@code ${recorder.record(value)}}): it
 * keeps what the task saw, the stand-in for the verification provider of the issue's scenario.
 */
public class Recorder {

    final List<Object> values = new CopyOnWriteArrayList<>();

    public void record(Object value) {
        values.add(value);
    }
}
