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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The guard row follows its instance after the start: migration to another definition key, a changed business key, a
 * modification that cancels everything, a cascading deletion of the deployment.
 */
class InstanceChangeTest {

    private OpenEngine open;
    private ProcessEngine engine;
    private RuntimeService runtime;

    @BeforeEach
    void startEngine() {
        open = Engines.open(Engines.plugin(StartRule.of("order-*", REJECT)));
        engine = open.engine();
        runtime = engine.getRuntimeService();
        Engines.deploy(
                engine,
                Models.waiting("order-a"),
                Models.waiting("order-b"),
                Models.waiting("archive"),
                Models.changingBusinessKey("order-changing"));
    }

    @AfterEach
    void closeEngine() {
        open.close();
    }

    private String definitionId(String key) {
        return engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey(key)
                .singleResult()
                .getId();
    }

    private void migrate(ProcessInstance instance, String targetKey) {
        var plan = runtime.createMigrationPlan(instance.getProcessDefinitionId(), definitionId(targetKey))
                .mapEqualActivities()
                .build();
        runtime.newMigration(plan).processInstanceIds(instance.getId()).execute();
    }

    private void completeTask(String processInstanceId, Map<String, Object> variables) {
        engine.getTaskService()
                .complete(
                        engine.getTaskService()
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .singleResult()
                                .getId(),
                        variables);
    }

    @Test
    void aMigrationToAnotherGuardedKeyMovesTheRow() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-a", "1");

        migrate(instance, "order-b");

        // the old key is free, the new one is held by the migrated instance
        runtime.startProcessInstanceByKey("order-a", "1");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-b", "1"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(instance.getId());
        assertThat(Engines.guardRows(engine)).isEqualTo(2);
        // and the migrated instance releases it when it ends
        completeTask(instance.getId(), Map.of());
        runtime.startProcessInstanceByKey("order-b", "1");
    }

    @Test
    void aMigrationOntoAKeyThatIsTakenFailsTheMigration() {
        ProcessInstance a = runtime.startProcessInstanceByKey("order-a", "1");
        ProcessInstance b = runtime.startProcessInstanceByKey("order-b", "1");

        assertThatThrownBy(() -> migrate(a, "order-b"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(b.getId());

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(a.getId())
                        .singleResult()
                        .getProcessDefinitionId())
                .isEqualTo(definitionId("order-a"));
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-a", "1"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
    }

    @Test
    void aMigrationToAnUnguardedDefinitionReleasesTheKey() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-a", "1");

        migrate(instance, "archive");

        assertThat(Engines.guardRows(engine)).isZero();
        runtime.startProcessInstanceByKey("order-a", "1");
        // the unguarded instance ends without a row of its own
        completeTask(instance.getId(), Map.of());
        assertThat(Engines.guardRows(engine)).isEqualTo(1);
    }

    @Test
    void aMigrationIntoAGuardedDefinitionClaimsTheKey() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("archive", "1");

        migrate(instance, "order-a");

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-a", "1"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(instance.getId());
    }

    @Test
    void aChangedBusinessKeyMovesTheRow() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-changing", "1");

        completeTask(instance.getId(), Map.of("newKey", "2"));

        runtime.startProcessInstanceByKey("order-changing", "1");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-changing", "2"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(instance.getId());
    }

    @Test
    void aChangeToABusinessKeyThatIsTakenFailsTheChange() {
        ProcessInstance holder = runtime.startProcessInstanceByKey("order-changing", "2");
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-changing", "1");

        assertThatThrownBy(() -> completeTask(instance.getId(), Map.of("newKey", "2")))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                .hasMessageContaining(holder.getId());

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getBusinessKey())
                .isEqualTo("1");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-changing", "1"))
                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
    }

    @Test
    void aBusinessKeyRemovedLaterReleasesTheKey() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-changing", "1");

        completeTask(instance.getId(), Map.of("newKey", ""));

        assertThat(Engines.guardRows(engine)).isZero();
        runtime.startProcessInstanceByKey("order-changing", "1");
    }

    @Test
    void aModificationThatCancelsEveryActivityReleasesTheKey() {
        ProcessInstance instance = runtime.startProcessInstanceByKey("order-a", "1");

        runtime.createProcessInstanceModification(instance.getId())
                .cancelAllForActivity(Models.TASK)
                .execute();

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(Engines.guardRows(engine)).isZero();
        runtime.startProcessInstanceByKey("order-a", "1");
    }

    @Test
    void deletingTheDeploymentWithItsInstancesReleasesTheKeys() {
        String deployment = engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("order-c.bpmn", Models.waiting("order-c"))
                .deploy()
                .getId();
        runtime.startProcessInstanceByKey("order-c", "1");
        runtime.startProcessInstanceByKey("order-c", "2");

        engine.getRepositoryService().deleteDeployment(deployment, true);

        assertThat(Engines.guardRows(engine)).isZero();
        Engines.deploy(engine, Models.waiting("order-c"));
        runtime.startProcessInstanceByKey("order-c", "1");
    }

    @Test
    void withoutTrackingAStaleRowOfAMigratedInstanceIsReplacedAtTheNextStart() {
        // history "none" with the explicit opt-out: no history events, the row stays behind after a migration, and
        // the next start with the old key finds that the holder no longer has it
        try (OpenEngine untracked = Engines.open(Engines.plugin(StartRule.of("order-*", REJECT)), c -> {
            c.setHistory("none");
            ((IdempotentStartPlugin) c.getProcessEnginePlugins().get(0)).setAllowUntrackedKeyChanges(true);
        })) {
            ProcessEngine other = untracked.engine();
            Engines.deploy(other, Models.waiting("order-a"), Models.waiting("order-b"));
            ProcessInstance instance = other.getRuntimeService().startProcessInstanceByKey("order-a", "1");
            String target = other.getRepositoryService()
                    .createProcessDefinitionQuery()
                    .processDefinitionKey("order-b")
                    .singleResult()
                    .getId();
            other.getRuntimeService()
                    .newMigration(other.getRuntimeService()
                            .createMigrationPlan(instance.getProcessDefinitionId(), target)
                            .mapEqualActivities()
                            .build())
                    .processInstanceIds(instance.getId())
                    .execute();
            assertThat(Engines.guardRows(other)).isEqualTo(1);

            other.getRuntimeService().startProcessInstanceByKey("order-a", "1");

            assertThat(other.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("order-a")
                            .processInstanceBusinessKey("1")
                            .count())
                    .isEqualTo(1);
        }
    }
}
