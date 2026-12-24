// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.batch.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.impl.batch.BatchEntity;

/**
 * The Camunda 7 view of an Operaton batch (the batch the engine hands a batch handler's {@code createJobs}): the same object a {@code new BatchEntity()} of Camunda 7 code is, over the engine's batch. Backed: the members {@code BatchEntity} backs.
 */
public final class BatchEntityFacade extends BatchEntity {

    public BatchEntityFacade(org.operaton.bpm.engine.impl.batch.BatchEntity delegate) {
        super(FacadeConstruction.INSTANCE, Objects.requireNonNull(delegate, "delegate"));
    }

    /** Facades over the same Operaton object are equal; a plain Camunda-side object is equal only to itself, as in Camunda 7 (symmetric). */
    @Override
    public boolean equals(Object other) {
        return other instanceof BatchEntityFacade that && unwrap().equals(that.unwrap());
    }

    @Override
    public int hashCode() {
        return unwrap().hashCode();
    }
}
