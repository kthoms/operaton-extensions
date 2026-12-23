// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.AuthorizationService;
import org.cibseven.bpm.engine.CaseService;
import org.cibseven.bpm.engine.DecisionService;
import org.cibseven.bpm.engine.ExternalTaskService;
import org.cibseven.bpm.engine.FilterService;
import org.cibseven.bpm.engine.FormService;
import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.IdentityService;
import org.cibseven.bpm.engine.ManagementService;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.bridge.ProcessEngineFacade;
import org.cibseven.bpm.engine.impl.ProcessEngineImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * The CIB seven view of an Operaton {@code ProcessEngineImpl}: what the generated {@link ProcessEngineFacade} offers,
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
