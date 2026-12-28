// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.AuthorizationService;
import org.finos.fluxnova.bpm.engine.CaseService;
import org.finos.fluxnova.bpm.engine.DecisionService;
import org.finos.fluxnova.bpm.engine.ExternalTaskService;
import org.finos.fluxnova.bpm.engine.FilterService;
import org.finos.fluxnova.bpm.engine.FormService;
import org.finos.fluxnova.bpm.engine.HistoryService;
import org.finos.fluxnova.bpm.engine.IdentityService;
import org.finos.fluxnova.bpm.engine.ManagementService;
import org.finos.fluxnova.bpm.engine.RepositoryService;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.finos.fluxnova.bpm.engine.TaskService;
import org.finos.fluxnova.bpm.engine.bridge.ProcessEngineFacade;
import org.finos.fluxnova.bpm.engine.impl.ProcessEngineImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * The Fluxnova 7 view of an Operaton {@code ProcessEngineImpl}: what the generated {@link ProcessEngineFacade} offers,
 * as a {@link ProcessEngineImpl}, so an extension casting the engine to {@code ProcessEngineImpl} to reach its
 * configuration gets {@link ProcessEngineConfigurationImpl#of}. Every other member is inherited and throws
 * {@code NotImplemented}.
 */
public final class ProcessEngineImplFacade extends ProcessEngineImpl
        implements Adapter<org.operaton.bpm.engine.impl.ProcessEngineImpl> {

    private final org.operaton.bpm.engine.impl.ProcessEngineImpl delegate;
    private final ProcessEngineFacade api;

    public ProcessEngineImplFacade(org.operaton.bpm.engine.impl.ProcessEngineImpl delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.api = new ProcessEngineFacade(delegate);
    }

    @Override
    public org.operaton.bpm.engine.impl.ProcessEngineImpl unwrap() {
        return delegate;
    }

    @Override
    public void close() {
        api.close();
    }

    @Override
    public AuthorizationService getAuthorizationService() {
        return api.getAuthorizationService();
    }

    @Override
    public CaseService getCaseService() {
        return api.getCaseService();
    }

    @Override
    public DecisionService getDecisionService() {
        return api.getDecisionService();
    }

    @Override
    public ExternalTaskService getExternalTaskService() {
        return api.getExternalTaskService();
    }

    @Override
    public FilterService getFilterService() {
        return api.getFilterService();
    }

    @Override
    public FormService getFormService() {
        return api.getFormService();
    }

    @Override
    public HistoryService getHistoryService() {
        return api.getHistoryService();
    }

    @Override
    public IdentityService getIdentityService() {
        return api.getIdentityService();
    }

    @Override
    public ManagementService getManagementService() {
        return api.getManagementService();
    }

    @Override
    public String getName() {
        return api.getName();
    }

    @Override
    public ProcessEngineConfigurationImpl getProcessEngineConfiguration() {
        try {
            return ProcessEngineConfigurationImpl.of(delegate.getProcessEngineConfiguration());
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public RepositoryService getRepositoryService() {
        return api.getRepositoryService();
    }

    @Override
    public RuntimeService getRuntimeService() {
        return api.getRuntimeService();
    }

    @Override
    public TaskService getTaskService() {
        return api.getTaskService();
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
        return "ProcessEngineImpl[" + delegate + "]";
    }
}
