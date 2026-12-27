/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ldap.LdapOperations.Operation;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/** Every operation against a real OpenLDAP server seeded from {@code ldap/seed.ldif}. */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OpenLdapIT {

    static final String BASE = "dc=example,dc=org";
    static final String ALICE = "uid=alice,ou=people," + BASE;

    // bitnamilegacy/openldap is published for amd64 and arm64 (osixia/openldap fails to initialise on arm64)
    @Container
    static final GenericContainer<?> OPENLDAP = new GenericContainer<>("bitnamilegacy/openldap:2.6.10")
            .withEnv("LDAP_ADMIN_USERNAME", "admin")
            .withEnv("LDAP_ADMIN_PASSWORD", "admin-secret")
            .withEnv("LDAP_ROOT", BASE)
            .withEnv("LDAP_SKIP_DEFAULT_TREE", "yes")
            .withEnv("LDAP_PORT_NUMBER", "1389")
            .withCopyFileToContainer(MountableFile.forClasspathResource("ldap/root.ldif"), "/ldifs/00-root.ldif")
            .withCopyFileToContainer(MountableFile.forClasspathResource("ldap/seed.ldif"), "/ldifs/10-seed.ldif")
            .withTmpFs(Map.of("/bitnami/openldap", "rw,uid=1001,gid=1001"))
            .withExposedPorts(1389)
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*LDAP setup finished.*\\n", 1))
                    .withStrategy(Wait.forListeningPort())
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static LdapConnectionRegistry registry;
    static LdapOperations operations;

    static LdapOperations operations() {
        if (operations == null) {
            LdapConnectionProperties p = new LdapConnectionProperties();
            p.setUrl("ldap://" + OPENLDAP.getHost() + ":" + OPENLDAP.getMappedPort(1389));
            p.setBindDn("cn=admin," + BASE);
            p.setBindPassword("admin-secret");
            p.setBaseDn(BASE);
            registry = new LdapConnectionRegistry(Map.of("default", p));
            operations = new LdapOperations(registry);
        }
        return operations;
    }

    @AfterAll
    static void closeRegistry() {
        if (registry != null) {
            registry.close();
        }
    }

    private static Map<String, Object> inputs(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> entry(Map<String, Object> out) {
        return (Map<String, Object>) out.get("result");
    }

    @Test
    @Order(1)
    void searchFindsTheSeededUsers() {
        Map<String, Object> out = operations()
                .execute(
                        Operation.SEARCH,
                        inputs(
                                "base",
                                "ou=people," + BASE,
                                "filter",
                                "(objectClass=inetOrgPerson)",
                                "attributes",
                                "uid"));

        assertThat(out).containsEntry("entryCount", 4).containsEntry("truncated", false);
    }

    @Test
    @Order(2)
    void searchReturnsMultiValuedAttributesAsLists() {
        Map<String, Object> out = operations()
                .execute(
                        Operation.SEARCH,
                        inputs(
                                "filter",
                                "(uid={uid})",
                                "uid",
                                "alice",
                                "resultFormat",
                                "SINGLE_ENTRY",
                                "singleValues",
                                true));

        assertThat(entry(out))
                .containsEntry("dn", ALICE)
                .containsEntry("cn", "Alice Anderson")
                .containsEntry("mail", List.of("alice@example.org", "a.anderson@example.org"));
    }

    @Test
    @Order(3)
    void filterInjectionFindsNothing() {
        assertThat(operations().execute(Operation.SEARCH, inputs("filter", "(uid={uid})", "uid", "*)(uid=*")))
                .containsEntry("entryCount", 0);
        assertThat(operations()
                        .execute(Operation.SEARCH, inputs("filter", "(description={d})", "d", "Team lead (QA) *star*")))
                .containsEntry("entryCount", 1);
    }

    @Test
    @Order(4)
    void sizeLimitIsEnforcedByTheServer() {
        assertThatThrownBy(() -> operations()
                        .execute(Operation.SEARCH, inputs("filter", "(objectClass=inetOrgPerson)", "sizeLimit", 2)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("more than 2 entries");
        assertThat(operations()
                        .execute(
                                Operation.SEARCH,
                                inputs("filter", "(objectClass=inetOrgPerson)", "sizeLimit", 2, "truncate", true)))
                .containsEntry("entryCount", 2)
                .containsEntry("truncated", true);
    }

    @Test
    @Order(5)
    void readReturnsTheEntryAndReportsAMissingOne() {
        Map<String, Object> out = operations().execute(Operation.READ, inputs("dn", ALICE, "attributes", "uid,sn"));
        assertThat(entry(out)).containsEntry("uid", List.of("alice")).containsEntry("sn", List.of("Anderson"));
        assertThat(out).containsEntry("found", true);

        assertThat(operations()
                        .execute(Operation.READ, inputs("dn", "uid=nobody,ou=people," + BASE, "allowMissing", true)))
                .containsEntry("found", false);
    }

    @Test
    @Order(6)
    void addCreatesAnEntryAndTheSecondAddFails() {
        String dn = "uid=erin,ou=people," + BASE;
        Map<String, Object> attributes = Map.of(
                "objectClass", List.of("top", "inetOrgPerson"),
                "uid", "erin",
                "cn", "Erin Evans",
                "sn", "Evans",
                "userPassword", "erin-secret");

        operations().execute(Operation.ADD, inputs("dn", dn, "attributes", attributes));

        assertThat(entry(operations().execute(Operation.READ, inputs("dn", dn, "singleValues", true))))
                .containsEntry("cn", "Erin Evans");
        assertThatThrownBy(() -> operations().execute(Operation.ADD, inputs("dn", dn, "attributes", attributes)))
                .isInstanceOf(LdapConnectorException.class)
                .extracting(e -> ((LdapConnectorException) e).getResultCode())
                .isEqualTo(68);
    }

    @Test
    @Order(7)
    void modifyAddsReplacesAndRemoves() {
        operations()
                .execute(
                        Operation.MODIFY,
                        inputs(
                                "dn", ALICE,
                                "add", Map.of("mail", "alice.new@example.org"),
                                "replace", Map.of("description", "Engineer"),
                                "remove", List.of("telephoneNumber")));

        Map<String, Object> alice = entry(operations()
                .execute(Operation.READ, inputs("dn", ALICE, "attributes", "mail,description,telephoneNumber")));
        assertThat(alice.get("mail"))
                .isEqualTo(List.of("alice@example.org", "a.anderson@example.org", "alice.new@example.org"));
        assertThat(alice).containsEntry("description", List.of("Engineer")).doesNotContainKey("telephoneNumber");
    }

    @Test
    @Order(8)
    void authenticateAcceptsTheRightPasswordOnly() {
        assertThat(operations().execute(Operation.AUTHENTICATE, inputs("dn", ALICE, "password", "alice-secret")))
                .containsEntry("authenticated", true);
        assertThat(operations().execute(Operation.AUTHENTICATE, inputs("dn", ALICE, "password", "wrong")))
                .containsEntry("authenticated", false);
        assertThat(operations()
                        .execute(
                                Operation.AUTHENTICATE,
                                inputs("filter", "(uid={u})", "u", "erin", "password", "erin-secret")))
                .containsEntry("authenticated", true)
                .containsEntry("dn", "uid=erin,ou=people," + BASE);
        assertThat(operations().execute(Operation.AUTHENTICATE, inputs("filter", "(uid=nobody)", "password", "x")))
                .containsEntry("authenticated", false);
    }

    @Test
    @Order(9)
    void deleteNeedsRecursiveForASubtree() {
        String contractors = "ou=contractors,ou=people," + BASE;

        assertThatThrownBy(() -> operations().execute(Operation.DELETE, inputs("dn", contractors)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("has children");

        assertThat(operations().execute(Operation.DELETE, inputs("dn", contractors, "recursive", true)))
                .containsEntry("deleted", true);
        assertThat(operations().execute(Operation.READ, inputs("dn", "uid=dave," + contractors, "allowMissing", true)))
                .containsEntry("found", false);
        assertThat(operations().execute(Operation.DELETE, inputs("dn", "uid=erin,ou=people," + BASE)))
                .containsEntry("deleted", true);
    }
}
