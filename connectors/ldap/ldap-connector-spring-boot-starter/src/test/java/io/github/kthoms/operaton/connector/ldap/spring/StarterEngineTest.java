/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.spring;

import static org.assertj.core.api.Assertions.assertThat;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The Operaton Spring Boot engine picks up the plugin and runs the connector against a directory. */
@SpringBootTest(
        classes = StarterEngineTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:ldap-starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.ldap.connections.directory.base-dn=dc=test,dc=org"
        })
class StarterEngineTest {

    @SpringBootApplication
    static class App {}

    static final InMemoryDirectoryServer SERVER = start();

    private static InMemoryDirectoryServer start() {
        try {
            InMemoryDirectoryServer server =
                    new InMemoryDirectoryServer(new InMemoryDirectoryServerConfig("dc=test,dc=org"));
            server.startListening();
            server.add("dn: dc=test,dc=org", "objectClass: top", "objectClass: domain", "dc: test");
            server.add(
                    "dn: ou=people,dc=test,dc=org",
                    "objectClass: top",
                    "objectClass: organizationalUnit",
                    "ou: people");
            server.add(
                    "dn: uid=zoe,ou=people,dc=test,dc=org",
                    "objectClass: top",
                    "objectClass: inetOrgPerson",
                    "uid: zoe",
                    "cn: Zoe Zimmer",
                    "sn: Zimmer");
            return server;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot start the in-memory directory", e);
        }
    }

    @DynamicPropertySource
    static void directory(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.ldap.connections.directory.url",
                () -> "ldap://localhost:" + SERVER.getListenPort());
    }

    @AfterAll
    static void stop() {
        SERVER.shutDown(true);
    }

    @Autowired
    RuntimeService runtimeService;

    @Test
    void connectorRunsInTheSpringBootEngine() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("uid", "zoe"));

        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) runtimeService.getVariable(instance.getId(), "user");
        assertThat(user).containsEntry("cn", "Zoe Zimmer").containsEntry("dn", "uid=zoe,ou=people,dc=test,dc=org");
    }
}
