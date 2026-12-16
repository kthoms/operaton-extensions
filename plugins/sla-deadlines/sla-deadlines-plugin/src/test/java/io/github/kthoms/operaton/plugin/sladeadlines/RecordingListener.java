/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Collects every breach it receives. */
final class RecordingListener implements SlaBreachListener {

    private final List<SlaBreach> breaches = new CopyOnWriteArrayList<>();

    @Override
    public void onBreach(SlaBreach breach) {
        breaches.add(breach);
    }

    List<SlaBreach> breaches() {
        return List.copyOf(breaches);
    }

    void clear() {
        breaches.clear();
    }
}
