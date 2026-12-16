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

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cmd.StartProcessInstanceCmd;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The return-existing retry when the holder ends between the refused start and the lookup, and how database failures
 * of the guard surface.
 */
class RetryAndFailureTest {

    /**
     * Runs actions when the plugin's interceptor passes a lookup or a start on (it sits after the plugin's
     * interceptor), from outside any command, as another client would between two of the plugin's steps.
     */
    static final class RaceInjector extends CommandInterceptor {
        volatile Runnable onLookup = () -> {};
        volatile Runnable beforeStart = () -> {};
        final AtomicInteger lookups = new AtomicInteger();
        private final ThreadLocal<Boolean> injecting = ThreadLocal.withInitial(() -> false);

        @Override
        public <T> T execute(Command<T> command) {
            if (!injecting.get() && !EngineAccess.insideCommand()) {
                injecting.set(true);
                try {
                    if (command instanceof LookupExistingCmd) {
                        lookups.incrementAndGet();
                        onLookup.run();
                    } else if (command instanceof StartProcessInstanceCmd) {
                        beforeStart.run();
                    }
                } finally {
                    injecting.set(false);
                }
            }
            return next.execute(command);
        }
    }

    private static OpenEngine engineWith(RaceInjector injector) {
        return Engines.open(
                Engines.plugin(StartRule.of("order", RETURN_EXISTING)),
                c -> c.getProcessEnginePlugins().add(new AbstractProcessEnginePlugin() {
                    @Override
                    public void preInit(ProcessEngineConfigurationImpl configuration) {
                        // after the idempotent start plugin's preInit: after its interceptor in the chain
                        List<CommandInterceptor> interceptors =
                                new ArrayList<>(configuration.getCustomPreCommandInterceptorsTxRequired());
                        interceptors.add(injector);
                        configuration.setCustomPreCommandInterceptorsTxRequired(interceptors);
                    }
                }));
    }

    private static void endHolder(ProcessEngine engine) {
        engine.getTaskService()
                .createTaskQuery()
                .processInstanceBusinessKey("1")
                .list()
                .forEach(task -> engine.getTaskService().complete(task.getId()));
    }

    private static long running(ProcessEngine engine) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("1")
                .count();
    }

    @Test
    void whenTheHolderEndsBeforeTheLookupEachStartCommandRunsAgainWithItsInput() {
        RaceInjector injector = new RaceInjector();
        try (OpenEngine open = engineWith(injector)) {
            ProcessEngine engine = open.engine();
            Engines.deploy(engine, Models.waiting("order"));
            var runtime = engine.getRuntimeService();
            injector.onLookup = () -> endHolder(engine);
            String definitionId = engine.getRepositoryService()
                    .createProcessDefinitionQuery()
                    .singleResult()
                    .getId();

            runtime.startProcessInstanceByKey("order", "1", Map.of("attempt", "holder"));
            ProcessInstance byKey = runtime.startProcessInstanceByKey("order", "1", Map.of("attempt", "by-key"));
            ProcessInstance byBuilder = runtime.createProcessInstanceById(definitionId)
                    .businessKey("1")
                    .setVariable("attempt", "by-builder")
                    .startBeforeActivity(Models.TASK)
                    .execute();
            ProcessInstance byForm =
                    engine.getFormService().submitStartForm(definitionId, "1", Map.of("attempt", "by-form"));

            assertThat(List.of(byKey, byBuilder, byForm)).noneMatch(ExistingProcessInstance.class::isInstance);
            assertThat(runtime.getVariable(byForm.getId(), "attempt")).isEqualTo("by-form");
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .variableName("attempt")
                            .list())
                    .extracting(v -> v.getValue())
                    .containsExactlyInAnyOrder("holder", "by-key", "by-builder", "by-form");
            assertThat(injector.lookups).hasValue(3);
            assertThat(running(engine)).isEqualTo(1);
        }
    }

    @Test
    void afterThreeAttemptsTheDuplicateIsThrown() {
        RaceInjector injector = new RaceInjector();
        try (OpenEngine open = engineWith(injector)) {
            ProcessEngine engine = open.engine();
            Engines.deploy(engine, Models.waiting("order"));
            var runtime = engine.getRuntimeService();
            runtime.startProcessInstanceByKey("order", "1", Map.of("attempt", "holder"));
            // every lookup finds the holder gone, and every new attempt finds a new holder
            injector.onLookup = () -> endHolder(engine);
            injector.beforeStart = () -> {
                if (running(engine) == 0) {
                    runtime.startProcessInstanceByKey("order", "1", Map.of("attempt", "holder"));
                }
            };

            assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order", "1", Map.of("attempt", "caller")))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);

            assertThat(injector.lookups).hasValue(DuplicateStartInterceptor.MAX_ATTEMPTS);
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .variableName("attempt")
                            .variableValueEquals("attempt", "caller")
                            .count())
                    .isZero();
        }
    }

    @Test
    void aDatabaseFailureOfTheGuardFailsTheStartWithContext() {
        try (OpenEngine open = Engines.open(Engines.plugin(StartRule.of("order", REJECT)))) {
            ProcessEngine engine = open.engine();
            Engines.deploy(engine, Models.waiting("order"));
            Engines.sql(engine, "DROP TABLE " + GuardTable.NAME);

            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isInstanceOf(IdempotentStartException.class)
                    .hasMessageStartingWith("Cannot read the guard row of process definition 'order', business key"
                            + " '1' in OPR_IDEMPOTENT_START: ")
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }

    @Test
    void aLockTimeoutBehindAnotherTransactionIsAnOptimisticLockingException() throws SQLException {
        try (OpenEngine open = Engines.open(Engines.plugin(StartRule.of("order", REJECT)))) {
            ProcessEngine engine = open.engine();
            Engines.deploy(engine, Models.waiting("order"));
            Engines.sql(engine, "SET DEFAULT_LOCK_TIMEOUT 200");
            ProcessEngineConfigurationImpl configuration =
                    (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
            try (Connection other = configuration.getDataSource().getConnection()) {
                other.setAutoCommit(false);
                try (Statement s = other.createStatement()) {
                    // another transaction holds the key, uncommitted, longer than the lock timeout
                    s.execute("INSERT INTO " + GuardTable.NAME + " (" + GuardTable.COLUMNS
                            + ") VALUES ('order', '1', '', 'other', 0)");
                }
                assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("order", "1"))
                        .isInstanceOf(OptimisticLockingException.class)
                        .hasMessageContaining("a concurrent transaction holds the row")
                        .hasMessageContaining("try again");
                other.rollback();
            }
            engine.getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThat(Engines.guardRows(engine)).isEqualTo(1);
        }
    }
}
