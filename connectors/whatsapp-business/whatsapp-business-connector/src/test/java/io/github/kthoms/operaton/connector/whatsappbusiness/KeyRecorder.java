/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import io.github.kthoms.operaton.connector.whatsappbusiness.internal.DefaultIdempotencyKey;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Records the default idempotency key of every step it runs in, in the order the engine runs them. */
public class KeyRecorder implements JavaDelegate {

    static final List<String> KEYS = new ArrayList<>();

    @Override
    public void execute(DelegateExecution execution) {
        synchronized (KEYS) {
            KEYS.add(DefaultIdempotencyKey.of(execution));
        }
    }

    static List<String> take() {
        synchronized (KEYS) {
            List<String> keys = List.copyOf(KEYS);
            KEYS.clear();
            return keys;
        }
    }
}
