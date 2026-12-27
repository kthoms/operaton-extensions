/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.camunda.bpm.extension.keycloak.plugin.KeycloakIdentityProviderPlugin;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * The released Camunda 7 Keycloak identity provider (camunda-platform-7-keycloak) on an Operaton engine, wired the way
 * its README
 * does it: the {@code KeycloakIdentityProviderPlugin} in the engine's plugin list (here: given to the bridge), with the
 * issuer and admin URLs of the realm and a client whose service account may view users and query groups.
 *
 * <p>The realm ({@code keycloak/bridge-realm.json}): {@code ada} "Ada Lovelace" in {@code operators}, {@code grace}
 * "Grace Hopper" in {@code camunda-admin}, the administrator group of the plugin. Users and groups are read through
 * Operaton's {@link IdentityService}, as Operaton's REST API and web applications do; the identity provider, its
 * queries and its exceptions are the extension's own Camunda 7 classes.
 */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class KeycloakVerificationTest {

    private static final String REALM = "bridge";
    private static final String ADMIN_GROUP = "camunda-admin";

    /**
     * Pinned on purpose: the Keycloak line the CIB seven bridge verification of the same identity provider runs on.
     * The extension's own POMs name no Keycloak test line. Keycloak 26.8 answers a wrong password with 400 instead of
     * 401, which the extension reports as an {@code IdentityProviderException} instead of {@code false}, on Camunda 7
     * as on the bridge: a newer tag fails {@link #wrongPasswordRejected()} for that reason, not the bridge's. Move it
     * only after checking that answer again.
     */
    static final String KEYCLOAK_IMAGE = "quay.io/keycloak/keycloak:26.5.0";

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>(KEYCLOAK_IMAGE)
            .withExposedPorts(8080)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("keycloak/bridge-realm.json"),
                    "/opt/keycloak/data/import/bridge-realm.json")
            // dev-mem: the realm lives in memory, the image writes no database files
            .withCommand("start-dev", "--import-realm", "--db=dev-mem")
            .waitingFor(Wait.forHttp("/realms/" + REALM).forPort(8080).withStartupTimeout(Duration.ofMinutes(3)));

    static ProcessEngine engine;
    static IdentityService identityService;

    @BeforeAll
    static void startEngine() {
        engine = buildEngine("engine-secret", ADMIN_GROUP);
        identityService = engine.getIdentityService();
    }

    /**
     * An engine with the Keycloak plugin wired as its README does, using the given client secret and administrator
     * group (null: none, so the plugin asks Keycloak nothing while the engine builds).
     */
    private static ProcessEngine buildEngine(String clientSecret, String administratorGroup) {
        String keycloak = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        KeycloakIdentityProviderPlugin keycloakPlugin = new KeycloakIdentityProviderPlugin();
        keycloakPlugin.setKeycloakIssuerUrl(keycloak + "/realms/" + REALM);
        keycloakPlugin.setKeycloakAdminUrl(keycloak + "/admin/realms/" + REALM);
        keycloakPlugin.setClientId("operaton-engine");
        keycloakPlugin.setClientSecret(clientSecret);
        keycloakPlugin.setUseUsernameAsCamundaUserId(true);
        keycloakPlugin.setUseGroupPathAsCamundaGroupId(true);
        keycloakPlugin.setAdministratorGroupName(administratorGroup);

        CamundaBridgePlugin bridge = new CamundaBridgePlugin();
        bridge.setForeignPlugins(List.of(keycloakPlugin));

        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        String name = "keycloak-" + UUID.randomUUID();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("none");
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setAuthorizationEnabled(true);
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(bridge));
        return cfg.buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    @BeforeEach
    void keycloakIsUp() {
        // the container is stopped only by the last test (keycloakDownFailsQueryWithIdentityProviderException), after
        // its own
        // BeforeEach: a stopped container here is a broken test setup, not something to skip
        assertThat(KEYCLOAK.isRunning()).as("Keycloak container is running").isTrue();
    }

    @Test
    @Order(1)
    void userQueryById() {
        User ada = identityService.createUserQuery().userId("ada").singleResult();

        assertThat(ada.getId()).isEqualTo("ada");
        assertThat(ada.getFirstName()).isEqualTo("Ada");
        assertThat(ada.getLastName()).isEqualTo("Lovelace");
        assertThat(ada.getEmail()).isEqualTo("ada@example.org");
        assertThat(identityService.createUserQuery().userId("ada").count()).isEqualTo(1);

        // the same provider through the Camunda 7 API of the bridge: the engine a Camunda 7 caller is handed
        org.camunda.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.camunda.bpm.engine.ProcessEngine.class);
        org.camunda.bpm.engine.identity.User viaForeign =
                foreign.getIdentityService().createUserQuery().userId("ada").singleResult();
        assertThat(viaForeign.getFirstName()).isEqualTo("Ada");
    }

    @Test
    @Order(2)
    void groupsOfUser() {
        List<Group> groups =
                identityService.createGroupQuery().groupMember("ada").list();

        assertThat(groups).extracting(Group::getId).containsExactly("operators");
        assertThat(identityService
                        .createGroupQuery()
                        .groupId(ADMIN_GROUP)
                        .singleResult()
                        .getName())
                .isEqualTo(ADMIN_GROUP);
    }

    @Test
    @Order(3)
    void listPageAndOrderByLastName() {
        List<User> all =
                identityService.createUserQuery().orderByUserLastName().asc().list();
        assertThat(all).extracting(User::getLastName).containsExactly("Hopper", "Lovelace");

        List<User> second =
                identityService.createUserQuery().orderByUserLastName().asc().listPage(1, 1);

        assertThat(second).extracting(User::getId).containsExactly("ada");
        assertThat(identityService
                        .createUserQuery()
                        .orderByUserLastName()
                        .desc()
                        .listPage(0, 1))
                .extracting(User::getId)
                .containsExactly("ada");
    }

    @Test
    @Order(4)
    void adminGroupGrantsAuthorization() {
        // postProcessEngineBuild of the plugin made the administrator group an Operaton admin group and granted it ALL
        // on every resource, through the Camunda 7 AuthorizationService of the bridge
        assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration()).getAdminGroups())
                .contains(ADMIN_GROUP);
        // grace is the realm's member of /camunda-admin: her groups, resolved through the identity provider
        List<String> gracesGroups = identityService.createGroupQuery().groupMember("grace").list().stream()
                .map(Group::getId)
                .toList();
        assertThat(gracesGroups).containsExactly(ADMIN_GROUP);
        assertThat(engine.getAuthorizationService()
                        .isUserAuthorized("grace", gracesGroups, Permissions.ALL, Resources.PROCESS_DEFINITION, "*"))
                .isTrue();

        List<String> adasGroups = identityService.createGroupQuery().groupMember("ada").list().stream()
                .map(Group::getId)
                .toList();
        assertThat(adasGroups).containsExactly("operators");
        assertThat(engine.getAuthorizationService()
                        .isUserAuthorized("ada", adasGroups, Permissions.ALL, Resources.PROCESS_DEFINITION, "*"))
                .isFalse();
    }

    @Test
    @Order(5)
    void unknownUserIsNull() {
        assertThat(identityService.createUserQuery().userId("nobody").singleResult())
                .isNull();
        assertThat(identityService.createUserQuery().userId("nobody").count()).isZero();
        assertThat(identityService.createGroupQuery().groupId("nobody").singleResult())
                .isNull();
    }

    @Test
    @Order(6)
    void wrongPasswordRejected() {
        assertThat(identityService.checkPassword("ada", "wrong")).isFalse();
        assertThat(identityService.checkPassword("ada", "ada-secret")).isTrue();
    }

    @Test
    @Order(7)
    void wrongClientSecretFailsFirstQuery() {
        // no administrator group: the plugin asks Keycloak nothing while the engine builds, so the first request is the
        // query below, which fetches the access token with the client secret and is refused
        ProcessEngine wrongSecret = buildEngine("not-the-secret", null);
        try {
            org.camunda.bpm.engine.ProcessEngine foreign =
                    Bridge.toForeign(wrongSecret, org.camunda.bpm.engine.ProcessEngine.class);

            assertThatThrownBy(() -> foreign.getIdentityService()
                            .createUserQuery()
                            .userId("ada")
                            .singleResult())
                    .isExactlyInstanceOf(org.camunda.bpm.engine.impl.identity.IdentityProviderException.class)
                    .hasMessage("Unable to get access token from Keycloak server");
        } finally {
            wrongSecret.close();
        }
    }

    @Test
    @Order(8)
    void wrongClientSecretFailsEngineBuildWhenAnAdministratorGroupIsConfigured() {
        // postProcessEngineBuild of the plugin looks the administrator group up: the first query is the engine's own
        // build
        assertThatThrownBy(() -> buildEngine("not-the-secret", ADMIN_GROUP))
                .isExactlyInstanceOf(org.operaton.bpm.engine.impl.identity.IdentityProviderException.class)
                .hasMessage("Unable to get access token from Keycloak server")
                .hasCauseInstanceOf(org.camunda.bpm.engine.impl.identity.IdentityProviderException.class);
    }

    @Test
    @Order(9)
    void keycloakDownFailsQueryWithIdentityProviderException() {
        KEYCLOAK.stop();

        assertThatThrownBy(
                        () -> identityService.createUserQuery().userId("grace").singleResult())
                .isExactlyInstanceOf(org.operaton.bpm.engine.impl.identity.IdentityProviderException.class)
                .hasMessage("Unable to query users");

        org.camunda.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.camunda.bpm.engine.ProcessEngine.class);
        assertThatThrownBy(() -> foreign.getIdentityService()
                        .createGroupQuery()
                        .groupMember("grace")
                        .list())
                .isExactlyInstanceOf(org.camunda.bpm.engine.impl.identity.IdentityProviderException.class)
                .hasMessage("Unable to query groups of user grace");
    }
}
