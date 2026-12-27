/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import java.time.Duration;
import java.util.UUID;
import org.cibseven.community.keycloak.run.plugin.KeycloakIdentityProvider;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * What cibseven-keycloak-run adds to the plugin: the Spring Boot auto-configuration {@code KeycloakIdentityProvider}
 * ({@code @ConfigurationProperties("plugin.identity.keycloak")}), which CIB seven Run picks up. In a Spring Boot 4
 * application with Operaton's starter and the bridge starter, configured only through those properties, the bean is
 * handed to the bridge as a CIB seven plugin and Operaton's identity service reads the realm's users and groups.
 */
@Testcontainers
class KeycloakRunStarterVerificationTest {

    private static final String REALM = "bridge";

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>(KeycloakRunVerificationTest.KEYCLOAK_IMAGE)
            .withExposedPorts(8080)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("keycloak/bridge-realm.json"),
                    "/opt/keycloak/data/import/bridge-realm.json")
            .withCommand("start-dev", "--import-realm", "--db=dev-mem")
            .waitingFor(Wait.forHttp("/realms/" + REALM).forPort(8080).withStartupTimeout(Duration.ofMinutes(3)));

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {}

    @Test
    void runAutoConfigurationIsAForeignPluginReadingTheRealm() {
        String keycloak = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.datasource.url=jdbc:h2:mem:keycloak-run-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1",
                        "operaton.bpm.database.schema-update=true",
                        "operaton.bpm.job-execution.enabled=false",
                        "plugin.identity.keycloak.keycloak-issuer-url=" + keycloak + "/realms/" + REALM,
                        "plugin.identity.keycloak.keycloak-admin-url=" + keycloak + "/admin/realms/" + REALM,
                        "plugin.identity.keycloak.client-id=operaton-engine",
                        "plugin.identity.keycloak.client-secret=engine-secret",
                        "plugin.identity.keycloak.use-username-as-camunda-user-id=true",
                        "plugin.identity.keycloak.use-group-path-as-camunda-group-id=true",
                        "plugin.identity.keycloak.administrator-group-name=camunda-admin")
                .run()) {
            KeycloakIdentityProvider plugin = context.getBean(KeycloakIdentityProvider.class);
            assertThat(plugin.getKeycloakIssuerUrl()).isEqualTo(keycloak + "/realms/" + REALM);
            assertThat(jarOf(KeycloakIdentityProvider.class)).startsWith("cibseven-keycloak-run-");
            assertThat(context.getBean(CibsevenBridgePlugin.class).getForeignPlugins())
                    .containsExactly(plugin);

            IdentityService identityService = context.getBean(IdentityService.class);
            assertThat(identityService.createUserQuery().list())
                    .extracting(User::getId)
                    .containsExactlyInAnyOrder("ada", "grace");
            assertThat(identityService.createGroupQuery().list())
                    .extracting(Group::getId)
                    .containsExactlyInAnyOrder("operators", "camunda-admin");
        }
    }

    private static String jarOf(Class<?> type) {
        return java.nio.file.Path.of(java.net.URI.create(
                        type.getProtectionDomain().getCodeSource().getLocation().toString()))
                .getFileName()
                .toString();
    }
}
