// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.db.DbEntity;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayManager;

/**
 * The Fluxnova 7 view of Operaton's byte array manager ({@code CommandContext.getByteArrayManager()}). Backed:
 * {@code insert} and {@code insertByteArray} (what a custom batch handler stores its items with) and
 * {@code deleteByteArrayById}; every other member is inherited and throws {@code NotImplemented}.
 */
public final class ByteArrayManagerFacade extends ByteArrayManager
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager> {

    private final org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager delegate;

    public ByteArrayManagerFacade(org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager unwrap() {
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
    public void insertByteArray(ByteArrayEntity arr) {
        try {
            delegate.insertByteArray(
                    Bridge.toOperaton(arr, org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void deleteByteArrayById(String byteArrayEntityId) {
        try {
            delegate.deleteByteArrayById(byteArrayEntityId);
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
        return "ByteArrayManager[" + delegate + "]";
    }
}
