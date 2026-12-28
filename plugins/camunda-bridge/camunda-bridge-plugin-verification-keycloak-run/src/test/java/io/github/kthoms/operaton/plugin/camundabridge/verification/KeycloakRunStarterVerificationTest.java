/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import java.time.Duration;
import java.util.UUID;
import org.camunda.bpm.extension.keycloak.run.plugin.KeycloakIdentityProvider;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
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
 * What camunda-platform-7-keycloak-run adds to the plugin: the Spring Boot auto-configuration {@code
 * KeycloakIdentityProvider}
 * ({@code @ConfigurationProperties("plugin.identity.keycloak")}), which Camunda 7 Run picks up. In a Spring Boot 4
 * application with Operaton's starter and the bridge starter, configured only through those properties, the bean is
 * handed to the bridge as a Camunda 7 plugin and Operaton's identity service reads the realm's users and groups.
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
            assertThat(jarOf(KeycloakIdentityProvider.class)).startsWith("camunda-platform-7-keycloak-run-");
            assertThat(context.getBean(CamundaBridgePlugin.class).getForeignPlugins())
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

    /**
     * The auto-configuration has no enabling property of its own (it is a {@code @Component} listed in
     * {@code AutoConfiguration.imports}, bound to {@code plugin.identity.keycloak.*}); Spring Boot's exclusion of it is
     * the switch. Excluded, the bean is absent and the bridge hands no foreign plugin to the engine: the bean in the
     * test above is the auto-configuration's, not the test's wiring.
     */
    @Test
    void excludedAutoConfigurationLeavesNoForeignPlugin() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.datasource.url=jdbc:h2:mem:keycloak-run-off-" + UUID.randomUUID()
                                + ";DB_CLOSE_DELAY=-1",
                        "operaton.bpm.database.schema-update=true",
                        "operaton.bpm.job-execution.enabled=false",
                        "spring.autoconfigure.exclude=" + KeycloakIdentityProvider.class.getName())
                .run()) {
            assertThatThrownBy(() -> context.getBean(KeycloakIdentityProvider.class))
                    .isInstanceOf(NoSuchBeanDefinitionException.class);
            assertThat(context.getBean(CamundaBridgePlugin.class).getForeignPlugins())
                    .isEmpty();
            assertThat(context.getBean(IdentityService.class).createUserQuery().list())
                    .isEmpty();
        }
    }

    private static String jarOf(Class<?> type) {
        return java.nio.file.Path.of(java.net.URI.create(
                        type.getProtectionDomain().getCodeSource().getLocation().toString()))
                .getFileName()
                .toString();
    }
}
