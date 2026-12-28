// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity;

/**
 * The Fluxnova 7 view of an Operaton job definition (the seed, monitor and batch job definitions of a batch).
 */
public final class JobDefinitionEntityFacade extends JobDefinitionEntity {

    public JobDefinitionEntityFacade(org.operaton.bpm.engine.impl.persistence.entity.JobDefinitionEntity delegate) {
        super(FacadeConstruction.INSTANCE, Objects.requireNonNull(delegate, "delegate"));
    }

    /** Facades over the same Operaton object are equal; a plain Fluxnova-side object is equal only to itself, as in Fluxnova 7 (symmetric). */
    @Override
    public boolean equals(Object other) {
        return other instanceof JobDefinitionEntityFacade that && unwrap().equals(that.unwrap());
    }

    @Override
    public int hashCode() {
        return unwrap().hashCode();
    }
}
