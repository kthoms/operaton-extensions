/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.delegate.TaskListener;
import org.springframework.stereotype.Component;

/** Assigns the review: large loans go to bob, the rest to alice. */
@Component("reviewAssignmentListener")
public class ReviewAssignmentListener implements TaskListener {

    @Override
    public void notify(DelegateTask task) {
        long amount = ((Number) task.getVariable("amount")).longValue();
        task.setAssignee(amount > 50_000 ? "bob" : "alice");
    }
}
