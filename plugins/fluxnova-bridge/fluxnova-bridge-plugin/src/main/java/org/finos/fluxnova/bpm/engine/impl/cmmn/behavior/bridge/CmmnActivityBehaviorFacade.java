// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.NotImplemented;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior;
import org.finos.fluxnova.bpm.engine.impl.cmmn.execution.CmmnActivityExecution;

/**
 * The Fluxnova 7 view of an Operaton case activity behaviour other than a human task's, as
 * {@code CmmnActivity#getActivityBehavior} returns it: it lets an extension test the behaviour's kind
 * ({@code instanceof HumanTaskActivityBehavior} is false for it). Its members are the engine's lifecycle callbacks,
 * which no extension calls: they throw {@code NotImplemented}.
 */
public final class CmmnActivityBehaviorFacade
        implements CmmnActivityBehavior, Adapter<org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior> {

    private final org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior delegate;

    public CmmnActivityBehaviorFacade(org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior unwrap() {
        return delegate;
    }

    @Override
    public void execute(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "execute");
    }

    @Override
    public void created(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "created");
    }

    @Override
    public void fireEntryCriteria(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "fireEntryCriteria");
    }

    @Override
    public void fireExitCriteria(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "fireExitCriteria");
    }

    @Override
    public void onClose(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onClose");
    }

    @Override
    public void onCompletion(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onCompletion");
    }

    @Override
    public void onCreate(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onCreate");
    }

    @Override
    public void onDisable(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onDisable");
    }

    @Override
    public void onEnable(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onEnable");
    }

    @Override
    public void onExit(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onExit");
    }

    @Override
    public void onManualCompletion(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onManualCompletion");
    }

    @Override
    public void onManualStart(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onManualStart");
    }

    @Override
    public void onOccur(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onOccur");
    }

    @Override
    public void onParentResume(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onParentResume");
    }

    @Override
    public void onParentSuspension(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onParentSuspension");
    }

    @Override
    public void onParentTermination(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onParentTermination");
    }

    @Override
    public void onReactivation(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onReactivation");
    }

    @Override
    public void onReenable(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onReenable");
    }

    @Override
    public void onResume(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onResume");
    }

    @Override
    public void onStart(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onStart");
    }

    @Override
    public void onSuspension(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onSuspension");
    }

    @Override
    public void onTermination(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "onTermination");
    }

    @Override
    public void reactivated(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "reactivated");
    }

    @Override
    public void repeat(CmmnActivityExecution execution, String standardEvent) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "repeat");
    }

    @Override
    public void resumed(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "resumed");
    }

    @Override
    public void started(CmmnActivityExecution execution) {
        throw NotImplemented.of(CmmnActivityBehaviorFacade.class, "started");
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
        return delegate.toString();
    }
}
