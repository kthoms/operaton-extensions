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
import org.finos.fluxnova.bpm.engine.ProcessEngineServices;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.finos.fluxnova.bpm.engine.variable.VariableMap;
import org.finos.fluxnova.bpm.engine.variable.impl.VariableMapImpl;

/**
 * The Fluxnova 7 view of an Operaton execution entity, as {@code Context.getBpmnExecutionContext().getExecution()}
 * returns it. As in Camunda 7.24 it is also a {@code DelegateExecution} (through {@code ActivityExecution}): every
 * member of {@code DelegateExecution}, its super interfaces {@code VariableScope}, {@code BaseDelegateExecution},
 * {@code BpmnModelExecutionContext} and {@code ProcessEngineServicesAware} is backed through the wrapped Operaton
 * execution (which is one too), by the generated {@code DelegateExecutionFacade}. It serves only a slot of the entity
 * type itself: an execution in a {@code DelegateExecution}, {@code ProcessInstance} or {@code Execution} slot keeps
 * the facade of that interface. Every other member is inherited and throws {@code NotImplemented}.
 */
public final class ExecutionEntityFacade extends ExecutionEntity
        implements Adapter<org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity> {

    private final org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity delegate;

    public ExecutionEntityFacade(org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity unwrap() {
        return delegate;
    }

    @Override
    public ProcessEngineServices getProcessEngineServices() {
        try {
            return Bridge.toForeign(delegate.getProcessEngineServices(), ProcessEngineServices.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    /** The execution as a {@code DelegateExecution}: the generated facade that backs every member of it. */
    private org.finos.fluxnova.bpm.engine.delegate.DelegateExecution view() {
        return Bridge.toForeign(delegate, org.finos.fluxnova.bpm.engine.delegate.DelegateExecution.class);
    }

    @Override
    public org.finos.fluxnova.bpm.engine.runtime.Incident createIncident(java.lang.String arg0, java.lang.String arg1) {
        return view().createIncident(arg0, arg1);
    }

    @Override
    public org.finos.fluxnova.bpm.engine.runtime.Incident createIncident(
            java.lang.String arg0, java.lang.String arg1, java.lang.String arg2) {
        return view().createIncident(arg0, arg1, arg2);
    }

    @Override
    public java.lang.String getActivityInstanceId() {
        return view().getActivityInstanceId();
    }

    @Override
    public java.lang.String getCurrentActivityId() {
        return view().getCurrentActivityId();
    }

    @Override
    public java.lang.String getCurrentActivityName() {
        return view().getCurrentActivityName();
    }

    @Override
    public java.lang.String getCurrentTransitionId() {
        return view().getCurrentTransitionId();
    }

    @Override
    public java.lang.String getParentActivityInstanceId() {
        return view().getParentActivityInstanceId();
    }

    @Override
    public java.lang.String getParentId() {
        return view().getParentId();
    }

    @Override
    public java.lang.String getProcessBusinessKey() {
        return view().getProcessBusinessKey();
    }

    @Override
    public java.lang.String getProcessDefinitionId() {
        return view().getProcessDefinitionId();
    }

    @Override
    public ExecutionEntity getProcessInstance() {
        try {
            return Bridge.toForeign(delegate.getProcessInstance(), ExecutionEntity.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public java.lang.String getProcessInstanceId() {
        return view().getProcessInstanceId();
    }

    @Override
    public ExecutionEntity getSuperExecution() {
        try {
            return Bridge.toForeign(delegate.getSuperExecution(), ExecutionEntity.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public java.lang.String getTenantId() {
        return view().getTenantId();
    }

    @Override
    public boolean isCanceled() {
        return view().isCanceled();
    }

    @Override
    public void resolveIncident(java.lang.String arg0) {
        view().resolveIncident(arg0);
    }

    @Override
    public void setProcessBusinessKey(java.lang.String arg0) {
        view().setProcessBusinessKey(arg0);
    }

    @Override
    public void setVariable(java.lang.String arg0, java.lang.Object arg1, java.lang.String arg2) {
        view().setVariable(arg0, arg1, arg2);
    }

    @Override
    public java.lang.String getBusinessKey() {
        return view().getBusinessKey();
    }

    @Override
    public java.lang.String getEventName() {
        return view().getEventName();
    }

    @Override
    public java.lang.String getId() {
        return view().getId();
    }

    @Override
    public java.lang.Object getVariable(java.lang.String arg0) {
        return view().getVariable(arg0);
    }

    @Override
    public java.lang.Object getVariableLocal(java.lang.String arg0) {
        return view().getVariableLocal(arg0);
    }

    @Override
    public <T extends org.finos.fluxnova.bpm.engine.variable.value.TypedValue> T getVariableLocalTyped(
            java.lang.String arg0) {
        return view().getVariableLocalTyped(arg0);
    }

    @Override
    public <T extends org.finos.fluxnova.bpm.engine.variable.value.TypedValue> T getVariableLocalTyped(
            java.lang.String arg0, boolean arg1) {
        return view().getVariableLocalTyped(arg0, arg1);
    }

    @Override
    public java.util.Set<java.lang.String> getVariableNames() {
        return view().getVariableNames();
    }

    @Override
    public java.util.Set<java.lang.String> getVariableNamesLocal() {
        return view().getVariableNamesLocal();
    }

    @Override
    public java.lang.String getVariableScopeKey() {
        return view().getVariableScopeKey();
    }

    @Override
    public <T extends org.finos.fluxnova.bpm.engine.variable.value.TypedValue> T getVariableTyped(
            java.lang.String arg0) {
        return view().getVariableTyped(arg0);
    }

    @Override
    public <T extends org.finos.fluxnova.bpm.engine.variable.value.TypedValue> T getVariableTyped(
            java.lang.String arg0, boolean arg1) {
        return view().getVariableTyped(arg0, arg1);
    }

    @Override
    public VariableMapImpl getVariables() {
        return new VariableMapImpl(view().getVariables());
    }

    @Override
    public VariableMapImpl getVariablesLocal() {
        return new VariableMapImpl(view().getVariablesLocal());
    }

    @Override
    public VariableMapImpl getVariablesLocalTyped() {
        return impl(view().getVariablesLocalTyped());
    }

    @Override
    public VariableMapImpl getVariablesLocalTyped(boolean arg0) {
        return impl(view().getVariablesLocalTyped(arg0));
    }

    @Override
    public VariableMapImpl getVariablesTyped() {
        return impl(view().getVariablesTyped());
    }

    @Override
    public VariableMapImpl getVariablesTyped(boolean arg0) {
        return impl(view().getVariablesTyped(arg0));
    }

    @Override
    public boolean hasVariable(java.lang.String arg0) {
        return view().hasVariable(arg0);
    }

    @Override
    public boolean hasVariableLocal(java.lang.String arg0) {
        return view().hasVariableLocal(arg0);
    }

    @Override
    public boolean hasVariables() {
        return view().hasVariables();
    }

    @Override
    public boolean hasVariablesLocal() {
        return view().hasVariablesLocal();
    }

    @Override
    public void removeVariable(java.lang.String arg0) {
        view().removeVariable(arg0);
    }

    @Override
    public void removeVariableLocal(java.lang.String arg0) {
        view().removeVariableLocal(arg0);
    }

    @Override
    public void removeVariables() {
        view().removeVariables();
    }

    @Override
    public void removeVariables(java.util.Collection<java.lang.String> arg0) {
        view().removeVariables(arg0);
    }

    @Override
    public void removeVariablesLocal() {
        view().removeVariablesLocal();
    }

    @Override
    public void removeVariablesLocal(java.util.Collection<java.lang.String> arg0) {
        view().removeVariablesLocal(arg0);
    }

    @Override
    public void setVariable(java.lang.String arg0, java.lang.Object arg1) {
        view().setVariable(arg0, arg1);
    }

    @Override
    public void setVariableLocal(java.lang.String arg0, java.lang.Object arg1) {
        view().setVariableLocal(arg0, arg1);
    }

    @Override
    public void setVariables(java.util.Map<java.lang.String, ?> arg0) {
        view().setVariables(arg0);
    }

    @Override
    public void setVariablesLocal(java.util.Map<java.lang.String, ?> arg0) {
        view().setVariablesLocal(arg0);
    }

    @Override
    public org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement getBpmnModelElementInstance() {
        return view().getBpmnModelElementInstance();
    }

    @Override
    public org.finos.fluxnova.bpm.model.bpmn.BpmnModelInstance getBpmnModelInstance() {
        return view().getBpmnModelInstance();
    }

    @Override
    public org.finos.fluxnova.bpm.engine.ProcessEngine getProcessEngine() {
        return view().getProcessEngine();
    }

    /** A typed variable map as Fluxnova 7's {@code AbstractVariableScope} returns it: a {@code VariableMapImpl}. */
    private static VariableMapImpl impl(VariableMap map) {
        if (map instanceof VariableMapImpl impl) {
            return impl;
        }
        VariableMapImpl copy = new VariableMapImpl();
        for (String name : map.keySet()) {
            copy.putValueTyped(name, map.getValueTyped(name));
        }
        return copy;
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
        return "ExecutionEntity[" + delegate + "]";
    }
}
