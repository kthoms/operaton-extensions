// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.db.entitymanager.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.db.DbEntity;
import org.finos.fluxnova.bpm.engine.impl.db.entitymanager.DbEntityManager;

/**
 * The Fluxnova 7 view of Operaton's database entity manager ({@code CommandContext.getDbEntityManager()}). Backed:
 * {@code selectById}, for the entity types the bridge declares with an Operaton counterpart (what a custom batch
 * handler reads its items with); every other member is inherited and throws {@code NotImplemented}.
 */
public final class DbEntityManagerFacade extends DbEntityManager
        implements Adapter<org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager> {

    private final org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager delegate;

    public DbEntityManagerFacade(org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager unwrap() {
        return delegate;
    }

    @Override
    public <T extends DbEntity> T selectById(Class<T> entityClass, String id) {
        try {
            Class<? extends org.operaton.bpm.engine.impl.db.DbEntity> operatonClass = operatonEntityClass(entityClass);
            return Bridge.toForeign(delegate.selectById(operatonClass, id), entityClass);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    /** The Operaton entity class of the same name in the {@code org.operaton} packages; fails for one that has none. */
    private static Class<? extends org.operaton.bpm.engine.impl.db.DbEntity> operatonEntityClass(
            Class<? extends DbEntity> foreignClass) {
        return operatonEntityClass(foreignClass.getName());
    }

    static Class<? extends org.operaton.bpm.engine.impl.db.DbEntity> operatonEntityClass(String name) {
        if (!name.startsWith("org.finos.fluxnova.")) {
            throw new IllegalArgumentException("not a Fluxnova 7 engine entity class: " + name);
        }
        String operatonName = "org.operaton." + name.substring("org.finos.fluxnova.".length());
        try {
            return Class.forName(operatonName, false, DbEntityManagerFacade.class.getClassLoader())
                    .asSubclass(org.operaton.bpm.engine.impl.db.DbEntity.class);
        } catch (ClassNotFoundException e) {
            throw new IllegalArgumentException("no Operaton entity class " + operatonName + " for " + name, e);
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
        return "DbEntityManager[" + delegate + "]";
    }
}
