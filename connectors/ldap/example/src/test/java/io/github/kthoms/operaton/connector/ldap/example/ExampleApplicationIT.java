/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.unboundid.ldap.sdk.LDAPConnection;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.SearchResultEntry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableUpdate;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the employee-onboarding process end to end: the engine uses PostgreSQL, the connector an OpenLDAP server seeded
 * with the same LDIF files as in compose.yaml.
 */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    static final String PEOPLE = "ou=people,dc=example,dc=org";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> openldap = new GenericContainer<>("bitnamilegacy/openldap:2.6.10")
            .withEnv("LDAP_ADMIN_USERNAME", "admin")
            .withEnv("LDAP_ADMIN_PASSWORD", "admin-secret")
            .withEnv("LDAP_ROOT", "dc=example,dc=org")
            .withEnv("LDAP_SKIP_DEFAULT_TREE", "yes")
            .withEnv("LDAP_PORT_NUMBER", "1389")
            .withCopyFileToContainer(MountableFile.forHostPath("ldif/00-root.ldif"), "/ldifs/00-root.ldif")
            .withCopyFileToContainer(MountableFile.forHostPath("ldif/10-company.ldif"), "/ldifs/10-company.ldif")
            .withTmpFs(Map.of("/bitnami/openldap", "rw,uid=1001,gid=1001"))
            .withExposedPorts(1389)
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*LDAP setup finished.*\\n", 1))
                    .withStrategy(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.ldap.connections.default.url",
                () -> "ldap://%s:%d".formatted(openldap.getHost(), openldap.getMappedPort(1389)));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    /** The initial password is a transient variable: it exists only during the start call and is never stored. */
    private ProcessInstance onboard(String uid) {
        return runtimeService.startProcessInstanceByKey(
                "employee-onboarding",
                Variables.createVariables()
                        .putValue("uid", uid)
                        .putValue("givenName", "Bea")
                        .putValue("surname", "Wilson")
                        .putValue("mail", "bea.wilson@example.org")
                        .putValueTyped("initialPassword", Variables.stringValue(INITIAL_PASSWORD, true)));
    }

    private static final String INITIAL_PASSWORD = "welcome-1";

    /** The password VALUE is in no runtime variable, no historic variable and no historic variable update. */
    private void assertNoPasswordStored(ProcessInstance instance) {
        List<String> values = new ArrayList<>();
        runtimeService
                .createVariableInstanceQuery()
                .processInstanceIdIn(instance.getId())
                .list()
                .forEach(v -> values.add(v.getName() + "=" + v.getValue()));
        historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list()
                .forEach(v -> values.add(v.getName() + "=" + v.getValue()));
        historyService
                .createHistoricDetailQuery()
                .processInstanceId(instance.getId())
                .variableUpdates()
                .list()
                .forEach(d -> values.add(((HistoricVariableUpdate) d).getVariableName() + "="
                        + ((HistoricVariableUpdate) d).getValue()));
        assertThat(values).as("variables and variable updates of the instance").isNotEmpty();
        assertThat(values).noneMatch(entry -> entry.contains(INITIAL_PASSWORD));
    }

    private boolean ended(ProcessInstance instance, String activityId) {
        return historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(activityId)
                        .finished()
                        .count()
                == 1;
    }

    private LDAPConnection admin() throws LDAPException {
        return new LDAPConnection(
                openldap.getHost(), openldap.getMappedPort(1389), "cn=admin,dc=example,dc=org", "admin-secret");
    }

    @Test
    void newEmployeeGetsAnAccountInTheStaffGroupAndCanLogIn() throws LDAPException {
        ProcessInstance instance = onboard("bwilson");

        assertThat(ended(instance, "end-ready")).isTrue();
        assertNoPasswordStored(instance);
        String dn = "uid=bwilson," + PEOPLE;
        try (LDAPConnection admin = admin()) {
            SearchResultEntry entry = admin.getEntry(dn);
            assertThat(entry).isNotNull();
            assertThat(entry.getAttributeValue("cn")).isEqualTo("Bea Wilson");
            assertThat(entry.getAttributeValue("mail")).isEqualTo("bea.wilson@example.org");
            assertThat(admin.getEntry("cn=staff,ou=groups,dc=example,dc=org").getAttributeValues("member"))
                    .contains(dn);
        }
        try (LDAPConnection login = new LDAPConnection(openldap.getHost(), openldap.getMappedPort(1389))) {
            assertThat(login.bind(dn, INITIAL_PASSWORD).getResultCode().intValue())
                    .isZero();
        }
    }

    @Test
    void takenUsernameIsRejectedWithoutTouchingTheDirectory() throws LDAPException {
        ProcessInstance instance = onboard("alice");

        assertThat(ended(instance, "end-taken")).isTrue();
        assertNoPasswordStored(instance);
        try (LDAPConnection admin = admin()) {
            assertThat(admin.getEntry("uid=alice," + PEOPLE).getAttributeValue("cn"))
                    .isEqualTo("Alice Anderson");
        }
    }

    @Test
    void aUsernameWithDnSyntaxIsStoredAsTextAndNeverChangesTheEntryLocation() throws LDAPException {
        ProcessInstance instance = onboard("eve,ou=groups");

        assertThat(ended(instance, "end-ready")).isTrue();
        try (LDAPConnection admin = admin()) {
            assertThat(admin.getEntry("uid=eve\\,ou=groups," + PEOPLE)).isNotNull();
            assertThat(admin.getEntry("uid=eve,ou=groups,dc=example,dc=org")).isNull();
        }
    }

    @Test
    void leavingEmployeeIsRemovedFromTheStaffGroupAndTheDirectory() throws LDAPException {
        String dn = "uid=temp1," + PEOPLE;
        assertThat(ended(onboard("temp1"), "end-ready")).isTrue();

        ProcessInstance offboarding =
                runtimeService.startProcessInstanceByKey("employee-offboarding", Map.of("uid", "temp1"));

        assertThat(ended(offboarding, "end-removed")).isTrue();
        try (LDAPConnection admin = admin()) {
            assertThat(admin.getEntry(dn)).isNull();
            assertThat(admin.getEntry("cn=staff,ou=groups,dc=example,dc=org").getAttributeValues("member"))
                    .doesNotContain(dn)
                    .contains("uid=alice," + PEOPLE);
        }
    }

    @Test
    void offboardingAnUnknownEmployeeEndsWithoutChangingTheDirectory() throws LDAPException {
        ProcessInstance offboarding =
                runtimeService.startProcessInstanceByKey("employee-offboarding", Map.of("uid", "nobody"));

        assertThat(ended(offboarding, "end-nothing")).isTrue();
        try (LDAPConnection admin = admin()) {
            assertThat(admin.getEntry("uid=alice," + PEOPLE)).isNotNull();
        }
    }
}
