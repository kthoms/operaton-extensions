/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that makes the start of guarded process definitions idempotent per business key.
 *
 * <pre>{@code
 * IdempotentStartPlugin plugin = new IdempotentStartPlugin();
 * plugin.addRule("order-intake", DuplicateStartMode.REJECT, Duration.ofHours(24));
 * plugin.addRule("invoice-*", DuplicateStartMode.RETURN_EXISTING);
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>What it registers: a BPMN parse listener that adds a built-in start and end listener to every process
 * definition whose key matches a rule; a history event handler that moves the row of an instance whose business key
 * changes or that is migrated; a command interceptor that returns the existing instance in {@link
 * DuplicateStartMode#RETURN_EXISTING} mode; a per-command session that commits and rolls back its writes with the
 * command; and its table {@code OPR_IDEMPOTENT_START} (with the engine's {@code databaseTablePrefix}), created in
 * {@code postInit}. Process definitions that match no rule are not touched.
 *
 * <p>Register it on every engine (every node of a cluster) that starts or ends instances of guarded definitions.
 * Configure it through the setters before the engine is built; the instance is not changed afterwards.
 */
public class IdempotentStartPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(IdempotentStartPlugin.class);

    private final List<StartRule> rules = new ArrayList<>();
    private Boolean createTable;
    private boolean allowUntrackedKeyChanges;

    private StartRules activeRules;
    private GuardRepository repository;
    private DuplicateStartInterceptor interceptor;

    /** Adds a rule that counts running instances only. Rules are matched in the order they were added. */
    public void addRule(String pattern, DuplicateStartMode mode) {
        addRule(new StartRule(pattern, mode, null));
    }

    /** Adds a rule that also counts instances that ended within {@code finishedWindow} before a start. */
    public void addRule(String pattern, DuplicateStartMode mode, Duration finishedWindow) {
        addRule(new StartRule(pattern, mode, finishedWindow));
    }

    /** Adds a rule. Rules are matched in the order they were added; the first match applies. */
    public void addRule(StartRule rule) {
        if (rule == null) {
            throw new IllegalArgumentException("a rule must not be null");
        }
        rules.add(rule);
    }

    /** Replaces the rules. */
    public void setRules(List<StartRule> rules) {
        if (rules == null) {
            throw new IllegalArgumentException("property 'rules' must not be null (use an empty list for none)");
        }
        this.rules.clear();
        rules.forEach(this::addRule);
    }

    /** The configured rules, in matching order. */
    public List<StartRule> getRules() {
        return List.copyOf(rules);
    }

    /**
     * {@link #setRules} for {@code bpm-platform.xml}: the rules as text, see {@link StartRule#parseAll}, for example
     * {@code order-intake=reject@PT24H, invoice-*=return-existing}.
     */
    public void setRulesText(String text) {
        setRules(StartRule.parseAll(text));
    }

    /**
     * Whether the plugin creates its table when it is missing. {@code null} (default) follows the engine: create
     * unless {@code databaseSchemaUpdate} is {@code false}. When off, a missing table refuses to start the engine.
     */
    public void setCreateTable(Boolean createTable) {
        this.createTable = createTable;
    }

    /**
     * {@link #setCreateTable} for {@code bpm-platform.xml}: {@code true} or {@code false}; leave the property out to
     * follow the engine.
     */
    public void setCreateTableEnabled(boolean createTable) {
        setCreateTable(createTable);
    }

    /**
     * Accept that a business key change or a migration of a guarded instance is not followed. The plugin follows them
     * through the engine's process instance update and migrate history events, which exist from the history level
     * {@code activity} on and only when the engine calls its custom history event handlers; without them the engine
     * refuses to start unless this is {@code true}. With it, a changed business key or a migration to another guarded
     * definition is not guarded (the old key is freed at the next start with it). Default {@code false}.
     */
    public void setAllowUntrackedKeyChanges(boolean allowUntrackedKeyChanges) {
        this.allowUntrackedKeyChanges = allowUntrackedKeyChanges;
    }

    /** The interceptor of the engine this plugin is registered with, for tests. */
    DuplicateStartInterceptor interceptor() {
        return interceptor;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (activeRules != null) {
            throw new IllegalStateException(
                    "This IdempotentStartPlugin instance is already registered with an engine; use one per engine");
        }
        String prefix = configuration.getDatabaseTablePrefix() == null ? "" : configuration.getDatabaseTablePrefix();
        StartRules startRules = new StartRules(rules);
        GuardRepository guardRepository = new GuardRepository(prefix + GuardTable.NAME, prefix + "ACT_HI_PROCINST");
        Guard guard = new Guard(startRules, guardRepository, allowUntrackedKeyChanges);

        List<BpmnParseListener> parseListeners = new ArrayList<>();
        if (configuration.getCustomPostBPMNParseListeners() != null) {
            parseListeners.addAll(configuration.getCustomPostBPMNParseListeners());
        }
        for (BpmnParseListener existing : parseListeners) {
            if (existing instanceof StartGuardParseListener) {
                throw new IllegalStateException(
                        "An IdempotentStartPlugin is already registered with this engine; register it only once");
            }
        }
        parseListeners.add(new StartGuardParseListener(guard));
        configuration.setCustomPostBPMNParseListeners(parseListeners);

        List<CommandInterceptor> interceptors = new ArrayList<>();
        if (configuration.getCustomPreCommandInterceptorsTxRequired() != null) {
            interceptors.addAll(configuration.getCustomPreCommandInterceptorsTxRequired());
        }
        DuplicateStartInterceptor duplicateStartInterceptor =
                new DuplicateStartInterceptor(startRules, guardRepository, configuration);
        interceptors.add(duplicateStartInterceptor);
        configuration.setCustomPreCommandInterceptorsTxRequired(interceptors);

        // business key changes and migrations arrive as history events (KeyTracker); an explicitly set
        // historyEventHandler replaces the engine's composite one, which would not call the custom handlers
        if (configuration.getHistoryEventHandler() != null && !allowUntrackedKeyChanges) {
            throw new IdempotentStartException("The engine has an explicitly set historyEventHandler ("
                    + configuration.getHistoryEventHandler().getClass().getName() + "), so the idempotent start"
                    + " plugin cannot follow business key changes and migrations through customHistoryEventHandlers;"
                    + " add the handler to customHistoryEventHandlers instead, or set allowUntrackedKeyChanges=true");
        }
        List<HistoryEventHandler> historyHandlers = new ArrayList<>();
        if (configuration.getCustomHistoryEventHandlers() != null) {
            historyHandlers.addAll(configuration.getCustomHistoryEventHandlers());
        }
        historyHandlers.add(new KeyTracker(guard));
        configuration.setCustomHistoryEventHandlers(historyHandlers);

        List<SessionFactory> sessionFactories = new ArrayList<>();
        if (configuration.getCustomSessionFactories() != null) {
            sessionFactories.addAll(configuration.getCustomSessionFactories());
        }
        sessionFactories.add(new GuardTxSession.Factory());
        configuration.setCustomSessionFactories(sessionFactories);

        activeRules = startRules;
        repository = guardRepository;
        interceptor = duplicateStartInterceptor;
        if (startRules.isEmpty()) {
            LOG.warn("The IdempotentStartPlugin has no rules: no process definition is guarded");
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (HistoryRequirement.decidable(configuration)) {
            activeRules.all().forEach(rule -> HistoryRequirement.check(configuration, rule));
            if (!activeRules.isEmpty()) {
                HistoryRequirement.checkTracking(configuration, allowUntrackedKeyChanges);
            }
        }
        boolean create = createTable != null
                ? createTable
                : !ProcessEngineConfigurationImpl.DB_SCHEMA_UPDATE_FALSE.equals(
                        configuration.getDatabaseSchemaUpdate());
        GuardTable.ensure(configuration.getDataSource(), repository.table(), create);
        LOG.info("Idempotent start ready: table {}, rules {}", repository.table(), activeRules.all());
    }
}
