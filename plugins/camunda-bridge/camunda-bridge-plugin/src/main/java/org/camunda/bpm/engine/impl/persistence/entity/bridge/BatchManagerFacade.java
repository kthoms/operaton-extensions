// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.camundabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.impl.batch.BatchEntity;
import org.camunda.bpm.engine.impl.db.DbEntity;
import org.camunda.bpm.engine.impl.persistence.entity.BatchManager;

/**
 * The Camunda 7 view of Operaton's batch manager ({@code CommandContext.getBatchManager()}). Backed: {@code insert}
 * and {@code insertBatch} (what a custom batch builder creates its batch with) and {@code findBatchById}; every other
 * member is inherited and throws {@code NotImplemented}.
 */
public final class BatchManagerFacade extends BatchManager
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.BatchManager> {

    private final org.operaton.bpm.engine.impl.persistence.entity.BatchManager delegate;

    public BatchManagerFacade(org.operaton.bpm.engine.impl.persistence.entity.BatchManager delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.BatchManager unwrap() {
        return delegate;
    }

    @Override
    public void insert(DbEntity dbEntity) {
        try {
            delegate.insert(Bridge.toOperaton(dbEntity, org.operaton.bpm.engine.impl.db.DbEntity.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void insertBatch(BatchEntity batch) {
        try {
            delegate.insertBatch(Bridge.toOperaton(batch, org.operaton.bpm.engine.impl.batch.BatchEntity.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public BatchEntity findBatchById(String id) {
        try {
            return Bridge.toForeign(delegate.findBatchById(id), BatchEntity.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return "BatchManager[" + delegate + "]";
    }
}
