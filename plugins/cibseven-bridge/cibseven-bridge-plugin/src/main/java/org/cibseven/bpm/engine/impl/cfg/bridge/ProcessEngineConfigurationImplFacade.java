// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.cfg.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.ConvertingList;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.List;
import java.util.Objects;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cmmn.transformer.CmmnTransformListener;
import org.cibseven.bpm.engine.impl.event.EventHandler;
import org.cibseven.bpm.engine.impl.interceptor.Command;
import org.cibseven.bpm.engine.impl.interceptor.CommandContext;
import org.cibseven.bpm.engine.impl.interceptor.CommandExecutor;
import org.cibseven.bpm.engine.impl.interceptor.SessionFactory;

/**
 * The CIB seven configuration over an Operaton configuration ({@link ProcessEngineConfigurationImpl#of}).
 *
 * <p>Backed members: admin users and groups, the custom pre/post BPMN parse listeners, the custom pre/post CMMN
 * transform listeners, the custom event handlers and {@code getEventHandler}, the plugins, the engine name,
 * {@code isAuthorizationEnabled}, {@code setIdentityProviderSessionFactory} and {@code getCommandExecutorTxRequired}.
 * Every other member is inherited and throws {@code NotImplemented}.
 *
 * <p>List getters return {@code null} while Operaton's list is unset (as CIB seven does before {@code init}), and
 * otherwise a live view of Operaton's list: reads convert each element to its CIB seven facade (a reverse adapter
 * unwraps to the CIB seven object it adapts), writes convert to Operaton. A list given to a setter is installed as a
 * live view, so elements the caller adds to it afterwards still reach Operaton, as with CIB seven's own list field.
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
            org.operaton.bpm.engine.impl.interceptor.CommandExecutor executor = delegate.getCommandExecutorTxRequired();
            return executor == null ? null : new CommandExecutorFacade(executor);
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
            delegate.setIdentityProviderSessionFactory(Bridge.toOperaton(
                    identityProviderSessionFactory, org.operaton.bpm.engine.impl.interceptor.SessionFactory.class));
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

    /** A CIB seven view of an Operaton list, {@code null} for {@code null}; the list a setter installed comes back. */
    @SuppressWarnings("unchecked")
    private static <F, O> List<F> foreignView(List<O> operaton, Class<F> foreignType, Class<O> operatonType) {
        if (operaton == null) {
            return null;
        }
        if (operaton instanceof ConvertingList<?, ?> installed) {
            // installed by a setter of this facade: a view over the CIB seven caller's own list
            return (List<F>) installed.backing();
        }
        return new ConvertingList<>(
                operaton, o -> Bridge.toForeign(o, foreignType), f -> Bridge.toOperaton(f, operatonType));
    }

    /** An Operaton view of a CIB seven list, {@code null} for {@code null}; a list a getter handed out comes back. */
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

    /**
     * Runs CIB seven commands on an Operaton command executor. The command gets the CIB seven view of Operaton's
     * {@code CommandContext} (not mapped yet: the conversion throws {@code NotImplemented} naming it).
     */
    private static final class CommandExecutorFacade
            implements CommandExecutor, Adapter<org.operaton.bpm.engine.impl.interceptor.CommandExecutor> {

        private final org.operaton.bpm.engine.impl.interceptor.CommandExecutor delegate;

        CommandExecutorFacade(org.operaton.bpm.engine.impl.interceptor.CommandExecutor delegate) {
            this.delegate = delegate;
        }

        @Override
        public org.operaton.bpm.engine.impl.interceptor.CommandExecutor unwrap() {
            return delegate;
        }

        @Override
        public <T> T execute(Command<T> command) {
            Objects.requireNonNull(command, "command");
            try {
                return delegate.execute(commandContext -> {
                    try {
                        return command.execute(Bridge.toForeign(commandContext, CommandContext.class));
                    } catch (RuntimeException foreignError) {
                        throw (RuntimeException) Exceptions.toOperaton(foreignError);
                    }
                });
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
            return "CommandExecutor[" + delegate + "]";
        }
    }
}
