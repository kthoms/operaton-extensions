/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedAddRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryInterceptedSearchRequest;
import com.unboundid.ldap.listener.interceptor.InMemoryOperationInterceptor;
import io.github.kthoms.operaton.connector.ldap.LdapOperations.Operation;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** What happens when the directory is slow, goes away, or drops a connection. */
class LdapFailureModesTest {

    static final String ALICE = "uid=alice,ou=people,dc=example,dc=org";

    private static Map<String, Object> inputs(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static Map<String, Object> person(String uid) {
        return Map.of("objectClass", List.of("top", "inetOrgPerson"), "uid", uid, "cn", uid, "sn", uid);
    }

    @Test
    void aSlowDirectoryFailsTheCallAtTheResponseTimeoutInsteadOfHanging() throws Exception {
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(InMemoryDirectory.BASE);
        config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", 0));
        config.addInMemoryOperationInterceptor(new InMemoryOperationInterceptor() {
            @Override
            public void processSearchRequest(InMemoryInterceptedSearchRequest request) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        InMemoryDirectoryServer server = new InMemoryDirectoryServer(config);
        server.startListening();
        try {
            LdapConnectionProperties p = new LdapConnectionProperties();
            p.setUrl("ldap://localhost:" + server.getListenPort());
            p.setBaseDn(InMemoryDirectory.BASE);
            p.setResponseTimeout(Duration.ofMillis(500));
            try (LdapConnectionRegistry registry = new LdapConnectionRegistry(Map.of("default", p))) {
                long start = System.nanoTime();

                assertThatThrownBy(() ->
                                new LdapOperations(registry).execute(Operation.SEARCH, inputs("filter", "(uid=alice)")))
                        .isInstanceOf(LdapConnectorException.class)
                        .extracting(e -> ((LdapConnectorException) e).getResultCode())
                        .isEqualTo(85); // LDAP client timeout

                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            }
        } finally {
            server.shutDown(true);
        }
    }

    @Test
    void aCallAfterTheServerDroppedItsConnectionsSucceedsOrFailsAsServerDownAndTheNextCallSucceeds() {
        try (InMemoryDirectory directory = new InMemoryDirectory();
                LdapConnectionRegistry registry =
                        new LdapConnectionRegistry(Map.of("default", directory.properties()))) {
            LdapOperations operations = new LdapOperations(registry);
            operations.execute(Operation.SEARCH, inputs("filter", "(uid=alice)"));

            directory.server().closeAllConnections(false);

            // nothing is resent behind the caller's back: depending on timing the pool notices the dead connection
            // before sending (the call succeeds on a new connection) or the call reports it (server down)
            try {
                operations.execute(Operation.SEARCH, inputs("filter", "(uid=alice)"));
            } catch (LdapConnectorException e) {
                assertThat(e.getResultCode()).isEqualTo(81); // server down
            }
            // the guarantee of this test is the next call: the pool has replaced it, so the job retry succeeds
            assertThat(operations.execute(Operation.SEARCH, inputs("filter", "(uid=alice)")))
                    .containsEntry("entryCount", 1);
        }
    }

    @Test
    void aWriteAfterTheServerDroppedItsConnectionsIsNeverReportedAsAlreadyExisting() throws Exception {
        AtomicInteger addsSeen = new AtomicInteger();
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(InMemoryDirectory.BASE);
        config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ldap", 0));
        config.addInMemoryOperationInterceptor(new InMemoryOperationInterceptor() {
            @Override
            public void processAddRequest(InMemoryInterceptedAddRequest request) {
                addsSeen.incrementAndGet();
            }
        });
        InMemoryDirectoryServer server = new InMemoryDirectoryServer(config);
        server.startListening();
        try {
            server.add("dn: " + InMemoryDirectory.BASE, "objectClass: top", "objectClass: domain", "dc: example");
            server.add(
                    "dn: ou=people," + InMemoryDirectory.BASE,
                    "objectClass: top",
                    "objectClass: organizationalUnit",
                    "ou: people");
            LdapConnectionProperties p = new LdapConnectionProperties();
            p.setUrl("ldap://localhost:" + server.getListenPort());
            p.setBaseDn(InMemoryDirectory.BASE);
            try (LdapConnectionRegistry registry = new LdapConnectionRegistry(Map.of("default", p))) {
                LdapOperations operations = new LdapOperations(registry);
                operations.execute(
                        Operation.SEARCH, inputs("filter", "(ou=people)")); // the pool holds an idle connection
                server.closeAllConnections(false);

                String dn = "uid=newcomer,ou=people," + InMemoryDirectory.BASE;
                boolean created;
                try {
                    operations.execute(
                            Operation.ADD,
                            inputs("dn", dn, "attributes", person("newcomer"), "alreadyExistsErrorCode", "EXISTS"));
                    created = true;
                } catch (LdapConnectorException e) {
                    // a failure is allowed (the job retry decides), but never a false "already exists"
                    assertThat(e.getResultCode()).isNotEqualTo(68);
                    created = false;
                }

                assertThat(addsSeen.get()).isLessThanOrEqualTo(1);
                assertThat(server.getEntry(dn) != null).isEqualTo(created);
                if (created) {
                    assertThatThrownBy(() -> operations.execute(
                                    Operation.ADD, inputs("dn", dn, "attributes", person("newcomer"))))
                            .extracting(e -> ((LdapConnectorException) e).getResultCode())
                            .isEqualTo(68);
                }
            }
        } finally {
            server.shutDown(true);
        }
    }

    @Test
    void thePoolIsSafeForConcurrentUse() throws Exception {
        try (InMemoryDirectory directory = new InMemoryDirectory();
                LdapConnectionRegistry registry =
                        new LdapConnectionRegistry(Map.of("default", directory.properties()))) {
            LdapOperations operations = new LdapOperations(registry);
            ExecutorService executor = Executors.newFixedThreadPool(8);
            try {
                List<Future<Object>> results = new ArrayList<>();
                for (int i = 0; i < 160; i++) {
                    results.add(executor.submit(() -> operations
                            .execute(Operation.SEARCH, inputs("filter", "(uid=alice)"))
                            .get("entryCount")));
                }
                for (Future<Object> result : results) {
                    assertThat(result.get()).isEqualTo(1);
                }
            } finally {
                executor.shutdownNow();
            }
        }
    }
}
