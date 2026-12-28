// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.cfg.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.ConvertingList;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.NotImplemented;
import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.IdentityProviderSessionFactory;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.batch.BatchJobHandler;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cmmn.transformer.CmmnTransformListener;
import org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager;
import org.finos.fluxnova.bpm.engine.impl.event.EventHandler;
import org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandExecutor;
import org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory;

/**
 * The Fluxnova 7 configuration over an Operaton configuration ({@link ProcessEngineConfigurationImpl#of}).
 *
 * <p>Backed members: admin users and groups, the custom pre/post BPMN parse listeners, the custom pre/post CMMN
 * transform listeners, the custom event handlers and {@code getEventHandler}, the plugins, the engine name,
 * {@code isAuthorizationEnabled}, the CMMN and metrics flags, the data source, the history level and the expression
 * manager, {@code setIdentityProviderSessionFactory} (the Fluxnova 7 identity provider becomes
 * Operaton's read-only identity provider: {@link IdentityProviderSessionFactory}) and
 * {@code getCommandExecutorTxRequired} (the bridge's {@code CommandExecutorFacade}).
 * Every other member is inherited and throws {@code NotImplemented}.
 *
 * <p>List getters return {@code null} while Operaton's list is unset (as Fluxnova 7 does before {@code init}), and
 * otherwise a live view of Operaton's list: reads convert each element to its Fluxnova 7 facade (a reverse adapter
 * unwraps to the Fluxnova 7 object it adapts), writes convert to Operaton. A list given to a setter is installed as a
 * live view, so elements the caller adds to it afterwards still reach Operaton, as with Fluxnova 7's own list field.
 */
public final class ProcessEngineConfigurationImplFacade extends ProcessEngineConfigurationImpl
        implements Adapter<org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl> {

    private final org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl delegate;

    public ProcessEngineConfigurationImplFacade(
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl unwrap() {
        return delegate;
    }

    @Override
    public List<String> getAdminGroups() {
        try {
            return delegate.getAdminGroups();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setAdminGroups(List<String> adminGroups) {
        try {
            delegate.setAdminGroups(adminGroups);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<String> getAdminUsers() {
        try {
            return delegate.getAdminUsers();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setAdminUsers(List<String> adminUsers) {
        try {
            delegate.setAdminUsers(adminUsers);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public CommandExecutor getCommandExecutorTxRequired() {
        try {
            return Bridge.toForeign(delegate.getCommandExecutorTxRequired(), CommandExecutor.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<BpmnParseListener> getCustomPreBPMNParseListeners() {
        return foreignView(
                delegate.getCustomPreBPMNParseListeners(),
                BpmnParseListener.class,
                org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener.class);
    }

    @Override
    public void setCustomPreBPMNParseListeners(List<BpmnParseListener> preParseListeners) {
        try {
            delegate.setCustomPreBPMNParseListeners(operatonView(
                    preParseListeners,
                    BpmnParseListener.class,
                    org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<BpmnParseListener> getCustomPostBPMNParseListeners() {
        return foreignView(
                delegate.getCustomPostBPMNParseListeners(),
                BpmnParseListener.class,
                org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener.class);
    }

    @Override
    public void setCustomPostBPMNParseListeners(List<BpmnParseListener> postParseListeners) {
        try {
            delegate.setCustomPostBPMNParseListeners(operatonView(
                    postParseListeners,
                    BpmnParseListener.class,
                    org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<CmmnTransformListener> getCustomPreCmmnTransformListeners() {
        return foreignView(
                delegate.getCustomPreCmmnTransformListeners(),
                CmmnTransformListener.class,
                org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class);
    }

    @Override
    public void setCustomPreCmmnTransformListeners(List<CmmnTransformListener> customPreCmmnTransformListeners) {
        try {
            delegate.setCustomPreCmmnTransformListeners(operatonView(
                    customPreCmmnTransformListeners,
                    CmmnTransformListener.class,
                    org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<CmmnTransformListener> getCustomPostCmmnTransformListeners() {
        return foreignView(
                delegate.getCustomPostCmmnTransformListeners(),
                CmmnTransformListener.class,
                org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class);
    }

    @Override
    public void setCustomPostCmmnTransformListeners(List<CmmnTransformListener> customPostCmmnTransformListeners) {
        try {
            delegate.setCustomPostCmmnTransformListeners(operatonView(
                    customPostCmmnTransformListeners,
                    CmmnTransformListener.class,
                    org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<EventHandler> getCustomEventHandlers() {
        return foreignView(
                delegate.getCustomEventHandlers(),
                EventHandler.class,
                org.operaton.bpm.engine.impl.event.EventHandler.class);
    }

    @Override
    public void setCustomEventHandlers(List<EventHandler> customEventHandlers) {
        try {
            delegate.setCustomEventHandlers(operatonView(
                    customEventHandlers, EventHandler.class, org.operaton.bpm.engine.impl.event.EventHandler.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isCmmnEnabled() {
        try {
            return delegate.isCmmnEnabled();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setCmmnEnabled(boolean cmmnEnabled) {
        try {
            delegate.setCmmnEnabled(cmmnEnabled);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isMetricsEnabled() {
        try {
            return delegate.isMetricsEnabled();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ProcessEngineConfigurationImpl setMetricsEnabled(boolean isMetricsEnabled) {
        try {
            delegate.setMetricsEnabled(isMetricsEnabled);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
        return this;
    }

    @Override
    public javax.sql.DataSource getDataSource() {
        try {
            return delegate.getDataSource();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ProcessEngineConfigurationImpl setDataSource(javax.sql.DataSource dataSource) {
        try {
            delegate.setDataSource(dataSource);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
        return this;
    }

    @Override
    public HistoryLevel getHistoryLevel() {
        try {
            return Bridge.toForeign(delegate.getHistoryLevel(), HistoryLevel.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setHistoryLevel(HistoryLevel historyLevel) {
        try {
            delegate.setHistoryLevel(
                    Bridge.toOperaton(historyLevel, org.operaton.bpm.engine.impl.history.HistoryLevel.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ExpressionManager getExpressionManager() {
        try {
            return Bridge.toForeign(delegate.getExpressionManager(), ExpressionManager.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public ProcessEngineConfigurationImpl setExpressionManager(ExpressionManager expressionManager) {
        try {
            delegate.setExpressionManager(
                    Bridge.toOperaton(expressionManager, org.operaton.bpm.engine.impl.el.ExpressionManager.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
        return this;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<BatchJobHandler<?>> getCustomBatchJobHandlers() {
        return (List) foreignView(
                (List) delegate.getCustomBatchJobHandlers(),
                BatchJobHandler.class,
                org.operaton.bpm.engine.impl.batch.BatchJobHandler.class);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void setCustomBatchJobHandlers(List<BatchJobHandler<?>> customBatchJobHandlers) {
        try {
            delegate.setCustomBatchJobHandlers((List) operatonView(
                    (List) customBatchJobHandlers,
                    BatchJobHandler.class,
                    org.operaton.bpm.engine.impl.batch.BatchJobHandler.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public int getBatchJobsPerSeed() {
        try {
            return delegate.getBatchJobsPerSeed();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public int getInvocationsPerBatchJob() {
        try {
            return delegate.getInvocationsPerBatchJob();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public java.util.Map<String, Integer> getInvocationsPerBatchJobByBatchType() {
        try {
            return delegate.getInvocationsPerBatchJobByBatchType();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public EventHandler getEventHandler(String eventType) {
        try {
            return Bridge.toForeign(delegate.getEventHandler(eventType), EventHandler.class);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<ProcessEnginePlugin> getProcessEnginePlugins() {
        return foreignView(
                delegate.getProcessEnginePlugins(),
                ProcessEnginePlugin.class,
                org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin.class);
    }

    @Override
    public String getProcessEngineName() {
        try {
            return delegate.getProcessEngineName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean isAuthorizationEnabled() {
        try {
            return delegate.isAuthorizationEnabled();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setIdentityProviderSessionFactory(SessionFactory identityProviderSessionFactory) {
        try {
            delegate.setIdentityProviderSessionFactory(
                    identityProviderSessionFactory == null
                            ? null
                            : new IdentityProviderSessionFactory(identityProviderSessionFactory));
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
        return "ProcessEngineConfigurationImpl[" + delegate + "]";
    }

    /** A Fluxnova 7 view of an Operaton list, {@code null} for {@code null}; the list a setter installed comes back. */
    @SuppressWarnings("unchecked")
    private static <F, O> List<F> foreignView(List<O> operaton, Class<F> foreignType, Class<O> operatonType) {
        if (operaton == null) {
            return null;
        }
        if (operaton instanceof ConvertingList<?, ?> installed) {
            // installed by a setter of this facade: a view over the Fluxnova 7 caller's own list
            return (List<F>) installed.backing();
        }
        return new ConvertingList<>(
                operaton, o -> Bridge.toForeign(o, foreignType), f -> Bridge.toOperaton(f, operatonType));
    }

    /** An Operaton view of a Fluxnova 7 list, {@code null} for {@code null}; a list a getter handed out comes back. */
    @SuppressWarnings("unchecked")
    private static <F, O> List<O> operatonView(List<F> foreign, Class<F> foreignType, Class<O> operatonType) {
        if (foreign == null) {
            return null;
        }
        if (foreign instanceof ConvertingList<?, ?> handedOut) {
            // a view a getter of this facade handed out: Operaton's own list
            return (List<O>) handedOut.backing();
        }
        return new ConvertingList<>(
                foreign, f -> Bridge.toOperaton(f, operatonType), o -> Bridge.toForeign(o, foreignType));
    }

    /** Fluxnova 7 only (3.0.0+), absent from Camunda 7.24; no verified family references either. */
    @Override
    protected List<org.finos.fluxnova.bpm.engine.impl.interceptor.CommandInterceptor>
            getDefaultCommandInterceptorsTxRequired() {
        throw NotImplemented.of(ProcessEngineConfigurationImplFacade.class, "getDefaultCommandInterceptorsTxRequired");
    }

    @Override
    protected List<org.finos.fluxnova.bpm.engine.impl.interceptor.CommandInterceptor>
            getDefaultCommandInterceptorsTxRequiresNew() {
        throw NotImplemented.of(
                ProcessEngineConfigurationImplFacade.class, "getDefaultCommandInterceptorsTxRequiresNew");
    }
}
