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
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The inbox and the engine's tenant check and authorization: with the tenant check on for the
 * authenticated user, the inbox refuses what {@code RuntimeService.createMessageCorrelation} would refuse.
 * The engine has authorization enabled; entries are prepared without an authenticated user (the engine
 * then does not check tenants).
 */
class InboxSecurityTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(cfg -> {
                cfg.setJdbcUrl("jdbc:h2:mem:inbox-security-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                cfg.setAuthorizationEnabled(true);
                cfg.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
            })
            .build();

    final IdentityService identity = engine.getIdentityService();
    final ManagementService management = engine.getManagementService();
    final TaskService tasks = engine.getTaskService();
    final CorrelationInbox inbox = new CorrelationInbox(engine.getProcessEngine());

    @AfterEach
    void cleanUp() throws SQLException {
        identity.clearAuthentication();
        engine.getAuthorizationService()
                .createAuthorizationQuery()
                .userIdIn("nobody")
                .list()
                .forEach(authorization -> engine.getAuthorizationService().deleteAuthorization(authorization.getId()));
        for (Deployment deployment :
                engine.getRepositoryService().createDeploymentQuery().list()) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
        management.createJobQuery().list().forEach(job -> management.deleteJob(job.getId()));
        try (Connection connection =
                        engine.getProcessEngineConfiguration().getDataSource().getConnection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM " + InboxSettings.TABLE);
        }
    }

    private void authenticateForTenants(String... tenantIds) {
        identity.setAuthentication("kermit", List.of(), List.of(tenantIds));
    }

    private static CorrelationRequest.Builder request(String id) {
        return CorrelationRequest.message(Models.MESSAGE).messageId(id);
    }

    @Test
    void submitIsRefusedForATenantTheUserMayNotAccess() {
        authenticateForTenants("A");

        assertThatThrownBy(() -> inbox.submit(request("to-b").tenantId("B").build()))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("to-b")
                .hasMessageContaining("tenant 'B'")
                .hasMessageContaining("may not access");
        assertThatThrownBy(() -> inbox.submit(request("no-tenant").build()))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("no-tenant")
                .hasMessageContaining("names no tenant");

        SubmitResult own = inbox.submit(request("to-a").tenantId("A").build());
        SubmitResult tenantless =
                inbox.submit(request("tenantless").withoutTenantId().build());
        assertThat(own.entry().tenantId()).isEqualTo("A");
        assertThat(tenantless.entry().withoutTenant()).isTrue();

        identity.clearAuthentication();
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(2);
        assertThat(management.createJobQuery().count()).isEqualTo(2);
    }

    @Test
    void withoutAnAuthenticatedUserNothingIsChecked() {
        SubmitResult any = inbox.submit(request("any").build());
        SubmitResult b = inbox.submit(request("b").tenantId("B").build());

        assertThat(any.duplicate()).isFalse();
        assertThat(b.entry().tenantId()).isEqualTo("B");
    }

    @Test
    void listCountFindAndPurgeSeeOnlyTheUsersTenantsAndTenantlessEntries() {
        String a = inbox.submit(request("a").tenantId("A").build()).entry().id();
        String b = inbox.submit(request("b").tenantId("B").build()).entry().id();
        String none =
                inbox.submit(request("none").withoutTenantId().build()).entry().id();
        String any = inbox.submit(request("any").build()).entry().id();
        authenticateForTenants("A");

        assertThat(inbox.list(InboxQuery.create())).extracting(InboxEntry::id).containsExactlyInAnyOrder(a, none, any);
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(3);
        assertThat(inbox.count(InboxQuery.create().pending().tenantId("B"))).isZero();
        assertThat(inbox.find(a)).isPresent();
        assertThat(inbox.find("unknown")).isEmpty();
        assertThatThrownBy(() -> inbox.find(b))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining(b)
                .hasMessageContaining("tenant 'B'");
        assertThatThrownBy(() -> inbox.findByMessageId("b")).isInstanceOf(CorrelationInboxException.class);
        // the entry of tenant B is not reachable through a repeated message id either
        assertThatThrownBy(() -> inbox.submit(request("b").tenantId("B").build()))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("may not access");

        identity.clearAuthentication();
        assertThat(inbox.count(InboxQuery.create())).isEqualTo(4);
    }

    @Test
    void retryAndDeleteRefuseAnEntryOfAnotherTenant() {
        String b = inbox.submit(request("b").tenantId("B").build()).entry().id();
        management.deleteJob(inbox.find(b).orElseThrow().jobId());
        assertThat(inbox.find(b).orElseThrow().state()).isEqualTo(InboxState.DEAD);
        authenticateForTenants("A");

        assertThatThrownBy(() -> inbox.retry(b))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("tenant 'B'");
        assertThatThrownBy(() -> inbox.delete(b))
                .isInstanceOf(CorrelationInboxException.class)
                .hasMessageContaining("tenant 'B'");

        identity.clearAuthentication();
        assertThat(inbox.find(b).orElseThrow().state()).isEqualTo(InboxState.DEAD);
        assertThat(management.createJobQuery().count()).isZero();
    }

    @Test
    void retryAndDeleteWorkForTheUsersOwnTenant() {
        String a = inbox.submit(request("a").tenantId("A").build()).entry().id();
        management.deleteJob(inbox.find(a).orElseThrow().jobId());
        authenticateForTenants("A");

        assertThat(inbox.retry(a).state()).isEqualTo(InboxState.PENDING);
        inbox.delete(a);

        assertThat(inbox.find(a)).isEmpty();
        assertThat(management.createJobQuery().count()).isZero();
    }

    @Test
    void purgeDeletesOnlyDeliveredEntriesOfTheUsersTenants() throws SQLException {
        String a = inbox.submit(request("a").tenantId("A").build()).entry().id();
        String b = inbox.submit(request("b").tenantId("B").build()).entry().id();
        // both delivered (state set directly: only the purge's tenant filter is under test)
        try (Connection connection =
                        engine.getProcessEngineConfiguration().getDataSource().getConnection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE " + InboxSettings.TABLE + " SET STATE_ = 'DELIVERED', DELIVERED_AT_ = 1");
        }
        authenticateForTenants("A");

        assertThat(inbox.deleteDeliveredBefore(Instant.now())).isEqualTo(1);

        identity.clearAuthentication();
        assertThat(inbox.find(a)).isEmpty();
        assertThat(inbox.find(b)).isPresent();
    }

    @Test
    void aSynchronousJobRunByAnAuthenticatedUserDeliversDespiteTheUsersMissingReadPermissions() {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("order.bpmn", Models.waiting("order"))
                .deploy();
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("order", Map.of("orderId", 5L));
        tasks.complete(tasks.createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("prepare")
                .singleResult()
                .getId());
        String id = inbox.submit(request("pay-5").correlationKey("orderId", 5L).build())
                .entry()
                .id();
        String jobId = inbox.find(id).orElseThrow().jobId();

        // the user may correlate into the process (UPDATE_INSTANCE, which the engine's correlation requires)
        // but has no READ permission on its instances: the match must not depend on what the user may read,
        // like CorrelateMessageCmd (it matches without authorization)
        Authorization grant = engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        grant.setUserId("nobody");
        grant.setResource(Resources.PROCESS_DEFINITION);
        grant.setResourceId("order");
        grant.addPermission(Permissions.UPDATE_INSTANCE);
        engine.getAuthorizationService().saveAuthorization(grant);
        identity.setAuthentication("nobody", List.of());
        management.executeJob(jobId);
        identity.clearAuthentication();

        InboxEntry delivered = inbox.find(id).orElseThrow();
        assertThat(delivered.state()).isEqualTo(InboxState.DELIVERED);
        assertThat(delivered.attempts()).isEqualTo(1);
        assertThat(delivered.processInstanceId()).isEqualTo(instance.getId());
    }
}
